package com.wedding.repository;

import com.wedding.entity.AgentToolLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

// 冷库:助手调用审计/轨迹。
public interface AgentToolLogRepository extends JpaRepository<AgentToolLog, Long>, JpaSpecificationExecutor<AgentToolLog> {

    // 按助手消息取轨迹(一条回答一条记录)
    Optional<AgentToolLog> findTopByMessageIdAndToolNameOrderByIdDesc(Long messageId, String toolName);

    // 某会话的全部调用(时间正序,轨迹页用)
    java.util.List<AgentToolLog> findByConversationIdAndToolNameOrderByCreatedAtAsc(Long conversationId, String toolName);

    // 这条消息有没有存过轨迹(前端据此决定是否显示「轨迹」入口)
    boolean existsByMessageIdAndToolNameAndTraceJsonNotNull(Long messageId, String toolName);
}
