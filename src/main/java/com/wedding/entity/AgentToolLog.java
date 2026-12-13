package com.wedding.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.Comment;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

// 盘子:助手工具/对话调用审计。
//
// 现在主要用来存"每次对话的执行轨迹"(trace_json),以便回看某条历史回答当时检索到什么;
// 以后接工具调用时,同一张表也能记 searchServices / getStats 之类的调用。
@Data
@Entity
@Table(name = "t_agent_tool_log")
public class AgentToolLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Comment("所属会话")
    @Column(name = "conversation_id")
    private Long conversationId;

    // 关联的助手消息(用于回看该条回答的轨迹)
    @Comment("关联的助手消息 id")
    @Column(name = "message_id")
    private Long messageId;

    @Comment("调用人")
    @Column(name = "user_id")
    private Long userId;

    @Comment("工具名")
    @Column(name = "tool_name", length = 50, nullable = false)
    private String toolName;

    // 入参(JSON,已脱敏)
    @Comment("入参 JSON")
    @Column(name = "args", columnDefinition = "longtext", length = 65535)
    private String args;

    // 结果摘要(给复盘看,不存全量回答)
    @Comment("结果摘要")
    @Column(name = "result_digest", length = 500)
    private String resultDigest;

    // 完整轨迹(JSON)
    @Comment("完整轨迹 JSON")
    @Column(name = "trace_json", columnDefinition = "longtext", length = 65535)
    private String traceJson;

    @Comment("是否成功")
    @Column(name = "success", nullable = false, columnDefinition = "tinyint")
    private Integer success;

    @Comment("耗时毫秒")
    @Column(name = "latency_ms", columnDefinition = "int")
    private Integer latencyMs;

    // token 总量(模型 usage),监控台统计用
    @Comment("token 总量")
    @Column(name = "total_tokens", columnDefinition = "int")
    private Integer totalTokens;

    @Comment("本次模型")
    @Column(name = "model", length = 50)
    private String model;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
