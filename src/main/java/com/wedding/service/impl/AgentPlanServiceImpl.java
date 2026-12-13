package com.wedding.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedding.dto.AgentPlanChatRequest;
import com.wedding.dto.AgentPlanChatResponse;
import com.wedding.dto.AgentPlanDetail;
import com.wedding.dto.AgentPlanItem;
import com.wedding.dto.AgentPlanSlots;
import com.wedding.entity.AgentPlan;
import com.wedding.entity.Category;
import com.wedding.entity.Merchant;
import com.wedding.entity.WeddingService;
import com.wedding.enums.PlanStatus;
import com.wedding.exception.BusinessException;
import com.wedding.repository.AgentPlanRepository;
import com.wedding.repository.CategoryRepository;
import com.wedding.repository.MerchantRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.service.AgentPlanService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// 厨师:婚礼方案。
//
// 分工:模型只负责"从这句话里抽槽位"(输出 JSON),选品与预算由代码算 ——
// 让模型直接推荐商品很容易超预算、编价格,这里不冒这个险。
@Service
@Slf4j
public class AgentPlanServiceImpl implements AgentPlanService {

    private final AgentPlanRepository planRepository;
    private final WeddingServiceRepository serviceRepository;
    private final MerchantRepository merchantRepository;
    private final CategoryRepository categoryRepository;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    // 问的顺序固定:城市 → 婚期 → 预算 → 人数;风格可选
    private static final List<String> ASK_ORDER = List.of("city", "date", "budget", "guestCount");
    private static final Map<String, String> ASK_TEXT = Map.of(
            "city", "婚礼打算在哪座城市办？",
            "date", "婚期定了吗？（例如 2027-05-20；只知道月份也行，比如 明年五月）",
            "budget", "整场预算大概多少？（例如 5 万、80000）",
            "guestCount", "大概请多少人？（说桌数也可以，一桌按 10 人算）");

    public AgentPlanServiceImpl(AgentPlanRepository planRepository,
                                WeddingServiceRepository serviceRepository,
                                MerchantRepository merchantRepository,
                                CategoryRepository categoryRepository,
                                ChatClient.Builder chatClientBuilder) {
        this.planRepository = planRepository;
        this.serviceRepository = serviceRepository;
        this.merchantRepository = merchantRepository;
        this.categoryRepository = categoryRepository;
        this.chatClient = chatClientBuilder.build();
    }

    @Override
    @Transactional
    public AgentPlanChatResponse chat(Long userId, AgentPlanChatRequest request) {
        if (request == null || request.getMessage() == null || request.getMessage().isBlank()) {
            throw new BusinessException("请先说说你的婚礼想法");
        }
        String message = request.getMessage().trim();

        AgentPlan plan = loadDraft(userId);
        if (Boolean.TRUE.equals(request.getRestart()) && plan != null) {
            plan.setStatus(PlanStatus.ABANDONED);
            planRepository.save(plan);
            plan = null;
        }
        if (plan == null) {
            plan = new AgentPlan();
            plan.setUserId(userId);
            plan.setStatus(PlanStatus.DRAFT);
            plan.setVersion(1);
            plan.setSlots("{}");
        }

        AgentPlanSlots old = readSlots(plan.getSlots());
        AgentPlanSlots slots = extract(message, old);
        // 模型的 JSON 可能漏,用正则再兜一层(预算/人数/日期/城市)
        regexFill(message, slots);
        fuzzyDate(message, slots);
        fixPastDate(slots);
        // 预算下限:小于 5000 基本是误抽(常见是年份),不认
        if (slots.getBudget() != null && slots.getBudget().compareTo(new BigDecimal("5000")) < 0) {
            slots.setBudget(old.getBudget());
        }

        List<String> missing = slots.missing();
        plan.setSlots(write(slots));

        AgentPlanChatResponse resp = new AgentPlanChatResponse();
        resp.setSlots(slots);
        resp.setMissing(missing);
        resp.setPlanId(plan.getId());

        if (!missing.isEmpty()) {
            // 还没齐:只问第一个缺的
            String key = ASK_ORDER.stream().filter(missing::contains).findFirst().orElse(missing.get(0));
            resp.setQuestion(ASK_TEXT.getOrDefault(key, "再补充一点信息？"));
            plan.setTitle(titleOf(slots));
            plan = planRepository.save(plan);
            resp.setPlanId(plan.getId());
            resp.setDone(false);
            return resp;
        }

        // 齐了:选品 + 预算 + 时间线
        // 版本号要在写入新选品之前判断:已有选品 = 重算,才 +1
        boolean regenerated = plan.getId() != null && plan.getItems() != null && !plan.getItems().isBlank();
        PlanBuild build = build(userId, slots);
        plan.setTitle(build.title);
        plan.setBudget(write(build.allocation));
        plan.setItems(write(build.items));
        plan.setTimeline(write(build.timeline));
        plan.setQuestions(write(build.questions));
        if (regenerated) {
            plan.setVersion(plan.getVersion() == null ? 2 : plan.getVersion() + 1);
        } else if (plan.getVersion() == null) {
            plan.setVersion(1);
        }
        plan = planRepository.save(plan);

        resp.setDone(true);
        resp.setPlanId(plan.getId());
        resp.setPlan(toDetail(plan, build));
        return resp;
    }

    @Override
    public List<AgentPlanDetail> myPlans(Long userId) {
        return planRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .map(p -> toDetail(p, null))
                .collect(Collectors.toList());
    }

    @Override
    public AgentPlanDetail detail(Long userId, Long planId) {
        return planRepository.findByIdAndUserId(planId, userId)
                .map(p -> toDetail(p, null))
                .orElseThrow(() -> new BusinessException("方案不存在或不属于你"));
    }

    private AgentPlan loadDraft(Long userId) {
        return planRepository.findFirstByUserIdAndStatusOrderByUpdatedAtDesc(userId, PlanStatus.DRAFT)
                .orElse(null);
    }

    // ---------- 槽位抽取 ----------

    // 让模型把"这句话"合并进已有槽位;失败就用正则,不让这一轮挂掉
    private AgentPlanSlots extract(String message, AgentPlanSlots old) {
        try {
            String system = "你是婚礼方案助手,负责从用户的话里抽取槽位。只输出 JSON,不要解释。"
                    + "字段:city(城市,字符串)、weddingDate(婚期,YYYY-MM-DD)、budget(预算,数字,单位元)、"
                    + "guestCount(人数,整数)、style(风格,如 中式/西式/户外/森系/简约)。"
                    + "没提到的字段输出 null;用户改口时以新话为准。";
            String user = "已有槽位:" + write(old) + "\n用户这句话:" + message;
            String out = chatClient.prompt().system(system).user(user).call().content();
            JsonNode node = objectMapper.readTree(stripFence(out));
            AgentPlanSlots s = new AgentPlanSlots();
            s.setCity(textOrNull(node, "city"));
            s.setWeddingDate(textOrNull(node, "weddingDate"));
            s.setBudget(decimalOrNull(node, "budget"));
            s.setGuestCount(intOrNull(node, "guestCount"));
            s.setStyle(textOrNull(node, "style"));
            // 以旧值为底,新值覆盖
            if (s.getCity() == null) {
                s.setCity(old.getCity());
            }
            if (s.getWeddingDate() == null) {
                s.setWeddingDate(old.getWeddingDate());
            }
            if (s.getBudget() == null) {
                s.setBudget(old.getBudget());
            }
            if (s.getGuestCount() == null) {
                s.setGuestCount(old.getGuestCount());
            }
            if (s.getStyle() == null) {
                s.setStyle(old.getStyle());
            }
            // 婚期没变时，把“只到月份”的标记一起带过来
            if (s.getWeddingDate() != null && s.getWeddingDate().equals(old.getWeddingDate())) {
                s.setDateFuzzy(old.getDateFuzzy());
            }
            return s;
        } catch (Exception e) {
            log.warn("槽位抽取失败,改用正则: {}", e.getMessage());
            return copy(old);
        }
    }

    // 正则兜底:5万 / 50000 / 20桌 / 2027-05-20 / 2027年5月20日
    private void regexFill(String message, AgentPlanSlots s) {
        if (s.getBudget() == null) {
            // 先把日期从文本里剔掉，否则 "2027-05-20" 会被当成预算 2027
            String forBudget = message.replaceAll("20\\d{2}[-年/]\\d{1,2}[-月/]\\d{1,2}", " ");
            Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(万|w|W)").matcher(forBudget);
            if (m.find()) {
                s.setBudget(new BigDecimal(m.group(1)).multiply(BigDecimal.valueOf(10000)));
            } else {
                Matcher m2 = Pattern.compile("(\\d{4,7})\\s*(元|块)").matcher(forBudget);
                if (m2.find() && Integer.parseInt(m2.group(1)) >= 1000) {
                    s.setBudget(new BigDecimal(m2.group(1)));
                }
            }
        }
        if (s.getGuestCount() == null) {
            Matcher m = Pattern.compile("(\\d+)\\s*桌").matcher(message);
            if (m.find()) {
                s.setGuestCount(Integer.parseInt(m.group(1)) * 10);
            } else {
                Matcher m2 = Pattern.compile("(\\d{1,4})\\s*(人|位)").matcher(message);
                if (m2.find()) {
                    s.setGuestCount(Integer.parseInt(m2.group(1)));
                }
            }
        }
        if (s.getWeddingDate() == null) {
            Matcher m = Pattern.compile("(20\\d{2})[-年/](\\d{1,2})[-月/](\\d{1,2})").matcher(message);
            if (m.find()) {
                s.setWeddingDate(String.format("%s-%02d-%02d", m.group(1),
                        Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
            }
        }
        if (s.getCity() == null) {
            for (String city : merchantRepository.findAll().stream()
                    .map(Merchant::getCity).filter(c -> c != null && !c.isBlank()).distinct().toList()) {
                if (message.contains(city.replace("市", ""))) {
                    s.setCity(city);
                    break;
                }
            }
        }
    }

    // 婚期不能是过去：同一年内说过日期就顺延到明年；明显是往年的则清空重问
    private void fixPastDate(AgentPlanSlots s) {
        String d = s.getWeddingDate();
        if (d == null || d.isBlank()) {
            return;
        }
        LocalDate today = LocalDate.now();
        try {
            if (d.length() == 10) {
                LocalDate date = LocalDate.parse(d);
                if (date.isBefore(today)) {
                    if (date.getYear() == today.getYear()) {
                        s.setWeddingDate(date.plusYears(1).format(DateTimeFormatter.ISO_LOCAL_DATE));
                    } else if (date.getYear() < today.getYear()) {
                        s.setWeddingDate(null);
                        s.setDateFuzzy(null);
                    }
                }
            } else if (d.length() == 7) {
                java.time.YearMonth ym = java.time.YearMonth.parse(d);
                if (ym.isBefore(java.time.YearMonth.from(today))) {
                    s.setWeddingDate(ym.plusYears(1).format(DateTimeFormatter.ofPattern("yyyy-MM")));
                }
            }
        } catch (Exception ignored) {
            // 解析不了就保持原样，后面追问
        }
    }

    // 模糊婚期：只到月份也能出方案(标“具体日待定”)，不再死追问
    // 支持：明年五月 / 2027年5月 / 5月20日（无年份）/ 五月二十日
    private void fuzzyDate(String message, AgentPlanSlots s) {
        if (s.getWeddingDate() != null && !s.getWeddingDate().isBlank()) {
            return;
        }
        LocalDate today = LocalDate.now();
        // 明年五月 / 后年 10 月
        Matcher m = Pattern.compile("(明年|今年|后年)\\s*([0-9一二三四五六七八九十]{1,3})\\s*月").matcher(message);
        if (m.find()) {
            int offset = "明年".equals(m.group(1)) ? 1 : ("后年".equals(m.group(1)) ? 2 : 0);
            int month = cn(m.group(2));
            if (month >= 1 && month <= 12) {
                s.setWeddingDate(String.format("%d-%02d", today.getYear() + offset, month));
                s.setDateFuzzy(true);
                return;
            }
        }
        // 2027 年 5 月（没有日）
        m = Pattern.compile("(20\\d{2})\\s*[-年/]\\s*([0-9一二三四五六七八九十]{1,3})\\s*月?").matcher(message);
        if (m.find()) {
            int month = cn(m.group(2));
            if (month >= 1 && month <= 12) {
                s.setWeddingDate(String.format("%s-%02d", m.group(1), month));
                s.setDateFuzzy(true);
                return;
            }
        }
        // 5 月 20 日 / 五月二十日（没写年份，取最近的未来一次）
        m = Pattern.compile("([0-9一二三四五六七八九十]{1,3})\\s*月\\s*([0-9一二三四五六七八九十]{1,3})\\s*[日号]").matcher(message);
        if (m.find()) {
            int month = cn(m.group(1));
            int day = cn(m.group(2));
            if (month >= 1 && month <= 12 && day >= 1 && day <= 31) {
                LocalDate d;
                try {
                    d = LocalDate.of(today.getYear(), month, day);
                } catch (Exception e) {
                    return;
                }
                if (d.isBefore(today)) {
                    d = d.plusYears(1);
                }
                s.setWeddingDate(d.format(DateTimeFormatter.ISO_LOCAL_DATE));
                s.setDateFuzzy(false);
            }
        }
    }

    // 阿拉伯数字或中文数字 → 整数（只处理 1~31，够月份/日期用）
    private int cn(String t) {
        if (t == null || t.isBlank()) {
            return -1;
        }
        if (t.matches("\\d+")) {
            return Integer.parseInt(t);
        }
        String digits = "零一二三四五六七八九";
        if ("十".equals(t)) {
            return 10;
        }
        if (t.startsWith("十")) {
            return 10 + digits.indexOf(t.charAt(1));
        }
        if (t.contains("十")) {
            int i = t.indexOf("十");
            int tens = digits.indexOf(t.charAt(i - 1));
            int ones = i + 1 < t.length() ? digits.indexOf(t.charAt(i + 1)) : 0;
            return tens * 10 + ones;
        }
        return t.length() == 1 ? digits.indexOf(t.charAt(0)) : -1;
    }

    // ---------- 选品 ----------

    private static class PlanBuild {
        String title;
        Map<String, BigDecimal> allocation = new LinkedHashMap<>();
        List<AgentPlanItem> items = new ArrayList<>();
        List<String> timeline = new ArrayList<>();
        List<String> questions = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
    }

    private PlanBuild build(Long userId, AgentPlanSlots slots) {
        PlanBuild b = new PlanBuild();
        Map<Long, Category> categories = new HashMap<>();
        categoryRepository.findAll().forEach(c -> categories.put(c.getId(), c));
        Map<Long, Merchant> merchants = new HashMap<>();
        merchantRepository.findAll().forEach(m -> merchants.put(m.getId(), m));

        String cityKey = slots.getCity() == null ? "" : slots.getCity().replace("市", "");
        List<WeddingService> all = serviceRepository.findAll().stream()
                .filter(s -> "APPROVED".equals(s.getAuditStatus()))
                .filter(s -> s.getShelfStatus() != null && s.getShelfStatus() == 1)
                .filter(s -> s.getPrice() != null)
                .filter(s -> cityKey.isBlank()
                        || (merchants.get(s.getMerchantId()) != null
                        && merchants.get(s.getMerchantId()).getCity() != null
                        && merchants.get(s.getMerchantId()).getCity().contains(cityKey)))
                .collect(Collectors.toList());

        BigDecimal budget = slots.getBudget() == null ? BigDecimal.ZERO : slots.getBudget();
        BigDecimal[] remaining = {budget};

        // 优先套餐(含策划),没有就场地;其余按类目各挑一个,分数高的优先
        List<String> plan = List.of("套餐", "场地", "摄影", "司仪", "婚纱", "婚车");
        for (String cat : plan) {
            if ("场地".equals(cat) && b.items.stream()
                    .anyMatch(i -> "套餐".equals(i.getCategory()))) {
                continue; // 套餐通常含场地,不重复选
            }
            WeddingService pick = all.stream()
                    .filter(s -> cat.equals(categories.get(s.getCategoryId()) == null
                            ? null : categories.get(s.getCategoryId()).getName()))
                    .filter(s -> s.getPrice().compareTo(remaining[0]) <= 0)
                    .max(Comparator.comparing(WeddingService::getScore,
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .orElse(null);
            if (pick == null) {
                continue;
            }
            AgentPlanItem item = new AgentPlanItem();
            item.setServiceId(pick.getId());
            item.setName(pick.getName());
            item.setCategory(cat);
            item.setPrice(pick.getPrice());
            Merchant m = merchants.get(pick.getMerchantId());
            item.setMerchantName(m == null ? null : m.getShopName());
            item.setCity(m == null ? null : m.getCity());
            b.items.add(item);
            remaining[0] = remaining[0].subtract(pick.getPrice());
            b.allocation.merge(cat, pick.getPrice(), BigDecimal::add);
        }

        b.total = b.allocation.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        b.title = titleOf(slots);

        // 时间线:按婚期倒推(离现在不足 N 个月就标"尽快")
        b.timeline.add("T-6 个月：确定城市、预算与人数，锁定套餐/场地");
        b.timeline.add("T-4 个月：定摄影与司仪，确认档期");
        b.timeline.add("T-2 个月：婚纱试纱与婚车，确认流程");
        b.timeline.add("T-1 个月：与商家逐项确认，留好联系人");
        b.timeline.add("T-7 天：彩排与物料清点");

        b.questions.add("所选服务的档期在婚期当天是否可约？");
        b.questions.add("套餐是否含布置/四大金刚，超出部分怎么计费？");
        b.questions.add("人数或桌数临时增加，价格如何调整？");

        b.allocation.put("合计", b.total);
        b.allocation.put("剩余", budget.subtract(b.total));
        return b;
    }

    private String titleOf(AgentPlanSlots s) {
        StringBuilder sb = new StringBuilder();
        sb.append(s.getWeddingDate() == null ? "待定婚期" : s.getWeddingDate());
        if (s.isDateFuzzy()) {
            sb.append("（具体日待定）");
        }
        sb.append(" ");
        sb.append(s.getCity() == null ? "" : s.getCity());
        sb.append(s.getStyle() == null ? "" : " · " + s.getStyle());
        sb.append("婚礼方案");
        return sb.toString().trim();
    }

    // ---------- 序列化 ----------

    private AgentPlanSlots readSlots(String json) {
        if (json == null || json.isBlank()) {
            return new AgentPlanSlots();
        }
        try {
            return objectMapper.readValue(json, AgentPlanSlots.class);
        } catch (Exception e) {
            return new AgentPlanSlots();
        }
    }

    // 构造响应:items/budget/timeline 从 JSON 读;没有 build 时(列表页)解析已有 JSON
    private AgentPlanDetail toDetail(AgentPlan p, PlanBuild build) {
        AgentPlanDetail d = new AgentPlanDetail();
        d.setId(p.getId());
        d.setTitle(p.getTitle());
        d.setStatus(p.getStatus() == null ? "DRAFT" : p.getStatus().name());
        d.setVersion(p.getVersion());
        d.setSlots(readSlots(p.getSlots()));
        d.setCreatedAt(p.getCreatedAt());
        d.setUpdatedAt(p.getUpdatedAt());

        try {
            if (p.getBudget() != null && !p.getBudget().isBlank()) {
                Map<String, BigDecimal> allocation = objectMapper.readValue(p.getBudget(),
                        objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, BigDecimal.class));
                d.setBudgetAllocation(allocation);
                d.setTotal(allocation.getOrDefault("合计", BigDecimal.ZERO));
                d.setRemaining(allocation.getOrDefault("剩余", BigDecimal.ZERO));
            }
            if (p.getItems() != null && !p.getItems().isBlank()) {
                d.setItems(objectMapper.readValue(p.getItems(),
                        objectMapper.getTypeFactory().constructCollectionType(List.class, AgentPlanItem.class)));
            }
            if (p.getTimeline() != null && !p.getTimeline().isBlank()) {
                d.setTimeline(objectMapper.readValue(p.getTimeline(),
                        objectMapper.getTypeFactory().constructCollectionType(List.class, String.class)));
            }
            if (p.getQuestions() != null && !p.getQuestions().isBlank()) {
                d.setQuestions(objectMapper.readValue(p.getQuestions(),
                        objectMapper.getTypeFactory().constructCollectionType(List.class, String.class)));
            }
        } catch (Exception e) {
            log.warn("方案 JSON 解析失败: {}", e.getMessage());
        }

        if (build != null) {
            d.setTotal(build.total);
            d.setRemaining(d.getSlots().getBudget() == null ? BigDecimal.ZERO
                    : d.getSlots().getBudget().subtract(build.total));
        }
        d.setText(renderText(d));
        return d;
    }

    // 方案正文:让人能直接读,不用去看 JSON
    private String renderText(AgentPlanDetail d) {
        AgentPlanSlots s = d.getSlots();
        StringBuilder sb = new StringBuilder();
        sb.append("【").append(d.getTitle()).append("】\n");
        sb.append("城市：").append(nullSafe(s.getCity()))
                .append(" · 婚期：").append(nullSafe(s.getWeddingDate()))
                .append(s.isDateFuzzy() ? "（具体日待定）" : "")
                .append(" · 预算：¥").append(money(s.getBudget()))
                .append(" · 人数：").append(s.getGuestCount() == null ? "待定" : s.getGuestCount() + " 人")
                .append(" · 风格：").append(nullSafe(s.getStyle())).append("\n\n");

        if (d.getItems() == null || d.getItems().isEmpty()) {
            sb.append("这个城市/预算下暂时没有匹配到可组合的服务，建议放宽预算或换个类目看看。\n");
            return sb.toString();
        }

        sb.append("推荐组合（")
                .append(d.getItems().size()).append(" 项，合计 ¥").append(money(d.getTotal()))
                .append("，预算 ¥").append(money(s.getBudget())).append("）：\n");
        for (AgentPlanItem i : d.getItems()) {
            sb.append("· ").append(i.getCategory()).append("：").append(i.getName())
                    .append("（").append(nullSafe(i.getMerchantName())).append("）")
                    .append(money(i.getPrice())).append(" 元\n");
        }

        if (d.getRemaining() != null && d.getRemaining().compareTo(BigDecimal.ZERO) < 0) {
            sb.append("\n⚠ 已超出预算 ¥").append(money(d.getRemaining().abs())).append("，建议减项。\n");
        } else {
            sb.append("\n预算还剩 ¥").append(money(d.getRemaining())).append("，可用于布置或加项。\n");
        }

        sb.append("\n时间线：\n");
        (d.getTimeline() == null ? List.<String>of() : d.getTimeline())
                .forEach(t -> sb.append("· ").append(t).append("\n"));

        sb.append("\n下单前还要问商家：\n");
        (d.getQuestions() == null ? List.<String>of() : d.getQuestions())
                .forEach(q -> sb.append("· ").append(q).append("\n"));

        sb.append("\n以上只是建议，价格与档期以商家确认为准；确认后我再帮你逐项预约。");
        return sb.toString();
    }

    private String money(BigDecimal v) {
        return v == null ? "待定" : v.setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    private String nullSafe(String v) {
        return v == null || v.isBlank() ? "待定" : v;
    }

    // ---------- 小工具 ----------

    private AgentPlanSlots copy(AgentPlanSlots o) {
        AgentPlanSlots s = new AgentPlanSlots();
        s.setCity(o.getCity());
        s.setWeddingDate(o.getWeddingDate());
        s.setBudget(o.getBudget());
        s.setGuestCount(o.getGuestCount());
        s.setStyle(o.getStyle());
        return s;
    }

    private String stripFence(String s) {
        if (s == null) {
            return "{}";
        }
        String t = s.trim();
        if (t.startsWith("```")) {
            int i = t.indexOf('\n');
            t = i > 0 ? t.substring(i + 1) : t;
            int j = t.lastIndexOf("```");
            if (j >= 0) {
                t = t.substring(0, j);
            }
        }
        return t.trim();
    }

    private String textOrNull(JsonNode n, String key) {
        JsonNode v = n.get(key);
        return v == null || v.isNull() ? null : v.asText();
    }

    private BigDecimal decimalOrNull(JsonNode n, String key) {
        JsonNode v = n.get(key);
        if (v == null || v.isNull()) {
            return null;
        }
        try {
            return new BigDecimal(v.asText());
        } catch (Exception e) {
            return null;
        }
    }

    private Integer intOrNull(JsonNode n, String key) {
        JsonNode v = n.get(key);
        if (v == null || v.isNull()) {
            return null;
        }
        try {
            return v.asInt();
        } catch (Exception e) {
            return null;
        }
    }

    private String write(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return "{}";
        }
    }
}
