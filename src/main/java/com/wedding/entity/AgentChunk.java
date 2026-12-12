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

// 盘子:RAG 切片。一条切片 = 一段可被检索、可被引用的最小文本单元。
//
// 溯源四件套:source_type + source_id + source_field + char_start/char_end ——
// 助手回答里的引用必须能指回"哪个服务的哪一段/哪条评价",不允许模型自己编来源。
@Data
@Entity
@Table(name = "t_agent_chunk")
public class AgentChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 来源类型:SERVICE / EVALUATION / CASE / MERCHANT / ARTICLE / ANNOUNCEMENT / KB
    @Comment("来源类型")
    @Column(name = "source_type", length = 20, nullable = false)
    private String sourceType;

    // 来源表主键(服务 id / 评价 id / 知识库 id …)
    @Comment("来源表主键")
    @Column(name = "source_id", nullable = false)
    private Long sourceId;

    // 来源字段:name / description / content / title
    @Comment("来源字段")
    @Column(name = "source_field", length = 30, nullable = false)
    private String sourceField;

    // 同一来源同一字段内的切片序号
    @Comment("切片序号")
    @Column(name = "chunk_index", nullable = false, columnDefinition = "int")
    private Integer chunkIndex;

    // 切片正文
    @Comment("切片正文")
    @Column(name = "content", nullable = false, columnDefinition = "text", length = 65535)
    private String content;

    // 在来源字段文本中的起止位置(左闭右开)
    @Comment("起始字符位置")
    @Column(name = "char_start", nullable = false, columnDefinition = "int")
    private Integer charStart;

    @Comment("结束字符位置")
    @Column(name = "char_end", nullable = false, columnDefinition = "int")
    private Integer charEnd;

    // 向量(JSON 数组);本版 DeepSeek 无 embedding,留空,检索退化为关键词
    @Comment("向量(JSON),可为空")
    @Column(name = "embedding", columnDefinition = "longtext", length = 65535)
    private String embedding;

    // 生成时的标题快照(源记录删除后引用仍可读)
    @Comment("标题快照")
    @Column(name = "snapshot_title", length = 200)
    private String snapshotTitle;

    // 1 = 源数据已变、等待重建
    @Comment("是否待重建:1 是")
    @Column(name = "dirty", nullable = false, columnDefinition = "tinyint")
    private Integer dirty;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
