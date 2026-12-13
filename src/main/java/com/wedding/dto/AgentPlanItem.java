package com.wedding.dto;

import lombok.Data;

import java.math.BigDecimal;

// 方案里选中的一个服务。
@Data
public class AgentPlanItem {

    private Long serviceId;
    private String name;
    private String category;
    private BigDecimal price;
    private String merchantName;
    private String city;
}
