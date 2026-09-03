package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.operations.domain.FailedTask;
import com.propertyagent.server.operations.dto.FailedTaskResponse;
import com.propertyagent.server.operations.repository.FailedTaskRepository;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 失败任务接管命令服务（M8-3e）。
 *
 * <p>原子操作：创建 FAILED_TASK WorkItem + FAILED→TAKEN_OVER 状态转换。
 * 角色域校验、版本冲突、状态冲突均在此层处理。</p>
 */
@Service
public class FailedTaskTakeoverService {

    private static final Logger log = LoggerFactory.getLogger(FailedTaskTakeoverService.class);

    private final FailedTaskRepository failedTaskRepository;
    private final WorkItemService workItemService;
    private final ApplicationEventPublisher eventPublisher;

    public FailedTaskTakeoverService(FailedTaskRepository failedTaskRepository,
                                      WorkItemService workItemService,
                                      ApplicationEventPublisher eventPublisher) {
        this.failedTaskRepository = failedTaskRepository;
        this.workItemService = workItemService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public FailedTaskResponse takeover(UUID failedTaskId, String idempotencyKey,
                                        String ifMatch, String requestHash) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new IllegalStateException("TenantContext not available");
        }

        // 1. 查询 FailedTask
        FailedTask ft = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElseThrow(() -> new com.propertyagent.server.shared.BusinessException(
                        "NOT_FOUND", org.springframework.http.HttpStatus.NOT_FOUND,
                        "失败任务不存在或不属于当前 Tenant"));

        // 2. 角色域校验
        validateDomainAccess(ft.getBusinessDomain());

        // 3. Idempotency-Key 校验
        String businessKey = "failed-task:takeover:" + failedTaskId;
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            java.util.Optional<UUID> existing = workItemService.findByBusinessKey(ctx.tenantId(), businessKey);
            if (existing.isPresent()) {
                // 幂等重放 — 返回当前状态
                FailedTask current = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                        .orElse(ft);
                log.info("takeover_idempotent_replay failedTaskId={} workItemId={}", failedTaskId, existing.get());
                return FailedTaskQueryService.toResponse(current);
            }
        }

        // 4. If-Match 版本校验
        long expectedVersion;
        try {
            expectedVersion = ifMatch != null ? Long.parseLong(ifMatch) : -1;
        } catch (NumberFormatException e) {
            throw new com.propertyagent.server.shared.BusinessException(
                    "VALIDATION_FAILED", org.springframework.http.HttpStatus.BAD_REQUEST,
                    "If-Match 版本号无效");
        }
        if (expectedVersion < 0) {
            throw new com.propertyagent.server.shared.BusinessException(
                    "VALIDATION_FAILED", org.springframework.http.HttpStatus.BAD_REQUEST,
                    "If-Match 版本号必填");
        }

        // 5. 状态校验
        if (!FailedTask.STATUS_FAILED.equals(ft.getStatus())) {
            throw new FailedTaskConflictException("STATE_CONFLICT",
                    "当前状态不允许接管: status=" + ft.getStatus(),
                    FailedTaskQueryService.toResponse(ft));
        }

        // 6. 创建 FAILED_TASK WorkItem（idempotent by businessKey）
        UUID workItemId = workItemService.createWorkItemIfAbsent(
                ctx.tenantId(), ctx.communityId(),
                "FAILED_TASK",
                failedTaskId,
                "失败任务接管: " + ft.getSourceType() + "/" + ft.getSourceId(),
                ctx.operatorId(),
                businessKey,
                ft.getBusinessDomain());

        // 7. FAILED → TAKEN_OVER（版本条件 + 状态条件）
        int rows = failedTaskRepository.takeoverWithVersion(
                ctx.tenantId(), ctx.communityId(), failedTaskId,
                expectedVersion, ctx.operatorId(), workItemId);

        if (rows == 0) {
            // 版本冲突或状态已变化 — 重新查询当前状态
            FailedTask current = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                    .orElse(ft);
            throw new FailedTaskConflictException("VERSION_CONFLICT",
                    "版本冲突，当前版本=" + current.getVersion(),
                    FailedTaskQueryService.toResponse(current));
        }

        // 8. 发布审计事件
        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                ctx.tenantId(), ctx.communityId(),
                Instant.now(),
                ft.getBusinessDomain(),
                AuditEventService.ACTOR_STAFF,
                ctx.operatorId(), null,
                null,
                "FAILED_TASK_TAKEN_OVER", null,
                "failed_task", failedTaskId,
                FailedTask.STATUS_FAILED, FailedTask.STATUS_TAKEN_OVER,
                AuditEventService.RESULT_SUCCESS,
                null, ft.getCorrelationId(),
                java.util.Map.of("sourceType", ft.getSourceType(),
                        "sourceId", ft.getSourceId().toString(),
                        "workItemId", workItemId.toString())));

        // 9. 返回最新状态
        FailedTask updated = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElse(ft);
        log.info("takeover_succeeded failedTaskId={} workItemId={} version={}",
                failedTaskId, workItemId, updated.getVersion());
        return FailedTaskQueryService.toResponse(updated);
    }

    private void validateDomainAccess(String businessDomain) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return;

        Set<String> roles = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());

        if (roles.contains("ROLE-001")) return; // 全域

        Set<String> allowed = new java.util.HashSet<>();
        if (roles.contains("ROLE-002")) allowed.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        if (roles.contains("ROLE-003")) {
            allowed.add(AuditEventService.DOMAIN_BILLING);
            allowed.add(AuditEventService.DOMAIN_COLLECTION);
        }

        if (!allowed.contains(businessDomain)) {
            throw new com.propertyagent.server.shared.BusinessException(
                    "FORBIDDEN", org.springframework.http.HttpStatus.FORBIDDEN,
                    "当前角色无权操作该业务域: " + businessDomain);
        }
    }
}
