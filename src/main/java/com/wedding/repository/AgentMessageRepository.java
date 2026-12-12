package com.wedding.repository;

import com.wedding.entity.AgentMessage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

// 冷库:助手消息。
public interface AgentMessageRepository extends JpaRepository<AgentMessage, Long> {

    // 按会话顺序取消息
    List<AgentMessage> findByConversationIdOrderByIdAsc(Long conversationId);
}
