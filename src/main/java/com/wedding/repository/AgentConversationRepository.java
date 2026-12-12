package com.wedding.repository;

import com.wedding.entity.AgentConversation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

// 冷库:助手会话。
public interface AgentConversationRepository extends JpaRepository<AgentConversation, Long> {

    // 我的会话列表(最近活跃在前)
    List<AgentConversation> findByUserIdOrderByUpdatedAtDesc(Long userId);

    // 按 id + 归属取,防止读别人的会话
    Optional<AgentConversation> findByIdAndUserId(Long id, Long userId);
}
