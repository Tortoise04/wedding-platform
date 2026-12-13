package com.wedding.repository;

import com.wedding.entity.AgentToolLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

// 冷库:助手调用审计/轨迹。
public interface AgentToolLogRepository extends JpaRepository<AgentToolLog, Long> {

    // 按助手消息取轨迹(一条回答一条记录)
    Optional<AgentToolLog> findTopByMessageIdAndToolNameOrderByIdDesc(Long messageId, String toolName);

    // 这条消息有没有存过轨迹(前端据此决定是否显示「轨迹」入口)
    boolean existsByMessageIdAndToolNameAndTraceJsonNotNull(Long messageId, String toolName);
}
