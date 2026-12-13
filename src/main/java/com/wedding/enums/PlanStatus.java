package com.wedding.enums;

// 方案状态:草稿 / 已确认 / 已放弃。
//
// 与订单状态分开:方案只是"备婚计划",不代表交易;确认也只表示用户认可这份计划。
public enum PlanStatus {
    DRAFT("草稿"),
    CONFIRMED("已确认"),
    ABANDONED("已放弃");

    private final String label;

    PlanStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
