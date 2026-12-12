package com.wedding.service;

import com.wedding.dto.ServiceSummaryResponse;

// 评价小结:按"10 条起、涨 20% 或涨 10 条再刷"的规则增量生成。
public interface AgentSummaryService {

    // 取最新小结;没有且评价够数就现场生成一版
    ServiceSummaryResponse latest(Long serviceId, boolean generateIfMissing);

    // 强制重新生成(商家/管理员手动触发)
    ServiceSummaryResponse regenerate(Long serviceId);
}
