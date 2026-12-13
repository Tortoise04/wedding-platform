package com.wedding.service.impl;

import com.wedding.dto.AgentMemoryItem;
import com.wedding.entity.AgentConversation;
import com.wedding.entity.AgentMessage;
import com.wedding.repository.AgentConversationRepository;
import com.wedding.repository.AgentMessageRepository;
import com.wedding.service.AgentMemoryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

// 厨师:跨会话记忆。
//
// 摘要规则:消息 ≥4 条才生成;之后新增 ≥ max(4, 20%) 条才重算 —— 与评价小结同一套"水位"思路。
// 为什么要水位:每句话都重算既贵又抖,摘要的价值在"稳定",不在"实时"。
@Service
@Slf4j
public class AgentMemoryServiceImpl implements AgentMemoryService {

    private final AgentConversationRepository conversationRepository;
    private final AgentMessageRepository messageRepository;
    private final ChatClient chatClient;

    private static final int MIN_MESSAGES = 4;
    private static final int MIN_GROWTH = 4;
    private static final double GROWTH_RATIO = 0.2;
    private static final int SUMMARY_MAX = 200;

    public AgentMemoryServiceImpl(AgentConversationRepository conversationRepository,
                                  AgentMessageRepository messageRepository,
                                  ChatClient.Builder chatClientBuilder) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.chatClient = chatClientBuilder.build();
    }

    @Override
    public List<AgentMemoryItem> recent(Long userId, Long excludeConversationId, int limit) {
        List<AgentMemoryItem> out = new ArrayList<>();
        for (AgentConversation c : conversationRepository.findByUserIdOrderByUpdatedAtDesc(userId)) {
            if (excludeConversationId != null && excludeConversationId.equals(c.getId())) {
                continue;
            }
            if (c.getSummary() == null || c.getSummary().isBlank()) {
                continue;
            }
            AgentMemoryItem item = new AgentMemoryItem();
            item.setConversationId(c.getId());
            item.setTitle(c.getTitle());
            item.setSummary(c.getSummary());
            item.setUpdatedAt(c.getUpdatedAt() == null ? c.getCreatedAt() : c.getUpdatedAt());
            out.add(item);
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    @Override
    public void refreshIfNeeded(Long conversationId) {
        AgentConversation c = conversationRepository.findById(conversationId).orElse(null);
        if (c == null) {
            return;
        }
        List<AgentMessage> messages = messageRepository.findByConversationIdOrderByIdAsc(conversationId);
        if (!needRefresh(c, messages.size())) {
            return;
        }
        try {
            String summary = generate(c, messages);
            if (summary == null || summary.isBlank()) {
                return;
            }
            c.setSummary(summary.length() > SUMMARY_MAX ? summary.substring(0, SUMMARY_MAX) : summary);
            c.setSummaryAt(LocalDateTime.now());
            c.setSummaryMessageCount(messages.size());
            conversationRepository.save(c);
            log.info("会话摘要已更新: conversationId={}, 消息 {} 条", conversationId, messages.size());
        } catch (Exception e) {
            // 摘要失败不能影响对话
            log.warn("会话摘要生成失败: conversationId={}, {}", conversationId, e.getMessage());
        }
    }

    @Override
    public int refreshStale(Long userId, Long excludeConversationId, int max) {
        int done = 0;
        for (AgentConversation c : conversationRepository.findByUserIdOrderByUpdatedAtDesc(userId)) {
            if (done >= max) {
                break;
            }
            // 当前会话不补摘要:它还在进行中,补了也会立刻过期
            if (excludeConversationId != null && excludeConversationId.equals(c.getId())) {
                continue;
            }
            int count = messageRepository.findByConversationIdOrderByIdAsc(c.getId()).size();
            if (needRefresh(c, count)) {
                refreshIfNeeded(c.getId());
                done++;
            }
        }
        return done;
    }

    @Override
    public String summaryOf(Long conversationId) {
        return conversationRepository.findById(conversationId).map(AgentConversation::getSummary).orElse(null);
    }

    private boolean needRefresh(AgentConversation c, int messageCount) {
        if (messageCount < MIN_MESSAGES) {
            return false;
        }
        if (c.getSummary() == null || c.getSummary().isBlank()) {
            return true;
        }
        int last = c.getSummaryMessageCount() == null ? 0 : c.getSummaryMessageCount();
        int growth = messageCount - last;
        return growth >= Math.max(MIN_GROWTH, (int) Math.ceil(messageCount * GROWTH_RATIO));
    }

    private String generate(AgentConversation c, List<AgentMessage> messages) {
        String transcript = messages.stream()
                .map(m -> ("user".equals(m.getRole()) ? "用户：" : "小缘：") + m.getContent().replace("\n", " "))
                .collect(Collectors.joining("\n"));
        if (transcript.length() > 4000) {
            transcript = transcript.substring(transcript.length() - 4000);
        }
        String system = "你是对话摘要助手。把给定对话压缩成 150 字以内的中文摘要，只保留："
                + "① 用户的诉求；② 已确认的偏好（城市/预算/婚期/风格/人数等）；③ 助手给过的关键结论或建议；④ 未决事项。"
                + "不要写寒暄，不要编造对话里没有的信息，直接输出摘要正文。";
        String user = "会话标题：" + (c.getTitle() == null ? "未命名" : c.getTitle()) + "\n对话：\n" + transcript;
        String out = chatClient.prompt().system(system).user(user).call().content();
        return out == null ? null : out.trim().replace("\n", " ");
    }
}
