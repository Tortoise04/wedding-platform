package com.wedding.controller;

import com.wedding.common.Result;
import com.wedding.dto.ServiceSummaryResponse;
import com.wedding.service.AgentSummaryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 服务员:服务评价小结(门户公开,服务详情页展示)。
@RestController
@RequestMapping("/api/services")
@RequiredArgsConstructor
public class AgentSummaryController {

    private final AgentSummaryService summaryService;

    // 取最新小结;没有且评价够数就现场生成
    // ⚠️ 与 ServiceSearchController 的 GET /api/services/{id} 不冲突(多了一段 /summary)
    @GetMapping("/{id}/summary")
    public Result<ServiceSummaryResponse> summary(@PathVariable Long id) {
        return Result.success(summaryService.latest(id, true));
    }
}
