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

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
