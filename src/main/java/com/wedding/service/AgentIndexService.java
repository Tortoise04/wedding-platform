package com.wedding.service;

// 建索引:把平台里的服务、评价、规则知识库切成可检索的片段(t_agent_chunk)。
public interface AgentIndexService {

    // 全量重建(百级数据,直接清空重建最简单也最不容易漂移)
    int rebuildAll();
}
