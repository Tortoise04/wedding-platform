package com.wedding.dto;

import lombok.Data;

import java.time.LocalDateTime;

// 服务评价小结(展示在服务详情页)。
@Data
public class ServiceSummaryResponse {

    private Long serviceId;

    // 版本号与生成时的评价条数(水位)
    private Integer version;
    private Integer reviewCount;

    // 一段话 + 亮点/风险
    private String summary;
    private java.util.List<String> highlights;
    private java.util.List<String> risks;

    private String model;
    private LocalDateTime generatedAt;
}
