package com.wedding.service;

import com.wedding.dto.AgentConsoleConversation;
import com.wedding.dto.AgentConsoleStats;
import com.wedding.dto.AgentTimeline;
import com.wedding.dto.AgentTurnDetail;
import com.wedding.dto.AgentTurnPage;

import java.time.LocalDate;

// 监控台:给管理员看"小缘被怎么用、跑得怎么样"。
public interface AgentConsoleService {

    // 分页列表(可按关键字/角色/成功与否/日期过滤)
    AgentTurnPage page(int page, int size, String keyword, String role, Boolean success,
                       LocalDate from, LocalDate to);

    // 一次调用的详情:轨迹 + 会话上下文
    AgentTurnDetail detail(Long turnId);

    // 最近 days 天的统计
    AgentConsoleStats stats(int days);

    // 有调用记录的会话列表(轨迹页左栏)
    java.util.List<AgentConsoleConversation> conversations(int limit, String keyword, String role,
                                                             java.time.LocalDate from, java.time.LocalDate to,
                                                             Boolean failedOnly);

    // 某会话的完整时间线
    AgentTimeline timeline(Long conversationId);
}
