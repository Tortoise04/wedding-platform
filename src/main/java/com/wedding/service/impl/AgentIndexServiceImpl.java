package com.wedding.service.impl;

import com.wedding.entity.AgentChunk;
import com.wedding.entity.AgentKb;
import com.wedding.entity.Category;
import com.wedding.entity.Evaluation;
import com.wedding.entity.Merchant;
import com.wedding.entity.WeddingService;
import com.wedding.enums.AuditStatus;
import com.wedding.repository.AgentChunkRepository;
import com.wedding.repository.AgentKbRepository;
import com.wedding.repository.CategoryRepository;
import com.wedding.repository.EvaluationRepository;
import com.wedding.repository.MerchantRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.service.AgentIndexService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 厨师:把平台数据切成 RAG 片段。
//
// 切法很朴素但可溯源:服务名称整条、描述按 200 字滑窗、评价一条一片、规则一条一片。
// 全量重建而不是增量更新 —— 本系统数据量在百级,重建一次不到 1 秒,换来的好处是"永远不会漂"。
@Service
@RequiredArgsConstructor
@Slf4j
public class AgentIndexServiceImpl implements AgentIndexService {

    private final AgentChunkRepository chunkRepository;
    private final WeddingServiceRepository serviceRepository;
    private final EvaluationRepository evaluationRepository;
    private final MerchantRepository merchantRepository;
    private final CategoryRepository categoryRepository;
    private final AgentKbRepository kbRepository;

    // 切片窗口:200 字一片,相邻重叠 40 字,避免把一句话从中间切断
    private static final int WINDOW = 200;
    private static final int OVERLAP = 40;

    @Override
    @Transactional
    public int rebuildAll() {
        chunkRepository.deleteAllInBatch();

        Map<Long, Merchant> merchants = new HashMap<>();
        merchantRepository.findAll().forEach(m -> merchants.put(m.getId(), m));
        Map<Long, Category> categories = new HashMap<>();
        categoryRepository.findAll().forEach(c -> categories.put(c.getId(), c));

        List<AgentChunk> chunks = new ArrayList<>();

        // ① 服务:只索引"审核通过 + 在架 + 商家在营"的,未过审/已下架/停用商家不进检索
        for (WeddingService s : serviceRepository.findAll()) {
            if (!"APPROVED".equals(s.getAuditStatus())) {
                continue;
            }
            if (s.getShelfStatus() == null || s.getShelfStatus() != 1) {
                continue;
            }
            Merchant m = merchants.get(s.getMerchantId());
            // R-01 助手侧可见性闸门:商家不存在/未过审/已停用,其服务不进入 RAG 索引(否则停用商家的服务仍可被助手引用)
            if (m == null || m.getAuditStatus() != AuditStatus.APPROVED
                    || m.getStatus() == null || m.getStatus() != 1) {
                continue;
            }
            Category c = categories.get(s.getCategoryId());
            String categoryName = c == null ? "未分类" : c.getName();
            String unit = s.getUnit() == null ? "次" : s.getUnit();
            String head = "服务《" + s.getName() + "》"
                    + "｜类目：" + categoryName
                    + "｜商家：" + m.getShopName()
                    + "｜城市：" + (m.getCity() == null ? "未填写" : m.getCity())
                    + "｜价格：" + s.getPrice() + " 元/" + unit
                    + "｜评分：" + (s.getScore() == null ? "暂无" : s.getScore());
            chunks.add(chunk("SERVICE", s.getId(), "name", 0, head, 0, head.length(), s.getName()));

            String desc = s.getDescription();
            if (desc != null && !desc.isBlank()) {
                int idx = 1;
                for (int[] seg : split(desc)) {
                    // R-26:描述片前缀并入类目/价格/单位,与头片信息一致。
                    // 同一服务只保留得分最高的一片(PER_SOURCE_CAP=1),这样描述片命中时价格不会丢。
                    String text = "服务《" + s.getName() + "》"
                            + "｜类目：" + categoryName
                            + "｜价格：" + s.getPrice() + " 元/" + unit
                            + " 介绍：" + desc.substring(seg[0], seg[1]);
                    chunks.add(chunk("SERVICE", s.getId(), "description", idx++, text, seg[0], seg[1], s.getName()));
                }
            }
        }

        // ② 评价:只索引"已过审且未被隐藏"的;一条评价一个 chunk,天然可溯源到单条
        for (Evaluation e : evaluationRepository.findAll()) {
            if (e.getAuditStatus() != AuditStatus.APPROVED || e.getHiddenAt() != null) {
                continue;
            }
            if (e.getContent() == null || e.getContent().isBlank()) {
                continue;
            }
            String text = "评分 " + e.getScore() + " 星：" + e.getContent();
            chunks.add(chunk("EVALUATION", e.getId(), "content", 0, text, 0, text.length(),
                    "服务评价#" + e.getServiceId()));
        }

        // ③ 规则知识库:启用中的条目
        for (AgentKb kb : kbRepository.findByStatus(1)) {
            // R-24:把 keywords 放到正文前置段,让同义说法(如"退钱""投诉")也能被 2-gram 检索命中
            String keywords = kb.getKeywords() == null ? "" : kb.getKeywords().trim();
            String text = "平台规则《" + kb.getTitle() + "》"
                    + (keywords.isEmpty() ? "" : "｜关键词：" + keywords)
                    + "：" + kb.getContent();
            chunks.add(chunk("KB", kb.getId(), "content", 0, text, 0, text.length(), kb.getTitle()));
        }

        chunkRepository.saveAll(chunks);
        log.info("助手索引重建完成:共 {} 个切片", chunks.size());
        return chunks.size();
    }

    private AgentChunk chunk(String type, Long id, String field, int index, String content,
                             int start, int end, String title) {
        AgentChunk c = new AgentChunk();
        c.setSourceType(type);
        c.setSourceId(id);
        c.setSourceField(field);
        c.setChunkIndex(index);
        c.setContent(content);
        c.setCharStart(start);
        c.setCharEnd(end);
        c.setSnapshotTitle(title == null ? null : title.substring(0, Math.min(title.length(), 200)));
        c.setDirty(0);
        return c;
    }

    // 按 200 字切,相邻重叠 40 字;返回 [start, end) 数组
    static List<int[]> split(String text) {
        List<int[]> out = new ArrayList<>();
        if (text.length() <= WINDOW) {
            out.add(new int[]{0, text.length()});
            return out;
        }
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + WINDOW);
            out.add(new int[]{start, end});
            if (end == text.length()) {
                break;
            }
            start = end - OVERLAP;
        }
        return out;
    }
}
