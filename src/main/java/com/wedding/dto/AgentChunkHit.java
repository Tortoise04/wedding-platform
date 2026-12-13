package com.wedding.dto;

import lombok.Data;

// 一次检索命中的片段(带分数),用于调试面板展示"为什么是这几条"。
@Data
public class AgentChunkHit {

    // 在本次回答里的编号(与正文 [n] 对应)
    private Integer index;

    private Long chunkId;
    private String sourceType;
    private Long sourceId;
    private String sourceField;
    private String title;

    // 关键词打分(标题命中权重更高)
    private Double score;

    // 片段开头(截断)
    private String snippet;

    // 是否真的进了 prompt(候选前 N 条不一定都用)
    private Boolean used;
}
