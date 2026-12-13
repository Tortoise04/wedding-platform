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

    // 问题热词(从用户问题里按 2-gram 统计,过滤掉停用词)
    private java.util.List<TermCount> topTerms = new java.util.ArrayList<>();

    @lombok.Data
    public static class TermCount {
        private String term;
        private long count;

        public TermCount() {
        }

        public TermCount(String term, long count) {
            this.term = term;
            this.count = count;
        }
    }
}
