package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.domain.ConversationControlEvent;
import com.propertyagent.server.customerservice.domain.Message;
import com.propertyagent.server.customerservice.dto.ConversationControlStateResponse;
import com.propertyagent.server.customerservice.dto.ConversationDetailResponse;
import com.propertyagent.server.customerservice.dto.ConversationPage;
import com.propertyagent.server.customerservice.dto.ConversationResponseAssembler;
import com.propertyagent.server.customerservice.dto.ConversationStatsAggregate;
import com.propertyagent.server.customerservice.dto.ConversationStatisticsResponse;
import com.propertyagent.server.customerservice.dto.ConversationSummaryResponse;
import com.propertyagent.server.customerservice.dto.StaffMessageCreateRequest;
import com.propertyagent.server.customerservice.dto.TakeoverRequest;
import com.propertyagent.server.customerservice.api.StaffConversationStatsPort;
import com.propertyagent.server.customerservice.repository.ConversationControlEventRepository;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.customerservice.repository.ConversationStatsMapper;
import com.propertyagent.server.customerservice.repository.MessageRepository;
import com.propertyagent.server.identity.api.ConversationOwnerQueryService;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.workorder.api.ManualWorkOrderCreationPort;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 客服对话应用服务（P004-M3-2 步骤 4，管理端 3 个操作，ROLE-001/002 门禁）。
 *
 * <p>keyword 三段并集（假设 1）：姓名段/房屋段经跨模块只读接口预查集合，
 * 消息内容段经 Repository 的 EXISTS 子查询；ROLE-001 与 ROLE-002 均可见全部对话
 * （ExecPlan 假设 3）。客服姓名经 {@link CurrentActorService} 取当前内部账号
 * displayName（审查建议 6）。</p>
 */
@Service
public class ConversationApplicationService implements StaffConversationStatsPort {

    private static final Logger log = LoggerFactory.getLogger(ConversationApplicationService.class);

    /** 统计/暂停过滤时区（契约 const Asia/Shanghai）。 */
    private static final ZoneId ZONE_SHANGHAI = ZoneId.of(ConversationStatisticsResponse.TIME_ZONE);

    /** 客服 Agent 预置 scope_id（Domain Model ENTITY-AGT-002 约定；不跨模块引用 agentbridge 常量，ADR-021）。 */
    private static final UUID CUSTOMER_SERVICE_AGENT_SCOPE_ID =
            UUID.fromString("a0000000-0000-0000-0000-000000000001");

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final ConversationControlEventRepository conversationControlEventRepository;
    private final ConversationOwnerQueryService conversationOwnerQueryService;
    private final ConversationUnitQueryService conversationUnitQueryService;
    private final OwnerAccountQueryService ownerAccountQueryService;
    private final CurrentActorService currentActorService;
    private final MessageSendService messageSendService;
    private final ConversationStatsMapper conversationStatsMapper;
    private final ManualWorkOrderCreationPort workOrders;

    public ConversationApplicationService(ConversationRepository conversationRepository,
                                          MessageRepository messageRepository,
                                          ConversationControlEventRepository conversationControlEventRepository,
                                          ConversationOwnerQueryService conversationOwnerQueryService,
                                          ConversationUnitQueryService conversationUnitQueryService,
                                          OwnerAccountQueryService ownerAccountQueryService,
                                          CurrentActorService currentActorService,
                                          MessageSendService messageSendService,
                                          ConversationStatsMapper conversationStatsMapper,
                                          ManualWorkOrderCreationPort workOrders) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.conversationControlEventRepository = conversationControlEventRepository;
        this.conversationOwnerQueryService = conversationOwnerQueryService;
        this.conversationUnitQueryService = conversationUnitQueryService;
        this.ownerAccountQueryService = ownerAccountQueryService;
        this.currentActorService = currentActorService;
        this.messageSendService = messageSendService;
        this.conversationStatsMapper = conversationStatsMapper;
        this.workOrders = workOrders;
    }

    /**
     * GET /conversations：客服视角列表（status/controlState 精确过滤 + keyword 三段并集）。
     *
     * <p>只读 REPEATABLE_READ：count 与 page 须在同一快照，避免并发写导致 total 与
     * items 漂移（07.b M2 约束 2）；controlState=PAUSED 按 D26 任一适用 scope 过滤。</p>
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ConversationPage listConversations(String status, String controlState, String keyword,
                                              long offset, int limit) {
        TenantContext ctx = requireContext();
        validateFilters(status, controlState);
        String effectiveStatus = status == null ? null : status.trim();
        String effectiveControlState = controlState == null ? null : controlState.trim();
        String effectiveKeyword = normalizeKeyword(keyword);

        long total = conversationRepository.countForStaff(ctx.tenantId(), ctx.communityId(), effectiveStatus,
                effectiveControlState, effectiveKeyword);
        List<Conversation> conversations = conversationRepository.pageForStaff(ctx.tenantId(), ctx.communityId(),
                effectiveStatus, effectiveControlState, effectiveKeyword, offset, limit);

        List<UUID> conversationIds = conversations.stream().map(Conversation::getId).toList();
        Map<UUID, Message> lastMessages = messageRepository
                .findLastByConversationIds(ctx.tenantId(), conversationIds);
        Map<UUID, String> ownerNames = ownerNames(ctx.tenantId(),
                conversations.stream().map(Conversation::getOwnerAccountId).distinct().toList());
        Map<UUID, String> unitNames = conversationUnitQueryService.findUnitNames(ctx.tenantId(),
                conversations.stream().map(Conversation::getUnitId)
                        .filter(u -> u != null).distinct().toList());
        Map<UUID, Boolean> agentPaused = agentPausedByConversation(ctx, conversations);

        List<ConversationSummaryResponse> items = conversations.stream()
                .map(c -> ConversationResponseAssembler.summary(c.getId(),
                        ownerNames.getOrDefault(c.getOwnerAccountId(), ""),
                        c.getUnitId() == null ? "" : unitNames.getOrDefault(c.getUnitId(), ""),
                        c, lastMessages.get(c.getId()),
                        agentPaused.getOrDefault(c.getId(), false)))
                .toList();
        return new ConversationPage(offset, limit, total, items);
    }

    /**
     * GET /conversations/statistics：完整授权结果集的会话统计（FR-CS-011、AC-047）。
     *
     * <p>只读 REPEATABLE_READ 事务内以首个一致性数据库读取锚定唯一 asOf
     * （statement_timestamp()，不用应用层时钟）；事件事实须同时满足快照可见与
     * created_at &lt;= asOf。statDate 缺省从 asOf 按 Asia/Shanghai 推导当日；
     * 历史 statDate 只选择 cohort，不回放历史状态。</p>
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ConversationStatisticsResponse getConversationStatistics(LocalDate statDate, String status,
                                                                    String controlState, String keyword) {
        TenantContext ctx = requireContext();
        validateFilters(status, controlState);
        Instant asOf = conversationStatsMapper.selectStatementTimestamp();
        LocalDate effectiveStatDate = statDate != null ? statDate
                : LocalDate.ofInstant(asOf, ZONE_SHANGHAI);
        Instant windowStart = effectiveStatDate.atStartOfDay(ZONE_SHANGHAI).toInstant();
        Instant windowEnd = windowStart.plus(1, ChronoUnit.DAYS);
        String keywordLike = (normalizeKeyword(keyword) == null)
                ? null : "%" + escapeLike(normalizeKeyword(keyword)) + "%";

        ConversationStatsAggregate agg = conversationStatsMapper.selectStatistics(
                ctx.tenantId(), ctx.communityId(), CUSTOMER_SERVICE_AGENT_SCOPE_ID,
                asOf, windowStart, windowEnd,
                status == null ? null : status.trim(),
                controlState == null ? null : controlState.trim(), keywordLike);

        Map<String, Long> sourceCounts = new LinkedHashMap<>();
        sourceCounts.put("OWNER_WEB", agg.getChOwnerWeb());
        sourceCounts.put("WECHAT", agg.getChWechat());
        sourceCounts.put("PHONE", agg.getChPhone());
        sourceCounts.put("OFFLINE", agg.getChOffline());
        sourceCounts.put("OTHER", agg.getChOther());
        return new ConversationStatisticsResponse(effectiveStatDate,
                ConversationStatisticsResponse.TIME_ZONE, asOf,
                agg.getTotalCount(), agg.getOpenCount(), agg.getHumanTakeoverCount(),
                agg.getResolvedCount(), agg.getUnansweredCount(),
                agg.getFirstResponseMedianSeconds(), agg.getFirstResponseSampleCount(),
                sourceCounts, ConversationStatisticsResponse.INTENT_UNAVAILABLE);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StaffConversationStatsPort.Result queryConversationOverview(
            Set<String> roles, LocalDate statDate, String status, String controlState) {
        if (roles == null || roles.isEmpty()
                || !Set.of("ROLE-001", "ROLE-002").containsAll(roles)) {
            throw new BusinessException(
                    "TOOL_DENIED", HttpStatus.FORBIDDEN, "当前角色无会话统计权限");
        }
        if (statDate != null && statDate.isAfter(LocalDate.now(ZONE_SHANGHAI))) {
            throw new BusinessException(
                    "VALIDATION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY, "statDate 不能晚于今日");
        }
        var stats = getConversationStatistics(statDate, status, controlState, null);
        return new StaffConversationStatsPort.Result(
                stats.statDate(), stats.timeZone(), stats.totalCount(), stats.openCount(),
                stats.humanTakeoverCount(), stats.resolvedCount(), stats.unansweredCount(),
                stats.firstResponseMedianSeconds(), stats.firstResponseSampleCount(),
                stats.sourceCounts());
    }

    /** 当前页批量暂停标记（有界输入；AGENT scope 全局命中时全部为 true，D26）。 */
    private Map<UUID, Boolean> agentPausedByConversation(TenantContext ctx, List<Conversation> conversations) {
        if (conversations.isEmpty()) {
            return Map.of();
        }
        List<UUID> conversationIds = conversations.stream().map(Conversation::getId).toList();
        List<UUID> ownerIds = conversations.stream().map(Conversation::getOwnerAccountId)
                .distinct().toList();
        List<ConversationStatsMapper.PausedScopeRow> hits = conversationStatsMapper.selectPausedScopes(
                ctx.tenantId(), ctx.communityId(), CUSTOMER_SERVICE_AGENT_SCOPE_ID,
                conversationIds, ownerIds);
        boolean agentGlobal = hits.stream()
                .anyMatch(h -> "AGENT".equals(h.scopeType()));
        Set<UUID> pausedConversationIds = hits.stream()
                .filter(h -> "CONVERSATION".equals(h.scopeType()))
                .map(ConversationStatsMapper.PausedScopeRow::scopeId)
                .collect(Collectors.toSet());
        Set<UUID> pausedOwnerIds = hits.stream()
                .filter(h -> "OWNER".equals(h.scopeType()))
                .map(ConversationStatsMapper.PausedScopeRow::scopeId)
                .collect(Collectors.toSet());
        Map<UUID, Boolean> result = new LinkedHashMap<>();
        for (Conversation c : conversations) {
            result.put(c.getId(), agentGlobal
                    || pausedConversationIds.contains(c.getId())
                    || pausedOwnerIds.contains(c.getOwnerAccountId()));
        }
        return result;
    }

    /** 词法校验（⚠️-3，M5 Review）：status/controlState 按契约枚举白名单，非法返回 400，不静默 0。 */
    private static void validateFilters(String status, String controlState) {
        if (status != null && !status.isBlank()
                && !List.of("OPEN", "WAITING_OWNER", "WAITING_STAFF", "RESOLVED").contains(status.trim())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "status 取值非法");
        }
        if (controlState != null && !controlState.isBlank()
                && !List.of("AGENT_ACTIVE", "HUMAN_TAKEOVER", "PAUSED").contains(controlState.trim())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "controlState 取值非法");
        }
    }

    /** 空白 keyword 与列表同语义按无过滤处理（trim 后为空返回 null）。 */
    private static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return keyword.trim();
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    /** GET /conversations/{id}：客服视角详情（relatedObjects M3 恒空）。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ConversationDetailResponse getConversation(UUID conversationId) {
        TenantContext ctx = requireContext();
        Conversation conversation = conversationRepository.findById(ctx.tenantId(), conversationId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "conversation", conversationId, "getConversation");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
                });
        String ownerName = ownerNames(ctx.tenantId(), List.of(conversation.getOwnerAccountId()))
                .getOrDefault(conversation.getOwnerAccountId(), "");
        String unitName = conversation.getUnitId() == null ? "" :
                conversationUnitQueryService.findUnitNames(ctx.tenantId(), List.of(conversation.getUnitId()))
                        .getOrDefault(conversation.getUnitId(), "");
        boolean agentPaused = agentPausedByConversation(ctx, List.of(conversation))
                .getOrDefault(conversation.getId(), false);
        var workOrderSources = workOrders.listConversationSources(
                ctx.tenantId(), ctx.communityId(), conversationId);
        return ConversationResponseAssembler.detail(conversation, ownerName, unitName,
                messageRepository.listByConversation(ctx.tenantId(), conversationId),
                workOrderSources, agentPaused);
    }

    /** POST /conversations/{id}/messages：客服补录/发送（幂等，状态置 WAITING_OWNER）。 */
    @Transactional
    public MessageSendService.SendResult createStaffMessage(UUID conversationId,
                                                            StaffMessageCreateRequest request,
                                                            String idempotencyKey) {
        TenantContext ctx = requireContext();
        CurrentActorService.InternalActor actor = currentActorService.currentInternalActor()
                .orElseThrow(() -> new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED,
                        "未登录或会话已过期"));
        Conversation conversation = conversationRepository.findById(ctx.tenantId(), conversationId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "conversation", conversationId, "createStaffMessage");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
                });
        return messageSendService.send(ctx, conversation, Message.SENDER_STAFF, actor.accountId(),
                actor.displayName(), request.channel(), request.content(),
                Conversation.STATUS_WAITING_OWNER, idempotencyKey);
    }

    /** POST /conversations/{id}/takeover：客服接管（AGENT_ACTIVE → HUMAN_TAKEOVER，STATE-CS-001）。 */
    @Transactional
    public ConversationControlStateResponse takeoverConversation(UUID conversationId,
                                                                 TakeoverRequest request) {
        TenantContext ctx = requireContext();
        CurrentActorService.InternalActor actor = currentActorService.currentInternalActor()
                .orElseThrow(() -> new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED,
                        "未登录或会话已过期"));
        Conversation conversation = conversationRepository.findById(ctx.tenantId(), conversationId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "conversation", conversationId, "takeoverConversation");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
                });
        Instant now = Instant.now();
        if (Conversation.CONTROL_AGENT_ACTIVE.equals(conversation.getControlState())) {
            writeControlEvent(ctx, conversationId, Conversation.CONTROL_AGENT_ACTIVE,
                    Conversation.CONTROL_HUMAN_TAKEOVER, actor.accountId(), request.reason(), now);
            conversation.setControlState(Conversation.CONTROL_HUMAN_TAKEOVER);
            conversation.setUpdatedAt(now);
            int rows = conversationRepository.update(conversation);
            if (rows == 0) {
                throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                        "对话已被并发修改，请刷新后重试");
            }
        } else {
            ConversationControlEvent latest = conversationControlEventRepository
                    .findLatestByConversationId(ctx.tenantId(), conversationId)
                    .orElseThrow(() -> new BusinessException("INTERNAL_ERROR",
                            HttpStatus.INTERNAL_SERVER_ERROR, "接管事件缺失，数据异常"));
            if (!actor.accountId().equals(latest.getOperatorId())) {
                throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                        "该对话已被其他客服接管");
            }
        }
        return new ConversationControlStateResponse(conversationId, Conversation.CONTROL_HUMAN_TAKEOVER,
                actor.displayName(), now);
    }

    /** POST /conversations/{id}/release：归还对话控制权（HUMAN_TAKEOVER → AGENT_ACTIVE）。 */
    @Transactional
    public ConversationControlStateResponse releaseConversation(UUID conversationId) {
        TenantContext ctx = requireContext();
        CurrentActorService.InternalActor actor = currentActorService.currentInternalActor()
                .orElseThrow(() -> new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED,
                        "未登录或会话已过期"));
        Conversation conversation = conversationRepository.findById(ctx.tenantId(), conversationId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "conversation", conversationId, "releaseConversation");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "对话不存在");
                });
        Instant now = Instant.now();
        if (Conversation.CONTROL_HUMAN_TAKEOVER.equals(conversation.getControlState())) {
            writeControlEvent(ctx, conversationId, Conversation.CONTROL_HUMAN_TAKEOVER,
                    Conversation.CONTROL_AGENT_ACTIVE, actor.accountId(), null, now);
            conversation.setControlState(Conversation.CONTROL_AGENT_ACTIVE);
            conversation.setUpdatedAt(now);
            int rows = conversationRepository.update(conversation);
            if (rows == 0) {
                throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                        "对话已被并发修改，请刷新后重试");
            }
        }
        return new ConversationControlStateResponse(conversationId, Conversation.CONTROL_AGENT_ACTIVE,
                actor.displayName(), now);
    }

    /** 追加控制事件（与对话状态更新同事务，只追加不更新）。 */
    private void writeControlEvent(TenantContext ctx, UUID conversationId, String stateFrom,
                                   String stateTo, UUID operatorId, String reason, Instant occurredAt) {
        ConversationControlEvent event = new ConversationControlEvent();
        event.setId(UUID.randomUUID());
        event.setTenantId(ctx.tenantId());
        event.setCommunityId(ctx.communityId());
        event.setConversationId(conversationId);
        event.setStateFrom(stateFrom);
        event.setStateTo(stateTo);
        event.setOperatorId(operatorId);
        event.setReason(reason);
        event.setOccurredAt(occurredAt);
        conversationControlEventRepository.insert(event);
    }

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }

    private Map<UUID, String> ownerNames(UUID tenantId, List<UUID> ownerAccountIds) {
        if (ownerAccountIds.isEmpty()) {
            return Map.of();
        }
        return ownerAccountQueryService.findBriefs(tenantId, ownerAccountIds).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        e -> e.getValue().contactName() == null ? "" : e.getValue().contactName(),
                        (a, b) -> a));
    }
}
