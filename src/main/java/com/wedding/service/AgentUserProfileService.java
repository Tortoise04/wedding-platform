package com.wedding.service;

import com.wedding.dto.AgentUserProfile;

// 用户画像:把"这个人是谁、买过什么、在哪个城市"整理成一段可注入 prompt 的文本。
//
// 隐私边界:只给角色、脱敏称呼、城市、订单类型与状态、收藏数;手机号/真实姓名/身份证一律不进来。
public interface AgentUserProfileService {

    AgentUserProfile profile(Long userId);
}
