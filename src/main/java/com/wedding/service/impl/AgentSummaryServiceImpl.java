package com.wedding.service.impl;

import com.wedding.dto.ServiceSummaryResponse;
import com.wedding.entity.AgentSummary;
import com.wedding.entity.Evaluation;
import com.wedding.entity.WeddingService;
import com.wedding.enums.AuditStatus;
import com.wedding.exception.BusinessException;
import com.wedding.repository.AgentSummaryRepository;
import com.wedding.repository.EvaluationRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.service.AgentSummaryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

// 厨师:评价小结。
//
// 触发规则(设计草案 §5.1):从未生成且评价 ≥10 → 生成;之后"新增 ≥20% 或 ≥10 条"再生成。
// 本版为了让演示能立刻看到效果,allowLazy=true 时评价不足 10 条也生成,但 reviewCount 如实记录。
@Service
@Slf4j
public class AgentSummaryServiceImpl implements AgentSummaryService {

    private final AgentSummaryRepository summaryRepository;
    private final EvaluationRepository evaluationRepository;
    private final WeddingServiceRepository serviceRepository;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    // 触发阈值
    private static final int MIN_REVIEWS = 10;
    private static final double GROWTH_RATIO = 0.2;
    private static final int MIN_GROWTH = 10;

    public AgentSummaryServiceImpl(AgentSummaryRepository summaryRepository,
                                   EvaluationRepository evaluationRepository,
                                   WeddingServiceRepository serviceRepository,
                                   ChatClient.Builder chatClientBuilder) {
        this.summaryRepository = summaryRepository;
        this.evaluationRepository = evaluationRepository;
        this.serviceRepository = serviceRepository;
        this.chatClient = chatClientBuilder.build();
    }

    @Override
    @Transactional
    public ServiceSummaryResponse latest(Long serviceId, boolean generateIfMissing) {
        WeddingService service = serviceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        List<Evaluation> reviews = approvedReviews(serviceId);

        AgentSummary latest = summaryRepository
                .findTopByTargetTypeAndTargetIdOrderByVersionDesc("SERVICE", serviceId)
                .orElse(null);

        if (latest != null && !needRefresh(latest.getReviewCount(), reviews.size())) {
            return toDto(latest);
        }
        // 没有历史版本且没要求生成 → 返回 null(接口给前端"暂无小结")
        if (latest == null && !generateIfMissing) {
            return null;
        }
        return generate(service, reviews, latest);
    }

    @Override
    @Transactional
    public ServiceSummaryResponse regenerate(Long serviceId) {
        WeddingService service = serviceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        List<Evaluation> reviews = approvedReviews(serviceId);
        AgentSummary latest = summaryRepository
                .findTopByTargetTypeAndTargetIdOrderByVersionDesc("SERVICE", serviceId)
                .orElse(null);
        return generate(service, reviews, latest);
    }

    // 增量判断:首次至少 MIN_REVIEWS 条;之后新增数 >= max(MIN_GROWTH, 上版条数 * 20%)
    private boolean needRefresh(int lastCount, int currentCount) {
        if (currentCount < MIN_REVIEWS) {
            return false;
        }
        int growth = currentCount - lastCount;
        return growth >= Math.max(MIN_GROWTH, (int) Math.ceil(lastCount * GROWTH_RATIO));
    }

    private List<Evaluation> approvedReviews(Long serviceId) {
        return evaluationRepository.findAll().stream()
                .filter(e -> serviceId.equals(e.getServiceId()))
                .filter(e -> e.getAuditStatus() == AuditStatus.APPROVED)
                .filter(e -> e.getHiddenAt() == null)
                .collect(Collectors.toList());
    }

    private ServiceSummaryResponse generate(WeddingService service, List<Evaluation> reviews, AgentSummary latest) {
        if (reviews.isEmpty()) {
            throw new BusinessException("该服务还没有已公开的评价,暂不能生成小结");
        }
        // 评价太多时按时间取最近 60 条,避免 prompt 过长
        List<Evaluation> use = reviews.size() > 60
                ? reviews.subList(reviews.size() - 60, reviews.size())
                : reviews;
        String body = use.stream()
                .map(e -> "评分" + e.getScore() + "星：" + (e.getContent() == null ? "" : e.getContent()))
                .collect(Collectors.joining("\n"));

        String system = "你是婚庆平台的评价分析助手。只依据给定评价做总结，不编造未出现的信息。"
                + "严格输出 JSON：{\"summary\":\"一段120字以内的话\",\"highlights\":[\"最多3条\"],\"risks\":[\"最多3条\"]}。";
        String user = "服务名称：" + service.getName() + "\n评价共 " + use.size() + " 条：\n" + body;

        String raw;
        try {
            raw = chatClient.prompt().system(system).user(user).call().content();
        } catch (Exception e) {
            log.warn("评价小结生成失败: serviceId={}", service.getId(), e);
            throw new BusinessException("小结生成失败，请稍后再试");
        }

        String summary = "";
        List<String> highlights = new ArrayList<>();
        List<String> risks = new ArrayList<>();
        try {
            JsonNode node = objectMapper.readTree(stripFence(raw));
            summary = node.path("summary").asText("");
            node.path("highlights").forEach(n -> highlights.add(n.asText()));
            node.path("risks").forEach(n -> risks.add(n.asText()));
        } catch (Exception e) {
            // 模型没按 JSON 回:退化成"把原文当小结",不丢结果
            summary = raw == null ? "" : raw.trim();
        }
        if (summary.isBlank()) {
            summary = "该服务共 " + use.size() + " 条评价，暂无足够信息生成摘要。";
        }

        AgentSummary s = new AgentSummary();
        s.setTargetType("SERVICE");
        s.setTargetId(service.getId());
        s.setVersion(latest == null ? 1 : latest.getVersion() + 1);
        s.setReviewCount(reviews.size());
        s.setSummary(summary);
        s.setHighlights(toJson(highlights));
        s.setRisks(toJson(risks));
        s.setModel("deepseek-flash");
        s.setGeneratedAt(LocalDateTime.now());
        summaryRepository.save(s);
        log.info("评价小结已生成: serviceId={}, version={}, 纳入 {} 条评价",
                service.getId(), s.getVersion(), reviews.size());
        return toDto(s);
    }

    private ServiceSummaryResponse toDto(AgentSummary s) {
        ServiceSummaryResponse dto = new ServiceSummaryResponse();
        dto.setServiceId(s.getTargetId());
        dto.setVersion(s.getVersion());
        dto.setReviewCount(s.getReviewCount());
        dto.setSummary(s.getSummary());
        dto.setHighlights(parseList(s.getHighlights()));
        dto.setRisks(parseList(s.getRisks()));
        dto.setModel(s.getModel());
        dto.setGeneratedAt(s.getGeneratedAt());
        return dto;
    }

    private String toJson(List<String> list) {
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            return "[]";
        }
    }

    private List<String> parseList(String json) {
        List<String> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            objectMapper.readTree(json).forEach(n -> out.add(n.asText()));
        } catch (Exception ignored) {
        }
        return out;
    }

    // 去掉模型爱加的 ```json 围栏
    static String stripFence(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.startsWith("```")) {
            int first = s.indexOf('\n');
            int last = s.lastIndexOf("```");
            if (first > 0 && last > first) {
                s = s.substring(first + 1, last).trim();
            }
        }
        return s;
    }
}
