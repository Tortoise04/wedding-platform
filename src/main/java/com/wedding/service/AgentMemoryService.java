package com.wedding.service;

import com.wedding.dto.AgentMemoryItem;

import java.util.List;

// 跨会话记忆:把"以前聊过什么"压缩成摘要,新会话里带上,而不是只带最近 6 条消息。
//
// 为什么用"会话摘要"而不是"用户画像式长期记忆":
//   摘要忠实于原对话、可回看、错了也容易发现;长期记忆需要抽取与合并策略,容易把一次误说固化成"事实"。
public interface AgentMemoryService {

    // 取最近几条摘要(排除当前会话)
    List<AgentMemoryItem> recent(Long userId, Long excludeConversationId, int limit);

    // 会话消息涨够水位就重算摘要(失败不影响对话)
    void refreshIfNeeded(Long conversationId);

    // 给该用户最多 max 个"过期"会话补摘要(每次对话最多补 1 个,避免拖慢);当前会话不补(它还没结束)
    int refreshStale(Long userId, Long excludeConversationId, int max);

    // 某条会话的摘要原文(调试面板用)
    String summaryOf(Long conversationId);
}
