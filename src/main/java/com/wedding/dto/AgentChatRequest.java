package com.wedding.dto;

import lombok.Data;

// 助手对话请求:不传 conversationId 就是新会话。
@Data
public class AgentChatRequest {

    // 用户这句话
    private String message;

    // 续聊时带上会话 id
    private Long conversationId;

    // true = 返回本次执行的调试轨迹(检索命中、耗时、注入的用户画像)
    private Boolean debug;

    // false = 本次不注入用户画像(隐私开关);缺省 true
    private Boolean personalize;
}
