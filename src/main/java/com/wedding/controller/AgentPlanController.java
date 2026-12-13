package com.wedding.controller;

import com.wedding.annotation.RequireLogin;
import com.wedding.common.Result;
import com.wedding.dto.AgentPlanChatRequest;
import com.wedding.dto.AgentPlanChatResponse;
import com.wedding.dto.AgentPlanDetail;
import com.wedding.service.AgentPlanService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

// 服务员:婚礼方案(引导式对话)。
//
// 只产出建议与草稿,不替用户下单;要预约仍走既有的订单接口。
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentPlanController {

    private final AgentPlanService planService;

    // 方案对话的一轮:用户说一句,小缘要么追问,要么给方案
    @RequireLogin
    @PostMapping("/plan/chat")
    public Result<AgentPlanChatResponse> chat(@RequestAttribute("userId") Long userId,
                                              @RequestBody AgentPlanChatRequest request) {
        return Result.success(planService.chat(userId, request));
    }

    // 我的方案
    @RequireLogin
    @GetMapping("/plans")
    public Result<List<AgentPlanDetail>> myPlans(@RequestAttribute("userId") Long userId) {
        return Result.success(planService.myPlans(userId));
    }

    // 方案详情(只能看自己的)
    @RequireLogin
    @GetMapping("/plans/{id}")
    public Result<AgentPlanDetail> detail(@RequestAttribute("userId") Long userId, @PathVariable Long id) {
        return Result.success(planService.detail(userId, id));
    }
}
