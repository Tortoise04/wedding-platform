package com.wedding.service.tool;

import com.wedding.entity.Dispute;
import com.wedding.entity.DisputeEvidence;
import com.wedding.entity.Evaluation;
import com.wedding.entity.WeddingOrder;
import com.wedding.entity.WeddingService;
import com.wedding.enums.OrderStatus;
import com.wedding.repository.DisputeEvidenceRepository;
import com.wedding.repository.DisputeRepository;
import com.wedding.repository.EvaluationRepository;
import com.wedding.repository.WeddingOrderRepository;
import com.wedding.repository.WeddingServiceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 管理员工具:把一场争议的"事实材料"拼出来,给管理员裁决前看。
//
// 只读、只拼事实,不下结论 —— 裁决是管理员的动作,助手只做摘要和查漏。
@Slf4j
@RequiredArgsConstructor
public class AgentAdminTools {

    private final DisputeRepository disputeRepository;
    private final DisputeEvidenceRepository evidenceRepository;
    private final WeddingOrderRepository orderRepository;
    private final WeddingServiceRepository serviceRepository;
    private final EvaluationRepository evaluationRepository;
    private final ToolRecorder recorder;

    @Tool(name = "getDisputeBrief",
            description = "查询一场争议的材料摘要:争议基本信息、订单信息、履约时间线、双方举证、材料缺口。"
                    + "只读,只返回事实,不给裁决结论。disputeId 是争议主键(不是争议编号)。")
    public Map<String, Object> getDisputeBrief(
            @ToolParam(description = "争议主键 id(数字)") Long disputeId) {
        long t0 = System.currentTimeMillis();
        try {
            Map<String, Object> result = new LinkedHashMap<>();
            Dispute d = disputeId == null ? null : disputeRepository.findById(disputeId).orElse(null);
            if (d == null) {
                result.put("error", "没有找到 id=" + disputeId + " 的争议,请确认争议主键");
                recorder.record("getDisputeBrief", "disputeId=" + disputeId, "未找到",
                        System.currentTimeMillis() - t0, false);
                return result;
            }

            result.put("disputeId", d.getId());
            result.put("disputeNo", d.getDisputeNo());
            result.put("status", d.getStatus() == null ? null : d.getStatus().name());
            result.put("reason", d.getReason());
            result.put("createdAt", d.getCreatedAt());
            result.put("acceptedAt", d.getAcceptedAt());
            result.put("userId", d.getUserId());
            result.put("merchantId", d.getMerchantId());

            WeddingOrder order = d.getOrderId() == null ? null : orderRepository.findById(d.getOrderId()).orElse(null);
            Map<String, Object> orderInfo = new LinkedHashMap<>();
            if (order != null) {
                orderInfo.put("orderNo", order.getOrderNo());
                orderInfo.put("status", order.getStatus() == null ? null : order.getStatus().name());
                orderInfo.put("amount", order.getAmount());
                orderInfo.put("weddingDate", order.getWeddingDate());
                orderInfo.put("guestCount", order.getGuestCount());
                orderInfo.put("serviceName", serviceName(order.getServiceId()));
                orderInfo.put("createdAt", order.getCreatedAt());
                orderInfo.put("confirmedAt", order.getConfirmedAt());
                orderInfo.put("completedAt", order.getCompletedAt());
            }
            result.put("order", orderInfo);

            List<DisputeEvidence> evidences = evidenceRepository.findByDisputeIdOrderByCreatedAtAsc(d.getId());
            List<Map<String, Object>> userSide = new ArrayList<>();
            List<Map<String, Object>> merchantSide = new ArrayList<>();
            for (DisputeEvidence e : evidences) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("evidenceId", e.getId());
                m.put("submitterRole", e.getSubmitterRole());
                m.put("type", e.getEvidenceType() == null ? null : e.getEvidenceType().name());
                m.put("content", e.getContent());
                m.put("fileUrl", e.getFileUrl());
                m.put("createdAt", e.getCreatedAt());
                if ("MERCHANT".equalsIgnoreCase(e.getSubmitterRole())) {
                    merchantSide.add(m);
                } else {
                    userSide.add(m);
                }
            }
            result.put("userEvidence", userSide);
            result.put("merchantEvidence", merchantSide);

            // 时间线:订单 → 争议 → 举证 → 完成(有就写)
            List<Map<String, Object>> timeline = new ArrayList<>();
            if (order != null) {
                addEvent(timeline, order.getCreatedAt(), "用户", "下单");
                addEvent(timeline, order.getConfirmedAt(), "商家", "接单");
                addEvent(timeline, order.getCompletedAt(), "商家", "标记完成");
            }
            addEvent(timeline, d.getCreatedAt(), "用户", "发起平台介入");
            addEvent(timeline, d.getAcceptedAt(), "管理员", "受理争议");
            for (DisputeEvidence e : evidences) {
                addEvent(timeline, e.getCreatedAt(),
                        "MERCHANT".equalsIgnoreCase(e.getSubmitterRole()) ? "商家" : "用户",
                        "举证(" + (e.getEvidenceType() == null ? "材料" : e.getEvidenceType().name()) + ")");
            }
            addEvent(timeline, d.getFinishedAt(), "管理员", "裁决完成");
            result.put("timeline", timeline);

            // 材料缺口:让管理员一眼看到"还缺什么"
            List<String> gaps = new ArrayList<>();
            if (userSide.isEmpty()) {
                gaps.add("用户未提交任何举证材料");
            }
            if (merchantSide.isEmpty()) {
                gaps.add("商家未提交任何举证材料");
            }
            boolean noAttachment = evidences.stream().anyMatch(e -> e.getFileUrl() == null || e.getFileUrl().isBlank());
            if (noAttachment && !evidences.isEmpty()) {
                gaps.add("存在只有文字、没有附件的举证");
            }
            if (order != null && order.getStatus() != OrderStatus.COMPLETED) {
                gaps.add("订单当前状态为 " + order.getStatus().getDesc() + ",履约结果无法仅凭数据确认");
            }
            if (order != null) {
                List<Evaluation> evals = evaluationRepository.findByOrderIdIn(List.of(order.getId()));
                if (evals.isEmpty()) {
                    gaps.add("该订单没有评价,服务评价缺失");
                } else {
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("score", evals.get(0).getScore());
                    ev.put("content", evals.get(0).getContent());
                    ev.put("reply", evals.get(0).getReplyContent());
                    result.put("evaluation", ev);
                }
            }
            result.put("gaps", gaps);
            result.put("note", "以上只是事实材料,不含裁决结论;退款/关单/处罚由管理员决定");

            recorder.record("getDisputeBrief", "disputeId=" + disputeId,
                    "举证 用户 " + userSide.size() + " / 商家 " + merchantSide.size() + " · 缺口 " + gaps.size(),
                    System.currentTimeMillis() - t0, true);
            return result;
        } catch (Exception e) {
            recorder.record("getDisputeBrief", "disputeId=" + disputeId, "失败:" + e.getMessage(),
                    System.currentTimeMillis() - t0, false);
            throw e;
        }
    }

    private void addEvent(List<Map<String, Object>> timeline, java.time.LocalDateTime at, String actor, String event) {
        if (at == null) {
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", at);
        m.put("actor", actor);
        m.put("event", event);
        timeline.add(m);
    }

    private String serviceName(Long serviceId) {
        if (serviceId == null) {
            return null;
        }
        return serviceRepository.findById(serviceId).map(WeddingService::getName).orElse("服务#" + serviceId);
    }
}
