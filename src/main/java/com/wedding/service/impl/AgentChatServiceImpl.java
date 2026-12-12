package com.wedding.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedding.dto.AgentChatRequest;
import com.wedding.dto.AgentChatResponse;
import com.wedding.dto.AgentChunkHit;
import com.wedding.dto.AgentCitation;
import com.wedding.dto.AgentTrace;
import com.wedding.dto.AgentUserProfile;
import com.wedding.entity.AgentConversation;
import com.wedding.entity.AgentMessage;
import com.wedding.exception.BusinessException;
import com.wedding.repository.AgentConversationRepository;
import com.wedding.repository.AgentMessageRepository;
import com.wedding.service.AgentChatService;
import com.wedding.service.AgentRetrievalService;
import com.wedding.service.AgentUserProfileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// 厨师:助手对话。
//
// 流程:画像 → 会话 → 存用户消息 → 检索片段 → 组 prompt → 调模型 → 回填引用 → 存助手消息。
// 关键约束:引用编号由**服务端**按检索结果赋,模型只负责在正文里写 [1][2];
//          返回前还会把"模型写了但没检索到"的编号剔掉,防止编造来源。
// debug=true 时额外返回 trace(每步耗时、命中片段与分数、注入的用户画像)。
@Service
@Slf4j
public class AgentChatServiceImpl implements AgentChatService {

    private final AgentConversationRepository conversationRepository;
    private final AgentMessageRepository messageRepository;
    private final AgentRetrievalService retrievalService;
    private final AgentUserProfileService profileService;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${spring.ai.openai.chat.options.model:deepseek-flash}")
    private String modelName;

    private static final int TOP_K = 8;
    private static final int HISTORY_LIMIT = 6;

    private static final String SYSTEM = """
            你是婚庆平台「缘集」里的助手「小缘」，语气自然、简洁，不说套话。
            规则：
            1. 只能依据【资料】回答；资料里没有的，直接说“平台资料里没有这条，建议咨询客服或管理员”，不要猜。
            2. 引用资料时在句末标 [1][2]，编号必须来自【资料】里给的编号，不要自己编号。
            3. 涉及价格、档期、退款、裁决时，只陈述资料里的内容，不要承诺一定能退/一定能约。
            4. 用户问“帮我找服务”时，先问清预算、城市、日期、宾客人数中的关键项，再给 2~3 个建议。
            5. 不透露用户隐私，不展示他人的手机号、真实姓名。
            6. 【用户画像】说明当前是谁在问：管理员是治理视角、商家是经营视角，不要把他们当买家推荐下单。
            回答用中文，控制在 200 字以内，必要时分点。
            """;

    public AgentChatServiceImpl(AgentConversationRepository conversationRepository,
                                AgentMessageRepository messageRepository,
                                AgentRetrievalService retrievalService,
                                AgentUserProfileService profileService,
                                ChatClient.Builder chatClientBuilder) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.retrievalService = retrievalService;
        this.profileService = profileService;
        this.chatClient = chatClientBuilder.build();
    }

    @Override
    @Transactional
    public AgentChatResponse chat(Long userId, String role, AgentChatRequest request) {
        if (request == null || request.getMessage() == null || request.getMessage().isBlank()) {
            throw new BusinessException("请先输入问题");
        }
        String question = request.getMessage().trim();
        if (question.length() > 500) {
            throw new BusinessException("问题太长了，请控制在 500 字以内");
        }

        boolean debug = Boolean.TRUE.equals(request.getDebug());
        AgentTrace trace = debug ? new AgentTrace() : null;
        long t0 = System.currentTimeMillis();

        // ① 画像:身份、常去城市、订单/收藏概况(脱敏)
        AgentUserProfile profile = profileService.profile(userId);
        addStep(trace, "用户画像", t0, profile.getText());

        // ② 会话
        long t1 = System.currentTimeMillis();
        AgentConversation conversation = resolveConversation(userId, role, request.getConversationId(), question);
        addStep(trace, "会话", t1, "conversationId=" + conversation.getId()
                + (request.getConversationId() == null ? "（新建）" : "（续聊）"));

        saveMessage(conversation.getId(), "user", question, null);

        // ③ 检索(带分数)
        long t2 = System.currentTimeMillis();
        List<AgentRetrievalService.ScoredChunk> hits = retrievalService.searchScored(question, TOP_K);
        final List<AgentCitation> citations = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            citations.add(toCitation(hits.get(i).chunk(), hits.get(i).score(), i + 1));
        }
        addStep(trace, "检索", t2, hits.isEmpty() ? "0 条命中" : hits.size() + " 条命中：" +
                hits.stream().map(h -> h.chunk().getSourceType() + "#" + h.chunk().getSourceId())
                        .limit(5).collect(Collectors.joining("、")));
        if (trace != null) {
            trace.setChunks(hits.stream().map(h -> toHit(h, citations)).collect(Collectors.toList()));
            trace.setUserProfile(profile.getText());
            trace.setModel(modelName);
        }

        String context = hits.isEmpty()
                ? "（本次没有检索到相关资料）"
                : hits.stream()
                    .map(h -> "[" + indexOf(citations, h) + "]（" + typeLabel(h.chunk().getSourceType()) + "）"
                            + snippet(h.chunk().getContent(), 200))
                    .collect(Collectors.joining("\n"));

        // ④ 组装 prompt
        long t3 = System.currentTimeMillis();
        String history = recentHistory(conversation.getId(), HISTORY_LIMIT);
        String prompt = "【用户画像】\n" + profile.getText()
                + "\n\n【对话历史】\n" + (history.isBlank() ? "（无）" : history)
                + "\n\n【资料】\n" + context
                + "\n\n【用户问题】\n" + question;
        if (trace != null) {
            trace.setPromptChars(prompt.length());
        }
        addStep(trace, "组装 prompt", t3, prompt.length() + " 字（历史 " + history.length()
                + " 字 + 资料 " + context.length() + " 字）");

        // ⑤ 模型
        long t4 = System.currentTimeMillis();
        String answer;
        try {
            answer = chatClient.prompt().system(SYSTEM).user(prompt).call().content();
        } catch (Exception e) {
            log.error("助手调用失败: userId={}, question={}", userId, question, e);
            throw new BusinessException("助手暂时不可用，请稍后再试");
        }
        if (answer == null || answer.isBlank()) {
            answer = "我暂时没想到合适的回答，可以换个问法，或者直接咨询商家。";
        }
        answer = answer.trim();
        addStep(trace, "模型", t4, modelName + "，回答 " + answer.length() + " 字");

        // ⑥ 引用回填 + 落库
        long t5 = System.currentTimeMillis();
        List<AgentCitation> usedCitations = pickUsedCitations(answer, citations);
        String citesJson = toJson(usedCitations);
        saveMessage(conversation.getId(), "assistant", answer, citesJson);

        conversation.setUpdatedAt(java.time.LocalDateTime.now());
        conversationRepository.save(conversation);
        addStep(trace, "落库", t5, "消息 + 引用已保存");

        AgentChatResponse resp = new AgentChatResponse();
        resp.setConversationId(conversation.getId());
        resp.setAnswer(answer);
        resp.setCitations(usedCitations);
        resp.setTrace(trace);
        return resp;
    }

    private void addStep(AgentTrace trace, String name, long since, String detail) {
        if (trace != null) {
            trace.getSteps().add(new AgentTrace.Step(name, System.currentTimeMillis() - since, detail));
        }
    }

    private AgentCitation toCitation(com.wedding.entity.AgentChunk c, double score, int index) {
        AgentCitation cite = new AgentCitation();
        cite.setIndex(index);
        cite.setChunkId(c.getId());
        cite.setSourceType(c.getSourceType());
        cite.setSourceId(c.getSourceId());
        cite.setSourceField(c.getSourceField());
        cite.setTitle(c.getSnapshotTitle());
        cite.setSnippet(snippet(c.getContent(), 120));
        return cite;
    }

    private AgentChunkHit toHit(AgentRetrievalService.ScoredChunk h, List<AgentCitation> citations) {
        AgentChunkHit hit = new AgentChunkHit();
        AgentCitation cite = indexOf(citations, h);
        hit.setIndex(cite == null ? null : cite.getIndex());
        hit.setChunkId(h.chunk().getId());
        hit.setSourceType(h.chunk().getSourceType());
        hit.setSourceId(h.chunk().getSourceId());
        hit.setSourceField(h.chunk().getSourceField());
        hit.setTitle(h.chunk().getSnapshotTitle());
        hit.setScore(Math.round(h.score() * 100) / 100.0);
        hit.setSnippet(snippet(h.chunk().getContent(), 80));
        return hit;
    }

    private AgentCitation indexOf(List<AgentCitation> citations, AgentRetrievalService.ScoredChunk h) {
        for (AgentCitation c : citations) {
            if (c.getChunkId().equals(h.chunk().getId())) {
                return c;
            }
        }
        return null;
    }

    private String snippet(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() > max ? text.substring(0, max) + "…" : text;
    }

    private AgentConversation resolveConversation(Long userId, String role, Long id, String question) {
        if (id != null) {
            return conversationRepository.findByIdAndUserId(id, userId)
                    .orElseThrow(() -> new BusinessException("会话不存在或不属于你"));
        }
        AgentConversation c = new AgentConversation();
        c.setUserId(userId);
        c.setRoleScope(role == null ? "USER" : role);
        c.setTitle(question.length() > 20 ? question.substring(0, 20) : question);
        return conversationRepository.save(c);
    }

    private void saveMessage(Long conversationId, String role, String content, String citations) {
        AgentMessage m = new AgentMessage();
        m.setConversationId(conversationId);
        m.setRole(role);
        m.setContent(content);
        m.setCitations(citations);
        m.setTokens(Math.max(1, content.length() / 2));
        messageRepository.save(m);
    }

    private String recentHistory(Long conversationId, int limit) {
        List<AgentMessage> all = messageRepository.findByConversationIdOrderByIdAsc(conversationId);
        int from = Math.max(0, all.size() - limit);
        List<AgentMessage> recent = all.subList(from, all.size());
        return recent.stream()
                .map(m -> ("user".equals(m.getRole()) ? "用户：" : "小缘：")
                        + m.getContent().replace("\n", " "))
                .collect(Collectors.joining("\n"));
    }

    private static final Pattern CITE = Pattern.compile("\\[(\\d+)]");

    List<AgentCitation> pickUsedCitations(String answer, List<AgentCitation> all) {
        Matcher m = CITE.matcher(answer);
        List<Integer> used = new ArrayList<>();
        while (m.find()) {
            used.add(Integer.parseInt(m.group(1)));
        }
        if (used.isEmpty()) {
            return all.subList(0, Math.min(3, all.size()));
        }
        // 去重:同一来源(如同一个服务的两段描述)只保留编号最小的那条,避免引用卡片重复
        Map<String, AgentCitation> bySource = new LinkedHashMap<>();
        for (AgentCitation c : all) {
            if (used.contains(c.getIndex())) {
                bySource.putIfAbsent(c.getSourceType() + "#" + c.getSourceId(), c);
            }
        }
        return new ArrayList<>(bySource.values());
    }

    private String typeLabel(String type) {
        return switch (type == null ? "" : type) {
            case "SERVICE" -> "服务";
            case "EVALUATION" -> "评价";
            case "KB" -> "规则";
            case "ARTICLE" -> "资讯";
            default -> "资料";
        };
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return "[]";
        }
    }
}
