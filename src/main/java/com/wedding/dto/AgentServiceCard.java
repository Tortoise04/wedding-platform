package com.wedding.dto;

import lombok.Data;

import java.math.BigDecimal;

// 推荐结果里的一张服务卡。
@Data
public class AgentServiceCard {

    private Long serviceId;
    private String name;
    private BigDecimal price;
    private String unit;
    private String categoryName;
    private String merchantName;
    private String city;
    private BigDecimal score;

    // 推荐理由(规则或模型生成)
    private String reason;
}
