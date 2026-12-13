package com.wedding.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

// 监控台详情:这一次调用 + 它的轨迹 + 所在会话的上下文。
@Data
public class AgentTurnDetail {

    private AgentTurnItem turn;

    // 轨迹(没有留轨迹时为 null)
    private AgentTrace trace;

    // 会话标题与最近几条消息(看清"当时在聊什么")
    private String conversationTitle;
    private List<Msg> context;

    @Data
    public static class Msg {
        private String role;
        private String content;
        private LocalDateTime createdAt;
    }
}
