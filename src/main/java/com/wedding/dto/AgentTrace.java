package com.wedding.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

// 调试轨迹:一次对话里"系统做了什么"。
//
// 只给当前登录人自己的这次请求看,不含他人数据;开启方式是请求体 debug=true。
@Data
public class AgentTrace {

    // 分步耗时:取值 → 检索 → 组装 → 模型 → 落库
    private List<Step> steps = new ArrayList<>();

    // 检索命中的片段(带分数)
    private List<AgentChunkHit> chunks = new ArrayList<>();

    @lombok.Data
    public static class ToolCall {
        private String name;
        private String args;
        private String digest;
        private long ms;
        private boolean success;
    }

    // 注入 prompt 的用户画像(脱敏后的文本)
    private String userProfile;

    // 本次注入的跨会话摘要(标题：摘要)
    private List<String> memory = new ArrayList<>();

    // 模型实际调用过的工具(名字/入参/结果摘要/耗时)
    private List<ToolCall> tools = new ArrayList<>();

    // prompt 字符数、拼好的 prompt 全文(调试模板用)与所用模型
    private Integer promptChars;
    private String prompt;
    private String model;

    // 模型返回的真实 token 用量(不是估算)
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;

    @Data
    public static class Step {
        private String name;
        private long ms;
        private String detail;

        public Step() {
        }

        public Step(String name, long ms, String detail) {
            this.name = name;
            this.ms = ms;
            this.detail = detail;
        }
    }
}
