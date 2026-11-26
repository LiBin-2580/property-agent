package com.propertyagent.server.approval.application;

import com.propertyagent.server.approval.api.*;
import com.propertyagent.server.approval.dto.ApprovalDtos;
import com.propertyagent.server.approval.repository.ApprovalRequestRepository;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ApprovalRequestApplicationService implements ApprovalRequestService, StaffApprovalQueryPort {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Set<String> RISK_LEVELS = Set.of("L1", "L2", "L3");

    private final ApprovalRequestRepository repository;
    private final CurrentActorService actors;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<ApprovalActionExecutor> executorProvider;
    private final ApprovalStateService stateService;
    private final ApplicationEventPublisher eventPublisher;

    public ApprovalRequestApplicationService(ApprovalRequestRepository repository,
            CurrentActorService actors, JdbcTemplate jdbc, ObjectMapper objectMapper,
            ObjectProvider<ApprovalActionExecutor> executorProvider, ApprovalStateService stateService,
            ApplicationEventPublisher eventPublisher) {
        this.repository = repository; this.actors = actors; this.jdbc = jdbc;
        this.objectMapper = objectMapper; this.stateService = stateService;
        this.executorProvider = executorProvider;
        this.eventPublisher = eventPublisher;
    }

    @Override @Transactional
    public Created createWorkOrderAssignment(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, UUID requesterId, String requesterName,
            String reason, String payloadJson, UUID previousRequestId) {
        activate(tenantId, communityId);
        validatePrevious(tenantId, targetId, requesterId, previousRequestId);
        try {
            Instant expiresAt = Instant.now().plus(java.time.Duration.ofHours(24));
            UUID id = repository.insert(tenantId, communityId, requesterId, requesterName,
                    targetId, targetVersion, targetSummary, reason,
                    "批准后指派维修人员并进入 PENDING_ACCEPTANCE",
                    payloadJson, previousRequestId, expiresAt);
            return new Created(id, expiresAt);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "同一工单版本已有待审批请求");
        } catch (Exception ex) { throw new IllegalStateException("无法保存审批载荷", ex); }
    }

    @Override @Transactional
    public void invalidatePendingWorkOrderApprovals(UUID tenantId, UUID communityId,
            UUID workOrderId, String reason) {
        activate(tenantId, communityId);
        repository.invalidatePending(tenantId, communityId, workOrderId, reason);
    }

    @Override @Transactional
    public int expireCurrentTenant(Instant now) {
        TenantContext c = context(); activate(c.tenantId(), c.communityId());
        List<ExpiringApproval> expiring = jdbc.query(
                "SELECT id,community_id,action_type,target_id FROM approval_request "
                        + "WHERE tenant_id=? AND status='PENDING' AND expires_at<?",
                (rs, row) -> new ExpiringApproval(
                        rs.getObject("id", UUID.class),
                        rs.getObject("community_id", UUID.class),
                        rs.getString("action_type"), rs.getObject("target_id", UUID.class)),
                c.tenantId(), java.sql.Timestamp.from(now));
        int updated = 0;
        for (ExpiringApproval approval : expiring) {
            if (repository.expireOne(
                    c.tenantId(), approval.communityId(), approval.id(), now) == 1) {
                updated++;
                eventPublisher.publishEvent(new ApprovalTerminalEvent(
                        c.tenantId(), approval.communityId(), approval.actionType(),
                        approval.targetId(), "EXPIRED"));
            }
        }
        return updated;
    }

    @Override @Transactional
    public int expireApproval(UUID tenantId, UUID communityId, UUID approvalRequestId, Instant now) {
        return stateService.expireIfDueRequiresNew(
                tenantId, communityId, approvalRequestId, now);
    }

    @Override @Transactional
    public int invalidatePendingByTargetIds(UUID tenantId, java.util.List<UUID> targetIds, String reason) {
        if (targetIds == null || targetIds.isEmpty()) return 0;
        return jdbc.update(
                "UPDATE approval_request SET status='INVALIDATED', comment=?, updated_at=NOW(), version=version+1 "
                        + "WHERE tenant_id=? AND target_type='collectionTask' AND status='PENDING' "
                        + "AND target_id = ANY(?)",
                reason, tenantId, targetIds.toArray(new UUID[0]));
    }

    @Override @Transactional
    public int invalidatePendingCollectionLetterSend(UUID tenantId, UUID communityId, UUID taskId, String reason) {
        activate(tenantId, communityId);
        List<UUID> pending = jdbc.query("SELECT target_id FROM approval_request WHERE tenant_id=? AND community_id=? "
                        + "AND action_type='COLLECTION_LETTER_SEND' AND target_type='collectionTask' "
                        + "AND target_id=? AND status='PENDING'",
                (rs, row) -> rs.getObject(1, UUID.class), tenantId, communityId, taskId);
        int count = jdbc.update("UPDATE approval_request SET status='INVALIDATED', comment=?, updated_at=NOW(), "
                        + "version=version+1 WHERE tenant_id=? AND community_id=? AND action_type='COLLECTION_LETTER_SEND' "
                        + "AND target_type='collectionTask' AND target_id=? AND status='PENDING'",
                reason, tenantId, communityId, taskId);
        if (count > 0) pending.forEach(target -> eventPublisher.publishEvent(new ApprovalTerminalEvent(
                tenantId, communityId, "COLLECTION_LETTER_SEND", target, "INVALIDATED")));
        return count;
    }

    @Override @Transactional
    public Created createCollectionResume(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID previousRequestId,
            RequesterType requesterType, UUID requesterId, String requesterName) {
        activate(tenantId, communityId);
        try {
            Instant expiresAt = Instant.now().plus(java.time.Duration.ofHours(24));
            UUID id = repository.insertWithActionType(tenantId, communityId,
                    requesterId, requesterName, requesterType.name(),
                    "COLLECTION_RESUME", "serviceDispute", targetId, targetVersion, targetSummary,
                    "恢复催缴审批", "关闭争议并恢复暂停任务", payloadJson, previousRequestId,
                    expiresAt, true);
            return new Created(id, expiresAt);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "同一争议版本已有待审批请求");
        } catch (Exception ex) { throw new IllegalStateException("无法保存审批载荷", ex); }
    }

    @Override @Transactional
    public Created createCollectionLetterSend(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID previousRequestId,
            RequesterType requesterType, UUID requesterId, String requesterName) {
        activate(tenantId, communityId);
        try {
            Instant expiresAt = Instant.now().plus(java.time.Duration.ofHours(24));
            UUID id = repository.insertWithActionType(tenantId, communityId,
                    requesterId, requesterName, requesterType.name(),
                    "COLLECTION_LETTER_SEND", "collectionTask", targetId, targetVersion, targetSummary,
                    "催缴函发送审批", "发送正式催缴函", payloadJson, previousRequestId,
                    expiresAt, true);
            return new Created(id, expiresAt);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "同一任务版本已有待审批请求");
        } catch (Exception ex) { throw new IllegalStateException("无法保存审批载荷", ex); }
    }

    @Override @Transactional
    public Created createChargeStandardAdjustment(UUID tenantId, UUID communityId, UUID targetId,
            long targetVersion, String targetSummary, String payloadJson, UUID requesterId,
            String requesterName) {
        activate(tenantId, communityId);
        try {
            Instant expiresAt = Instant.now().plus(java.time.Duration.ofHours(24));
            UUID id = repository.insertWithActionType(tenantId, communityId,
                    requesterId, requesterName, RequesterType.STAFF.name(),
                    "CHARGE_STANDARD_ADJUSTMENT", "chargeStandardAdjustment", targetId, targetVersion,
                    targetSummary, "收费标准调价审批", "批准后按生效日期调整收费标准", payloadJson,
                    null, expiresAt, true);
            return new Created(id, expiresAt);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "该调整申请已有待审批请求");
        } catch (Exception ex) { throw new IllegalStateException("无法保存审批载荷", ex); }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findPendingCollectionLetterSend(UUID tenantId, UUID communityId,
            UUID taskId, long targetVersion) {
        activate(tenantId, communityId);
        List<UUID> rows = jdbc.query("SELECT id FROM approval_request WHERE tenant_id=? AND community_id=? "
                        + "AND action_type='COLLECTION_LETTER_SEND' AND target_type='collectionTask' "
                        + "AND target_id=? AND target_version=? AND status='PENDING' AND expires_at>? "
                        + "ORDER BY created_at DESC,id DESC LIMIT 1",
                (rs, row) -> rs.getObject(1, UUID.class), tenantId, communityId, taskId,
                targetVersion, java.sql.Timestamp.from(Instant.now()));
        return rows.stream().findFirst();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RequesterType> findCollectionLetterRequester(UUID tenantId, UUID communityId,
            UUID approvalRequestId) {
        activate(tenantId, communityId);
        return jdbc.query("SELECT requester_type FROM approval_request WHERE tenant_id=? AND community_id=? "
                        + "AND id=? AND action_type='COLLECTION_LETTER_SEND'",
                (rs, row) -> rs.getString(1), tenantId, communityId, approvalRequestId)
                .stream().findFirst().map(RequesterType::valueOf);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApprovalDtos.ApprovalRequestPage list(String status, String scope, long offset, int limit) {
        return list(status, scope, null, null, null, offset, limit);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApprovalDtos.ApprovalRequestPage list(String status, String scope, LocalDate createdFrom,
            LocalDate createdTo, String riskLevel, long offset, int limit) {
        TenantContext c = context();
        return list(status, scope, createdFrom, createdTo, riskLevel, offset, limit,
                currentRoles(), c.operatorId());
    }

    /**
     * 显式角色/操作者入参版（D8）：工具分支经 HMAC 认证没有员工会话，须由调用方传入
     * {@code roles} 与 {@code operatorId} 以复用管理页同等的可见范围；HTTP 路径语义不变。
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApprovalDtos.ApprovalRequestPage list(String status, String scope, LocalDate createdFrom,
            LocalDate createdTo, String riskLevel, long offset, int limit,
            Set<String> roles, UUID operatorId) {
        TenantContext c = context();
        activate(c.tenantId(), c.communityId());
        validateListFilters(createdFrom, createdTo, riskLevel);
        String effectiveStatus = "pending".equals(scope) ? "PENDING" : status;
        // 三种 scope 沿用相同的角色可见并集，pending 额外限定状态。
        ApprovalVisibilityScope visibleScope = visibleScope(roles, operatorId);
        if (visibleScope.conditions().isEmpty()) {
            return new ApprovalDtos.ApprovalRequestPage(offset, limit, 0, List.of(),
                    new ApprovalDtos.ApprovalRiskCounts(0, 0, 0));
        }
        Instant from = createdFrom == null ? null : createdFrom.atStartOfDay(SHANGHAI).toInstant();
        Instant before = createdTo == null ? null : createdTo.plusDays(1).atStartOfDay(SHANGHAI).toInstant();
        var filter = new ApprovalRequestRepository.ReadFilter(c.tenantId(), c.communityId(), effectiveStatus,
                from, before, riskLevel, visibleScope.conditions(), visibleScope.parameters());
        var items = repository.list(filter, offset, limit);
        var riskCounts = repository.countByRisk(filter);
        return new ApprovalDtos.ApprovalRequestPage(offset, limit, riskCounts.total(), items, riskCounts);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StaffApprovalQueryPort.Result queryApprovalsForTool(
            String status, String scope, LocalDate createdFrom,
            LocalDate createdTo, long offset, int limit,
            Set<String> roles, UUID operatorId) {
        var page = list(status, scope, createdFrom, createdTo, null, offset, limit, roles, operatorId);
        var items = page.items().stream()
                .map(r -> new StaffApprovalQueryPort.Item(
                        r.id(), r.actionType(), r.status(), r.riskLevel(), r.createdAt()))
                .toList();
        return new StaffApprovalQueryPort.Result(page.total(), items);
    }

    private void validateListFilters(LocalDate createdFrom, LocalDate createdTo, String riskLevel) {
        if ((createdFrom != null && (createdFrom.getYear() < 1 || createdFrom.getYear() > 9999))
                || (createdTo != null && (createdTo.getYear() < 1 || createdTo.getYear() > 9999))) {
            throw validation("提交日期年份必须在 0001 至 9999 之间");
        }
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw validation("提交日期起点不得晚于终点");
        }
        if (riskLevel != null && !RISK_LEVELS.contains(riskLevel)) {
            throw validation("风险等级必须为 L1、L2 或 L3");
        }
    }

    /** 与审批待办列表共用可见范围，仅返回当前账号可读的 PENDING 项目数。 */
    @Transactional(readOnly = true, propagation = Propagation.NESTED)
    public long countVisiblePending() {
        TenantContext c = context();
        return countVisiblePending(currentRoles(), c.operatorId());
    }

    /** 供内部看板工具显式传入角色与操作者，不依赖 SecurityContext。 */
    @Transactional(readOnly = true, propagation = Propagation.NESTED)
    public long countVisiblePending(Set<String> roles, UUID operatorId) {
        TenantContext c = context();
        activate(c.tenantId(), c.communityId());
        ApprovalVisibilityScope visibleScope = visibleScope(roles, operatorId);
        if (visibleScope.conditions().isEmpty()) return 0;
        return repository.count(new ApprovalRequestRepository.ReadFilter(c.tenantId(), c.communityId(), "PENDING",
                null, null, null, visibleScope.conditions(), visibleScope.parameters()));
    }

    boolean hasVisiblePendingScope() {
        return hasVisiblePendingScope(currentRoles(), context().operatorId());
    }

    /** 供内部看板工具显式传入角色与操作者，不依赖 SecurityContext。 */
    boolean hasVisiblePendingScope(Set<String> roles, UUID operatorId) {
        context();
        return !visibleScope(roles, operatorId).conditions().isEmpty();
    }

    private ApprovalVisibilityScope visibleScope(Set<String> roles, UUID operatorId) {
        java.util.List<String> conditions = new java.util.ArrayList<>();
        java.util.List<Object> parameters = new java.util.ArrayList<>();
        if (roles.contains("ROLE-002")) {
            conditions.add("requester_id=?");
            parameters.add(operatorId);
        }
        if (roles.contains("ROLE-001")) conditions.add("requires_role003=false");
        if (roles.contains("ROLE-003")) conditions.add("requires_role003=true");
        return new ApprovalVisibilityScope(conditions, parameters);
    }

    private Set<String> currentRoles() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return Set.of();
        return auth.getAuthorities().stream()
                .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    private record ApprovalVisibilityScope(java.util.List<String> conditions, java.util.List<Object> parameters) { }

    @Transactional(readOnly = true)
    public ApprovalDtos.ApprovalRequestResponse get(UUID id) {
        TenantContext c = context(); activate(c.tenantId(), c.communityId());
        return repository.find(c.tenantId(), id).filter(this::canRead).orElseThrow(this::notFound);
    }

    @Transactional(readOnly = true)
    public ApprovalDtos.ApprovalActivityResponse activity(UUID id) {
        TenantContext c = context();
        activate(c.tenantId(), c.communityId());
        var row = repository.findActivity(c.tenantId(), c.communityId(), id)
                .filter(snapshot -> canRead(snapshot.requesterId(), snapshot.requiresRole003()))
                .orElseThrow(this::notFound);
        var created = new ApprovalDtos.ApprovalActivityEvent("CREATED", row.createdAt(), row.requesterName());
        if ("PENDING".equals(row.status())) {
            return new ApprovalDtos.ApprovalActivityResponse(List.of(created));
        }
        boolean system = "EXPIRED".equals(row.status()) || "INVALIDATED".equals(row.status());
        Instant occurredAt = system ? row.updatedAt() : row.decidedAt();
        if (occurredAt == null) {
            return new ApprovalDtos.ApprovalActivityResponse(List.of(created));
        }
        var terminal = new ApprovalDtos.ApprovalActivityEvent(row.status(), occurredAt,
                system ? null : row.decidedByName());
        return new ApprovalDtos.ApprovalActivityResponse(List.of(created, terminal));
    }

    @Transactional(noRollbackFor = ApprovalExpiredException.class)
    public ApprovalDtos.ApprovalCommandResult approve(UUID id, String ifMatch, String key,
            ApprovalDtos.ApprovalDecisionRequest request) {
        validateKey(key);
        TenantContext c = context(); activate(c.tenantId(), c.communityId());
        ApprovalDtos.ApprovalRequestResponse approval = findForDecision(c, id);
        requireDecisionRole(approval);
        String requestHash = hash(id + "|" + ifMatch + "|" + request.comment() + "|" + request.repairerId());
        String replay = existingReplay(c.tenantId(), key, requestHash);
        if (replay != null) {
            try { return new ApprovalDtos.ApprovalCommandResult(objectMapper.readValue(replay,
                    ApprovalDtos.ApprovalRequestResponse.class), true); }
            catch (Exception ex) { throw new IllegalStateException("审批幂等快照损坏", ex); }
        }
        requirePending(approval);
        requireExpectedVersion(approval, ifMatch);
        ensureNotExpiredLocked(c, approval);
        replay = claimOrReplay(c.tenantId(), key, requestHash);
        if (replay != null) {
            try { return new ApprovalDtos.ApprovalCommandResult(objectMapper.readValue(replay,
                    ApprovalDtos.ApprovalRequestResponse.class), true); }
            catch (Exception ex) { throw new IllegalStateException("审批幂等快照损坏", ex); }
        }
        ApprovalActionExecutor executor = executorProvider.orderedStream()
                .filter(candidate -> candidate.actionType().equals(approval.actionType()))
                .findFirst().orElse(null);
        if (executor == null) throw new BusinessException("EXECUTOR_NOT_IMPLEMENTED",
                HttpStatus.CONFLICT, "该审批动作尚未实现执行器");
        String payloadJson = repository.payloadJson(c.tenantId(), approval.id());
        if (request.repairerId() != null) {
            try { Map<String, Object> payload = objectMapper.readValue(payloadJson, Map.class); payload.put("repairerId", request.repairerId().toString()); payloadJson = objectMapper.writeValueAsString(payload); }
            catch (Exception ex) { throw new IllegalStateException("审批载荷损坏", ex); }
        }
        ApprovalActionContext action = actionContext(c, approval, payloadJson);
        try { executor.validate(action); }
        catch (BusinessException ex) {
            if ("STATE_CONFLICT".equals(ex.getCode()) || "VERSION_CONFLICT".equals(ex.getCode())) {
                invalidateAfterRollback(c, approval, ex.getMessage());
            }
            throw ex;
        }
        try {
            executor.execute(action);
        } catch (BusinessException ex) {
            if ("STATE_CONFLICT".equals(ex.getCode()) || "VERSION_CONFLICT".equals(ex.getCode())) {
                invalidateAfterRollback(c, approval, ex.getMessage());
            }
            throw ex;
        }
        update(c, approval.id(), ifMatch, "APPROVED", request.comment());
        emitApprovalAudit(c, approval, "APPROVED", request.comment());
        ApprovalDtos.ApprovalRequestResponse response = repository.find(c.tenantId(), id)
                .orElseThrow(this::notFound);
        completeIdempotency(c.tenantId(), key, response);
        return new ApprovalDtos.ApprovalCommandResult(response, false);
    }

    @Transactional(noRollbackFor = ApprovalExpiredException.class)
    public ApprovalDtos.ApprovalRequestResponse reject(UUID id, String ifMatch,
            ApprovalDtos.ApprovalDecisionRequest r) { return decision(id, ifMatch, r.comment(), "REJECTED"); }
    @Transactional(noRollbackFor = ApprovalExpiredException.class)
    public ApprovalDtos.ApprovalRequestResponse returnRequest(UUID id, String ifMatch,
            ApprovalDtos.ApprovalDecisionRequest r) { return decision(id, ifMatch, r.comment(), "RETURNED"); }
    @Transactional(noRollbackFor = ApprovalExpiredException.class)
    public ApprovalDtos.ApprovalRequestResponse withdraw(UUID id, String ifMatch) {
        TenantContext c = context(); activate(c.tenantId(), c.communityId());
        ApprovalDtos.ApprovalRequestResponse a = findForDecision(c, id);
        requirePending(a);
        requireExpectedVersion(a, ifMatch);
        ensureNotExpiredLocked(c, a);
        if (!c.operatorId().equals(a.requesterId())) throw new BusinessException("FORBIDDEN",
                HttpStatus.FORBIDDEN, "仅发起人可撤回");
        update(c, id, ifMatch, "WITHDRAWN", null);
        emitApprovalAudit(c, a, "WITHDRAWN", null);
        publishTerminal(c, a, "WITHDRAWN");
        return repository.find(c.tenantId(), id).orElseThrow(this::notFound);
    }

    private ApprovalDtos.ApprovalRequestResponse decision(UUID id, String ifMatch, String comment,
            String status) {
        TenantContext c = context(); activate(c.tenantId(), c.communityId());
        ApprovalDtos.ApprovalRequestResponse a = findForDecision(c, id);
        requirePending(a); requireDecisionRole(a); requireExpectedVersion(a, ifMatch);
        ensureNotExpiredLocked(c, a); update(c, id, ifMatch, status, comment);
        emitApprovalAudit(c, a, status, comment);
        publishTerminal(c, a, status);
        return repository.find(c.tenantId(), id).orElseThrow(this::notFound);
    }

    private void validatePrevious(UUID tenantId, UUID targetId, UUID requesterId, UUID previousId) {
        if (previousId == null) return;
        ApprovalDtos.ApprovalRequestResponse previous = repository.find(tenantId, previousId)
                .orElseThrow(() -> validation("previousRequestId 无效"));
        if (!"RETURNED".equals(previous.status()) || !targetId.equals(previous.targetId())
                || !requesterId.equals(previous.requesterId())
                || !"WORK_ORDER_ASSIGNMENT".equals(previous.actionType()))
            throw validation("previousRequestId 必须指向同一发起人的已退回同目标审批");
    }

    private void requireDecisionRole(ApprovalDtos.ApprovalRequestResponse a) {
        if (a.requiresRole003() ? !has("ROLE-003") : !has("ROLE-001")) throw forbidden();
    }
    private boolean canRead(ApprovalDtos.ApprovalRequestResponse a) {
        return canRead(a.requesterId(), a.requiresRole003());
    }
    private boolean canRead(UUID requesterId, boolean requiresRole003) {
        TenantContext c = context();
        if (has("ROLE-002") && Objects.equals(c.operatorId(), requesterId)) return true;
        if (has("ROLE-003") && requiresRole003) return true;
        if (has("ROLE-001") && !requiresRole003) return true;
        return false;
    }
    private ApprovalActionContext actionContext(TenantContext c,
            ApprovalDtos.ApprovalRequestResponse a, String payloadJson) {
        String name = actors.currentInternalActor().map(CurrentActorService.InternalActor::displayName)
                .orElse("物业工作人员");
        return new ApprovalActionContext(a.id(), c.tenantId(), c.communityId(), a.targetId(),
                Long.parseLong(a.targetVersion()), c.operatorId(), name, payloadJson);
    }
    private void update(TenantContext c, UUID id, String ifMatch, String target, String comment) {
        long version; try { version = Long.parseLong(ifMatch); }
        catch (Exception ex) { throw validation("If-Match 无效"); }
        String name = actors.currentInternalActor().map(CurrentActorService.InternalActor::displayName)
                .orElse("物业工作人员");
        if (repository.decide(c.tenantId(), id, version, "PENDING", target, c.operatorId(), name, comment) != 1)
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "审批版本已变化");
    }
    private String claimOrReplay(UUID tenantId, String key, String requestHash) {
        String replay = existingReplay(tenantId, key, requestHash);
        if (replay != null) return replay;
        int inserted = jdbc.update("INSERT INTO idempotency_record(tenant_id,key,request_hash,status,created_at,expires_at) VALUES(?,?,?,'RUNNING',NOW(),NOW()+INTERVAL '24 hours') ON CONFLICT (tenant_id,key) DO NOTHING", tenantId, key, requestHash);
        return inserted == 1 ? null : claimOrReplay(tenantId, key, requestHash);
    }
    private String existingReplay(UUID tenantId, String key, String requestHash) {
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT request_hash,status,response FROM idempotency_record WHERE tenant_id=? AND key=?", tenantId, key);
        if (rows.isEmpty()) return null;
        Map<String,Object> row = rows.get(0);
        if (!requestHash.equals(row.get("request_hash"))) throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "幂等键载荷冲突");
        if ("RUNNING".equals(row.get("status"))) throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求处理中");
        return String.valueOf(row.get("response"));
    }
    private void completeIdempotency(UUID tenantId, String key, Object response) {
        try { jdbc.update("UPDATE idempotency_record SET status='COMPLETED',response=?::jsonb WHERE tenant_id=? AND key=?", objectMapper.writeValueAsString(response), tenantId, key); }
        catch (Exception ex) { throw new IllegalStateException("无法保存审批幂等快照", ex); }
    }
    private static String hash(String value) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }
    private void validateKey(String key) { if (key == null || key.isBlank() || key.length() > 64) throw validation("Idempotency-Key 必填且不超过 64 字符"); }
    private void requirePending(ApprovalDtos.ApprovalRequestResponse a) { if (!"PENDING".equals(a.status())) throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "审批不在待处理状态"); }
    private void requireExpectedVersion(ApprovalDtos.ApprovalRequestResponse approval, String ifMatch) {
        long expected;
        try { expected = Long.parseLong(ifMatch); }
        catch (Exception ex) { throw validation("If-Match 无效"); }
        if (Long.parseLong(approval.version()) != expected) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "审批版本已变化");
        }
    }
    private void ensureNotExpiredLocked(TenantContext c, ApprovalDtos.ApprovalRequestResponse a) {
        if (!Instant.now().isBefore(a.expiresAt())) {
            if (repository.expireOne(c.tenantId(), c.communityId(), a.id(), Instant.now()) != 1) {
                throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "审批版本已变化");
            }
            publishTerminal(c, a, "EXPIRED");
            throw new ApprovalExpiredException();
        }
    }
    private void invalidateAfterRollback(TenantContext c,
                                         ApprovalDtos.ApprovalRequestResponse approval,
                                         String reason) {
        Runnable invalidate = () -> stateService.invalidateRequiresNew(
                c.tenantId(), c.communityId(), approval.id(),
                Long.parseLong(approval.version()), reason);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invalidate.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                    invalidate.run();
                }
            }
        });
    }

    /** 审批决定审计事件（同事务 BEFORE_COMMIT，固定 L2）。 */
    private void emitApprovalAudit(TenantContext c, ApprovalDtos.ApprovalRequestResponse approval,
                                    String decision, String comment) {
        String domain = resolveApprovalDomain(approval.actionType());
        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                c.tenantId(), c.communityId(),
                Instant.now(),
                domain,
                AuditEventService.ACTOR_STAFF,
                c.operatorId(),
                null,
                approval.requesterId(),
                "APPROVAL_DECISION",
                "L2",
                "approval_request", approval.id(),
                "PENDING", decision,
                AuditEventService.RESULT_SUCCESS,
                comment, null, null));
    }

    /** 审批动作类型 → 业务域映射。 */
    private static String resolveApprovalDomain(String actionType) {
        if (actionType == null) return AuditEventService.DOMAIN_APPROVAL;
        return switch (actionType) {
            case "WORK_ORDER_ASSIGNMENT" -> AuditEventService.DOMAIN_WORK_ORDER;
            case "COLLECTION_RESUME", "COLLECTION_LETTER_SEND" -> AuditEventService.DOMAIN_COLLECTION;
            default -> AuditEventService.DOMAIN_APPROVAL;
        };
    }
    private void publishTerminal(TenantContext c, ApprovalDtos.ApprovalRequestResponse approval,
                                 String status) {
        eventPublisher.publishEvent(new ApprovalTerminalEvent(
                c.tenantId(), c.communityId(), approval.actionType(), approval.targetId(), status));
    }
    private ApprovalDtos.ApprovalRequestResponse findForDecision(TenantContext c, UUID id) {
        ApprovalDtos.ApprovalRequestResponse initial = repository.find(c.tenantId(), id)
                .orElseThrow(this::notFound);
        if (!"COLLECTION_RESUME".equals(initial.actionType())) {
            return initial;
        }
        return repository.findForUpdate(c.tenantId(), id).orElseThrow(this::notFound);
    }
    private record ExpiringApproval(
            UUID id, UUID communityId, String actionType, UUID targetId) { }
    private void activate(UUID tenantId, UUID communityId) { jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString()); jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString()); }
    private TenantContext context() { TenantContext c = TenantContext.current(); if (c == null) throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证"); return c; }
    private boolean has(String role) { var a = SecurityContextHolder.getContext().getAuthentication(); return a != null && a.getAuthorities().stream().anyMatch(x -> role.equals(x.getAuthority())); }
    private BusinessException validation(String text) { return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, text); }
    private BusinessException forbidden() { return new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权审批该动作"); }
    private BusinessException notFound() { return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "审批不存在"); }
    private static final class ApprovalExpiredException extends BusinessException {
        private ApprovalExpiredException() {
            super("STATE_CONFLICT", HttpStatus.CONFLICT, "审批已过期");
        }
    }
}
