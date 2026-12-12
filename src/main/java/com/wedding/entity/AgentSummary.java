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

// 盘子:评价小结。按版本留存,所以"当时基于多少条评价"永远可回溯。
@Data
@Entity
@Table(name = "t_agent_summary")
public class AgentSummary {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 小结对象类型:首版只做 SERVICE
    @Comment("对象类型")
    @Column(name = "target_type", length = 20, nullable = false)
    private String targetType;

    // 对象主键(如 service_id)
    @Comment("对象主键")
    @Column(name = "target_id", nullable = false)
    private Long targetId;

    // 版本号,每次重算 +1
    @Comment("版本号")
    @Column(name = "version", nullable = false, columnDefinition = "int")
    private Integer version;

    // 生成本版时纳入的已过审评价条数(水位)
    @Comment("生成时的评价条数")
    @Column(name = "review_count", nullable = false, columnDefinition = "int")
    private Integer reviewCount;

    // 小结正文
    @Comment("小结正文")
    @Column(name = "summary", nullable = false, columnDefinition = "text", length = 65535)
    private String summary;

    // 优点/亮点(JSON 数组)
    @Comment("亮点(JSON)")
    @Column(name = "highlights", columnDefinition = "longtext", length = 65535)
    private String highlights;

    // 缺点/风险(JSON 数组)
    @Comment("风险(JSON)")
    @Column(name = "risks", columnDefinition = "longtext", length = 65535)
    private String risks;

    // 生成所用模型
    @Comment("生成模型")
    @Column(name = "model", length = 50)
    private String model;

    @Comment("生成时间")
    @Column(name = "generated_at", nullable = false)
    private LocalDateTime generatedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
