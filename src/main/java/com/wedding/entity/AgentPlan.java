package com.wedding.entity;

import com.wedding.enums.PlanStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.Comment;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

// 盘子:婚礼方案。
//
// 槽位 / 预算分配 / 选品 / 时间线 / 待确认问题都按 JSON 存 —— 方案是"给人和模型看的文档",
// 拆成关系表反而每次读写都要拼,收益不大。
@Data
@Entity
@Table(name = "t_agent_plan")
public class AgentPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Comment("方案归属用户")
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Comment("方案标题")
    @Column(name = "title", length = 100)
    private String title;

    // 已收集的槽位(JSON:城市/婚期/预算/人数/风格)
    @Comment("槽位 JSON")
    @Column(name = "slots", columnDefinition = "longtext", length = 65535)
    private String slots;

    // 预算分配(JSON:类目→金额)
    @Comment("预算分配 JSON")
    @Column(name = "budget", columnDefinition = "longtext", length = 65535)
    private String budget;

    // 选品清单(JSON)
    @Comment("选品 JSON")
    @Column(name = "items", columnDefinition = "longtext", length = 65535)
    private String items;

    // 时间线(JSON)
    @Comment("时间线 JSON")
    @Column(name = "timeline", columnDefinition = "longtext", length = 65535)
    private String timeline;

    // 待商家确认的问题(JSON)
    @Comment("问题清单 JSON")
    @Column(name = "questions", columnDefinition = "longtext", length = 65535)
    private String questions;

    @Enumerated(EnumType.STRING)
    @Comment("方案状态")
    @Column(name = "status", length = 20, nullable = false)
    private PlanStatus status = PlanStatus.DRAFT;

    @Comment("版本号")
    @Column(name = "version", nullable = false, columnDefinition = "int")
    private Integer version = 1;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
