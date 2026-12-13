package com.wedding.dto;

import lombok.Data;

import java.util.List;

// 方案对话的一轮响应:要么继续追问,要么给出方案。
@Data
public class AgentPlanChatResponse {

    private Long planId;
    private AgentPlanSlots slots;

    // 还缺的槽位(英文键)
    private List<String> missing;

    // 这一轮要问的问题(null 表示已经够了)
    private String question;

    // 是否已经生成方案
    private boolean done;

    private AgentPlanDetail plan;
}
