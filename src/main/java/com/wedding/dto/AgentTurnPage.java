package com.wedding.dto;

import lombok.Data;

import java.util.List;

// 监控台分页结果。
@Data
public class AgentTurnPage {

    private List<AgentTurnItem> list;
    private long total;
    private int page;
    private int size;
}
