package com.wedding.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wedding.dto.AgentChatRequest;
import com.wedding.dto.AgentPlanChatRequest;
import com.wedding.dto.AgentChatResponse;
import com.wedding.dto.AgentChunkHit;
import com.wedding.dto.AgentMemoryItem;
import com.wedding.dto.AgentCitation;
import com.wedding.dto.AgentTrace;
import com.wedding.dto.AgentUserProfile;
import com.wedding.entity.AgentConversation;
import com.wedding.entity.AgentMessage;
import com.wedding.exception.BusinessException;
import com.wedding.repository.AgentConversationRepository;
import com.wedding.repository.AgentMessageRepository;
import com.wedding.service.AgentChatService;
import com.wedding.service.AgentRetrievalService;
import com.wedding.service.AgentMemoryService;
import com.wedding.service.AgentTraceStore;
import com.wedding.service.StatsService;
import com.wedding.service.AgentPlanService;
import com.wedding.dto.AgentPlanChatResponse;
import com.wedding.enums.PlanStatus;
import com.wedding.repository.AgentPlanRepository;
import com.wedding.service.tool.AgentPlatformTools;
import com.wedding.service.tool.AgentAdminTools;
import com.wedding.service.tool.AgentShopTools;
import com.wedding.service.tool.ToolRecorder;
import com.wedding.repository.MerchantRepository;
import com.wedding.repository.DisputeEvidenceRepository;
import com.wedding.repository.DisputeRepository;
import com.wedding.repository.EvaluationRepository;
import com.wedding.repository.WeddingOrderRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.entity.Merchant;
import com.wedding.service.AgentUserProfileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// 厨师:助手对话。
//
// 流程:画像 → 会话 → 存用户消息 → 检索 → 组 prompt → 调模型 → 回填引用 → 存助手消息。
// 关键约束:引用编号由**服务端**按检索结果赋,模型只负责在正文里写 [1][2];
//          返回前还会把"模型写了但没检索到"的编号剔掉,防止编造来源。
// debug=true 时额外返回 trace(每步耗时、top20 候选与分数、prompt 全文、真实 token 用量、注入的画像)。
@Service
@Slf4j
public class AgentChatServiceImpl implements AgentChatService {

    private final AgentConversationRepository conversationRepository;
    private final AgentMessageRepository messageRepository;
    private final AgentRetrievalService retrievalService;
    private final AgentUserProfileService profileService;
    private final AgentMemoryService memoryService;
    private final AgentTraceStore traceStore;
    private final StatsService statsService;
    private final WeddingOrderRepository orderRepository;
    private final MerchantRepository merchantRepository;
    private final WeddingServiceRepository serviceRepository;
    private final EvaluationRepository evaluationRepository;
    private final DisputeRepository disputeRepository;
    private final DisputeEvidenceRepository disputeEvidenceRepository;
    private final AgentPlanService planService;
    private final AgentPlanRepository planRepository;
    private final ChatClient chatClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${spring.ai.openai.chat.options.model:deepseek-flash}")
    private String modelName;

    // 进 prompt 的片段数(4:够回答,又不会把 prompt 灌满) / 调试时展示的候选数
    private static final int CONTEXT_K = 4;
    private static final int TRACE_K = 20;
    private static final int HISTORY_LIMIT = 6;
    // 正文引用清理后为空时的兜底文案
    private static final String EMPTY_ANSWER_FALLBACK = "我暂时没想到合适的回答，可以换个问法，或者直接咨询商家。";

    // 三个角色共用的事实纪律,再叠加各自的视角
    private static final String COMMON = """
            你是婚庆平台「缘集」里的助手「小缘」，语气自然、简洁，不说套话。
            规则：
            1. 只能依据【资料】回答；资料里没有的，直接说“平台资料里没有这条，建议咨询客服或管理员”，不要猜。
            2. 引用资料时在句末标 [1][2]，编号必须来自【资料】里给的编号，不要自己编号。
            3. 涉及价格、档期、退款、裁决时，只陈述资料里的内容，不要承诺一定能退/一定能约。
            4. 不透露用户隐私，不展示他人的手机号、真实姓名。
            5. 【用户画像】说明当前是谁在问，按画像里的身份回答，不要把人设搞错。
            回答用中文，控制在 200 字以内，必要时分点。
            """;

    private static final String USER_VIEW = """
            当前提问者是普通用户（买家）。你要帮他挑服务、解释规则、安排婚礼。
            问“帮我找服务”时，先确认预算、城市、婚期、宾客人数里的关键项，再给 2~3 个具体建议。
            """;

    private static final String MERCHANT_VIEW = """
            当前提问者是商家（经营者）。你要帮他从经营角度解决问题：店铺经营、服务上架、档期、评价回复、订单履约。
问自己店的经营数据时调用 getMyShopStats（period 同上）；问评价回复时先 getRecentReviews 看原文，再写回复草稿（不要让用户自己复制）；问今天要处理什么时 getPendingOrders；问为什么没曝光/服务状态时 getMyServices。所有工具只返回他这家店。
            不要把他当买家推荐下单；涉及他自己店铺的数据，先说明“以商家端页面为准”。
            """;

    private static final String ADMIN_VIEW = """
            当前提问者是平台管理员（治理者）。你要帮他看平台数据、梳理争议材料、说明规则口径。
问某个争议的材料时,先调用 getDisputeBrief(disputeId) 拿到事实材料与缺口,再按材料归纳;裁决由他做,你只列事实与规则。
问数据时先调用 getPlatformStats（可传 period：today / this_week / last_week / this_month / all），按工具返回的真实数字回答，不要编。
            只给分析和草稿，不代替他做裁决、处罚、封禁等写操作；这类动作必须由他在管理端点确认。
            """;

    public AgentChatServiceImpl(AgentConversationRepository conversationRepository,
                                AgentMessageRepository messageRepository,
                                AgentRetrievalService retrievalService,
                                AgentUserProfileService profileService,
                                AgentMemoryService memoryService,
                                AgentTraceStore traceStore,
                                StatsService statsService,
                                WeddingOrderRepository orderRepository,
                                MerchantRepository merchantRepository,
                                WeddingServiceRepository serviceRepository,
                                EvaluationRepository evaluationRepository,
                                DisputeRepository disputeRepository,
                                DisputeEvidenceRepository disputeEvidenceRepository,
                                AgentPlanService planService,
                                AgentPlanRepository planRepository,
                                ChatClient.Builder chatClientBuilder) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.retrievalService = retrievalService;
        this.profileService = profileService;
        this.memoryService = memoryService;
        this.traceStore = traceStore;
        this.statsService = statsService;
        this.orderRepository = orderRepository;
        this.merchantRepository = merchantRepository;
        this.serviceRepository = serviceRepository;
        this.evaluationRepository = evaluationRepository;
        this.disputeRepository = disputeRepository;
        this.disputeEvidenceRepository = disputeEvidenceRepository;
        this.planService = planService;
        this.planRepository = planRepository;
        this.chatClient = chatClientBuilder.build();
    }

    @Override
    @Transactional
    public AgentChatResponse chat(Long userId, String role, AgentChatRequest request) {
        if (request == null || request.getMessage() == null || request.getMessage().isBlank()) {
            throw new BusinessException("请先输入问题");
        }
        String question = request.getMessage().trim();
        // R-36:按 code point 计字数,emoji 等代理对按 1 个字算(与 plan/chat 口径一致)
        if (question.codePointCount(0, question.length()) > 500) {
            throw new BusinessException("问题太长了，请控制在 500 字以内");
        }

        boolean debug = Boolean.TRUE.equals(request.getDebug());
        // 缺省开启个性化;显式传 false 就是"这次不要用我的画像"
        boolean personalize = !Boolean.FALSE.equals(request.getPersonalize());
        AgentTrace trace = debug ? new AgentTrace() : null;

        // 方案意图:用户说“帮我设计/策划婚礼”或(已有草稿时)说“个性化/换风格/改预算”,直接进引导式方案,
        // 而不是走 RAG 回答“平台没有定制条目”
        if ("USER".equals(role) && (isPlanIntent(question) || (hasDraftPlan(userId) && isPlanModify(question)))) {
            long tp = System.currentTimeMillis();
            AgentPlanChatRequest req = new AgentPlanChatRequest();
            req.setMessage(question);
            // 已有“出过方案”的草稿且这次是重新“设计婚礼” -> 开新的；否则沿用当前草稿(改口)
            boolean finished = planRepository
                    .findFirstByUserIdAndStatusOrderByUpdatedAtDesc(userId, PlanStatus.DRAFT)
                    .map(x -> x.getItems() != null && !x.getItems().isBlank())
                    .orElse(false);
            req.setRestart(isPlanIntent(question) && finished);
            AgentPlanChatResponse pr = planService.chat(userId, req);
            AgentChatResponse resp = new AgentChatResponse();
            String baseAnswer = pr.isDone() ? pr.getPlan().getText() : pr.getQuestion();
            // R-22/R-27~R-29:方案轮次的修正提示(日期顺延/预算人数未采纳)拼在追问或方案正文前,
            // 走 /chat 方案路由时同样要让用户看到;citations 恒为空
            String notice = pr.getNotice();
            resp.setAnswer(notice == null || notice.isBlank() ? baseAnswer : notice + "\n\n" + baseAnswer);
            resp.setCitations(List.of());
            resp.setPlan(pr);
            if (debug) {
                AgentTrace t = new AgentTrace();
                addStep(t, "方案", tp, pr.isDone() ? "槽位齐，出方案（version "
                        + (pr.getPlan() == null ? "-" : pr.getPlan().getVersion()) + "）"
                        : "缺 " + String.join("/", pr.getMissing()) + "，追问");
                resp.setTrace(t);
            }
            return resp;
        }

        // ① 会话(先定会话,才能把"当前会话"从记忆里排除)
        long t0 = System.currentTimeMillis();
        AgentConversation conversation = resolveConversation(userId, role, request.getConversationId(), question);
        addStep(trace, "会话", t0, "conversationId=" + conversation.getId()
                + (request.getConversationId() == null ? "（新建）" : "（续聊）"));

        // ② 画像:身份、城市、订单/收藏/浏览偏好(脱敏)
        long t0b = System.currentTimeMillis();
        AgentUserProfile profile = personalize ? profileService.profile(userId) : null;
        addStep(trace, "用户画像", t0b, personalize ? profile.getText() : "本次已关闭个性化");

        // ③ 跨会话记忆:给最多 1 个"过期"的旧会话补摘要,再取最近 3 条
        long t0c = System.currentTimeMillis();
        List<AgentMemoryItem> memories = List.of();
        if (personalize) {
            try {
                memoryService.refreshStale(userId, conversation.getId(), 1);
                memories = memoryService.recent(userId, conversation.getId(), 3);
            } catch (Exception e) {
                log.warn("跨会话记忆读取失败: userId={}, {}", userId, e.getMessage());
            }
        }
        addStep(trace, "跨会话记忆", t0c, memories.isEmpty() ? "0 条摘要"
                : memories.size() + " 条：" + memories.stream()
                    .map(m -> m.getTitle() + "…").collect(Collectors.joining("、")));
        if (trace != null) {
            trace.setMemory(memories.stream()
                    .map(m -> "《" + m.getTitle() + "》" + m.getSummary())
                    .collect(Collectors.toList()));
        }

        // ②b 平台/经营数据:管理员问数据、商家问经营时,直接把统计注入(否则助手只会说"资料里没有")
        long t0d = System.currentTimeMillis();
        // 数据快照只作降级用（模型调用工具失败时再注入），正常情况下由模型自己调工具
        String dataContext = isDataQuestion(question) ? dataContext(role, userId) : null;

        AgentMessage userMessage = saveMessage(conversation.getId(), "user", question, null);

        // ③ 检索:取 TRACE_K 个候选,前 CONTEXT_K 个进 prompt
        long t2 = System.currentTimeMillis();
        List<AgentRetrievalService.ScoredChunk> candidates = retrievalService.searchScored(question, TRACE_K);
        List<AgentRetrievalService.ScoredChunk> used = candidates.subList(0, Math.min(CONTEXT_K, candidates.size()));
        final List<AgentCitation> citations = new ArrayList<>();
        for (int i = 0; i < used.size(); i++) {
            citations.add(toCitation(used.get(i).chunk(), i + 1));
        }
        addStep(trace, "检索", t2, candidates.isEmpty() ? "0 条候选"
                : candidates.size() + " 条候选，进 prompt " + used.size() + " 条");
        if (trace != null) {
            trace.setChunks(candidates.stream().map(h -> toHit(h, citations)).collect(Collectors.toList()));
            trace.setUserProfile(personalize ? profile.getText() : "（已关闭）");
            trace.setModel(modelName);
        }

        String context = used.isEmpty()
                ? "（本次没有检索到相关资料）"
                : used.stream()
                    .map(h -> "[" + indexOf(citations, h).getIndex() + "]（" + typeLabel(h.chunk().getSourceType()) + "）"
                            + snippet(h.chunk().getContent(), 200))
                    .collect(Collectors.joining("\n"));

        // ④ 组装 prompt:画像(可选) + 历史 + 资料 + 问题
        long t3 = System.currentTimeMillis();
        // 排除刚保存的这条：否则【对话历史】最后一行就是【用户问题】，重复占 token
        String history = recentHistory(conversation.getId(), HISTORY_LIMIT, userMessage.getId());
        String memoryText = memories.isEmpty() ? "（无）"
                : memories.stream().map(m -> "《" + m.getTitle() + "》" + m.getSummary())
                    .collect(Collectors.joining("\n"));
        String prompt = "【用户画像】\n" + (personalize ? profile.getText() : "（本次已关闭个性化）")
                + "\n\n【既往对话摘要】\n" + memoryText
                + "\n\n【对话历史】\n" + (history.isBlank() ? "（无）" : history)
                + "\n\n【资料】\n" + context
                + "\n\n【用户问题】\n" + question;
        if (trace != null) {
            trace.setPromptChars(prompt.length());
            trace.setPrompt(prompt.length() > 6000 ? prompt.substring(0, 6000) + "…（已截断）" : prompt);
        }
        addStep(trace, "组装 prompt", t3, prompt.length() + " 字（画像 "
                + (personalize ? profile.getText().length() : 0) + " + 记忆 " + memoryText.length()
                + " + 历史 " + history.length() + " + 资料 " + context.length() + "）");

        // ⑤ 模型:管理员/商家挂只读数据工具,由模型自己决定调不调、传什么时间范围
        long t4 = System.currentTimeMillis();
        ToolRecorder recorder = new ToolRecorder();
        List<Object> tools = new ArrayList<>();
        if ("ADMIN".equals(role)) {
            tools.add(new AgentPlatformTools(statsService, orderRepository, recorder));
            tools.add(new AgentAdminTools(disputeRepository, disputeEvidenceRepository, orderRepository,
                    serviceRepository, evaluationRepository, recorder));
        } else if ("MERCHANT".equals(role)) {
            // 商家工具只挂本店的;身份由服务端注入,模型没有参数可以指定别家
            Long merchantId = merchantRepository.findByUserId(userId).map(Merchant::getId).orElse(null);
            if (merchantId != null) {
                tools.add(new AgentShopTools(statsService, orderRepository, serviceRepository,
                        evaluationRepository, recorder, userId, merchantId));
            }
        }
        String answer;
        Usage usage = null;
        try {
            var spec = chatClient.prompt().system(systemPrompt(role)).user(prompt);
            if (!tools.isEmpty()) {
                spec = spec.tools(tools.toArray());
            }
            ChatResponse response = spec.call().chatResponse();
            answer = response == null || response.getResult() == null ? null
                    : response.getResult().getOutput().getText();
            usage = response == null || response.getMetadata() == null ? null : response.getMetadata().getUsage();
        } catch (Exception e) {
            log.error("助手调用失败: userId={}, question={}", userId, question, e);
            // 降级:数据类问题在"工具不可用"时，退回把快照塞进 prompt 再试一次
            if (isDataQuestion(question) && dataContext != null) {
                try {
                    String fallbackPrompt = prompt + "\n\n【平台数据】\n" + dataContext;
                    ChatResponse retry = chatClient.prompt().system(systemPrompt(role)).user(fallbackPrompt)
                            .call().chatResponse();
                    answer = retry == null || retry.getResult() == null ? null
                            : retry.getResult().getOutput().getText();
                    usage = retry == null || retry.getMetadata() == null ? null : retry.getMetadata().getUsage();
                    addStep(trace, "工具降级", t4, "工具调用失败，改用数据快照注入：" + rootMessage(e));
                } catch (Exception e2) {
                    if (trace != null) {
                        addStep(trace, "模型", t4, "失败：" + e.getClass().getSimpleName() + " - " + rootMessage(e));
                        throw new BusinessException("助手暂时不可用（" + rootMessage(e) + "）");
                    }
                    throw new BusinessException("助手暂时不可用，请稍后再试");
                }
            } else {
                if (trace != null) {
                    addStep(trace, "模型", t4, "失败：" + e.getClass().getSimpleName() + " - " + rootMessage(e));
                    throw new BusinessException("助手暂时不可用（" + rootMessage(e) + "）");
                }
                throw new BusinessException("助手暂时不可用，请稍后再试");
            }
        }
        if (answer == null || answer.isBlank()) {
            answer = EMPTY_ANSWER_FALLBACK;
        }
        answer = answer.trim();
        addStep(trace, "模型", t4, modelName + "，回答 " + answer.length() + " 字"
                + (usage != null ? "，token " + usage.getTotalTokens() : ""));
        if (trace != null && !recorder.getCalls().isEmpty()) {
            trace.setTools(recorder.getCalls().stream().map(c -> {
                AgentTrace.ToolCall tc = new AgentTrace.ToolCall();
                tc.setName(c.getName());
                tc.setArgs(c.getArgs());
                tc.setDigest(c.getDigest());
                tc.setMs(c.getMs());
                tc.setSuccess(c.isSuccess());
                return tc;
            }).collect(Collectors.toList()));
            long toolMs = recorder.getCalls().stream().mapToLong(ToolRecorder.Call::getMs).sum();
            addStep(trace, "工具调用", t4,
                    recorder.getCalls().size() + " 次（" + recorder.getCalls().stream()
                            .map(c -> c.getName() + " " + c.getArgs()).collect(Collectors.joining("、"))
                            + "），合计 " + toolMs + "ms");
        }
        if (trace != null && usage != null) {
            trace.setPromptTokens(usage.getPromptTokens());
            trace.setCompletionTokens(usage.getCompletionTokens());
            trace.setTotalTokens(usage.getTotalTokens());
        }

        // ⑥ 引用回填 + 落库
        long t5 = System.currentTimeMillis();
        // R-23/R-35:扫描正文 [n] -> 按检索结果原编号校验 -> 同源去重 -> 按首次出现顺序重编号 1..k 并改写正文;
        // 越界/无效编号从正文删除;正文无有效引用时 citations 为空。落库与响应共用这一份最终结果。
        CitationBackfill backfill = backfillCitations(answer, citations);
        answer = backfill.answer();
        List<AgentCitation> usedCitations = backfill.citations();
        AgentMessage assistantMessage = saveMessage(conversation.getId(), "assistant", answer, toJson(usedCitations));
        conversation.setUpdatedAt(java.time.LocalDateTime.now());
        conversationRepository.save(conversation);
        addStep(trace, "落库", t5, "消息 + 引用已保存（messageId=" + assistantMessage.getId() + "）");

        // 轨迹持久化:即使 debug=false 也落一行(只有 debug 时才存完整 trace_json)
        traceStore.save(userId, conversation.getId(), assistantMessage.getId(), question, answer,
                trace, System.currentTimeMillis() - t0, true);

        AgentChatResponse resp = new AgentChatResponse();
        resp.setConversationId(conversation.getId());
        resp.setAnswer(answer);
        resp.setCitations(usedCitations);
        resp.setTrace(trace);
        return resp;
    }

    // 按角色换视角,事实纪律共用
    private String systemPrompt(String role) {
        String view = switch (role == null ? "" : role) {
            case "MERCHANT" -> MERCHANT_VIEW;
            case "ADMIN" -> ADMIN_VIEW;
            default -> USER_VIEW;
        };
        return COMMON + "\n" + view;
    }

    // “帮我设计/策划婚礼”类意图
    private boolean isPlanIntent(String q) {
        if (q == null) {
            return false;
        }
        return q.matches(".*(设计|策划|规划|安排|出个?方案|做个?方案).{0,6}(婚礼|备婚|婚庆).*")
                || q.matches(".*(婚礼|备婚|婚庆).{0,6}(设计|策划|规划|方案).*")
                || q.matches(".*婚礼方案.*");
    }

    // R-22:显式改口 —— 出现"改成/换成/调整/重来…"才算继续改方案,
    // 不能因为句子里出现"预算/人数/婚期/风格/方案"等任一槽位词就劫持普通对话
    private static final Pattern PLAN_MODIFY_EXPLICIT = Pattern.compile(
            "改成|改为|换成|换为|调整|重来|重新设计|重新安排|改一下|换个|换一个|重做|再来一版|"
                    + "预算改|人数改|婚期改|风格改|改预算|改人数|改婚期|改风格|改城市|换风格|换预算|换城市|改到|换到|改个");

    // 咨询/检索语气:出现这些词说明用户在问规则或找服务,不应被方案路由劫持
    private static final Pattern PLAN_CONSULT = Pattern.compile(
            "推荐|有什么|有哪些|怎么|如何|多少钱|多少|价格|报价|收费|费用|找|查|哪家|吗|？|\\?|"
                    + "什么|哪个|哪些|有没有|可以|能否|是否|能不能|帮我|请问|一下|介绍|是什么|区别|流程|规则|政策|攻略|咨询");

    // 槽位相关词:预算/人数/婚期/风格/主题/城市 + "数字+单位"写法(20桌/5万/100人/明年五月…)
    private static final Pattern PLAN_SLOT_WORD = Pattern.compile(
            "预算|人数|婚期|风格|主题|城市|桌数|"
                    + "\\d+\\s*(?:万|桌|人|位|月|号|日|元|块)|"
                    + "[一二两三四五六七八九十百千]+(?:万|桌|人|位|月|号|日)|"
                    + "明年|今年|后年|中式|西式|森系|户外|简约|复古|轻奢|草坪|花园");

    // "整句很短"的口径(按 code point 计,避免 emoji 误判)
    private static final int PLAN_MODIFY_SHORT_MAX = 30;

    // 已有草稿时,继续改方案的说法(R-22 收紧):
    //  ① 显式改口:出现 改成/改为/换成/调整/重来/重新设计… 等;
    //  ② 短句且只谈槽位:≤30 字、含槽位词、且不含"推荐/怎么/多少钱/找/吗/？"等咨询词。
    // 这样"预算2万以内，厦门，20桌，推荐服务"会因为含"推荐"走 RAG,
    // 而"预算改成2万""中式风格""换成森系"仍进入方案改口。
    private boolean isPlanModify(String q) {
        if (q == null) {
            return false;
        }
        String t = q.trim();
        if (t.isEmpty()) {
            return false;
        }
        if (PLAN_MODIFY_EXPLICIT.matcher(t).find()) {
            return true;
        }
        if (t.codePointCount(0, t.length()) > PLAN_MODIFY_SHORT_MAX) {
            return false;
        }
        if (PLAN_CONSULT.matcher(t).find()) {
            return false;
        }
        return PLAN_SLOT_WORD.matcher(t).find();
    }

    private boolean hasDraftPlan(Long userId) {
        return planRepository.findFirstByUserIdAndStatusOrderByUpdatedAtDesc(userId, PlanStatus.DRAFT).isPresent();
    }

    // 数据类问题才注入统计,避免每句话都塞几百 token
    private boolean isDataQuestion(String q) {
        if (q == null) {
            return false;
        }
        return q.matches(".*(数据|统计|看板|报表|订单量|成交额|成交|GMV|营收|收入|商家数|用户数|服务数|趋势|这周|上周|本周|本月|最近几天|多少单).*");
    }

    // 管理员看平台、商家看自己店;格式化成一屏能读完的文本
    private String dataContext(String role, Long userId) {
        try {
            if ("ADMIN".equals(role)) {
                return formatPlatform(statsService.platformStats());
            }
            if ("MERCHANT".equals(role)) {
                return formatMerchant(statsService.merchantStats(userId));
            }
        } catch (Exception e) {
            log.warn("统计注入失败: role={}, userId={}, {}", role, userId, e.getMessage());
        }
        return null;
    }

    private String formatPlatform(java.util.Map<String, Object> st) {
        StringBuilder sb = new StringBuilder();
        sb.append("用户 ").append(st.get("userCount"))
                .append(" · 商家 ").append(st.get("merchantCount"))
                .append("（待审 ").append(st.get("pendingMerchantCount")).append("）")
                .append(" · 服务 ").append(st.get("serviceCount"))
                .append(" · 订单 ").append(st.get("orderCount"))
                .append(" · 成交额 ¥").append(st.get("totalAmount"));
        Object dist = st.get("orderStatusDistribution");
        if (dist instanceof java.util.Map<?, ?> m) {
            sb.append("\n订单状态：");
            m.forEach((k, v) -> sb.append(statusText(String.valueOf(k))).append(" ").append(v).append(" / "));
        }
        Object topS = st.get("topServices");
        if (topS instanceof java.util.List<?> list && !list.isEmpty()) {
            sb.append("\n热门服务：");
            list.stream().limit(3).forEach(o -> {
                java.util.Map<?, ?> mm = toMap(o);
                sb.append(field(o, "name")).append("（").append(field(o, "salesCount")).append("）· ");
            });
        }
        Object topM = st.get("topMerchants");
        if (topM instanceof java.util.List<?> list && !list.isEmpty()) {
            sb.append("\n热门商家：");
            list.stream().limit(3).forEach(o -> {
                java.util.Map<?, ?> mm = toMap(o);
                sb.append(field(o, "shopName")).append("（").append(field(o, "orderCount")).append(" 单）· ");
            });
        }
        return sb.toString();
    }

    private java.util.Map<?, ?> toMap(Object o) {
        if (o instanceof java.util.Map<?, ?> m) {
            return m;
        }
        try {
            return objectMapper.convertValue(o, java.util.Map.class);
        } catch (Exception e) {
            return java.util.Map.of();
        }
    }

    // 从实体、Map 或 DTO 里取字段：Map 直接取，其余走 getter，最后兜底 JsonNode
    private String field(Object o, String key) {
        if (o == null) {
            return "—";
        }
        if (o instanceof java.util.Map<?, ?> m) {
            Object v = m.get(key);
            return v == null ? "—" : String.valueOf(v);
        }
        try {
            String getter = "get" + Character.toUpperCase(key.charAt(0)) + key.substring(1);
            Object v = o.getClass().getMethod(getter).invoke(o);
            return v == null ? "—" : String.valueOf(v);
        } catch (Exception ignored) {
            // 没有 getter 再试 Jackson
        }
        try {
            com.fasterxml.jackson.databind.JsonNode n = objectMapper.valueToTree(o);
            com.fasterxml.jackson.databind.JsonNode v = n.get(key);
            return v == null || v.isNull() ? "—" : v.asText();
        } catch (Exception e) {
            return "—";
        }
    }

    private String formatMerchant(java.util.Map<String, Object> st) {
        return "本店服务 " + st.get("serviceCount") + "（在架 " + st.get("onShelfCount") + "）"
                + " · 浏览量 " + st.get("viewCount")
                + " · 订单 " + st.get("orderCount") + "（待接 " + st.get("pendingOrderCount")
                + " / 完成 " + st.get("completedOrderCount") + "）"
                + " · 成交额 ¥" + st.get("totalAmount")
                + " · 评价 " + st.get("evaluationCount") + "（均分 " + st.get("averageScore") + "）";
    }

    private String statusText(String s) {
        return switch (s) {
            case "PENDING" -> "待审核";
            case "CONFIRMED" -> "已确认";
            case "IN_PROGRESS" -> "履约中";
            case "COMPLETED" -> "已完成";
            case "CANCELLED" -> "已取消";
            default -> s;
        };
    }

    private String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String m = t.getMessage();
        return m == null ? t.getClass().getSimpleName() : (m.length() > 120 ? m.substring(0, 120) : m);
    }

    private void addStep(AgentTrace trace, String name, long since, String detail) {
        if (trace != null) {
            trace.getSteps().add(new AgentTrace.Step(name, System.currentTimeMillis() - since, detail));
        }
    }

    private AgentCitation toCitation(com.wedding.entity.AgentChunk c, int index) {
        AgentCitation cite = new AgentCitation();
        cite.setIndex(index);
        cite.setChunkId(c.getId());
        cite.setSourceType(c.getSourceType());
        cite.setSourceId(c.getSourceId());
        cite.setSourceField(c.getSourceField());
        cite.setTitle(c.getSnapshotTitle());
        cite.setSnippet(snippet(c.getContent(), 120));
        return cite;
    }

    private AgentChunkHit toHit(AgentRetrievalService.ScoredChunk h, List<AgentCitation> citations) {
        AgentChunkHit hit = new AgentChunkHit();
        AgentCitation cite = indexOf(citations, h);
        hit.setIndex(cite == null ? null : cite.getIndex());
        hit.setUsed(cite != null);
        hit.setChunkId(h.chunk().getId());
        hit.setSourceType(h.chunk().getSourceType());
        hit.setSourceId(h.chunk().getSourceId());
        hit.setSourceField(h.chunk().getSourceField());
        hit.setTitle(h.chunk().getSnapshotTitle());
        hit.setScore(Math.round(h.score() * 100) / 100.0);
        hit.setSnippet(snippet(h.chunk().getContent(), 80));
        return hit;
    }

    private AgentCitation indexOf(List<AgentCitation> citations, AgentRetrievalService.ScoredChunk h) {
        for (AgentCitation c : citations) {
            if (c.getChunkId().equals(h.chunk().getId())) {
                return c;
            }
        }
        return null;
    }

    private String snippet(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() > max ? text.substring(0, max) + "…" : text;
    }

    private AgentConversation resolveConversation(Long userId, String role, Long id, String question) {
        if (id != null) {
            return conversationRepository.findByIdAndUserId(id, userId)
                    .orElseThrow(() -> new BusinessException("会话不存在或不属于你"));
        }
        AgentConversation c = new AgentConversation();
        c.setUserId(userId);
        c.setRoleScope(role == null ? "USER" : role);
        c.setTitle(question.length() > 20 ? question.substring(0, 20) : question);
        return conversationRepository.save(c);
    }

    private AgentMessage saveMessage(Long conversationId, String role, String content, String citations) {
        AgentMessage m = new AgentMessage();
        m.setConversationId(conversationId);
        m.setRole(role);
        m.setContent(content);
        m.setCitations(citations);
        m.setTokens(Math.max(1, content.length() / 2));
        return messageRepository.save(m);
    }

    private String recentHistory(Long conversationId, int limit, Long excludeId) {
        List<AgentMessage> all = messageRepository.findByConversationIdOrderByIdAsc(conversationId).stream()
                .filter(m -> excludeId == null || !excludeId.equals(m.getId()))
                .collect(Collectors.toList());
        int from = Math.max(0, all.size() - limit);
        List<AgentMessage> recent = all.subList(from, all.size());
        return recent.stream()
                .map(m -> ("user".equals(m.getRole()) ? "用户：" : "小缘：")
                        + m.getContent().replace("\n", " "))
                .collect(Collectors.joining("\n"));
    }

    private static final Pattern CITE = Pattern.compile("\\[(\\d+)]");

    // 引用回填的最终结果:改写后的正文 + 与正文编号一一对应的引用列表
    record CitationBackfill(String answer, List<AgentCitation> citations) {
    }

    // R-23 + R-35:引用回填/正文清理。
    // 步骤:① 顺序扫描正文里的 [n];② 只认能在 all(检索前 K 条,编号 1..K)里按原编号对上的;
    //      ③ 同一来源(sourceType#sourceId)只保留一条,同源后续标记指回已有的新编号;
    //      ④ 按首次出现顺序把保留的引用重编号为 1..k,并把正文里的标记同步改写;
    //      ⑤ 对不上/越界的编号(如 [9])直接从正文删除;正文没有任何有效引用时 citations 为空,不再回退前 3 条。
    // 落库 t_agent_message.citations 与响应 resp.citations 都使用这里返回的同一份列表。
    CitationBackfill backfillCitations(String answer, List<AgentCitation> all) {
        Map<Integer, AgentCitation> byIndex = new LinkedHashMap<>();
        for (AgentCitation c : all) {
            if (c.getIndex() != null) {
                byIndex.put(c.getIndex(), c);
            }
        }
        Map<String, Integer> sourceToNewIndex = new LinkedHashMap<>();
        List<AgentCitation> kept = new ArrayList<>();
        Matcher m = CITE.matcher(answer == null ? "" : answer);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int oldIndex;
            try {
                oldIndex = Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                m.appendReplacement(sb, "");
                continue;
            }
            AgentCitation hit = byIndex.get(oldIndex);
            if (hit == null) {
                // 未检索到的编号:删除标记,避免正文留下裸 [9] 或编造来源
                m.appendReplacement(sb, "");
                continue;
            }
            String sourceKey = hit.getSourceType() + "#" + hit.getSourceId();
            Integer newIndex = sourceToNewIndex.get(sourceKey);
            if (newIndex == null) {
                newIndex = kept.size() + 1;
                sourceToNewIndex.put(sourceKey, newIndex);
                kept.add(copyWithIndex(hit, newIndex));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement("[" + newIndex + "]"));
        }
        m.appendTail(sb);
        String cleaned = sb.toString().trim();
        if (cleaned.isEmpty()) {
            cleaned = EMPTY_ANSWER_FALLBACK;
        }
        return new CitationBackfill(cleaned, kept);
    }

    private AgentCitation copyWithIndex(AgentCitation src, int index) {
        AgentCitation c = new AgentCitation();
        c.setIndex(index);
        c.setChunkId(src.getChunkId());
        c.setSourceType(src.getSourceType());
        c.setSourceId(src.getSourceId());
        c.setSourceField(src.getSourceField());
        c.setSnippet(src.getSnippet());
        c.setTitle(src.getTitle());
        return c;
    }

    private String typeLabel(String type) {
        return switch (type == null ? "" : type) {
            case "SERVICE" -> "服务";
            case "EVALUATION" -> "评价";
            case "KB" -> "规则";
            case "ARTICLE" -> "资讯";
            default -> "资料";
        };
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return "[]";
        }
    }
}
