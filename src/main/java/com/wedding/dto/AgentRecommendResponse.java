package com.wedding.dto;

import lombok.Data;

import java.util.List;

// 推荐响应。
@Data
public class AgentRecommendResponse {

    // 命中的服务(每条都来自平台真实数据)
    private List<AgentServiceCard> items;

    // 给用户的一句话说明(如"按 3 万预算筛出 3 个场地")
    private String note;
}
