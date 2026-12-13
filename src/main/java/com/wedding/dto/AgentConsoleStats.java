package com.wedding.dto;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

// 监控台顶部统计。
@Data
public class AgentConsoleStats {

    private long total;
    private long failures;
    private double successRate;
    private double avgLatencyMs;
    private long totalTokens;

    // 今日调用数
    private long todayCount;

    // 按角色分布
    private Map<String, Long> byRole = new LinkedHashMap<>();
}
