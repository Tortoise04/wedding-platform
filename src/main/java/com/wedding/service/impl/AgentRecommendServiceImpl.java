package com.wedding.service.impl;

import com.wedding.dto.AgentRecommendRequest;
import com.wedding.dto.AgentRecommendResponse;
import com.wedding.dto.AgentServiceCard;
import com.wedding.entity.Category;
import com.wedding.entity.Merchant;
import com.wedding.entity.WeddingService;
import com.wedding.repository.CategoryRepository;
import com.wedding.repository.MerchantRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.service.AgentRecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 厨师:服务推荐。
//
// 先结构化过滤(在架/过审/类目/价格/城市),再按关键词打分 —— 结构过滤这一步
// 保证"推荐出来的每一条都是平台真实在卖的服务",模型/算法都不可能凭空造一条。
@Service
@RequiredArgsConstructor
public class AgentRecommendServiceImpl implements AgentRecommendService {

    private final WeddingServiceRepository serviceRepository;
    private final MerchantRepository merchantRepository;
    private final CategoryRepository categoryRepository;

    @Override
    public AgentRecommendResponse recommend(AgentRecommendRequest req) {
        int limit = req.getLimit() == null ? 3 : Math.max(1, Math.min(6, req.getLimit()));

        Map<Long, Merchant> merchants = new HashMap<>();
        merchantRepository.findAll().forEach(m -> merchants.put(m.getId(), m));
        Map<Long, Category> categories = new HashMap<>();
        categoryRepository.findAll().forEach(c -> categories.put(c.getId(), c));

        List<String> tokens = req.getKeyword() == null ? List.of() : AgentRetrievalServiceImpl.tokens(req.getKeyword());

        List<Map.Entry<WeddingService, Double>> scored = new ArrayList<>();
        for (WeddingService s : serviceRepository.findAll()) {
            if (!"APPROVED".equals(s.getAuditStatus())) {
                continue;
            }
            if (s.getShelfStatus() == null || s.getShelfStatus() != 1) {
                continue;
            }
            if (req.getCategoryId() != null && !req.getCategoryId().equals(s.getCategoryId())) {
                continue;
            }
            if (req.getPriceMin() != null && s.getPrice() != null && s.getPrice().compareTo(req.getPriceMin()) < 0) {
                continue;
            }
            if (req.getPriceMax() != null && s.getPrice() != null && s.getPrice().compareTo(req.getPriceMax()) > 0) {
                continue;
            }
            Merchant m = merchants.get(s.getMerchantId());
            if (req.getCity() != null && !req.getCity().isBlank()
                    && (m == null || m.getCity() == null || !m.getCity().contains(req.getCity()))) {
                continue;
            }
            scored.add(Map.entry(s, keywordScore(s, tokens)));
        }

        scored.sort(Comparator.comparingDouble((Map.Entry<WeddingService, Double> e) -> e.getValue()).reversed());

        List<AgentServiceCard> items = new ArrayList<>();
        for (Map.Entry<WeddingService, Double> e : scored) {
            if (items.size() >= limit) {
                break;
            }
            WeddingService s = e.getKey();
            Merchant m = merchants.get(s.getMerchantId());
            Category c = categories.get(s.getCategoryId());
            AgentServiceCard card = new AgentServiceCard();
            card.setServiceId(s.getId());
            card.setName(s.getName());
            card.setPrice(s.getPrice());
            card.setUnit(s.getUnit());
            card.setCategoryName(c == null ? null : c.getName());
            card.setMerchantName(m == null ? null : m.getShopName());
            card.setCity(m == null ? null : m.getCity());
            card.setScore(s.getScore());
            card.setReason(buildReason(s, c, m, req));
            items.add(card);
        }

        AgentRecommendResponse resp = new AgentRecommendResponse();
        resp.setItems(items);
        resp.setNote(items.isEmpty()
                ? "按当前条件没有找到在架服务，可以把预算或城市放宽一点"
                : "按你的条件从平台在架服务里筛出 " + items.size() + " 个，价格与评分均来自平台真实数据");
        return resp;
    }

    private double keywordScore(WeddingService s, List<String> tokens) {
        if (tokens.isEmpty()) {
            // 没有关键词时按销量与评分排,避免"随便给几个"
            double sales = s.getSalesCount() == null ? 0 : s.getSalesCount() * 0.01;
            double score = s.getScore() == null ? 0 : s.getScore().doubleValue();
            return sales + score;
        }
        String text = (s.getName() == null ? "" : s.getName()) + " "
                + (s.getDescription() == null ? "" : s.getDescription());
        double v = 0;
        for (String t : tokens) {
            int idx = 0;
            while ((idx = text.indexOf(t, idx)) >= 0) {
                v += 1;
                idx += t.length();
            }
        }
        return v;
    }

    private String buildReason(WeddingService s, Category c, Merchant m, AgentRecommendRequest req) {
        List<String> parts = new ArrayList<>();
        if (c != null) {
            parts.add(c.getName());
        }
        if (s.getPrice() != null) {
            parts.add("¥" + s.getPrice().stripTrailingZeros().toPlainString() + "/" + (s.getUnit() == null ? "次" : s.getUnit()));
        }
        if (m != null && m.getCity() != null) {
            parts.add(m.getCity());
        }
        if (s.getScore() != null && s.getScore().compareTo(BigDecimal.ZERO) > 0) {
            parts.add(s.getScore() + " 分");
        }
        if (req.getPriceMax() != null && s.getPrice() != null
                && s.getPrice().compareTo(req.getPriceMax()) <= 0) {
            parts.add("在预算内");
        }
        return String.join(" · ", parts);
    }
}
