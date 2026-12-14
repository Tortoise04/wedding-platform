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

// 管理员的数据工具:只读、平台口径。
//
// 与商家工具分开成两个类,而不是一个类里按角色判断 —— 工具清单本身就是权限边界,
// 商家那边永远不会看到 getPlatformStats。
@Slf4j
@RequiredArgsConstructor
public class AgentPlatformTools {

    private final StatsService statsService;
    private final WeddingOrderRepository orderRepository;
    private final ToolRecorder recorder;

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

    private String rangeText(LocalDateTime from, LocalDateTime to) {
        return from.toLocalDate() + " ~ " + to.toLocalDate().minusDays(1);
    }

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
