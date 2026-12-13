package com.wedding.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedding.dto.AgentConsoleConversation;
import com.wedding.dto.AgentConsoleStats;
import com.wedding.dto.AgentTimeline;
import com.wedding.dto.AgentTrace;
import com.wedding.dto.AgentTurnDetail;
import com.wedding.dto.AgentTurnItem;
import com.wedding.dto.AgentTurnPage;
import com.wedding.entity.AgentConversation;
import com.wedding.entity.AgentMessage;
import com.wedding.entity.AgentToolLog;
import com.wedding.entity.User;
import com.wedding.repository.AgentChunkRepository;
import com.wedding.repository.AgentConversationRepository;
import com.wedding.repository.AgentMessageRepository;
import com.wedding.repository.AgentToolLogRepository;
import com.wedding.repository.UserRepository;
import com.wedding.service.AgentConsoleService;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// 厨师:监控台的查询与统计。
//
// 数据量:一次对话一行,毕设规模在千级以内,列表直接走 Specification 组合筛选,
// 统计按"最近 N 天"在内存里算 —— 不为了一个监控页去加聚合表。
@Service
@RequiredArgsConstructor
public class AgentConsoleServiceImpl implements AgentConsoleService {

    private final AgentToolLogRepository toolLogRepository;
    private final AgentConversationRepository conversationRepository;
    private final AgentMessageRepository messageRepository;
    private final AgentChunkRepository chunkRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String TOOL = "chat";

    // 问句里高频但没信息量的 2-gram
    private static final java.util.Set<String> STOP_WORDS = java.util.Set.of(
            "怎么", "什么", "如何", "可以", "需要", "我们", "你们", "他们", "这个", "那个",
            "一下", "谢谢", "你好", "帮我", "想要", "是否", "哪些", "多少", "为什", "么样",
            "还是", "问题", "我的", "你的", "时候", "现在", "就是", "没有", "有没", "么办",
            "么处", "处理", "一个", "是不", "不是", "有什", "么推", "推荐");

    @Override
    public AgentTurnPage page(int page, int size, String keyword, String role, Boolean success,
                              LocalDate from, LocalDate to) {
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));

        Map<Long, User> users = userMap();
        List<Long> roleUserIds = roleUserIds(users, role);

        Specification<AgentToolLog> spec = (root, query, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            ps.add(cb.equal(root.get("toolName"), TOOL));
            if (from != null) {
                ps.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from.atStartOfDay()));
            }
            if (to != null) {
                ps.add(cb.lessThanOrEqualTo(root.get("createdAt"), to.plusDays(1).atStartOfDay()));
            }
            if (success != null) {
                ps.add(cb.equal(root.get("success"), success ? 1 : 0));
            }
            if (keyword != null && !keyword.isBlank()) {
                ps.add(cb.like(root.get("args"), "%" + keyword.trim() + "%"));
            }
            if (role != null && !role.isBlank()) {
                if (roleUserIds.isEmpty()) {
                    ps.add(cb.disjunction());
                } else {
                    ps.add(root.get("userId").in(roleUserIds));
                }
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };

        Page<AgentToolLog> result = toolLogRepository.findAll(spec,
                PageRequest.of(p, s, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));

        AgentTurnPage out = new AgentTurnPage();
        out.setList(result.getContent().stream().map(l -> toItem(l, users.get(l.getUserId()))).collect(Collectors.toList()));
        out.setTotal(result.getTotalElements());
        out.setPage(p);
        out.setSize(s);
        return out;
    }

    @Override
    public AgentTurnDetail detail(Long turnId) {
        AgentToolLog log = toolLogRepository.findById(turnId)
                .orElseThrow(() -> new com.wedding.exception.BusinessException("这条调用记录不存在: " + turnId));
        Map<Long, User> users = userMap();

        AgentTurnDetail d = new AgentTurnDetail();
        d.setTurn(toItem(log, users.get(log.getUserId())));
        d.setTrace(parseTrace(log.getTraceJson()));

        if (log.getConversationId() != null) {
            AgentConversation c = conversationRepository.findById(log.getConversationId()).orElse(null);
            d.setConversationTitle(c == null ? null : c.getTitle());
            List<AgentMessage> messages = messageRepository.findByConversationIdOrderByIdAsc(log.getConversationId());
            int from = Math.max(0, messages.size() - 8);
            d.setContext(messages.subList(from, messages.size()).stream().map(m -> {
                AgentTurnDetail.Msg msg = new AgentTurnDetail.Msg();
                msg.setRole(m.getRole());
                msg.setContent(m.getContent());
                msg.setCreatedAt(m.getCreatedAt());
                return msg;
            }).collect(Collectors.toList()));
        }
        return d;
    }

    @Override
    public List<AgentConsoleConversation> conversations(int limit, String keyword, String role,
                                                       LocalDate from, LocalDate to, Boolean failedOnly) {
        Map<Long, User> users = userMap();
        List<AgentToolLog> logs = toolLogRepository.findAll((root, query, cb) ->
                        cb.equal(root.get("toolName"), TOOL),
                org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Order.desc("createdAt"),
                        org.springframework.data.domain.Sort.Order.desc("id")));

        Map<Long, AgentConsoleConversation> grouped = new LinkedHashMap<>();
        Map<Long, Long> counts = new HashMap<>();
        Map<Long, Long> fails = new HashMap<>();
        Map<Long, LocalDateTime> lastAt = new HashMap<>();

        for (AgentToolLog l : logs) {
            if (l.getConversationId() == null) {
                continue;
            }
            Long cid = l.getConversationId();
            counts.merge(cid, 1L, Long::sum);
            if (l.getSuccess() == null || l.getSuccess() != 1) {
                fails.merge(cid, 1L, Long::sum);
            }
            LocalDateTime at = l.getCreatedAt();
            if (at != null) {
                lastAt.merge(cid, at, (a, b) -> a.isAfter(b) ? a : b);
            }
            if (grouped.containsKey(cid)) {
                continue;
            }
            AgentConsoleConversation item = new AgentConsoleConversation();
            item.setId(cid);
            item.setUserId(l.getUserId());
            User u = users.get(l.getUserId());
            item.setUsername(u == null ? null : u.getUsername());
            item.setRole(u == null ? null : u.getRole());
            item.setLastQuestion(parseQuestion(l.getArgs()));
            AgentConversation c = conversationRepository.findById(cid).orElse(null);
            item.setTitle(c == null ? null : c.getTitle());
            item.setUpdatedAt(c == null ? l.getCreatedAt() : (c.getUpdatedAt() == null ? c.getCreatedAt() : c.getUpdatedAt()));
            grouped.put(cid, item);
        }

        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        List<AgentConsoleConversation> out = new ArrayList<>();
        for (AgentConsoleConversation item : grouped.values()) {
            item.setTurnCount(counts.getOrDefault(item.getId(), 0L));
            item.setFailCount(fails.getOrDefault(item.getId(), 0L));
            item.setLastAt(lastAt.get(item.getId()));

            if (role != null && !role.isBlank() && !role.equals(item.getRole())) {
                continue;
            }
            if (Boolean.TRUE.equals(failedOnly) && item.getFailCount() == 0) {
                continue;
            }
            if (from != null && (item.getLastAt() == null || item.getLastAt().toLocalDate().isBefore(from))) {
                continue;
            }
            if (to != null && (item.getLastAt() == null || item.getLastAt().toLocalDate().isAfter(to))) {
                continue;
            }
            if (kw != null) {
                String hay = String.join("|",
                        item.getTitle() == null ? "" : item.getTitle(),
                        item.getUsername() == null ? "" : item.getUsername(),
                        item.getLastQuestion() == null ? "" : item.getLastQuestion());
                if (!hay.contains(kw)) {
                    continue;
                }
            }
            out.add(item);
        }
        return out.stream().limit(Math.max(1, limit)).collect(Collectors.toList());
    }

    @Override
    public AgentTimeline timeline(Long conversationId) {
        Map<Long, User> users = userMap();
        AgentConversation c = conversationRepository.findById(conversationId)
                .orElseThrow(() -> new com.wedding.exception.BusinessException("会话不存在: " + conversationId));

        AgentTimeline tl = new AgentTimeline();
        tl.setConversationId(conversationId);
        tl.setTitle(c.getTitle());
        User u = users.get(c.getUserId());
        tl.setUsername(u == null ? null : u.getUsername());
        tl.setRole(u == null ? null : u.getRole());

        List<AgentTimeline.Turn> turns = new ArrayList<>();
        for (AgentToolLog l : toolLogRepository
                .findByConversationIdAndToolNameOrderByCreatedAtAsc(conversationId, TOOL)) {
            AgentTimeline.Turn t = new AgentTimeline.Turn();
            t.setTurn(toItem(l, users.get(l.getUserId())));
            t.setTrace(parseTrace(l.getTraceJson()));
            turns.add(t);
        }
        tl.setTurns(turns);
        return tl;
    }

    @Override
    public AgentConsoleStats stats(int days) {
        LocalDateTime since = LocalDateTime.now().minusDays(Math.max(1, days));
        List<AgentToolLog> logs = toolLogRepository.findAll((root, query, cb) -> cb.and(
                cb.equal(root.get("toolName"), TOOL),
                cb.greaterThanOrEqualTo(root.get("createdAt"), since)));

        Map<Long, User> users = userMap();
        AgentConsoleStats st = new AgentConsoleStats();
        long total = logs.size();
        long failures = logs.stream().filter(l -> l.getSuccess() == null || l.getSuccess() != 1).count();
        double avg = logs.stream().filter(l -> l.getLatencyMs() != null)
                .mapToInt(AgentToolLog::getLatencyMs).average().orElse(0);
        long tokens = logs.stream().filter(l -> l.getTotalTokens() != null)
                .mapToLong(AgentToolLog::getTotalTokens).sum();
        long today = logs.stream()
                .filter(l -> l.getCreatedAt() != null && l.getCreatedAt().toLocalDate().equals(LocalDate.now()))
                .count();

        Map<String, Long> byRole = new LinkedHashMap<>();
        for (AgentToolLog l : logs) {
            User u = users.get(l.getUserId());
            String role = u == null || u.getRole() == null ? "UNKNOWN" : u.getRole();
            byRole.merge(role, 1L, Long::sum);
        }

        st.setTotal(total);
        st.setFailures(failures);
        st.setSuccessRate(total == 0 ? 0 : Math.round((total - failures) * 1000.0 / total) / 10.0);
        st.setAvgLatencyMs(Math.round(avg * 10) / 10.0);
        st.setTotalTokens(tokens);
        st.setTodayCount(today);
        st.setByRole(byRole);

        // 问题热词:只统计"能在知识库片段里找到"的 2-gram —— 这样才是真正的"命中了哪些词",
        // 也能自动滤掉 "周平 / 台数" 这种跨词的碎片
        java.util.Set<String> vocab = new java.util.HashSet<>();
        for (var chunk : chunkRepository.findAll()) {
            if (chunk.getSnapshotTitle() != null) {
                vocab.addAll(AgentRetrievalServiceImpl.tokens(chunk.getSnapshotTitle()));
            }
            if (chunk.getContent() != null) {
                vocab.addAll(AgentRetrievalServiceImpl.tokens(chunk.getContent()));
            }
        }
        java.util.Map<String, Long> freq = new HashMap<>();
        for (AgentToolLog l : logs) {
            String q = parseQuestion(l.getArgs());
            if (q == null) {
                continue;
            }
            for (String term : AgentRetrievalServiceImpl.tokens(q)) {
                if (term.length() < 2 || STOP_WORDS.contains(term) || !vocab.contains(term)) {
                    continue;
                }
                freq.merge(term, 1L, Long::sum);
            }
        }
        st.setTopTerms(freq.entrySet().stream()
                .sorted(java.util.Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(12)
                .map(e -> new AgentConsoleStats.TermCount(e.getKey(), e.getValue()))
                .collect(Collectors.toList()));

        return st;
    }

    private Map<Long, User> userMap() {
        Map<Long, User> map = new HashMap<>();
        userRepository.findAll().forEach(u -> map.put(u.getId(), u));
        return map;
    }

    private List<Long> roleUserIds(Map<Long, User> users, String role) {
        if (role == null || role.isBlank()) {
            return List.of();
        }
        return users.values().stream()
                .filter(u -> role.equals(u.getRole()))
                .map(User::getId)
                .collect(Collectors.toList());
    }

    private AgentTurnItem toItem(AgentToolLog log, User user) {
        AgentTurnItem item = new AgentTurnItem();
        item.setId(log.getId());
        item.setCreatedAt(log.getCreatedAt());
        item.setUserId(log.getUserId());
        item.setUsername(user == null ? null : user.getUsername());
        item.setRole(user == null ? null : user.getRole());
        item.setConversationId(log.getConversationId());
        item.setQuestion(parseQuestion(log.getArgs()));
        item.setAnswerDigest(log.getResultDigest());
        item.setSuccess(log.getSuccess() != null && log.getSuccess() == 1);
        item.setLatencyMs(log.getLatencyMs());
        item.setTotalTokens(log.getTotalTokens());
        item.setModel(log.getModel());
        item.setHasTrace(log.getTraceJson() != null && !log.getTraceJson().isBlank());
        return item;
    }

    private String parseQuestion(String args) {
        if (args == null || args.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(args);
            return node.path("question").asText(null);
        } catch (Exception e) {
            return null;
        }
    }

    private AgentTrace parseTrace(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, AgentTrace.class);
        } catch (Exception e) {
            return null;
        }
    }
}
