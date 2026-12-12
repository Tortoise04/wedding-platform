package com.wedding.service;

import com.wedding.dto.AgentCitation;

import java.util.List;

// 检索:关键词 + 结构化过滤,返回可溯源的片段。
//
// 本版不用向量(DeepSeek 无 embedding 接口),但接口留成"检索"而不是"关键词搜索",
// 以后接 embedding 时只换实现,不改调用方。
public interface AgentRetrievalService {

    // 通用检索(服务/评价/知识库混检)
    List<AgentCitation> search(String query, int limit);

    // 只检索某一类来源(如只查知识库)
    List<AgentCitation> searchByType(String query, String sourceType, int limit);
}
