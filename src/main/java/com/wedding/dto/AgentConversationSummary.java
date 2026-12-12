package com.wedding.dto;

import lombok.Data;

import java.time.LocalDateTime;

// 会话列表项(我的历史对话)。
@Data
public class AgentConversationSummary {

    private Long id;
    private String title;
    private String roleScope;
    private LocalDateTime updatedAt;

    // 这轮会话里有多少条消息(用户 + 助手)
    private long messageCount;

    // 最后一条消息的摘要,方便在列表里认出来
    private String lastMessage;
}
