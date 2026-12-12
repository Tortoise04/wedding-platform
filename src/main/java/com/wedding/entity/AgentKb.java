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

// 盘子:平台规则知识库。助手回答"怎么入驻/怎么退款"一类问题时的事实来源。
//
// 纪律:知识库里没有的,助手必须说"没有",不许编。
@Data
@Entity
@Table(name = "t_agent_kb")
public class AgentKb {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 分类:入驻/交易/退款/争议/处罚/评价/账号/隐私/检索/商家/平台/咨询
    @Comment("分类")
    @Column(name = "category", length = 30, nullable = false)
    private String category;

    // 标题(如"怎么成为商家")
    @Comment("标题")
    @Column(name = "title", length = 100, nullable = false)
    private String title;

    // 正文
    @Comment("正文")
    @Column(name = "content", nullable = false, columnDefinition = "text", length = 65535)
    private String content;

    // 检索关键词(空格分隔)
    @Comment("关键词")
    @Column(name = "keywords", length = 200)
    private String keywords;

    // 1 启用 / 0 下线
    @Comment("状态:1 启用")
    @Column(name = "status", nullable = false, columnDefinition = "tinyint")
    private Integer status;

    // 最近修改人
    @Comment("最近修改人")
    @Column(name = "updated_by")
    private Long updatedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
