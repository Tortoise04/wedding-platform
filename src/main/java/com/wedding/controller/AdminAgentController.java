package com.wedding.controller;

import com.wedding.annotation.RequireAdmin;
import com.wedding.common.Result;
import com.wedding.dto.AgentConsoleConversation;
import com.wedding.dto.AgentConsoleStats;
import com.wedding.dto.AgentTimeline;
import com.wedding.dto.AgentTurnDetail;
import com.wedding.dto.AgentTurnPage;
import com.wedding.service.AgentConsoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

// 服务员:管理端 · 小缘监控台。
//
// 监督视角:谁在用、问什么、跑多久、花多少 token、哪次失败、这次检索到什么。
// 只读:监控台不改任何数据(要改走各自的管理端接口)。
@RestController
@RequestMapping("/api/admin/agent")
@RequiredArgsConstructor
public class AdminAgentController {

    private final AgentConsoleService consoleService;

    // 调用列表(分页 + 关键字 / 角色 / 成功与否 / 日期)
    @RequireAdmin
    @GetMapping("/turns")
    public Result<AgentTurnPage> turns(@RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size,
                                       @RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) String role,
                                       @RequestParam(required = false) Boolean success,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return Result.success(consoleService.page(page, size, keyword, role, success, from, to));
    }

    // 单次调用详情:轨迹 + 会话上下文
    @RequireAdmin
    @GetMapping("/turns/{id}")
    public Result<AgentTurnDetail> detail(@PathVariable Long id) {
        return Result.success(consoleService.detail(id));
    }

    // 有调用记录的会话列表(轨迹页左栏)
    @RequireAdmin
    @GetMapping("/conversations")
    public Result<List<AgentConsoleConversation>> conversations(@RequestParam(defaultValue = "50") int limit,
                                                               @RequestParam(required = false) String keyword,
                                                               @RequestParam(required = false) String role,
                                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                               @RequestParam(required = false) Boolean failedOnly) {
        return Result.success(consoleService.conversations(limit, keyword, role, from, to, failedOnly));
    }

    // 某会话的完整时间线(轨迹页右栏)
    @RequireAdmin
    @GetMapping("/conversations/{id}/timeline")
    public Result<AgentTimeline> timeline(@PathVariable Long id) {
        return Result.success(consoleService.timeline(id));
    }

    // 最近 N 天统计
    @RequireAdmin
    @GetMapping("/stats")
    public Result<AgentConsoleStats> stats(@RequestParam(defaultValue = "7") int days) {
        return Result.success(consoleService.stats(days));
    }
}
