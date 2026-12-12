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

// 盘子:助手消息。citations 存引用列表(服务端回填)、tool_calls 存工具调用留痕。
@Data
@Entity
@Table(name = "t_agent_message")
public class AgentMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 所属会话
    @Comment("所属会话")
    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    // user / assistant / tool
    @Comment("角色")
    @Column(name = "role", length = 20, nullable = false)
    private String role;

    // 消息正文
    @Comment("正文")
    @Column(name = "content", nullable = false, columnDefinition = "text", length = 65535)
    private String content;

    // 引用列表(JSON):chunkId / sourceType / sourceId / snippet
    @Comment("引用(JSON)")
    @Column(name = "citations", columnDefinition = "longtext", length = 65535)
    private String citations;

    // 本轮工具调用记录(JSON)
    @Comment("工具调用(JSON)")
    @Column(name = "tool_calls", columnDefinition = "longtext", length = 65535)
    private String toolCalls;

    // token 用量(估算)
    @Comment("token 用量")
    @Column(name = "tokens", columnDefinition = "int")
    private Integer tokens;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
