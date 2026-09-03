package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.FailedTaskRetryCommand;
import com.propertyagent.server.operations.api.FailedTaskSourceHandler;
import com.propertyagent.server.operations.api.FailedTaskSourceType;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.api.RetrySubmission;
import com.propertyagent.server.operations.api.SourceSnapshot;
import com.propertyagent.server.operations.domain.FailedTask;
import com.propertyagent.server.operations.dto.FailedTaskResponse;
import com.propertyagent.server.operations.dto.FailedTaskRetryResponse;
import com.propertyagent.server.operations.repository.FailedTaskRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 失败任务重试命令服务（M8-3f）。
 *
 * <p>前置校验：Tenant/Community、角色域、If-Match、状态 FAILED/TAKEN_OVER、
 * retryable=true、attempts < maxAttempts、来源存在且可重试。
 * 调用匹配的 FailedTaskSourceHandler 创建新任务。</p>
 */
@Service
public class FailedTaskRetryService {

    private static final Logger log = LoggerFactory.getLogger(FailedTaskRetryService.class);

    private final FailedTaskRepository failedTaskRepository;
    private final List<FailedTaskSourceHandler> sourceHandlers;
    private final ApplicationEventPublisher eventPublisher;

    public FailedTaskRetryService(FailedTaskRepository failedTaskRepository,
                                   List<FailedTaskSourceHandler> sourceHandlers,
                                   ApplicationEventPublisher eventPublisher) {
        this.failedTaskRepository = failedTaskRepository;
        this.sourceHandlers = sourceHandlers;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public FailedTaskRetryResponse retry(UUID failedTaskId, String ifMatch) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) throw new IllegalStateException("TenantContext not available");

        // 1. 查询 FailedTask
        FailedTask ft = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "失败任务不存在或不属于当前 Tenant"));

        // 2. 角色域校验
        validateDomainAccess(ft.getBusinessDomain());

        // 3. If-Match 版本校验
        long expectedVersion;
        try {
            expectedVersion = ifMatch != null ? Long.parseLong(ifMatch) : -1;
        } catch (NumberFormatException e) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号无效");
        }
        if (expectedVersion < 0) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "If-Match 版本号必填");
        }
        if (ft.getVersion() != expectedVersion) {
            throw new FailedTaskConflictException("VERSION_CONFLICT",
                    "版本冲突，当前版本=" + ft.getVersion(),
                    FailedTaskQueryService.toResponse(ft));
        }

        // 4. 状态校验
        if (!FailedTask.STATUS_FAILED.equals(ft.getStatus())
                && !FailedTask.STATUS_TAKEN_OVER.equals(ft.getStatus())) {
            throw new FailedTaskConflictException("STATE_CONFLICT",
                    "当前状态不允许重试: status=" + ft.getStatus(),
                    FailedTaskQueryService.toResponse(ft));
        }

        // 5. retryable 校验
        if (!Boolean.TRUE.equals(ft.getRetryable())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "该失败任务不可重试");
        }

        // 6. attempts 校验
        if (ft.getAttempts() != null && ft.getMaxAttempts() != null
                && ft.getAttempts() >= ft.getMaxAttempts()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "已达到最大重试次数");
        }

        // 7. 查找匹配的 SourceHandler
        FailedTaskSourceType sourceType;
        try {
            sourceType = FailedTaskSourceType.valueOf(ft.getSourceType());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "未知的来源类型: " + ft.getSourceType());
        }
        FailedTaskSourceHandler handler = sourceHandlers.stream()
                .filter(h -> h.sourceType() == sourceType)
                .findFirst()
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "未找到来源处理器: " + sourceType));

        // 8. 来源存在且可重试
        SourceSnapshot snapshot = handler.findSource(ctx.tenantId(), ctx.communityId(), ft.getSourceId())
                .orElseThrow(() -> new FailedTaskConflictException("STATE_CONFLICT",
                        "来源对象不存在",
                        FailedTaskQueryService.toResponse(ft)));
        if (!snapshot.retryable()) {
            throw new FailedTaskConflictException("STATE_CONFLICT",
                    "来源对象当前状态不允许重试: " + snapshot.currentState(),
                    FailedTaskQueryService.toResponse(ft));
        }

        // 9. 提交重试
        FailedTaskRetryCommand command = new FailedTaskRetryCommand(
                ctx.tenantId(), ctx.communityId(), failedTaskId, ft.getSourceId(), expectedVersion);
        RetrySubmission submission = handler.submitRetry(command);

        // 10. FAILED/TAKEN_OVER → RETRY_SUBMITTED
        int rows = failedTaskRepository.retryWithVersion(
                ctx.tenantId(), ctx.communityId(), failedTaskId,
                expectedVersion, submission.newTaskId());
        if (rows == 0) {
            FailedTask current = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                    .orElse(ft);
            throw new FailedTaskConflictException("VERSION_CONFLICT",
                    "版本冲突或状态已变化",
                    FailedTaskQueryService.toResponse(current));
        }

        // 11. 审计
        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                ctx.tenantId(), ctx.communityId(),
                Instant.now(),
                ft.getBusinessDomain(),
                AuditEventService.ACTOR_STAFF,
                ctx.operatorId(), null,
                null,
                "FAILED_TASK_RETRY_SUBMITTED", null,
                "failed_task", failedTaskId,
                ft.getStatus(), FailedTask.STATUS_RETRY_SUBMITTED,
                AuditEventService.RESULT_SUCCESS,
                null, ft.getCorrelationId(),
                Map.of("sourceType", ft.getSourceType(),
                        "sourceId", ft.getSourceId().toString(),
                        "retryTaskId", submission.newTaskId().toString())));

        // 12. 返回结果
        FailedTask updated = failedTaskRepository.findById(ctx.tenantId(), ctx.communityId(), failedTaskId)
                .orElse(ft);
        log.info("retry_submitted failedTaskId={} retryTaskId={} sourceType={}",
                failedTaskId, submission.newTaskId(), ft.getSourceType());
        return new FailedTaskRetryResponse(
                FailedTaskQueryService.toResponse(updated),
                ft.getSourceType(),
                submission.newTaskId());
    }

    private void validateDomainAccess(String businessDomain) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return;
        Set<String> roles = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        if (roles.contains("ROLE-001")) return;
        Set<String> allowed = new java.util.HashSet<>();
        if (roles.contains("ROLE-002")) allowed.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        if (roles.contains("ROLE-003")) {
            allowed.add(AuditEventService.DOMAIN_BILLING);
            allowed.add(AuditEventService.DOMAIN_COLLECTION);
        }
        if (!allowed.contains(businessDomain)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "当前角色无权操作该业务域: " + businessDomain);
        }
    }
}
