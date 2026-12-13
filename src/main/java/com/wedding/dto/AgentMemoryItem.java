package com.wedding.dto;

import lombok.Data;

import java.time.LocalDateTime;

// 跨会话记忆条目:一段历史对话的摘要。
@Data
public class AgentMemoryItem {

    private Long conversationId;
    private String title;
    private String summary;
    private LocalDateTime updatedAt;
}
