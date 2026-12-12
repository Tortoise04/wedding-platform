package com.wedding.repository;

import com.wedding.entity.AgentSummary;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

// 冷库:评价小结(按版本留存)。
public interface AgentSummaryRepository extends JpaRepository<AgentSummary, Long> {

    // 取某对象的最新一版
    Optional<AgentSummary> findTopByTargetTypeAndTargetIdOrderByVersionDesc(String targetType, Long targetId);
}
