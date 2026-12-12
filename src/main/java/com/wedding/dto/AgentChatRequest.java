package com.wedding.dto;

import lombok.Data;

// 助手对话请求:不传 conversationId 就是新会话。
@Data
public class AgentChatRequest {

    // 用户这句话
    private String message;

    // 续聊时带上会话 id
    private Long conversationId;
}
