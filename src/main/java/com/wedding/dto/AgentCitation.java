package com.wedding.dto;

import lombok.Data;

// 一条引用:前端据此渲染成可点的来源卡片。
//
// chunkId 与 sourceId 都由**服务端**从检索结果回填,模型只负责在正文里写 [1][2] 编号。
@Data
public class AgentCitation {

    // 引用编号(正文里的 [n])
    private Integer index;

    // 切片 id
    private Long chunkId;

    // SERVICE / EVALUATION / KB / ARTICLE ...
    private String sourceType;

    // 来源主键(服务 id / 评价 id / 知识库 id)
    private Long sourceId;

    // 来源字段
    private String sourceField;

    // 片段(截断到 120 字)
    private String snippet;

    // 展示用标题(如"星空主题婚礼套餐"或"怎么成为商家")
    private String title;
}
