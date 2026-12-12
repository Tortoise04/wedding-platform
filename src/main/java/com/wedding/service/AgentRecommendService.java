package com.wedding.service;

import com.wedding.dto.AgentRecommendRequest;
import com.wedding.dto.AgentRecommendResponse;

// 服务推荐:结构化条件先收紧候选,再按关键词排序,结果必须来自平台真实服务。
public interface AgentRecommendService {

    AgentRecommendResponse recommend(AgentRecommendRequest request);
}
