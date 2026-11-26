package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.ExceptionCaseAssigneeEligibilityPort;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.api.StaffAuditExceptionQueryPort;
import com.propertyagent.server.operations.domain.AuditExceptionCase;
import com.propertyagent.server.operations.dto.AuditExceptionCaseListItem;
import com.propertyagent.server.operations.dto.AuditExceptionCasePage;
import com.propertyagent.server.operations.dto.AuditExceptionCaseResponse;
import com.propertyagent.server.operations.dto.AuditExceptionCaseSourceEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.operations.repository.AuditExceptionCaseRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 审计异常 Case 服务实现（P016-B02-C05）。
 *
 * <p>权限规则：Case 读写仅 ROLE-001；已认证的其他内部角色写请求记 SECURITY/REJECTED 拒绝审计后 403。
 * 成功处置审计使用 {@code append}（与 Case 写入同事务）；拒绝审计使用 {@code appendIsolated}（独立事务）。</p>
 */
@Service
public class AuditExceptionCaseServiceImpl implements AuditExceptionCaseService, StaffAuditExceptionQueryPort {

    private static final String ACTION_CREATED = "AUDIT_EXCEPTION_CASE_CREATED";
    private static final String ACTION_CLAIMED = "AUDIT_EXCEPTION_CASE_CLAIMED";
    private static final String ACTION_REASSIGNED = "AUDIT_EXCEPTION_CASE_REASSIGNED";
    private static final String ACTION_CLOSED = "AUDIT_EXCEPTION_CASE_CLOSED";
    private static final String ACTION_REOPENED = "AUDIT_EXCEPTION_CASE_REOPENED";
    private static final String ACTION_REJECTED = "AUDIT_EXCEPTION_MUTATION_REJECTED";

    private static final String OBJECT_TYPE_CASE = "exception_case";
    private static final String OBJECT_TYPE_REJECT = "audit_exception_management";
    private static final int REASON_MAX_CODE_POINTS = 500;

    private final AuditExceptionCaseRepository repository;
    private final AuditEventRepository auditEventRepository;
    private final AuditEventService auditEventService;
    private final ExceptionCaseAssigneeEligibilityPort eligibilityPort;
    private final Clock clock;

    public AuditExceptionCaseServiceImpl(AuditExceptionCaseRepository repository,
                                         AuditEventRepository auditEventRepository,
                                         AuditEventService auditEventService,
                                         ExceptionCaseAssigneeEligibilityPort eligibilityPort,
                                         Clock clock) {
        this.repository = repository;
        this.auditEventRepository = auditEventRepository;
        this.auditEventService = auditEventService;
        this.eligibilityPort = eligibilityPort;
        this.clock = clock;
    }

    // ==================== 建案 ====================

    @Override
    @Transactional
    public CreateResult createFromEvent(UUID eventId) {
        TenantContext ctx = requireContext();
        requireRole001ForWrite(ctx, "createAuditExceptionCase");
        if (eventId == null) {
            throw validation("源事件 ID 不能为空");
        }
        if (auditEventRepository.findById(ctx.tenantId(), eventId).isEmpty()) {
            rejectThenThrow(ctx, "createAuditExceptionCase", "NOT_FOUND", HttpStatus.NOT_FOUND,
                    "源审计事件不存在或不可见");
        }
        Instant now = clock.instant();
        AuditExceptionCase row = new AuditExceptionCase();
        row.setId(UUID.randomUUID());
        row.setTenantId(ctx.tenantId());
        row.setCommunityId(ctx.communityId());
        row.setSourceAuditEventId(eventId);
        row.setStatus(AuditExceptionCase.STATUS_OPEN);
        row.setCreatedByActorId(ctx.operatorId());
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setVersion(0L);

        if (repository.insertIfAbsent(row) == 1) {
            AuditExceptionCase created = repository.findById(ctx.tenantId(), ctx.communityId(), row.getId())
                    .orElseThrow(() -> new IllegalStateException("新建 Case 读取失败"));
            emitSuccess(ctx, created, ACTION_CREATED, null, AuditExceptionCase.STATUS_OPEN, null,
                    context("sourceAuditEventId", eventId));
            return new CreateResult(true, toResponse(created));
        }
        AuditExceptionCase existing = repository.findBySourceEvent(ctx.tenantId(), ctx.communityId(), eventId)
                .orElseThrow(() -> new IllegalStateException("唯一冲突后未找到既有 Case"));
        return new CreateResult(false, toResponse(existing));
    }

    // ==================== 查询 ====================

    @Override
    @Transactional(readOnly = true)
    public AuditExceptionCasePage list(String status, UUID assigneeActorId, boolean unassigned, long offset, int limit) {
        TenantContext ctx = requireContext();
        requireRole001ForRead();
        if (unassigned && assigneeActorId != null) {
            throw validation("unassigned 与 assigneeActorId 不能同时使用");
        }
        List<String> statuses = resolveStatuses(status);
        long total = repository.count(
                ctx.tenantId(), ctx.communityId(), statuses, assigneeActorId, unassigned, false);
        List<AuditExceptionCaseListItem> items = repository
                .page(ctx.tenantId(), ctx.communityId(), statuses, assigneeActorId, unassigned, false,
                        offset, limit)
                .stream().map(AuditExceptionCaseServiceImpl::toListItem).toList();
        return new AuditExceptionCasePage(offset, limit, total, items);
    }

    /**
     * 模型工具专用入口（P017-T06）：显式接收角色与操作者（D8），排除 SECURITY 源事件，
     * 只返回白名单概况，最多 {@code limit} 条。
     */
    @Override
    @Transactional(readOnly = true)
    public StaffAuditExceptionQueryPort.Result queryCasesForTool(
            Set<String> roles, UUID operatorId, String status, String assignment,
            long offset, int limit) {
        TenantContext ctx = requireContext();
        if (roles == null || !roles.contains("ROLE-001")) {
            throw forbidden();
        }
        if (assignment == null || assignment.isBlank()) {
            assignment = "all";
        }
        if (!Set.of("all", "mine", "unassigned").contains(assignment)) {
            throw toolArgument("assignment 必须是 all、mine 或 unassigned");
        }
        if ("mine".equals(assignment) && operatorId == null) {
            // fail-closed：缺操作者时 mine 会退化为 all，不能把他人的案件当成“我负责”。
            throw toolArgument("assignment=mine 需要操作者");
        }
        List<String> statuses = resolveStatuses(status);
        UUID assigneeActorId = "mine".equals(assignment) ? operatorId : null;
        boolean unassigned = "unassigned".equals(assignment);
        long total = repository.count(
                ctx.tenantId(), ctx.communityId(), statuses, assigneeActorId, unassigned, true);
        List<StaffAuditExceptionQueryPort.Item> items = repository
                .page(ctx.tenantId(), ctx.communityId(), statuses, assigneeActorId, unassigned, true,
                        offset, limit)
                .stream()
                .map(row -> new StaffAuditExceptionQueryPort.Item(
                        row.getId(),
                        row.getStatus(),
                        assigneeState(row.getAssigneeActorId(), operatorId),
                        row.getSourceOccurredAt(),
                        row.getSourceBusinessDomain(),
                        row.getSourceAction(),
                        row.getSourceResult(),
                        row.getResolution(),
                        row.getCreatedAt(),
                        row.getUpdatedAt()))
                .toList();
        return new StaffAuditExceptionQueryPort.Result(total, items);
    }

    private static String assigneeState(UUID assigneeActorId, UUID operatorId) {
        if (assigneeActorId == null) return "UNASSIGNED";
        return assigneeActorId.equals(operatorId) ? "MINE" : "OTHER";
    }

    @Override
    @Transactional(readOnly = true)
    public AuditExceptionCaseResponse get(UUID caseId) {
        TenantContext ctx = requireContext();
        requireRole001ForRead();
        return toResponse(loadExisting(ctx, caseId));
    }

    // ==================== 认领 ====================

    @Override
    @Transactional
    public AuditExceptionCaseResponse claim(UUID caseId, long expectedVersion) {
        TenantContext ctx = requireContext();
        requireRole001ForWrite(ctx, "claimAuditExceptionCase");
        AuditExceptionCase current = loadForWrite(ctx, caseId, "claimAuditExceptionCase");
        requireVersion(current, expectedVersion);

        if (AuditExceptionCase.STATUS_IN_PROGRESS.equals(current.getStatus())
                && ctx.operatorId().equals(current.getAssigneeActorId())) {
            return toResponse(current); // 当前处理人同版本重试：无副作用
        }
        if (!AuditExceptionCase.STATUS_OPEN.equals(current.getStatus())
                || current.getAssigneeActorId() != null) {
            throw stateConflict();
        }
        current.setStatus(AuditExceptionCase.STATUS_IN_PROGRESS);
        current.setAssigneeActorId(ctx.operatorId());
        persistAndAudit(ctx, current, expectedVersion, ACTION_CLAIMED,
                AuditExceptionCase.STATUS_OPEN, AuditExceptionCase.STATUS_IN_PROGRESS, null,
                context("sourceAuditEventId", current.getSourceAuditEventId(),
                        "assigneeActorId", ctx.operatorId()));
        return toResponse(current);
    }

    // ==================== 转派 ====================

    @Override
    @Transactional
    public AuditExceptionCaseResponse reassign(UUID caseId, long expectedVersion, UUID assigneeActorId) {
        TenantContext ctx = requireContext();
        requireRole001ForWrite(ctx, "reassignAuditExceptionCase");
        if (assigneeActorId == null) {
            throw validation("assigneeActorId 不能为空");
        }
        AuditExceptionCase current = loadForWrite(ctx, caseId, "reassignAuditExceptionCase");
        requireVersion(current, expectedVersion);

        boolean assignable = (AuditExceptionCase.STATUS_OPEN.equals(current.getStatus())
                || AuditExceptionCase.STATUS_IN_PROGRESS.equals(current.getStatus()))
                && current.getAssigneeActorId() != null;
        if (!assignable) {
            throw stateConflict();
        }
        ExceptionCaseAssigneeEligibilityPort.AssigneeStatus eligibility =
                eligibilityPort.evaluate(ctx.tenantId(), ctx.communityId(), assigneeActorId);
        if (eligibility == ExceptionCaseAssigneeEligibilityPort.AssigneeStatus.UNKNOWN) {
            rejectThenThrow(ctx, "reassignAuditExceptionCase", "NOT_FOUND", HttpStatus.NOT_FOUND,
                    "转派目标不存在或不可见");
        }
        if (eligibility == ExceptionCaseAssigneeEligibilityPort.AssigneeStatus.INELIGIBLE) {
            throw validation("转派目标必须是当前社区 ACTIVE 且具有 ROLE-001 的内部账号");
        }
        if (assigneeActorId.equals(current.getAssigneeActorId())) {
            return toResponse(current); // 转派给当前处理人：无副作用
        }
        UUID previous = current.getAssigneeActorId();
        current.setAssigneeActorId(assigneeActorId);
        persistAndAudit(ctx, current, expectedVersion, ACTION_REASSIGNED,
                current.getStatus(), current.getStatus(), null,
                context("sourceAuditEventId", current.getSourceAuditEventId(),
                        "previousAssigneeActorId", previous, "assigneeActorId", assigneeActorId));
        return toResponse(current);
    }

    // ==================== 关闭 ====================

    @Override
    @Transactional
    public AuditExceptionCaseResponse close(UUID caseId, long expectedVersion, String resolution, String reason) {
        TenantContext ctx = requireContext();
        requireRole001ForWrite(ctx, "closeAuditExceptionCase");
        AuditExceptionCase current = loadForWrite(ctx, caseId, "closeAuditExceptionCase");
        // 所有命令先比较 If-Match：过期版本优先 409，再校验结论/原因格式
        requireVersion(current, expectedVersion);
        String resolutionValue = validateResolution(resolution);
        String reasonValue = validateReason(reason);

        if (!AuditExceptionCase.STATUS_OPEN.equals(current.getStatus())
                && !AuditExceptionCase.STATUS_IN_PROGRESS.equals(current.getStatus())) {
            throw stateConflict();
        }
        String fromState = current.getStatus();
        current.setStatus(AuditExceptionCase.STATUS_CLOSED);
        current.setResolution(resolutionValue);
        current.setReason(reasonValue);
        current.setClosedByActorId(ctx.operatorId());
        current.setClosedAt(clock.instant());
        persistAndAudit(ctx, current, expectedVersion, ACTION_CLOSED,
                fromState, AuditExceptionCase.STATUS_CLOSED, reasonValue,
                context("sourceAuditEventId", current.getSourceAuditEventId(),
                        "resolution", resolutionValue, "assigneeActorId", current.getAssigneeActorId()));
        return toResponse(current);
    }

    // ==================== 重开 ====================

    @Override
    @Transactional
    public AuditExceptionCaseResponse reopen(UUID caseId, long expectedVersion, String reason) {
        TenantContext ctx = requireContext();
        requireRole001ForWrite(ctx, "reopenAuditExceptionCase");
        AuditExceptionCase current = loadForWrite(ctx, caseId, "reopenAuditExceptionCase");
        // 所有命令先比较 If-Match：过期版本优先 409，再校验原因格式
        requireVersion(current, expectedVersion);
        String reasonValue = validateReason(reason);

        if (!AuditExceptionCase.STATUS_CLOSED.equals(current.getStatus())) {
            throw stateConflict();
        }
        String previousResolution = current.getResolution();
        current.setStatus(AuditExceptionCase.STATUS_OPEN);
        current.setResolution(null);
        current.setReason(null);
        current.setClosedByActorId(null);
        current.setClosedAt(null);
        persistAndAudit(ctx, current, expectedVersion, ACTION_REOPENED,
                AuditExceptionCase.STATUS_CLOSED, AuditExceptionCase.STATUS_OPEN, reasonValue,
                context("sourceAuditEventId", current.getSourceAuditEventId(),
                        "previousResolution", previousResolution, "assigneeActorId", current.getAssigneeActorId()));
        return toResponse(current);
    }

    // ==================== 内部：事务与审计 ====================

    private void persistAndAudit(TenantContext ctx, AuditExceptionCase row, long expectedVersion,
                                 String action, String fromState, String toState, String reason,
                                 Map<String, Object> auditContext) {
        row.setUpdatedAt(clock.instant());
        if (repository.update(row, expectedVersion) == 0) {
            AuditExceptionCase latest = repository.findById(ctx.tenantId(), ctx.communityId(), row.getId())
                    .orElseThrow(AuditExceptionCaseServiceImpl::notFound);
            throw versionConflict(latest);
        }
        row.setVersion(expectedVersion + 1);
        emitSuccess(ctx, row, action, fromState, toState, reason, auditContext);
    }

    /** 成功审计与 Case 写入同事务；审计失败整体回滚并返回 500 AUDIT_UNAVAILABLE。 */
    private void emitSuccess(TenantContext ctx, AuditExceptionCase row, String action,
                             String fromState, String toState, String reason,
                             Map<String, Object> auditContext) {
        try {
            auditEventService.append(new OperationsEvent(
                    UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), clock.instant(),
                    AuditEventService.DOMAIN_OPERATIONS, AuditEventService.ACTOR_STAFF,
                    ctx.operatorId(), null, null, action, null, OBJECT_TYPE_CASE, row.getId(),
                    fromState, toState, AuditEventService.RESULT_SUCCESS, reason,
                    row.getId().toString(), auditContext));
        } catch (RuntimeException ex) {
            throw new BusinessException("AUDIT_UNAVAILABLE", HttpStatus.INTERNAL_SERVER_ERROR,
                    "审计写入失败，操作未生效");
        }
    }

    /** 拒绝审计使用独立事务；写失败返回 500，不透出隐藏对象。 */
    private void rejectThenThrow(TenantContext ctx, String operationId, String code,
                                 HttpStatus status, String message) {
        try {
            auditEventService.appendIsolated(new OperationsEvent(
                    UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), clock.instant(),
                    AuditEventService.DOMAIN_SECURITY, AuditEventService.ACTOR_STAFF,
                    ctx.operatorId(), null, ctx.operatorId(), ACTION_REJECTED, null,
                    OBJECT_TYPE_REJECT, ctx.communityId(), null, null,
                    AuditEventService.RESULT_REJECTED, null, null, context("operationId", operationId)));
        } catch (RuntimeException ex) {
            throw new BusinessException("AUDIT_UNAVAILABLE", HttpStatus.INTERNAL_SERVER_ERROR,
                    "拒绝审计写入失败");
        }
        throw new BusinessException(code, status, message);
    }

    // ==================== 内部：加载与校验 ====================

    private AuditExceptionCase loadForWrite(TenantContext ctx, UUID caseId, String operationId) {
        if (caseId == null) {
            throw validation("caseId 不能为空");
        }
        return repository.findById(ctx.tenantId(), ctx.communityId(), caseId)
                .orElseThrow(() -> {
                    rejectThenThrow(ctx, operationId, "NOT_FOUND", HttpStatus.NOT_FOUND, "Case 不存在或不可见");
                    return new IllegalStateException("unreachable");
                });
    }

    private AuditExceptionCase loadExisting(TenantContext ctx, UUID caseId) {
        if (caseId == null) {
            throw validation("caseId 不能为空");
        }
        return repository.findById(ctx.tenantId(), ctx.communityId(), caseId)
                .orElseThrow(AuditExceptionCaseServiceImpl::notFound);
    }

    private static void requireVersion(AuditExceptionCase current, long expectedVersion) {
        if (current.getVersion() == null || current.getVersion() != expectedVersion) {
            throw versionConflict(current);
        }
    }

    private static List<String> resolveStatuses(String status) {
        if (status == null || status.isBlank()) {
            return List.of(AuditExceptionCase.STATUS_OPEN, AuditExceptionCase.STATUS_IN_PROGRESS);
        }
        String normalized = status.trim().toUpperCase(java.util.Locale.ROOT);
        if (!Set.of(AuditExceptionCase.STATUS_OPEN, AuditExceptionCase.STATUS_IN_PROGRESS,
                AuditExceptionCase.STATUS_CLOSED).contains(normalized)) {
            throw validation("status 必须是 OPEN、IN_PROGRESS 或 CLOSED");
        }
        return List.of(normalized);
    }

    private static String validateResolution(String resolution) {
        if (!AuditExceptionCase.RESOLUTION_FIXED.equals(resolution)
                && !AuditExceptionCase.RESOLUTION_FALSE_POSITIVE.equals(resolution)) {
            throw validation("resolution 必须是 FIXED 或 FALSE_POSITIVE");
        }
        return resolution;
    }

    private static String validateReason(String raw) {
        if (raw == null) {
            throw validation("原因不能为空");
        }
        String trimmed = raw.trim();
        int codePoints = trimmed.codePointCount(0, trimmed.length());
        if (codePoints < 1 || codePoints > REASON_MAX_CODE_POINTS) {
            // 不回显原因内容
            throw validation("原因需为去除首尾空白后 1–500 个字符");
        }
        return trimmed;
    }

    private void requireRole001ForRead() {
        if (!currentRoles().contains("ROLE-001")) {
            throw forbidden();
        }
    }

    private void requireRole001ForWrite(TenantContext ctx, String operationId) {
        if (!currentRoles().contains("ROLE-001")) {
            rejectThenThrow(ctx, operationId, "FORBIDDEN", HttpStatus.FORBIDDEN,
                    "仅 ROLE-001 可处置审计异常 Case");
        }
    }

    private static Set<String> currentRoles() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null ? Set.of() : authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    private static TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null || ctx.tenantId() == null || ctx.communityId() == null || ctx.operatorId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "缺少可信身份上下文");
        }
        return ctx;
    }

    private static BusinessException validation(String message) {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, message);
    }

    private static BusinessException toolArgument(String message) {
        return new BusinessException("INVALID_TOOL_ARGUMENT", HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    private static BusinessException forbidden() {
        return new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "仅 ROLE-001 可访问审计异常 Case");
    }

    private static BusinessException stateConflict() {
        return new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前状态不满足该操作的前置条件");
    }

    private static BusinessException notFound() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "Case 不存在或不可见");
    }

    private static BusinessException versionConflict(AuditExceptionCase latest) {
        return new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                "版本冲突：当前版本 " + (latest == null || latest.getVersion() == null ? "unknown" : latest.getVersion()));
    }

    private static Map<String, Object> context(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    // ==================== 内部：映射 ====================

    private static AuditExceptionCaseResponse toResponse(AuditExceptionCase row) {
        return new AuditExceptionCaseResponse(
                row.getId(), row.getSourceAuditEventId(), sourceEvent(row), row.getStatus(),
                row.getAssigneeActorId(), row.getCreatedByActorId(), row.getResolution(), row.getReason(),
                row.getClosedByActorId(), row.getClosedAt(), row.getCreatedAt(), row.getUpdatedAt(),
                row.getVersion() == null ? 0L : row.getVersion());
    }

    private static AuditExceptionCaseListItem toListItem(AuditExceptionCase row) {
        return new AuditExceptionCaseListItem(
                row.getId(), row.getSourceAuditEventId(), sourceEvent(row), row.getStatus(),
                row.getAssigneeActorId(), row.getCreatedAt(), row.getUpdatedAt(),
                row.getVersion() == null ? 0L : row.getVersion());
    }

    private static AuditExceptionCaseSourceEvent sourceEvent(AuditExceptionCase row) {
        return new AuditExceptionCaseSourceEvent(row.getSourceOccurredAt(), row.getSourceBusinessDomain(),
                row.getSourceAction(), row.getSourceResult());
    }
}
