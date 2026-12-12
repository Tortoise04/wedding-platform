package com.wedding.repository;

import com.wedding.entity.AgentKb;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

// 冷库:平台规则知识库。
public interface AgentKbRepository extends JpaRepository<AgentKb, Long> {

    // 启用中的条目(检索只取这些)
    List<AgentKb> findByStatus(Integer status);
}
