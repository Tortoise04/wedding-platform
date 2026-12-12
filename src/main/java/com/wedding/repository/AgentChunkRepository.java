package com.wedding.repository;

import com.wedding.entity.AgentChunk;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

// 冷库:RAG 切片。首版数据量小(百级),检索在内存里算分,不引向量库。
public interface AgentChunkRepository extends JpaRepository<AgentChunk, Long> {

    // 按来源类型取全部切片(重建 / 统计)
    List<AgentChunk> findBySourceType(String sourceType);

    // 某条来源(如某个服务)的全部切片
    List<AgentChunk> findBySourceTypeAndSourceId(String sourceType, Long sourceId);

    // 计数:启动时判断要不要建索引
    long countBySourceType(String sourceType);
}
