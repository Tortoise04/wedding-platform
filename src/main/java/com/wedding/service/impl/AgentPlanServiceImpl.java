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
import com.wedding.enums.AuditStatus;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
    // R-31:按 userId 串行化方案对话;事务用 TransactionTemplate 在锁内提交,
    // 避免"锁已释放、事务尚未提交"时后一个请求仍读到旧快照而生成两条 DRAFT。
    private final ConcurrentHashMap<Long, Object> userLocks = new ConcurrentHashMap<>();
    private final TransactionTemplate txTemplate;

    private static final BigDecimal MIN_BUDGET = new BigDecimal("5000");
    private static final int MIN_GUEST_COUNT = 1;
    private static final int MAX_GUEST_COUNT = 2000;
    private static final int MAX_MESSAGE_CODEPOINTS = 500;

    // 问的顺序固定:城市 → 婚期 → 预算 → 人数;风格可选
    private static final List<String> ASK_ORDER = List.of("city", "date", "budget", "guestCount", "style");
    private static final Map<String, String> ASK_TEXT = Map.of(
            "city", "婚礼打算在哪座城市办？",
            "date", "婚期定了吗？（例如 2027-05-20；只知道月份也行，比如 明年五月）",
            "budget", "整场预算大概多少？（例如 5 万、80000）",
            "guestCount", "大概请多少人？（说桌数也可以，一桌按 10 人算）",
            "style", "想要什么风格？（中式 / 西式 / 户外森系 / 简约，说不好也可以跳过）");

    public AgentPlanServiceImpl(AgentPlanRepository planRepository,
                                WeddingServiceRepository serviceRepository,
                                MerchantRepository merchantRepository,
                                CategoryRepository categoryRepository,
                                ChatClient.Builder chatClientBuilder,
                                PlatformTransactionManager transactionManager) {
        this.planRepository = planRepository;
        this.serviceRepository = serviceRepository;
        this.merchantRepository = merchantRepository;
        this.categoryRepository = categoryRepository;
        this.chatClient = chatClientBuilder.build();
        this.txTemplate = new TransactionTemplate(transactionManager);
        // 独立事务:即使 /chat 方案路由本身包在 @Transactional 里,方案写入也在锁内提交后再返回
        this.txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public AgentPlanChatResponse chat(Long userId, AgentPlanChatRequest request) {
        if (request == null || request.getMessage() == null || request.getMessage().isBlank()) {
            throw new BusinessException("请先说说你的婚礼想法");
        }
        String message = request.getMessage().trim();
        // R-30:与 /chat 同口径按 code point 校验 500 字,超长直接 400,不调模型不落库
        if (message.codePointCount(0, message.length()) > MAX_MESSAGE_CODEPOINTS) {
            throw new BusinessException("问题太长了，请控制在 500 字以内");
        }
        // R-31:同一用户并发(如两个 restart)在锁内串行;锁覆盖整个事务提交,
        // 保证后一个请求读到的是前一个已提交的 DRAFT,最终只会留一条 DRAFT。
        Object lock = userLocks.computeIfAbsent(userId == null ? 0L : userId, k -> new Object());
        synchronized (lock) {
            AgentPlanChatResponse resp = txTemplate.execute(status -> doChat(userId, message, request));
            if (resp == null) {
                throw new BusinessException("方案生成失败，请稍后再试");
            }
            return resp;
        }
    }

    // 方案对话的一轮:读草稿 -> 抽槽位/校验 -> 追问或出方案。调用方已持有 userId 锁并开启事务。
    private AgentPlanChatResponse doChat(Long userId, String message, AgentPlanChatRequest request) {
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
        styleSkip(message, slots);
        fuzzyDate(message, slots);

        // R-27/R-28/R-29:本轮对用户输入的修正/未采纳都收进 notice(done=false / done=true 都返回)
        List<String> notices = new ArrayList<>();
        String dateNotice = normalizeWeddingDate(slots);
        if (dateNotice != null) {
            notices.add(dateNotice);
        }
        String budgetNotice = validateBudget(slots, old);
        if (budgetNotice != null) {
            notices.add(budgetNotice);
        }
        String guestNotice = validateGuestCount(slots, old);
        if (guestNotice != null) {
            notices.add(guestNotice);
        }

        List<String> missing = slots.missing();
        plan.setSlots(write(slots));

        AgentPlanChatResponse resp = new AgentPlanChatResponse();
        resp.setSlots(slots);
        resp.setMissing(missing);
        resp.setPlanId(plan.getId());
        resp.setNotice(notices.isEmpty() ? null : String.join("\n", notices));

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

    // R-27:婚期校验/规范化。返回给用户的提示(无需修正时返回 null):
    //  - YYYY-MM-DD 解析失败(如 2027-02-30) -> 清空日期与 dateFuzzy,让 missing 继续追问;
    //  - 合法但早于今天 -> 顺延到下一个不早于今天的同月同日,并明确告知原值/顺延值(不再静默/清空);
    //  - YYYY-MM 同理按月份顺延;非法则清空;
    //  - 其它长度/格式 -> 清空并请用户按示例重填。
    // 合法且未早于今天的日期保留;顺延时保留原来的 dateFuzzy 标记。
    private String normalizeWeddingDate(AgentPlanSlots s) {
        String raw = s.getWeddingDate() == null ? "" : s.getWeddingDate().trim();
        if (raw.isEmpty()) {
            return null;
        }
        LocalDate today = LocalDate.now();
        if (raw.length() == 10) {
            try {
                LocalDate date = LocalDate.parse(raw);
                if (date.isBefore(today)) {
                    LocalDate next = date;
                    while (next.isBefore(today)) {
                        next = next.plusYears(1);
                    }
                    String shifted = next.format(DateTimeFormatter.ISO_LOCAL_DATE);
                    s.setWeddingDate(shifted);
                    return "你填写的婚期 " + raw + " 早于今天，已自动顺延为 " + shifted + "；如不合适请重新告诉我。";
                }
                s.setWeddingDate(raw);
                return null;
            } catch (Exception e) {
                s.setWeddingDate(null);
                s.setDateFuzzy(null);
                return "婚期「" + raw + "」不是有效日期，请重新填写（例如 2027-05-20）。";
            }
        }
        if (raw.length() == 7) {
            try {
                YearMonth ym = YearMonth.parse(raw);
                YearMonth current = YearMonth.from(today);
                if (ym.isBefore(current)) {
                    YearMonth next = ym;
                    while (next.isBefore(current)) {
                        next = next.plusYears(1);
                    }
                    String shifted = next.format(DateTimeFormatter.ofPattern("yyyy-MM"));
                    s.setWeddingDate(shifted);
                    s.setDateFuzzy(true);
                    return "你填写的婚期 " + raw + " 早于今天，已自动顺延为 " + shifted + "；如不合适请重新告诉我。";
                }
                s.setWeddingDate(raw);
                s.setDateFuzzy(true);
                return null;
            } catch (Exception e) {
                s.setWeddingDate(null);
                s.setDateFuzzy(null);
                return "婚期「" + raw + "」不是有效日期，请重新填写（例如 2027-05-20）。";
            }
        }
        s.setWeddingDate(null);
        s.setDateFuzzy(null);
        return "婚期「" + raw + "」不是有效日期，请重新填写（例如 2027-05-20）。";
    }

    // R-28:预算下限 5000。低于下限不采纳:有合法旧值则保留并说明当前值,无旧值则清空重问。
    private String validateBudget(AgentPlanSlots slots, AgentPlanSlots old) {
        BigDecimal budget = slots.getBudget();
        if (budget == null || budget.compareTo(MIN_BUDGET) >= 0) {
            return null;
        }
        String input = plain(budget);
        BigDecimal previous = old.getBudget();
        if (previous != null && previous.compareTo(MIN_BUDGET) >= 0) {
            slots.setBudget(previous);
            return "预算不能低于 5000 元，你输入的 " + input + " 未生效，当前仍为 " + plain(previous) + " 元；如需修改请重新输入。";
        }
        slots.setBudget(null);
        return "预算至少 5000 元，你输入的 " + input + " 未生效，请重新输入。";
    }

    // R-29:人数范围 1~2000(与订单口径一致)。非法值不采纳:有合法旧值则保留并说明,否则清空重问。
    private String validateGuestCount(AgentPlanSlots slots, AgentPlanSlots old) {
        Integer count = slots.getGuestCount();
        if (count == null || (count >= MIN_GUEST_COUNT && count <= MAX_GUEST_COUNT)) {
            return null;
        }
        Integer previous = old.getGuestCount();
        if (previous != null && previous >= MIN_GUEST_COUNT && previous <= MAX_GUEST_COUNT) {
            slots.setGuestCount(previous);
            return "人数需在 1~2000 之间，你输入的 " + count + " 人未生效，当前仍为 " + previous + " 人；如需修改请重新输入。";
        }
        slots.setGuestCount(null);
        return "人数需在 1~2000 之间，你输入的 " + count + " 人未生效，请重新输入。";
    }

    // 金额展示:去掉无意义的尾零(50000 而不是 5E+4,3000 而不是 3000.00)
    private String plain(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }

    // 风格处理：① 说“随便/先不定” → 记为“未指定”（不再追问）；
    //          ② 用户说“想要个性化/定制一点”且没点明风格 → 清空旧风格，重新问一次
    private void styleSkip(String message, AgentPlanSlots s) {
        boolean personalize = message.matches(".*(个性化|定制).*");
        boolean skip = message.matches(".*(随便|都行|都可以|先不定|没想好|不知道|跳过).*");
        boolean named = message.matches(".*(中式|西式|户外|森系|简约|复古|轻奢|花园|草坪|酒店).*");
        // 模型可能把“个性化/定制”当风格抽出来，但它不是风格 -> 清空，继续问风格
        String st = s.getStyle();
        if (st != null && !st.isBlank() && !named
                && (st.contains("个性化") || st.contains("定制") || st.contains("一点"))) {
            s.setStyle(null);
        }
        if (skip && s.getStyle() == null) {
            s.setStyle("未指定");
            return;
        }
        if (personalize && !named) {
            // 用户在说“要个性化”，但没点明风格 -> 保持待问
            s.setStyle(null);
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
        // 风格关键词：用于在候选里做偏好排序（命中不到就退回全量，不影响能出方案）
        List<String> styleKeywords = styleKeywords(slots.getStyle());
        List<WeddingService> allServices = serviceRepository.findAll().stream()
                .filter(s -> "APPROVED".equals(s.getAuditStatus()))
                .filter(s -> s.getShelfStatus() != null && s.getShelfStatus() == 1)
                .filter(s -> s.getPrice() != null)
                // R-01 助手侧可见性闸门:商家缺失/未过审/停用,其服务不进方案选品(与索引、推荐口径一致)
                .filter(s -> isMerchantInOperation(merchants.get(s.getMerchantId())))
                .filter(s -> cityKey.isBlank()
                        || (merchants.get(s.getMerchantId()).getCity() != null
                        && merchants.get(s.getMerchantId()).getCity().contains(cityKey)))
                .collect(Collectors.toList());
        // 风格只做“同类目内的偏好”：某个类目没有风格命中的服务时，仍用该类目的全量，
        // 否则森系会把摄影/婚纱/婚车整类筛没，方案只剩一两项

        BigDecimal budget = slots.getBudget() == null ? BigDecimal.ZERO : slots.getBudget();
        BigDecimal[] remaining = {budget};

        // 优先套餐(含策划),没有就场地;其余按类目各挑一个,分数高的优先
        List<String> plan = List.of("套餐", "场地", "摄影", "司仪", "婚纱", "婚车");
        for (String cat : plan) {
            if ("场地".equals(cat) && b.items.stream()
                    .anyMatch(i -> "套餐".equals(i.getCategory()))) {
                continue; // 套餐通常含场地,不重复选
            }
            List<WeddingService> inCat = allServices.stream()
                    .filter(s -> cat.equals(categories.get(s.getCategoryId()) == null
                            ? null : categories.get(s.getCategoryId()).getName()))
                    .filter(s -> s.getPrice().compareTo(remaining[0]) <= 0)
                    .collect(Collectors.toList());
            List<WeddingService> styledCat = inCat.stream()
                    .filter(x -> matchesStyle(x, styleKeywords))
                    .collect(Collectors.toList());
            List<WeddingService> pool = styledCat.isEmpty() ? inCat : styledCat;
            WeddingService pick = pool.stream()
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

    // 商家在营口径:存在 + 审核通过 + 账号启用(与索引/推荐/门户可见性一致)
    private boolean isMerchantInOperation(Merchant m) {
        return m != null && m.getAuditStatus() == AuditStatus.APPROVED
                && m.getStatus() != null && m.getStatus() == 1;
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

    // 风格 → 关键词（中式/西式/森系…对应服务名或描述里的词）
    private List<String> styleKeywords(String style) {
        if (style == null || style.isBlank() || "未指定".equals(style)) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        if (style.contains("中式")) {
            list.addAll(List.of("中式", "宴会厅", "红"));
        }
        if (style.contains("西式")) {
            list.addAll(List.of("西式", "轻奢", "宴会厅", "教堂"));
        }
        if (style.contains("森系") || style.contains("户外")) {
            list.addAll(List.of("森系", "户外", "草坪"));
        }
        if (style.contains("简约")) {
            list.addAll(List.of("简约", "轻奢", "小型"));
        }
        if (style.contains("复古")) {
            list.addAll(List.of("复古", "中式", "宴会厅"));
        }
        if (style.contains("轻奢") || style.contains("高端")) {
            list.addAll(List.of("轻奢", "西式", "定制", "高端"));
        }
        return list.stream().distinct().collect(Collectors.toList());
    }

    private boolean matchesStyle(WeddingService x, List<String> keywords) {
        String text = String.join(" ",
                x.getName() == null ? "" : x.getName(),
                x.getDescription() == null ? "" : x.getDescription(),
                x.getContent() == null ? "" : x.getContent());
        return keywords.stream().anyMatch(text::contains);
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
                .append(" · 风格：").append(nullSafe(s.getStyle()))
                .append(("未指定".equals(s.getStyle()) || s.getStyle() == null) ? "" : "（已按风格优先匹配）")
                .append("\n\n");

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
        // 模型抽取失败走兜底拷贝时,也要把"只到月份"的模糊婚期标记带上(R-27)
        s.setDateFuzzy(o.getDateFuzzy());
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
