package com.wedding.config;

import com.wedding.repository.AgentChunkRepository;
import com.wedding.service.AgentIndexService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

// 启动时建 RAG 索引:只在切片表为空时跑,失败不影响启动。
//
// 为什么不放在建表脚本里:切片要按领域规则切,属于代码逻辑而不是 SQL;而且源数据变了
// 需要重建,放在这里最省事(演示前重启一次就是新的)。
@Component
@RequiredArgsConstructor
@Slf4j
public class AgentIndexRunner implements ApplicationRunner {

    private final AgentChunkRepository chunkRepository;
    private final AgentIndexService indexService;

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (chunkRepository.count() > 0) {
                log.info("助手索引已存在({} 个切片),跳过重建", chunkRepository.count());
                return;
            }
            int n = indexService.rebuildAll();
            log.info("助手索引初始化完成:{} 个切片", n);
        } catch (Exception e) {
            // 索引失败不能拖垮整个应用
            log.warn("助手索引初始化失败,助手检索将不可用: {}", e.getMessage());
        }
    }
}
