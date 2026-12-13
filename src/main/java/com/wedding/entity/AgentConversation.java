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
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

// 盘子:助手会话。role_scope 决定这次会话能用哪些工具(用户/商家/管理员)。
@Data
@Entity
@Table(name = "t_agent_conversation")
public class AgentConversation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 归属账号
    @Comment("归属账号")
    @Column(name = "user_id", nullable = false)
    private Long userId;

    // 会话所在端:USER / MERCHANT / ADMIN
    @Comment("端:USER/MERCHANT/ADMIN")
    @Column(name = "role_scope", length = 20, nullable = false)
    private String roleScope;

    // 标题(取首条用户消息前 20 字)
    @Comment("会话标题")
    @Column(name = "title", length = 100)
    private String title;

    // 会话摘要:跨会话记忆用(由模型压缩,保留诉求/偏好/结论/未决事项)
    @Comment("会话摘要")
    @Column(name = "summary", columnDefinition = "text", length = 65535)
    private String summary;

    @Comment("摘要生成时间")
    @Column(name = "summary_at")
    private java.time.LocalDateTime summaryAt;

    // 生成摘要时的消息条数(水位):消息涨够 4 条或 20% 才重算
    @Comment("摘要水位")
    @Column(name = "summary_message_count", columnDefinition = "int")
    private Integer summaryMessageCount;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
