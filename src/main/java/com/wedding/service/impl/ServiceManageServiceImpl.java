package com.wedding.service.impl;

import com.wedding.common.PageUtils;
import com.wedding.dto.CaseCreateRequest;
import com.wedding.dto.ScheduleSettingRequest;
import com.wedding.dto.ServicePublishRequest;
import com.wedding.entity.Category;
import com.wedding.entity.Merchant;
import com.wedding.entity.Penalty;
import com.wedding.entity.ServiceCase;
import com.wedding.entity.ServiceSchedule;
import com.wedding.entity.WeddingService;
import com.wedding.enums.PenaltyType;
import com.wedding.exception.BusinessException;
import com.wedding.repository.CategoryRepository;
import com.wedding.repository.MerchantRepository;
import com.wedding.repository.PenaltyRepository;
import com.wedding.repository.ServiceCaseRepository;
import com.wedding.repository.ServiceScheduleRepository;
import com.wedding.repository.WeddingServiceRepository;
import com.wedding.service.MerchantService;
import com.wedding.service.ServiceManageService;

import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// 厨师:商家服务管理(发布 / 编辑 / 上下架 / 档期 / 案例 / 审核)。
@Service
@RequiredArgsConstructor
public class ServiceManageServiceImpl implements ServiceManageService {

    // 时段白名单:前端下拉固定这四项,后端再兜一层,脏值不入库
    private static final java.util.Set<String> SLOTS = java.util.Set.of("整天", "上午", "下午", "晚间");

    // 服务价格上限:与 t_service.price DECIMAL(10,2) 对齐(整数 8 位 + 小数 2 位)
    private static final BigDecimal MAX_PRICE = new BigDecimal("99999999.99");

    private final WeddingServiceRepository weddingServiceRepository;
    private final ServiceScheduleRepository serviceScheduleRepository;
    private final ServiceCaseRepository serviceCaseRepository;
    private final MerchantRepository merchantRepository;
    private final CategoryRepository categoryRepository;
    private final MerchantService merchantService;
    private final PenaltyRepository penaltyRepository;

    // 【商家端】发布服务:先解析"我是哪个商家",再建服务入库。
    //
    // ★ merchantId 由后端从当前用户解析,不信前端传的值。
    // 新服务一律 auditStatus = PENDING、shelfStatus = 0,等管理员审核后才可能上架。
    @Transactional
    @Override
    public WeddingService publish(Long userId, ServicePublishRequest request) {
        // 1. 解析"我是哪个商家"(★ 后端解析,不信前端)

        Merchant shop = merchantService.getMyShop(userId);

        // 1.5 入参校验:与 editService 共用同一套规则,全部在写库前拦下,不产生记录(R-07 / R-08)
        validateServiceRequest(request);

        // 2. 建服务
        WeddingService s = new WeddingService();
        s.setMerchantId(shop.getId());          // ★ 后端解析
        s.setCategoryId(request.getCategoryId());
        s.setName(request.getName().trim());
        s.setCoverUrl(request.getCoverUrl());
        s.setDescription(request.getDescription());
        s.setContent(request.getContent());
        s.setPrice(request.getPrice());
        s.setUnit(normalizeUnit(request.getUnit()));
        s.setAuditStatus("PENDING");            // 等管理员审核
        s.setShelfStatus(0);                    // 默认下架
        s.setViewCount(0);
        s.setSalesCount(0);
        s.setScore(BigDecimal.ZERO);
        return weddingServiceRepository.save(s);
    }

    // 【商家端】上架 / 下架:★ 先做归属校验,非本店服务直接拒绝。
    @Transactional
    @Override
    public WeddingService toggleShelf(Long userId, Long serviceId, Integer shelfStatus){
        Merchant shop = merchantService.getMyShop(userId);                    // 我是哪个商家
        WeddingService s = weddingServiceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        if (!s.getMerchantId().equals(shop.getId())) {                        // ★ 归属校验
            throw new BusinessException("无权操作其他店铺的服务");
        }
        // ★ 枚举校验(R-06):与管理端 adminToggleShelf 一致,只认 0/1,脏值不能落库
        if (shelfStatus == null || (shelfStatus != 0 && shelfStatus != 1)) {
            throw new BusinessException("上下架状态只能是 0 或 1");
        }
        // ★ 审核闸门(R-01):只有审核通过的服务才能上架,否则等于绕过内容审核;下架随时允许
        if (shelfStatus == 1 && !"APPROVED".equals(s.getAuditStatus())) {
            throw new BusinessException("只有审核通过的服务才能上架");
        }
        // ★ 上架前卡一道:存在生效中的 SERVICE_OFF 罚单,说明是被平台下架的,商家不能自己再顶上来
        if (shelfStatus == 1 && hasActiveServiceOff(serviceId)) {
            // 文案与管理端 adminToggleShelf 一字不差:同一个拦截理由,不该换个入口就说另一套话
            throw new BusinessException("该服务已被平台下架（处罚中），请先解除处罚再上架");
        }
        s.setShelfStatus(shelfStatus);                                        // 1 上架 / 0 下架
        return weddingServiceRepository.save(s);
    };  // 商家上下架

    // 该服务名下是否还有生效中的 SERVICE_OFF 罚单(下架处罚)
    private boolean hasActiveServiceOff(Long serviceId) {
        Specification<Penalty> spec = (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            conditions.add(cb.equal(root.get("penaltyType"), PenaltyType.SERVICE_OFF));
            conditions.add(cb.equal(root.get("targetId"), serviceId));
            conditions.add(cb.equal(root.get("status"), 1));
            return cb.and(conditions.toArray(new Predicate[0]));
        };
        return !penaltyRepository.findAll(spec).isEmpty();
    }

    // 【管理端】审核服务:★ 只能审核 PENDING 的,已审核过的拒绝。
    @Transactional
    @Override
    public WeddingService auditService(Long adminId, Long serviceId, Boolean approved){
        WeddingService s = weddingServiceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        // ★ 前置校验:只能审核待审核的
        if (!"PENDING".equals(s.getAuditStatus())) {
            throw new BusinessException("该服务已审核过");
        }
        s.setAuditStatus(Boolean.TRUE.equals(approved) ? "APPROVED" : "REJECTED");
        s.setAuditOperatorId(adminId);
        return weddingServiceRepository.save(s);
    };                 // 管理员审核服务

    // 【管理端】上下架商家服务:管理员在「商家详情抽屉」的商品页签里直接给商家的服务上下架。
    //
    // ★ 不复用商家端 toggleShelf:那条要先 merchantService.getMyShop(userId) 做归属校验,
    //   管理员身上没有店铺,复用只会抛"请先完成商家入驻"。
    // ★ 上架必须卡 APPROVED,否则会出现「已驳回却已上架」的矛盾态;下架任何时候都允许,
    //   管理员得能随时把一条有问题的服务撤下来,不该因为审核状态被拦住。
    @Transactional
    @Override
    public WeddingService adminToggleShelf(Long serviceId, Integer shelfStatus){
        WeddingService s = weddingServiceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        if (shelfStatus == null || (shelfStatus != 0 && shelfStatus != 1)) {
            throw new BusinessException("上下架状态只能是 0 或 1");
        }
        if (shelfStatus == 1 && !"APPROVED".equals(s.getAuditStatus())) {
            throw new BusinessException("只有审核通过的服务才能上架");
        }
        // ★ 与商家端同一条口径:处罚只有「解除」一条出口,上架指令不能越过它。
        //   少了这道,管理员这一键就能把生效中的下架处罚顶掉 —— 罚单还在生效,服务却已在售,
        //   两个状态对不上,也就等于绕过了解除流程。
        if (shelfStatus == 1 && hasActiveServiceOff(serviceId)) {
            throw new BusinessException("该服务已被平台下架（处罚中），请先解除处罚再上架");
        }
        s.setShelfStatus(shelfStatus);   // 只动这一个字段,审核状态 / 销量 / 浏览数不碰
        return weddingServiceRepository.save(s);
    };                 // 管理员上下架服务

    // 【商家端】编辑服务:先归属校验,再改字段。
    //
    // ★ 只有内容有实质变化才退回 PENDING + 下架;只补档期、或前端把同样的值原样回传这类
    //   无实质变化的保存,不碰审核状态与上架状态,库里原值保持不动。
    @Transactional
    @Override
    public WeddingService editService(Long userId, Long serviceId, ServicePublishRequest request) {
        Merchant shop = merchantService.getMyShop(userId);
        WeddingService s = weddingServiceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        if (!s.getMerchantId().equals(shop.getId())) {
            throw new BusinessException("无权操作其他店铺的服务");
        }
        // ★ 与 publish 同一套校验:分类必填且启用、价格范围 / 精度、字段长度都在写库前拦下
        validateServiceRequest(request);
        // 1) 回填之前先留一份旧值快照(★ 必须取在 set 之前,set 之后旧值就没了)
        Long oldCategoryId = s.getCategoryId();
        String oldName = s.getName();
        String oldCoverUrl = s.getCoverUrl();
        String oldDescription = s.getDescription();
        String oldContent = s.getContent();
        BigDecimal oldPrice = s.getPrice();
        String oldUnit = s.getUnit();
        // 2) 回填新值(与原来逐行一致)
        s.setCategoryId(request.getCategoryId());
        s.setName(request.getName().trim());
        s.setCoverUrl(request.getCoverUrl());
        s.setDescription(request.getDescription());
        s.setContent(request.getContent());
        s.setPrice(request.getPrice());
        s.setUnit(normalizeUnit(request.getUnit()));
        // 3) 逐字段比对新旧值,判断有没有实质变化。
        //    String / Long 用 null 安全的 Objects.equals(两边都 null 视为相同);
        //    price 用 compareTo —— 4.9 与 4.90 的 scale 不同但数值相等,不能算变化。
        boolean priceChanged;
        if (oldPrice == null) {
            priceChanged = (s.getPrice() != null);
        } else {
            priceChanged = (s.getPrice() == null) || oldPrice.compareTo(s.getPrice()) != 0;
        }
        boolean changed = priceChanged
                || !java.util.Objects.equals(oldCategoryId, s.getCategoryId())
                || !java.util.Objects.equals(oldName, s.getName())
                || !java.util.Objects.equals(oldCoverUrl, s.getCoverUrl())
                || !java.util.Objects.equals(oldDescription, s.getDescription())
                || !java.util.Objects.equals(oldContent, s.getContent())
                || !java.util.Objects.equals(oldUnit, s.getUnit());
        // 4) 真的改了内容才退回待审核 + 下架;没改就完全不碰这两个字段,保持库里原值
        if (changed) {
            s.setAuditStatus("PENDING");   // 退回待审核
            s.setShelfStatus(0);           // 同时下架
        }
        return weddingServiceRepository.save(s);
    }

    // 服务发布 / 编辑共用的入参校验(R-07 / R-08):全部在写库前完成,失败即 400、不留任何记录。
    // ★ 文案与列宽一一对应:name ≤100、description ≤500、cover_url ≤255、unit ≤20、content ≤15000、
    //   price 非负且 ≤99999999.99 且最多 2 位小数;分类必须存在且启用(编辑时同样必填)。
    private void validateServiceRequest(ServicePublishRequest request) {
        if (request.getName() == null || request.getName().isBlank()) {
            throw new BusinessException("服务名称不能为空");
        }
        if (request.getName().trim().length() > 100) {
            throw new BusinessException("服务名称不能超过 100 个字符");
        }
        if (request.getDescription() != null && request.getDescription().length() > 500) {
            throw new BusinessException("服务简介不能超过 500 个字符");
        }
        if (request.getCoverUrl() != null && request.getCoverUrl().length() > 255) {
            throw new BusinessException("封面图地址不能超过 255 个字符");
        }
        String unit = normalizeUnit(request.getUnit());
        if (unit != null && unit.length() > 20) {
            throw new BusinessException("计价单位不能超过 20 个字符");
        }
        if (request.getContent() != null && request.getContent().length() > 15000) {
            throw new BusinessException("服务内容不能超过 15000 个字符");
        }
        if (request.getPrice() == null) {
            throw new BusinessException("服务价格不能为空");
        }
        if (request.getPrice().signum() < 0) {
            throw new BusinessException("服务价格不能为负数");
        }
        if (request.getPrice().compareTo(MAX_PRICE) > 0) {
            throw new BusinessException("服务价格不能超过 99999999.99");
        }
        // 3 位小数会被 DECIMAL(10,2) 四舍五入,响应与落库值对不上,直接拒绝
        if (request.getPrice().stripTrailingZeros().scale() > 2) {
            throw new BusinessException("服务价格最多保留 2 位小数");
        }
        if (request.getCategoryId() == null) {
            throw new BusinessException("服务分类不能为空");
        }
        // category_id 无外键:不校验就会落成孤儿分类,或挂到已停用的分类上
        Category category = categoryRepository.findById(request.getCategoryId())
                .orElseThrow(() -> new BusinessException("服务分类不存在或已停用"));
        if (category.getStatus() == null || category.getStatus() != 1) {
            throw new BusinessException("服务分类不存在或已停用");
        }
    }

    // 计价单位归一:两端空格不算内容,trim 后再落库;null 保持 null
    private String normalizeUnit(String unit) {
        return unit == null ? null : unit.trim();
    }

    // 【商家端】设置档期:dates × slots 的笛卡尔积,每个组合落一条"可预约"档期(FR-M-02-4)。
    //
    // 老形态 {dates, slot, venue} 照样可用:slots 缺省时按 slot 单值处理。
    // 已存在的(同 serviceId + date + slot)跳过而不是报错,返回 created / skipped 两份明细。
    @Transactional
    @Override
    public Map<String, Object> addSchedules(Long userId, Long serviceId, ScheduleSettingRequest request) {
        Merchant shop = merchantService.getMyShop(userId);
        WeddingService s = weddingServiceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        if (!s.getMerchantId().equals(shop.getId())) {
            throw new BusinessException("无权操作其他店铺的服务");
        }
        if (request.getDates() == null || request.getDates().isEmpty()) {
            throw new BusinessException("占用日期不能为空");
        }
        // 时段白名单:脏值直接拦下,别把"上午上"这种写进库(前端下拉固定四项)
        List<String> slotList = resolveSlots(request.getSlots(), request.getSlot());
        String venue = normalizeVenue(request.getVenue());
        // 日期先去重保序:一次提交里重复写同一天,不该落两条
        List<LocalDate> dateList = new ArrayList<>();
        for (LocalDate date : request.getDates()) {
            if (date == null) {
                throw new BusinessException("占用日期不合法");
            }
            if (!dateList.contains(date)) {
                dateList.add(date);
            }
        }
        List<ServiceSchedule> created = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        for (LocalDate date : dateList) {
            for (String slot : slotList) {
                // 同一服务同一天同一时段只允许一条:库里已有、或本轮刚写过,都算跳过。
                // 加时段之后,"10月1日上午"和"10月1日下午"是两条不同的占用,不能互相顶掉。
                boolean dup = serviceScheduleRepository.existsByServiceIdAndScheduleDateAndSlot(serviceId, date, slot)
                        || created.stream().anyMatch(c -> date.equals(c.getScheduleDate()) && slot.equals(c.getSlot()));
                if (dup) {
                    skipped.add(dateSlotDetail(date, slot));
                    continue;
                }
                ServiceSchedule schedule = new ServiceSchedule();
                schedule.setServiceId(serviceId);
                schedule.setScheduleDate(date);
                schedule.setSlot(slot);
                schedule.setVenue(venue);
                schedule.setStatus(1);   // 1 可预约
                created.add(serviceScheduleRepository.save(schedule));
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("created", created);
        data.put("skipped", skipped);
        data.put("createdCount", created.size());
        data.put("skippedCount", skipped.size());
        return data;
    }

    // 时段解析:slots 优先(多选),缺省回退老字段 slot,再缺省"整天";逐个过白名单并去重。
    private List<String> resolveSlots(List<String> slots, String slot) {
        List<String> raw = new ArrayList<>();
        if (slots != null) {
            for (String one : slots) {
                if (one != null && !one.isBlank()) {
                    raw.add(one.trim());
                }
            }
        }
        if (raw.isEmpty()) {
            raw.add(slot == null || slot.isBlank() ? "整天" : slot.trim());
        }
        List<String> result = new ArrayList<>();
        for (String one : raw) {
            if (!SLOTS.contains(one)) {
                throw new BusinessException("占用时段只能是:整天 / 上午 / 下午 / 晚间");
            }
            if (!result.contains(one)) {
                result.add(one);
            }
        }
        return result;
    }

    // 场地:空串按"没填"处理(Nullable),超过 100 字拒绝
    private String normalizeVenue(String venue) {
        if (venue == null) {
            return null;
        }
        String trimmed = venue.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > 100) {
            throw new BusinessException("场地名称不能超过 100 个字符");
        }
        return trimmed;
    }

    // 被跳过的那一行:返回给前端的明细只有"日期 + 时段"
    private Map<String, Object> dateSlotDetail(LocalDate date, String slot) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("date", date.toString());
        detail.put("slot", slot);
        return detail;
    }

    // 【商家端】查看已有档期:先归属校验,再按日期升序返回(前端从早到晚展示)。
    @Override
    public List<ServiceSchedule> listSchedules(Long userId, Long serviceId) {
        checkMyService(userId, serviceId);
        return serviceScheduleRepository.findByServiceIdOrderByScheduleDateAsc(serviceId);
    }

    // 【商家端】改单条档期的时段 / 场地:日期不可改(改日期等于换一条档期)。
    //
    // ★ status != 1 说明这天已被订单占用,改时段会让订单对不上,直接拒绝。
    @Transactional
    @Override
    public ServiceSchedule updateSchedule(Long userId, Long serviceId, Long scheduleId, ScheduleSettingRequest request) {
        checkMyService(userId, serviceId);
        ServiceSchedule schedule = serviceScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new BusinessException("档期不存在: " + scheduleId));
        if (!schedule.getServiceId().equals(serviceId)) {
            throw new BusinessException("该档期不属于该服务");
        }
        if (schedule.getStatus() == null || schedule.getStatus() != 1) {
            throw new BusinessException("该日期已被订单占用，不能修改或删除");
        }
        // 时段不传/传空 = 保持原时段,避免前端漏字段把"下午"悄悄改回"整天"
        String slot = schedule.getSlot();
        if (request != null && request.getSlot() != null && !request.getSlot().isBlank()) {
            slot = request.getSlot().trim();
        }
        if (!SLOTS.contains(slot)) {
            throw new BusinessException("占用时段只能是:整天 / 上午 / 下午 / 晚间");
        }
        // 改成别的时段时,同一天该时段若已有占用,唯一键会炸 500,先拦成可读文案
        if (!slot.equals(schedule.getSlot())
                && serviceScheduleRepository.existsByServiceIdAndScheduleDateAndSlot(serviceId, schedule.getScheduleDate(), slot)) {
            throw new BusinessException("该日期此时段已有占用,请换一个时段或先删除原占用");
        }
        schedule.setSlot(slot);
        if (request != null) {
            // 场地是整体覆盖:前端清空 = 改成没场地
            schedule.setVenue(normalizeVenue(request.getVenue()));
        }
        return serviceScheduleRepository.save(schedule);
    }

    // 【商家端】删除一条档期:同一套归属校验,再确认该档期确实挂在这条服务下、且没被订单占用。
    @Transactional
    @Override
    public void deleteSchedule(Long userId, Long serviceId, Long scheduleId) {
        checkMyService(userId, serviceId);
        ServiceSchedule schedule = serviceScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new BusinessException("档期不存在: " + scheduleId));
        // 防止拿 A 服务的路径删掉 B 服务的档期
        if (!schedule.getServiceId().equals(serviceId)) {
            throw new BusinessException("该档期不属于该服务");
        }
        if (schedule.getStatus() == null || schedule.getStatus() != 1) {
            throw new BusinessException("该日期已被订单占用，不能修改或删除");
        }
        serviceScheduleRepository.delete(schedule);
    }

    // 【商家端】批量删除档期:只删传入的 id,返回真正删掉的条数。
    //
    // 整批要么全成功要么全不动(同一个事务):碰到一条被订单占用的就整批拒绝,
    // 免得前端勾了 10 条、悄悄删掉 9 条再报错,用户以为一条都没删。
    @Transactional
    @Override
    public int deleteSchedules(Long userId, Long serviceId, List<Long> scheduleIds) {
        checkMyService(userId, serviceId);
        List<ServiceSchedule> targets = new ArrayList<>();
        if (scheduleIds != null) {
            for (Long scheduleId : scheduleIds) {
                if (scheduleId == null) {
                    continue;
                }
                ServiceSchedule schedule = serviceScheduleRepository.findById(scheduleId)
                        .orElseThrow(() -> new BusinessException("档期不存在: " + scheduleId));
                if (!schedule.getServiceId().equals(serviceId)) {
                    throw new BusinessException("该档期不属于该服务");
                }
                if (schedule.getStatus() == null || schedule.getStatus() != 1) {
                    throw new BusinessException("该日期已被订单占用，不能修改或删除");
                }
                if (targets.stream().noneMatch(t -> t.getId().equals(schedule.getId()))) {
                    targets.add(schedule);
                }
            }
        }
        if (targets.isEmpty()) {
            throw new BusinessException("请选择要删除的档期");
        }
        serviceScheduleRepository.deleteAll(targets);
        return targets.size();
    }

    // 归属校验(档期 / 案例多处复用):服务必须存在,且属于当前用户名下的店铺。
    private WeddingService checkMyService(Long userId, Long serviceId) {
        WeddingService s = weddingServiceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        Merchant shop = merchantRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException("请先完成商家入驻"));
        if (!s.getMerchantId().equals(shop.getId())) {
            throw new BusinessException("无权操作该服务");
        }
        return s;
    }

    // 【商家端】维护案例素材:新增一组案例(FR-M-02-6)。
    @Transactional
    @Override
    public ServiceCase addCase(Long userId, Long serviceId, CaseCreateRequest request) {
        Merchant shop = merchantService.getMyShop(userId);
        WeddingService s = weddingServiceRepository.findById(serviceId)
                .orElseThrow(() -> new BusinessException("服务不存在: " + serviceId));
        if (!s.getMerchantId().equals(shop.getId())) {
            throw new BusinessException("无权操作其他店铺的服务");
        }
        // 校验 + 归一全部放在写库前:任何一项不过都不落记录(R-08)
        NormalizedCase fields = validateAndNormalizeCase(request);
        ServiceCase c = new ServiceCase();
        c.setServiceId(serviceId);
        c.setImageUrl(fields.imageUrl());
        c.setVideoUrl(fields.videoUrl());
        c.setTitle(fields.title());
        c.setDescription(fields.description());
        c.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());
        c.setCategory(fields.category());
        return serviceCaseRepository.save(c);
    }

    // 【商家端】查看已有案例:先归属校验,再按 sortOrder 升序返回(前端展示顺序)。
    @Override
    public List<ServiceCase> listCases(Long userId, Long serviceId) {
        checkMyService(userId, serviceId);
        return serviceCaseRepository.findByServiceIdOrderBySortOrderAsc(serviceId);
    }

    // 【商家端】编辑案例:同一套归属校验,再确认该案例确实挂在这条服务下。
    @Transactional
    @Override
    public ServiceCase updateCase(Long userId, Long serviceId, Long caseId, CaseCreateRequest request) {
        checkMyService(userId, serviceId);
        ServiceCase c = serviceCaseRepository.findById(caseId)
                .orElseThrow(() -> new BusinessException("案例不存在: " + caseId));
        // 防止拿 A 服务的路径改掉 B 服务的案例
        if (!c.getServiceId().equals(serviceId)) {
            throw new BusinessException("该案例不属于该服务");
        }
        // 校验 + 归一全部放在写库前:任何一项不过都保持原记录不动(R-08)
        NormalizedCase fields = validateAndNormalizeCase(request);
        // 只覆盖内容六项,serviceId 与 createdAt 保持原值
        c.setImageUrl(fields.imageUrl());
        c.setVideoUrl(fields.videoUrl());
        c.setTitle(fields.title());
        c.setDescription(fields.description());
        c.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());
        c.setCategory(fields.category());
        return serviceCaseRepository.save(c);
    }

    // 【商家端】删除案例:同一套归属校验,再确认该案例确实挂在这条服务下。
    @Transactional
    @Override
    public void deleteCase(Long userId, Long serviceId, Long caseId) {
        checkMyService(userId, serviceId);
        ServiceCase c = serviceCaseRepository.findById(caseId)
                .orElseThrow(() -> new BusinessException("案例不存在: " + caseId));
        if (!c.getServiceId().equals(serviceId)) {
            throw new BusinessException("该案例不属于该服务");
        }
        serviceCaseRepository.delete(c);
    }

    // 案例新增 / 编辑共用的校验 + 归一(R-08):
    //   imageUrl 必填且 ≤255、videoUrl ≤255、title ≤100、category ≤20、description ≤500;
    //   空白视频 / 说明 / 分类统一存 null,标题保持既有语义(不 trim)。
    private NormalizedCase validateAndNormalizeCase(CaseCreateRequest request) {
        if (request.getImageUrl() == null || request.getImageUrl().isBlank()) {
            throw new BusinessException("案例图片不能为空");
        }
        if (request.getImageUrl().length() > 255) {
            throw new BusinessException("案例图片地址不能超过 255 个字符");
        }
        if (request.getTitle() != null && request.getTitle().length() > 100) {
            throw new BusinessException("案例标题不能超过 100 个字符");
        }
        // 分类留空就存 null,不把空串写进库;超长直接拦下(varchar(20))
        String category = request.getCategory() == null ? null : request.getCategory().trim();
        if (category != null && category.isEmpty()) {
            category = null;
        }
        if (category != null && category.length() > 20) {
            throw new BusinessException("案例分类不能超过 20 个字符");
        }
        String videoUrl = normalizeVideoUrl(request.getVideoUrl());
        String description = normalizeCaseDescription(request.getDescription());
        return new NormalizedCase(request.getImageUrl(), videoUrl, request.getTitle(), description, category);
    }

    // 案例校验后的归一结果(仅类内使用,避免新增 / 编辑两处重复拼装)
    private record NormalizedCase(String imageUrl, String videoUrl, String title, String description, String category) {
    }

    // 案例说明归一:空白存 null;超过 500 字直接拦下(库里是 varchar(500),不拦会落成 500 报错)。
    // 说明允许写详细内容(方案、布置、流程),前端是多行输入框,这里只做长度护栏。
    private String normalizeCaseDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String d = description.trim();
        if (d.length() > 500) {
            throw new BusinessException("案例说明不能超过 500 个字符");
        }
        return d;
    }

    // 案例视频归一:空白一律存 null(不让空串进库),非空则必须是我们能播的三种容器。
    // 只认扩展名是因为上传白名单(《FileController》)也只按扩展名放行,两边口径一致才不会出现
    // 「传得上去但存不进来」或反过来。
    private String normalizeVideoUrl(String videoUrl) {
        if (videoUrl == null || videoUrl.isBlank()) {
            return null;
        }
        String trimmed = videoUrl.trim();
        if (trimmed.length() > 255) {
            throw new BusinessException("案例视频地址不能超过 255 个字符");
        }
        String lower = trimmed.toLowerCase();
        if (!lower.endsWith(".mp4") && !lower.endsWith(".webm") && !lower.endsWith(".mov")) {
            throw new BusinessException("案例视频只支持 mp4/webm/mov");
        }
        return trimmed;
    }

    // 【商家端】本店铺服务:先解析"我是哪个商家",再按 shopId 分页查(含待审/下架)。
    @Override
    public Page<WeddingService> listMyServices(Long userId, int page, int size) {
        Merchant shop = merchantService.getMyShop(userId);
        // 分页入参统一收口(R-12):page<0 / size<=0 不再 500,size 上限 100
        return weddingServiceRepository.findByMerchantIdOrderByCreatedAtDescIdDesc(shop.getId(), PageUtils.of(page, size));
    }

    // 【管理端】服务列表:按内容审核状态筛选(不传 = 全部),发布时间倒序 + id 兜底。
    // 老调用方只有 auditStatus,这里委托给下面那个方法传 null,行为不变。
    @Override
    public List<WeddingService> listServicesForAdmin(String auditStatus) {
        return listServicesForAdmin(auditStatus, null);
    }

    // 【管理端】服务列表 + 按商家收窄 —— 管理端「商家详情抽屉」的商品 Tab 靠它取这一家的服务。
    // 条件都是"有才加":auditStatus 非空白、merchantId 非 null;
    // 排序与评价审核列表同一套路(created_at 秒级精度,再补 id 降序当定序器)。
    @Override
    public List<WeddingService> listServicesForAdmin(String auditStatus, Long merchantId) {
        Specification<WeddingService> spec = (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            if (auditStatus != null && !auditStatus.isBlank()) {
                conditions.add(cb.equal(root.get("auditStatus"), auditStatus));
            }
            if (merchantId != null) {
                conditions.add(cb.equal(root.get("merchantId"), merchantId));
            }
            query.orderBy(cb.desc(root.get("createdAt")), cb.desc(root.get("id")));
            return cb.and(conditions.toArray(new Predicate[0]));
        };
        List<WeddingService> list = weddingServiceRepository.findAll(spec);
        fillMerchantNames(list);
        return list;
    }

    // 私有工具:给一批服务回填所属商家名(批量查一次,避免逐条 N+1)。
    // ★ 已删除的商家不在 t_merchant → merchantName 为 null,前端显示占位(如「商家#id」),不抛异常。
    private void fillMerchantNames(List<WeddingService> services) {
        if (services.isEmpty()) {
            return;
        }
        List<Long> ids = services.stream().map(WeddingService::getMerchantId).distinct().toList();
        Map<Long, String> nameMap = merchantRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Merchant::getId, Merchant::getShopName));
        for (WeddingService s : services) {
            s.setMerchantName(nameMap.get(s.getMerchantId()));
        }
    }
}
