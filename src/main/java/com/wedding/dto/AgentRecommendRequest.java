package com.wedding.dto;

import lombok.Data;

// 推荐请求:结构化条件 + 自由关键词。
//
// 结构化条件先收紧候选集(类目/价格/城市),关键词再排序 —— 这样"平台里没有的服务"进不来。
@Data
public class AgentRecommendRequest {

    // 自由描述,如"户外草坪 20 桌"
    private String keyword;

    // 类目 id
    private Long categoryId;

    // 价格区间
    private java.math.BigDecimal priceMin;
    private java.math.BigDecimal priceMax;

    // 城市(如 厦门市)
    private String city;

    // 返回条数,默认 3,最多 6
    private Integer limit;
}
