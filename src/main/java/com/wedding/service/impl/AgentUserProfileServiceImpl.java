package com.wedding.service.impl;

import com.wedding.dto.AgentUserProfile;
import com.wedding.entity.Favorite;
import com.wedding.entity.Merchant;
import com.wedding.entity.User;
import com.wedding.entity.WeddingOrder;
import com.wedding.entity.WeddingService;
import com.wedding.exception.BusinessException;
import com.wedding.repository.FavoriteRepository;
import com.wedding.repository.MerchantRepository;
import com.wedding.repository.UserRepository;
import com.wedding.repository.WeddingOrderRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.service.AgentUserProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

// 厨师:组装用户画像。
//
// 为什么要画像:同一个问题("帮我找个场地"),普通用户、商家、管理员该看到的答案不一样;
// 不注入身份,"小缘"会把管理员当成要下单的买家。画像只读、脱敏、每次请求现算(数据量小)。
@Service
@RequiredArgsConstructor
public class AgentUserProfileServiceImpl implements AgentUserProfileService {

    private final UserRepository userRepository;
    private final WeddingOrderRepository orderRepository;
    private final WeddingServiceRepository serviceRepository;
    private final MerchantRepository merchantRepository;
    private final FavoriteRepository favoriteRepository;

    @Override
    public AgentUserProfile profile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException("用户不存在: " + userId));

        AgentUserProfile p = new AgentUserProfile();
        p.setUserId(userId);
        p.setRole(user.getRole());
        p.setDisplayName(maskName(user));

        List<WeddingOrder> orders = orderRepository.findByUserIdOrderByCreatedAtDesc(userId);
        p.setOrderCount(orders.size());
        p.setRecentOrders(orders.stream().limit(3)
                .map(o -> serviceName(o.getServiceId()) + "·" + statusText(o.getStatus()))
                .collect(Collectors.joining("；")));

        List<Favorite> favorites = favoriteRepository.findByUserIdOrderByCreatedAtDesc(userId);
        p.setFavoriteCount(favorites.size());

        // 常去城市:最近一笔订单所属商家的城市;没有订单就看有没有店铺
        if (!orders.isEmpty()) {
            WeddingService s = serviceRepository.findById(orders.get(0).getServiceId()).orElse(null);
            if (s != null) {
                Merchant m = merchantRepository.findById(s.getMerchantId()).orElse(null);
                if (m != null) {
                    p.setCity(m.getCity());
                }
            }
        }
        Merchant own = merchantRepository.findByUserId(userId).orElse(null);
        if (own != null) {
            p.setShopInfo(own.getShopName() + "（" + (own.getCity() == null ? "城市未填" : own.getCity())
                    + "，" + (own.getStatus() != null && own.getStatus() == 1 ? "营业中" : "已停用") + "）");
            if (p.getCity() == null) {
                p.setCity(own.getCity());
            }
        }

        p.setText(buildText(p));
        return p;
    }

    // 称呼脱敏:真实姓名只留首字(如"林**"),没有就用用户名
    private String maskName(User user) {
        String n = user.getRealName() != null && !user.getRealName().isBlank()
                ? user.getRealName() : user.getUsername();
        if (n == null || n.isBlank()) {
            return "用户";
        }
        return n.length() <= 1 ? n : n.charAt(0) + "**";
    }

    private String serviceName(Long serviceId) {
        return serviceRepository.findById(serviceId).map(WeddingService::getName).orElse("某服务");
    }

    private String statusText(com.wedding.enums.OrderStatus status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case PENDING -> "待审核";
            case CONFIRMED -> "已确认";
            case IN_PROGRESS -> "履约中";
            case COMPLETED -> "已完成";
            case CANCELLED -> "已取消";
        };
    }

    private String buildText(AgentUserProfile p) {
        StringBuilder sb = new StringBuilder();
        sb.append("身份：").append(switch (p.getRole() == null ? "" : p.getRole()) {
            case "ADMIN" -> "平台管理员（治理者，不参与交易）";
            case "MERCHANT" -> "商家（经营者，不能预约自己店铺）";
            default -> "普通用户（买家）";
        });
        sb.append("；称呼：").append(p.getDisplayName());
        if (p.getCity() != null && !p.getCity().isBlank()) {
            sb.append("；常去城市：").append(p.getCity());
        }
        sb.append("；订单：").append(p.getOrderCount()).append(" 笔");
        if (p.getRecentOrders() != null && !p.getRecentOrders().isBlank()) {
            sb.append("（最近：").append(p.getRecentOrders()).append("）");
        }
        sb.append("；收藏：").append(p.getFavoriteCount()).append(" 个服务");
        if (p.getShopInfo() != null) {
            sb.append("；本店：").append(p.getShopInfo());
        }
        return sb.toString();
    }
}
