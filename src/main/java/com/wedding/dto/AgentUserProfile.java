package com.wedding.dto;

import lombok.Data;

// 当前登录人的画像(注入 prompt 用,已脱敏:不含手机号/身份证,姓名只留首字)。
@Data
public class AgentUserProfile {

    private Long userId;
    private String role;
    private String displayName;

    // 常去城市(取最近一笔订单所属商家的城市;没有就空)
    private String city;

    // 订单概况
    private int orderCount;
    private String recentOrders;

    // 收藏数
    private int favoriteCount;

    // 商家视角:店铺名 + 城市 + 状态
    private String shopInfo;

    // 直接拼进 prompt 的文本
    private String text;
}
