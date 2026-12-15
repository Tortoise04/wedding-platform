package com.wedding.dto;

import lombok.Data;

import java.util.List;

// 助手对话响应。
@Data
public class AgentChatResponse {

    // 会话 id(续聊带回)
    private Long conversationId;

    // 助手回答(正文里带 [1][2] 引用编号)
    private String answer;

    // 引用列表(服务端回填)
    private List<AgentCitation> citations;

    // 调试轨迹(仅 debug=true 时返回)
    private AgentTrace trace;

    // 命中了“设计婚礼/个性化”意图时，返回方案对话的下一轮(前端据此切到方案模式)
    private AgentPlanChatResponse plan;
}
