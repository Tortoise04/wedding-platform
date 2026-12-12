package com.wedding.service;

import com.wedding.dto.AgentConversationDetail;
import com.wedding.dto.AgentConversationSummary;

import java.util.List;

// 历史对话:只给"我自己的"会话,按最近活跃排序。
public interface AgentConversationService {

    List<AgentConversationSummary> list(Long userId);

    AgentConversationDetail detail(Long userId, Long conversationId);
}
