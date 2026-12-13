package com.wedding.service;

import com.wedding.dto.AgentTrace;

// 轨迹持久化:每次对话落一条,支持"回看某条历史回答当时的检索与 prompt"。
public interface AgentTraceStore {

    // 落一条对话轨迹(trace 可为空:只记录调用,不存大字段)
    void save(Long userId, Long conversationId, Long messageId, String question,
              String answer, AgentTrace trace, long latencyMs, boolean success);

    // 取某条消息的轨迹(校验归属)
    AgentTrace findForMessage(Long messageId, Long userId);
}
