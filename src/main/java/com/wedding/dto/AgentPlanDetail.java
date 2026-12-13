package com.wedding.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

// 一份方案的完整内容。
@Data
public class AgentPlanDetail {

    private Long id;
    private String title;
    private String status;
    private Integer version;

    private AgentPlanSlots slots;
    private Map<String, BigDecimal> budgetAllocation;
    private List<AgentPlanItem> items;

    // 合计与是否超预算
    private BigDecimal total;
    private BigDecimal remaining;

    private List<String> timeline;
    private List<String> questions;

    // 给用户看的方案正文
    private String text;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
