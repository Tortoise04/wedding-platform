package com.wedding.service;

import com.wedding.dto.AgentChatRequest;
import com.wedding.dto.AgentChatResponse;

// 助手对话:检索 → 组 prompt → 调模型 → 落库(带引用)。
public interface AgentChatService {

    AgentChatResponse chat(Long userId, String role, AgentChatRequest request);
}
