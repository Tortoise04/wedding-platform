package com.wedding.service.impl;

import com.wedding.dto.AgentCitation;
import com.wedding.entity.AgentChunk;
import com.wedding.repository.AgentChunkRepository;
import com.wedding.service.AgentRetrievalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// 厨师:检索。关键词 + 结构化过滤,先粗排再截断。
//
// 为什么现在不做向量:DeepSeek 没有 embedding 接口,拉一个第三方 embedding 会多一整套
// key/配额/维度/存储的问题;而本系统语料只有百级、领域词高度重合(场地/司仪/退款),
// 2-gram 重合 + 标题加权的效果已经够用。接口留成 search(query),以后换向量实现不动调用方。
@Service
@RequiredArgsConstructor
public class AgentRetrievalServiceImpl implements AgentRetrievalService {

    private final AgentChunkRepository chunkRepository;

    // 同一来源最多取 1 片:引用列表里不出现"同一个服务两张卡"。
    // 服务描述片已并入类目/价格/单位(R-26),所以同源只留一片也不会丢价格信息。
    private static final int PER_SOURCE_CAP = 1;

    // R-25:问句里高频、但对"哪条资料相关"没有区分度的词元(2-gram/英文词)。
    // 只做词元过滤,不为单条 query 调阈值 —— 过滤后仍按"命中词元数 + 标题加权"排序。
    private static final Set<String> STOP_WORDS = Set.of(
            // 下发要求必须覆盖的泛词
            "平台", "婚礼", "婚庆", "你们", "我们", "帮我", "请问", "一下", "怎么", "什么",
            "如何", "可以", "能否", "是否", "有没有", "没有", "有没", "哪些", "哪个", "这个",
            "那个", "的话", "还是", "或者", "但是", "因为", "所以", "如果", "需要", "一个", "一些",
            // 补充的明显泛词/问句碎片(与监控台热词统计的停用词口径大致对齐)
            "他们", "谢谢", "你好", "想要", "多少", "为什", "么样", "我的", "你的", "时候",
            "现在", "就是", "不是", "是不", "有什", "么办", "么处", "处理", "问题", "推荐",
            "能不能", "能不", "不能", "哪家", "我要", "我想", "想退",
            // 领域内过于宽泛的词:单说"商家/服务"无法区分 KB 与服务,过滤后"怎么成为商家""怎么找服务"仍能靠
            // "成为/找服"等词命中标题;"我要投诉商家"则靠"投诉"命中 KB#9,不会被所有含"商家"的条目淹没
            "商家", "服务");

    @Override
    public List<AgentCitation> search(String query, int limit) {
        return searchByType(query, null, limit);
    }

    @Override
    public List<AgentCitation> searchByType(String query, String sourceType, int limit) {
        List<ScoredChunk> hits = scored(query, sourceType, limit);
        List<AgentCitation> out = new ArrayList<>();
        int index = 1;
        for (ScoredChunk hit : hits) {
            out.add(toCitation(hit.chunk(), index++));
        }
        return out;
    }

    @Override
    public List<ScoredChunk> searchScored(String query, int limit) {
        return scored(query, null, limit);
    }

    private List<ScoredChunk> scored(String query, String sourceType, int limit) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<String> tokens = tokens(query);
        if (tokens.isEmpty()) {
            return List.of();
        }

        List<AgentChunk> chunks = sourceType == null
                ? chunkRepository.findAll()
                : chunkRepository.findBySourceType(sourceType);

        List<ScoredChunk> scored = new ArrayList<>();
        for (AgentChunk c : chunks) {
            double score = score(c, tokens);
            if (score > 0) {
                scored.add(new ScoredChunk(c, score));
            }
        }
        scored.sort(Comparator.comparingDouble(ScoredChunk::score).reversed());

        // 按来源去重截断
        Map<String, Integer> used = new HashMap<>();
        List<ScoredChunk> out = new ArrayList<>();
        for (ScoredChunk hit : scored) {
            String key = hit.chunk().getSourceType() + "#" + hit.chunk().getSourceId();
            if (used.getOrDefault(key, 0) >= PER_SOURCE_CAP) {
                continue;
            }
            used.merge(key, 1, Integer::sum);
            out.add(hit);
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    private AgentCitation toCitation(AgentChunk c, int index) {
        AgentCitation cite = new AgentCitation();
        cite.setIndex(index);
        cite.setChunkId(c.getId());
        cite.setSourceType(c.getSourceType());
        cite.setSourceId(c.getSourceId());
        cite.setSourceField(c.getSourceField());
        cite.setTitle(c.getSnapshotTitle());
        String snippet = c.getContent();
        cite.setSnippet(snippet.length() > 120 ? snippet.substring(0, 120) + "…" : snippet);
        return cite;
    }

    // 打分:正文里每命中一个词 +1,标题里命中 +2
    private double score(AgentChunk c, List<String> tokens) {
        String content = c.getContent() == null ? "" : c.getContent();
        String title = c.getSnapshotTitle() == null ? "" : c.getSnapshotTitle();
        double s = 0;
        for (String t : tokens) {
            s += count(content, t);
            s += 2.0 * count(title, t);
        }
        return s;
    }

    private int count(String text, String token) {
        int n = 0;
        int i = 0;
        while ((i = text.indexOf(token, i)) >= 0) {
            n++;
            i += token.length();
        }
        return n;
    }

    // 分词:英文/数字按词,中文按 2-gram(领域词短,2-gram 足够;再长的词会被多个 gram 命中)。
    // R-25:再过滤掉停用词元;过滤后为空直接返回空,不回落原词元 —— 与"低相关不召回"一致,
    // 也保证推荐接口对"只含停用词的关键词"返回空结果(R-34),避免"婚礼/平台"这类词拉入泛化结果。
    static List<String> tokens(String query) {
        Set<String> out = new LinkedHashSet<>();
        StringBuilder ascii = new StringBuilder();
        StringBuilder cjk = new StringBuilder();
        for (char ch : query.toCharArray()) {
            if (isCjk(ch)) {
                if (ascii.length() > 0) {
                    addAscii(out, ascii);
                }
                cjk.append(ch);
            } else if (Character.isLetterOrDigit(ch)) {
                if (cjk.length() > 0) {
                    addCjk(out, cjk);
                }
                ascii.append(ch);
            } else {
                if (ascii.length() > 0) {
                    addAscii(out, ascii);
                }
                if (cjk.length() > 0) {
                    addCjk(out, cjk);
                }
            }
        }
        if (ascii.length() > 0) {
            addAscii(out, ascii);
        }
        if (cjk.length() > 0) {
            addCjk(out, cjk);
        }
        List<String> terms = new ArrayList<>();
        for (String term : out) {
            if (!STOP_WORDS.contains(term)) {
                terms.add(term);
            }
        }
        return terms;
    }

    private static void addAscii(Set<String> out, StringBuilder buf) {
        if (buf.length() >= 2) {
            out.add(buf.toString().toLowerCase());
        }
        buf.setLength(0);
    }

    private static void addCjk(Set<String> out, StringBuilder buf) {
        String s = buf.toString();
        for (int i = 0; i + 2 <= s.length(); i++) {
            out.add(s.substring(i, i + 2));
        }
        buf.setLength(0);
    }

    private static boolean isCjk(char ch) {
        return Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN;
    }
}
