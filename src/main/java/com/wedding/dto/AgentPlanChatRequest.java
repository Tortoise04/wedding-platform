package com.wedding.dto;

import lombok.Data;

import java.util.List;

// 方案对话的一轮请求/响应。
@Data
public class AgentPlanChatRequest {

    private String message;

    // true = 放弃当前草稿,重新开始收集
    private Boolean restart;
}
