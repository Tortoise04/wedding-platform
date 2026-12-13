package com.wedding.dto;

import lombok.Data;

import java.time.LocalDateTime;

// 监控台的一行:一次小缘调用。
@Data
public class AgentTurnItem {

    private Long id;
    private LocalDateTime createdAt;

    private Long userId;
    private String username;
    private String role;

    private Long conversationId;

    // 问题摘要(来自 args.question)
    private String question;

    // 回答摘要(来自 result_digest)
    private String answerDigest;

    private Boolean success;
    private Integer latencyMs;
    private Integer totalTokens;
    private String model;

    // 是否留了完整轨迹
    private boolean hasTrace;
}
