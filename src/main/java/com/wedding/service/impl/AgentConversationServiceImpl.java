package com.wedding.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedding.dto.AgentCitation;
import com.wedding.dto.AgentConversationDetail;
import com.wedding.dto.AgentConversationSummary;
import com.wedding.entity.AgentConversation;
import com.wedding.entity.AgentMessage;
import com.wedding.exception.BusinessException;
import com.wedding.repository.AgentConversationRepository;
import com.wedding.repository.AgentToolLogRepository;
import com.wedding.repository.AgentMessageRepository;
import com.wedding.service.AgentConversationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

// 厨师:历史对话列表与详情。归属校验在仓储查询里就带上 userId,不给人读别人会话的机会。
@Service
@RequiredArgsConstructor
public class AgentConversationServiceImpl implements AgentConversationService {

    private final AgentConversationRepository conversationRepository;
    private final AgentMessageRepository messageRepository;
    private final AgentToolLogRepository toolLogRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public List<AgentConversationSummary> list(Long userId) {
        List<AgentConversation> conversations = conversationRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        List<AgentConversationSummary> out = new ArrayList<>();
        for (AgentConversation c : conversations) {
            AgentConversationSummary s = new AgentConversationSummary();
            s.setId(c.getId());
            s.setTitle(c.getTitle());
            s.setRoleScope(c.getRoleScope());
            s.setUpdatedAt(c.getUpdatedAt() == null ? c.getCreatedAt() : c.getUpdatedAt());
            List<AgentMessage> messages = messageRepository.findByConversationIdOrderByIdAsc(c.getId());
            s.setMessageCount(messages.size());
            if (!messages.isEmpty()) {
                String last = messages.get(messages.size() - 1).getContent();
                s.setLastMessage(last.length() > 40 ? last.substring(0, 40) + "…" : last);
            }
            out.add(s);
        }
        return out;
    }

    @Override
    public AgentConversationDetail detail(Long userId, Long conversationId) {
        AgentConversation c = conversationRepository.findByIdAndUserId(conversationId, userId)
                .orElseThrow(() -> new BusinessException("会话不存在或不属于你"));
        AgentConversationDetail d = new AgentConversationDetail();
        d.setId(c.getId());
        d.setTitle(c.getTitle());
        d.setRoleScope(c.getRoleScope());
        List<AgentConversationDetail.Item> items = new ArrayList<>();
        for (AgentMessage m : messageRepository.findByConversationIdOrderByIdAsc(c.getId())) {
            AgentConversationDetail.Item item = new AgentConversationDetail.Item();
            item.setId(m.getId());
            item.setRole(m.getRole());
            item.setContent(m.getContent());
            item.setCitations(parseCitations(m.getCitations()));
            item.setCreatedAt(m.getCreatedAt());
            if ("assistant".equals(m.getRole())) {
                item.setHasTrace(toolLogRepository
                        .existsByMessageIdAndToolNameAndTraceJsonNotNull(m.getId(), "chat"));
            }
            items.add(item);
        }
        d.setMessages(items);
        return d;
    }

    private List<AgentCitation> parseCitations(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<AgentCitation>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }
}
