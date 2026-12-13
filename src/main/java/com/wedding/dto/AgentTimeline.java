package com.wedding.dto;

import lombok.Data;

import java.util.List;

// 监控台 · 一次会话的完整时间线。
@Data
public class AgentTimeline {

    private Long conversationId;
    private String title;
    private String username;
    private String role;

    // 按时间正序的每次调用(含轨迹)
    private List<Turn> turns;

    @Data
    public static class Turn {
        private AgentTurnItem turn;
        private AgentTrace trace;
    }
}
