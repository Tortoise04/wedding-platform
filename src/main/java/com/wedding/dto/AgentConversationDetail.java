package com.wedding.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

// 历史会话详情(打开某一条历史时用)。
@Data
public class AgentConversationDetail {

    private Long id;
    private String title;
    private String roleScope;
    private List<Item> messages;

    @Data
    public static class Item {
        private Long id;
        private String role;
        private String content;
        private List<AgentCitation> citations;
        private LocalDateTime createdAt;

        // 这条回答是否留有执行轨迹(前端据此显示「轨迹」入口)
        private boolean hasTrace;
    }
}
