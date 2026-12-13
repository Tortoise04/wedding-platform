package com.wedding.controller;

import com.wedding.annotation.RequireAdmin;
import com.wedding.annotation.RequireLogin;
import com.wedding.common.Result;
import com.wedding.dto.AgentChatRequest;
import com.wedding.dto.AgentChatResponse;
import com.wedding.dto.AgentRecommendRequest;
import com.wedding.dto.AgentRecommendResponse;
import com.wedding.entity.User;
import com.wedding.dto.AgentConversationDetail;
import com.wedding.dto.AgentTrace;
import com.wedding.dto.AgentConversationSummary;
import com.wedding.service.AgentChatService;
import com.wedding.service.AgentConversationService;
import com.wedding.service.AgentTraceStore;
import com.wedding.service.AgentIndexService;
import com.wedding.service.AgentRecommendService;
import com.wedding.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 服务员:智能助手「小缘」的对话与推荐。
//
// 权限:chat 要登录(会话归属人);recommend 公开(门户未登录也能"帮我找服务")。
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AgentChatService chatService;
    private final AgentRecommendService recommendService;
    private final AgentIndexService indexService;
    private final AgentConversationService conversationService;
    private final AgentTraceStore traceStore;
    private final UserService userService;

    // 对话:带会话续聊;返回正文 + 引用(引用由服务端回填)
    @RequireLogin
    @PostMapping("/chat")
    public Result<AgentChatResponse> chat(@RequestBody AgentChatRequest request,
                                          @RequestAttribute("userId") Long userId) {
        User user = userService.getUserById(userId);
        return Result.success(chatService.chat(userId, user.getRole(), request));
    }

    // 推荐:结构化条件 + 关键词,结果全部来自在架服务
    @PostMapping("/recommend")
    public Result<AgentRecommendResponse> recommend(@RequestBody AgentRecommendRequest request) {
        return Result.success(recommendService.recommend(request));
    }

    // 我的历史对话(按最近活跃排序)
    @RequireLogin
    @GetMapping("/conversations")
    public Result<java.util.List<AgentConversationSummary>> conversations(@RequestAttribute("userId") Long userId) {
        return Result.success(conversationService.list(userId));
    }

    // 某条历史对话的完整消息(校验归属)
    @RequireLogin
    @GetMapping("/conversations/{id}")
    public Result<AgentConversationDetail> conversation(@PathVariable Long id,
                                                        @RequestAttribute("userId") Long userId) {
        return Result.success(conversationService.detail(userId, id));
    }

    // 某条历史回答的执行轨迹(回看当时检索到什么、prompt 长什么样)
    @RequireLogin
    @GetMapping("/messages/{id}/trace")
    public Result<AgentTrace> messageTrace(@PathVariable Long id, @RequestAttribute("userId") Long userId) {
        AgentTrace trace = traceStore.findForMessage(id, userId);
        if (trace == null) {
            throw new com.wedding.exception.BusinessException("这条回答没有留轨迹（当时未开启调试）");
        }
        return Result.success(trace);
    }

    // 重建 RAG 索引(管理员;演示前手动刷一次也行,启动时为空会自动建)
    @RequireAdmin
    @PostMapping("/reindex")
    public Result<Integer> reindex() {
        return Result.success(indexService.rebuildAll());
    }
}
