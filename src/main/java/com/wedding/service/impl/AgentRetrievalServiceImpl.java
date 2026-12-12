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

    // 同一来源最多取几片:防止一个长服务的 5 段描述把检索结果占满
    private static final int PER_SOURCE_CAP = 2;

    @Override
    public List<AgentCitation> search(String query, int limit) {
        return searchByType(query, null, limit);
    }

    @Override
    public List<AgentCitation> searchByType(String query, String sourceType, int limit) {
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

        List<Map.Entry<AgentChunk, Double>> scored = new ArrayList<>();
        for (AgentChunk c : chunks) {
            double score = score(c, tokens);
            if (score > 0) {
                scored.add(Map.entry(c, score));
            }
        }
        scored.sort(Comparator.comparingDouble((Map.Entry<AgentChunk, Double> e) -> e.getValue()).reversed());

        // 按来源去重截断
        Map<String, Integer> used = new HashMap<>();
        List<AgentCitation> out = new ArrayList<>();
        int index = 1;
        for (Map.Entry<AgentChunk, Double> e : scored) {
            AgentChunk c = e.getKey();
            String key = c.getSourceType() + "#" + c.getSourceId();
            int usedCount = used.getOrDefault(key, 0);
            if (usedCount >= PER_SOURCE_CAP) {
                continue;
            }
            used.put(key, usedCount + 1);
            out.add(toCitation(c, index++));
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

    // 分词:英文/数字按词,中文按 2-gram(领域词短,2-gram 足够;再长的词会被多个 gram 命中)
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
        return new ArrayList<>(out);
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
