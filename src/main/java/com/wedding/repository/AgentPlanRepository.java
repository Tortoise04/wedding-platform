package com.wedding.repository;

import com.wedding.entity.AgentPlan;
import com.wedding.enums.PlanStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

// 冷库:婚礼方案。
public interface AgentPlanRepository extends JpaRepository<AgentPlan, Long> {

    // 每个用户只维护一条草稿:进来先找最近的一条
    Optional<AgentPlan> findFirstByUserIdAndStatusOrderByUpdatedAtDesc(Long userId, PlanStatus status);

    // 我的方案
    List<AgentPlan> findByUserIdOrderByUpdatedAtDesc(Long userId);

    // 详情:必须属于本人
    Optional<AgentPlan> findByIdAndUserId(Long id, Long userId);
}
