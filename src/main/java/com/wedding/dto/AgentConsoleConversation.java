package com.wedding.dto;

import lombok.Data;

import java.time.LocalDateTime;

// 监控台 · 会话列表项(轨迹页左栏)。
@Data
public class AgentConsoleConversation {

    private Long id;
    private String title;
    private Long userId;
    private String username;
    private String role;
    private LocalDateTime updatedAt;

    // 这个会话里有几次小缘调用
    private long turnCount;

    // 最后一次问的问题
    private String lastQuestion;

    // 这个会话里失败的调用次数与最后活跃时间
    private long failCount;
    private LocalDateTime lastAt;
}
