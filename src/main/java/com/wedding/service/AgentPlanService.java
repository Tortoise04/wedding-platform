package com.wedding.service;

import com.wedding.dto.AgentPlanChatRequest;
import com.wedding.dto.AgentPlanChatResponse;
import com.wedding.dto.AgentPlanDetail;

import java.util.List;

// 婚礼方案:引导式对话收集槽位,够了就出一份可执行的方案。
//
// 不做表单:用户怎么说都行,每轮把新消息合并进旧槽位;缺什么问什么,一次只问一个。
public interface AgentPlanService {

    // 方案对话的一轮
    AgentPlanChatResponse chat(Long userId, AgentPlanChatRequest request);

    // 我的方案列表
    List<AgentPlanDetail> myPlans(Long userId);

    // 方案详情(校验归属)
    AgentPlanDetail detail(Long userId, Long planId);
}
