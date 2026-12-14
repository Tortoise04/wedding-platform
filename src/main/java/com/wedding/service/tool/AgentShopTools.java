package com.wedding.service.tool;

import com.wedding.entity.Evaluation;
import com.wedding.entity.WeddingOrder;
import com.wedding.entity.WeddingService;
import com.wedding.enums.AuditStatus;
import com.wedding.enums.OrderStatus;
import com.wedding.repository.EvaluationRepository;
import com.wedding.repository.WeddingOrderRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.service.StatsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 商家的数据工具:只读、只能看自己店。
//
// 身份由服务端注入(merchantUserId / merchantId),工具签名里没有店铺 id —— 模型想说"查别家"也没有参数可传。
@Slf4j
@RequiredArgsConstructor
public class AgentShopTools {

    private final StatsService statsService;
    private final WeddingOrderRepository orderRepository;
    private final WeddingServiceRepository serviceRepository;
    private final EvaluationRepository evaluationRepository;
    private final ToolRecorder recorder;
    private final Long merchantUserId;
    private final Long merchantId;

    @Tool(name = "getMyShopStats",
            description = "查询「我这家店」的经营数据(服务数、浏览量、订单、成交额、评价)。"
                    + "period 可选: today / this_week / last_week / this_month / all,默认 all。只读。")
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
                        .toList();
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

    @Tool(name = "getRecentReviews",
            description = "查询本店最近的已通过评价(分数、内容、是否匿名、是否已回复),用于写回复草稿。limit 默认 5。只读。")
    public List<Map<String, Object>> getRecentReviews(
            @ToolParam(description = "取几条,默认 5", required = false) Integer limit) {
        long t0 = System.currentTimeMillis();
        int n = limit == null || limit <= 0 ? 5 : Math.min(limit, 20);
        try {
            List<Evaluation> list = evaluationRepository
                    .findByMerchantIdAndAuditStatusOrderByCreatedAtDesc(merchantId, AuditStatus.APPROVED);
            List<Map<String, Object>> out = new ArrayList<>();
            for (Evaluation e : list.subList(0, Math.min(n, list.size()))) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("evaluationId", e.getId());
                m.put("score", e.getScore());
                m.put("content", Boolean.TRUE.equals(e.getAnonymous()) ? "（匿名评价）" + tail(e.getContent()) : e.getContent());
                m.put("serviceId", e.getServiceId());
                m.put("createdAt", e.getCreatedAt());
                m.put("replied", e.getReplyContent() != null && !e.getReplyContent().isBlank());
                m.put("replyContent", e.getReplyContent());
                out.add(m);
            }
            recorder.record("getRecentReviews", "limit=" + n, "返回 " + out.size() + " 条评价",
                    System.currentTimeMillis() - t0, true);
            return out;
        } catch (Exception e) {
            recorder.record("getRecentReviews", "limit=" + n, "失败:" + e.getMessage(),
                    System.currentTimeMillis() - t0, false);
            throw e;
        }
    }

    @Tool(name = "getPendingOrders",
            description = "查询本店待接单(PENDING)的订单,用于提醒今天要处理什么。limit 默认 10。只读。")
    public Map<String, Object> getPendingOrders(
            @ToolParam(description = "取几条,默认 10", required = false) Integer limit) {
        long t0 = System.currentTimeMillis();
        int n = limit == null || limit <= 0 ? 10 : Math.min(limit, 30);
        try {
            List<WeddingOrder> orders = orderRepository.findByMerchantIdOrderByCreatedAtDesc(merchantId).stream()
                    .filter(o -> o.getStatus() == OrderStatus.PENDING)
                    .limit(n)
                    .toList();
            List<Map<String, Object>> items = new ArrayList<>();
            for (WeddingOrder o : orders) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("orderNo", o.getOrderNo());
                m.put("serviceId", o.getServiceId());
                m.put("serviceName", serviceName(o.getServiceId()));
                m.put("weddingDate", o.getWeddingDate());
                m.put("guestCount", o.getGuestCount());
                m.put("amount", o.getAmount());
                m.put("createdAt", o.getCreatedAt());
                items.add(m);
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("count", items.size());
            result.put("orders", items);
            recorder.record("getPendingOrders", "limit=" + n, "待接单 " + items.size() + " 笔",
                    System.currentTimeMillis() - t0, true);
            return result;
        } catch (Exception e) {
            recorder.record("getPendingOrders", "limit=" + n, "失败:" + e.getMessage(),
                    System.currentTimeMillis() - t0, false);
            throw e;
        }
    }

    @Tool(name = "getMyServices",
            description = "查询本店服务列表(名称、价格、审核状态、上架状态、浏览量、销量),用于分析为什么没曝光。只读。")
    public List<Map<String, Object>> getMyServices(
            @ToolParam(description = "最多返回几条,默认 20", required = false) Integer limit) {
        long t0 = System.currentTimeMillis();
        int n = limit == null || limit <= 0 ? 20 : Math.min(limit, 50);
        try {
            List<WeddingService> list = serviceRepository.findAll().stream()
                    .filter(s -> merchantId != null && merchantId.equals(s.getMerchantId()))
                    .limit(n)
                    .toList();
            List<Map<String, Object>> out = new ArrayList<>();
            for (WeddingService s : list) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("serviceId", s.getId());
                m.put("name", s.getName());
                m.put("price", s.getPrice());
                m.put("auditStatus", s.getAuditStatus());
                m.put("shelfStatus", s.getShelfStatus());
                m.put("viewCount", s.getViewCount());
                m.put("salesCount", s.getSalesCount());
                m.put("score", s.getScore());
                out.add(m);
            }
            recorder.record("getMyServices", "limit=" + n, "返回 " + out.size() + " 个服务",
                    System.currentTimeMillis() - t0, true);
            return out;
        } catch (Exception e) {
            recorder.record("getMyServices", "limit=" + n, "失败:" + e.getMessage(),
                    System.currentTimeMillis() - t0, false);
            throw e;
        }
    }

    private String serviceName(Long serviceId) {
        return serviceRepository.findById(serviceId).map(WeddingService::getName).orElse("服务#" + serviceId);
    }

    private String tail(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 60 ? "…" + s.substring(s.length() - 60) : s;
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
