package com.wedding.service.tool;

import com.wedding.entity.WeddingOrder;
import com.wedding.enums.OrderStatus;
import com.wedding.repository.WeddingOrderRepository;
import com.wedding.service.StatsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// 厨房里的"数据台":让模型自己来取数。
//
// 与之前"正则命中就整段注入"的区别:模型可以按需调用、可以传时间范围、一次回答能调多次,
// 追问"那上周呢"它会带着 period=last_week 再调一次。
//
// 安全边界:只读;平台口径只给管理员,商家工具只会过滤到自己店(merchantId 由服务端注入,模型传不了)。
@Slf4j
@RequiredArgsConstructor
public class AgentDataTools {

    private final StatsService statsService;
    private final WeddingOrderRepository orderRepository;
    private final ToolRecorder recorder;

    // 商家口径:merchantUserId 用于取本店快照,merchantId 用于过滤订单;
    // 都由服务端注入,模型无法伪造(否则商家能查别人店)
    private final Long merchantUserId;
    private final Long merchantId;

    @Tool(name = "getPlatformStats",
            description = "查询平台经营数据(订单数、成交额、状态分布、热销服务)。"
                    + "period 可选: today / this_week / last_week / this_month / all,默认 all。"
                    + "仅管理员可用,只读。")
    public Map<String, Object> getPlatformStats(
            @ToolParam(description = "时间范围:today / this_week / last_week / this_month / all", required = false)
            String period) {
        long t0 = System.currentTimeMillis();
        String p = normalize(period);
        try {
            Map<String, Object> result = new LinkedHashMap<>(statsService.platformStats());
            // 带时间范围的,用订单表按 createdAt 过滤;all 直接用现成快照
            if (!"all".equals(p)) {
                LocalDateTime[] range = rangeOf(p);
                List<WeddingOrder> orders = orderRepository.findByCreatedAtBetween(range[0], range[1]);
                result.put("period", p);
                result.put("range", rangeText(range[0], range[1]));
                result.put("orderCount", orders.size());
                result.put("totalAmount", sumAmount(orders));
                result.put("orderStatusDistribution", distribution(orders));
                result.put("note", "按下单时间过滤,成交额只算已完成订单");
            } else {
                result.put("period", "all");
                result.put("note", "全量快照,未按时间过滤");
            }
            recorder.record("getPlatformStats", "period=" + p,
                    "订单 " + result.get("orderCount") + " · 成交额 " + result.get("totalAmount"),
                    System.currentTimeMillis() - t0, true);
            return result;
        } catch (Exception e) {
            recorder.record("getPlatformStats", "period=" + p, "失败:" + e.getMessage(),
                    System.currentTimeMillis() - t0, false);
            throw e;
        }
    }

    @Tool(name = "getMyShopStats",
            description = "查询「我这家店」的经营数据(服务数、浏览量、订单、成交额、评价)。"
                    + "period 可选: today / this_week / last_week / this_month / all,默认 all。"
                    + "仅商家可用,只读,只能看到自己店。")
    public Map<String, Object> getMyShopStats(
            @ToolParam(description = "时间范围:today / this_week / last_week / this_month / all", required = false)
            String period) {
        long t0 = System.currentTimeMillis();
        String p = normalize(period);
        try {
            Map<String, Object> result = new LinkedHashMap<>(statsService.merchantStats(merchantUserId));
            result.put("period", p);
            if (!"all".equals(p)) {
                LocalDateTime[] range = rangeOf(p);
                List<WeddingOrder> orders = orderRepository.findByCreatedAtBetween(range[0], range[1]).stream()
                        .filter(o -> merchantId != null && merchantId.equals(o.getMerchantId()))
                        .collect(Collectors.toList());
                result.put("range", rangeText(range[0], range[1]));
                result.put("orderCount", orders.size());
                result.put("totalAmount", sumAmount(orders));
                result.put("orderStatusDistribution", distribution(orders));
                result.put("note", "订单按下单时间过滤,成交额只算已完成;服务/浏览/评价为当前快照");
            } else {
                result.put("note", "当前快照");
            }
            recorder.record("getMyShopStats", "period=" + p,
                    "订单 " + result.get("orderCount") + " · 成交额 " + result.get("totalAmount"),
                    System.currentTimeMillis() - t0, true);
            return result;
        } catch (Exception e) {
            recorder.record("getMyShopStats", "period=" + p, "失败:" + e.getMessage(),
                    System.currentTimeMillis() - t0, false);
            throw e;
        }
    }

    // 2026-12-01 ~ 2026-12-07(结束日取区间前一天)
    private String rangeText(LocalDateTime from, LocalDateTime to) {
        return from.toLocalDate() + " ~ " + to.toLocalDate().minusDays(1);
    }

    private String normalize(String period) {
        if (period == null || period.isBlank()) {
            return "all";
        }
        String p = period.trim().toLowerCase();
        return switch (p) {
            case "today", "this_week", "last_week", "this_month", "all" -> p;
            default -> "all";
        };
    }

    // 本周从周一开始;上周 = 本周一往前 7 天
    private LocalDateTime[] rangeOf(String period) {
        LocalDate today = LocalDate.now();
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
        return switch (period) {
            case "today" -> new LocalDateTime[]{today.atStartOfDay(), today.plusDays(1).atStartOfDay()};
            case "this_week" -> new LocalDateTime[]{monday.atStartOfDay(), monday.plusDays(7).atStartOfDay()};
            case "last_week" -> new LocalDateTime[]{monday.minusDays(7).atStartOfDay(), monday.atStartOfDay()};
            case "this_month" -> new LocalDateTime[]{today.withDayOfMonth(1).atStartOfDay(),
                    today.withDayOfMonth(1).plusMonths(1).atStartOfDay()};
            default -> new LocalDateTime[]{LocalDateTime.of(2000, 1, 1, 0, 0), LocalDateTime.now().plusDays(1)};
        };
    }

    // 成交额口径与平台/商家统计保持一致:只算「已完成」订单
    private BigDecimal sumAmount(List<WeddingOrder> orders) {
        return orders.stream()
                .filter(o -> o.getStatus() == OrderStatus.COMPLETED)
                .map(WeddingOrder::getAmount)
                .filter(a -> a != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private Map<String, Integer> distribution(List<WeddingOrder> orders) {
        Map<String, Integer> dist = new LinkedHashMap<>();
        for (OrderStatus s : OrderStatus.values()) {
            dist.put(s.name(), 0);
        }
        orders.forEach(o -> dist.merge(o.getStatus().name(), 1, Integer::sum));
        return dist;
    }
}
