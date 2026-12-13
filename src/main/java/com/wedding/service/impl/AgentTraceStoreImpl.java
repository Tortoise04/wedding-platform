package com.wedding.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedding.dto.AgentTrace;
import com.wedding.entity.AgentToolLog;
import com.wedding.exception.BusinessException;
import com.wedding.repository.AgentToolLogRepository;
import com.wedding.service.AgentTraceStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

// 厨师:轨迹存取。一条对话落一行,message_id 指向那条助手消息。
@Service
@RequiredArgsConstructor
@Slf4j
public class AgentTraceStoreImpl implements AgentTraceStore {

    private final AgentToolLogRepository toolLogRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String TOOL = "chat";

    @Override
    public void save(Long userId, Long conversationId, Long messageId, String question,
                     String answer, AgentTrace trace, long latencyMs, boolean success) {
        try {
            AgentToolLog log = new AgentToolLog();
            log.setUserId(userId);
            log.setConversationId(conversationId);
            log.setMessageId(messageId);
            log.setToolName(TOOL);
            log.setArgs(toJson(java.util.Map.of(
                    "question", question == null ? "" : (question.length() > 200 ? question.substring(0, 200) : question),
                    "debug", trace != null)));
            log.setResultDigest(answer == null ? null : (answer.length() > 300 ? answer.substring(0, 300) : answer));
            log.setTraceJson(trace == null ? null : toJson(trace));
            log.setSuccess(success ? 1 : 0);
            log.setLatencyMs((int) Math.min(latencyMs, Integer.MAX_VALUE));
            if (trace != null) {
                log.setTotalTokens(trace.getTotalTokens());
                log.setModel(trace.getModel());
            }
            toolLogRepository.save(log);

            // AGENTS 2.10:工具调用单独留痕(一条对话一行 + 每次工具一行)
            if (trace != null && trace.getTools() != null) {
                for (AgentTrace.ToolCall tc : trace.getTools()) {
                    AgentToolLog toolLog = new AgentToolLog();
                    toolLog.setUserId(userId);
                    toolLog.setConversationId(conversationId);
                    toolLog.setMessageId(messageId);
                    toolLog.setToolName(tc.getName());
                    toolLog.setArgs(tc.getArgs());
                    toolLog.setResultDigest(tc.getDigest());
                    toolLog.setSuccess(tc.isSuccess() ? 1 : 0);
                    toolLog.setLatencyMs((int) Math.min(tc.getMs(), Integer.MAX_VALUE));
                    toolLogRepository.save(toolLog);
                }
            }
        } catch (Exception e) {
            // 留痕失败不能影响对话
            log.warn("轨迹落库失败: messageId={}, {}", messageId, e.getMessage());
        }
    }

    @Override
    public AgentTrace findForMessage(Long messageId, Long userId) {
        Optional<AgentToolLog> logOpt = toolLogRepository
                .findTopByMessageIdAndToolNameOrderByIdDesc(messageId, TOOL);
        if (logOpt.isEmpty()) {
            return null;
        }
        AgentToolLog log = logOpt.get();
        if (log.getUserId() != null && !log.getUserId().equals(userId)) {
            throw new BusinessException("无权查看该条轨迹");
        }
        if (log.getTraceJson() == null || log.getTraceJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(log.getTraceJson(), AgentTrace.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return null;
        }
    }
}
