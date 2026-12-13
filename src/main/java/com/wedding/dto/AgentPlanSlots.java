package com.wedding.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

// 婚礼方案的槽位。缺啥就追问啥,不一次抛一堆问题。
@Data
public class AgentPlanSlots {

    private String city;
    private String weddingDate;
    private BigDecimal budget;
    private Integer guestCount;
    private String style;

    // 还缺哪些(按固定顺序问,模型不自由发挥)
    public List<String> missing() {
        List<String> m = new ArrayList<>();
        if (isBlank(city)) {
            m.add("city");
        }
        if (isBlank(weddingDate)) {
            m.add("date");
        }
        if (budget == null) {
            m.add("budget");
        }
        if (guestCount == null) {
            m.add("guestCount");
        }
        return m;
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
