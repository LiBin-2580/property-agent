package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.domain.FailedTask;
import com.propertyagent.server.operations.dto.FailedTaskPage;
import com.propertyagent.server.operations.dto.FailedTaskResponse;
import com.propertyagent.server.operations.repository.FailedTaskRepository;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 失败任务查询服务（M8-3d）。
 *
 * <p>角色域裁剪：ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION。
 * 多角色取并集。所有读取同时绑定 Tenant/Community（RLS 兜底）。</p>
 */
@Service
public class FailedTaskQueryService {

    private final FailedTaskRepository failedTaskRepository;

    public FailedTaskQueryService(FailedTaskRepository failedTaskRepository) {
        this.failedTaskRepository = failedTaskRepository;
    }

    @Transactional(readOnly = true)
    public FailedTaskPage list(Boolean retryable, long offset, int limit) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            return new FailedTaskPage(offset, limit, 0, List.of());
        }

        Set<String> allowedDomains = resolveAllowedDomains();

        List<FailedTask> items = failedTaskRepository.list(
                ctx.tenantId(), ctx.communityId(),
                null, retryable, allowedDomains, offset, limit);
        long total = failedTaskRepository.count(
                ctx.tenantId(), ctx.communityId(),
                null, retryable, allowedDomains);

        List<FailedTaskResponse> responses = items.stream()
                .map(FailedTaskQueryService::toResponse)
                .toList();

        return new FailedTaskPage(offset, limit, total, responses);
    }

    static Set<String> resolveAllowedDomains() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return Set.of();

        Set<String> roles = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());

        if (roles.contains("ROLE-001")) {
            return null; // null = no domain filter = all domains
        }

        Set<String> domains = new java.util.HashSet<>();
        if (roles.contains("ROLE-002")) {
            domains.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        }
        if (roles.contains("ROLE-003")) {
            domains.add(AuditEventService.DOMAIN_BILLING);
            domains.add(AuditEventService.DOMAIN_COLLECTION);
        }
        return domains;
    }

    static FailedTaskResponse toResponse(FailedTask ft) {
        return new FailedTaskResponse(
                ft.getId(),
                ft.getSourceType(),
                ft.getSourceId(),
                ft.getBusinessDomain(),
                ft.getTaskType(),
                ft.getStatus(),
                ft.getAttempts() != null ? ft.getAttempts() : 0,
                ft.getMaxAttempts() != null ? ft.getMaxAttempts() : 10,
                ft.getManualRetryCount() != null ? ft.getManualRetryCount() : 0,
                ft.getManualRetryLimit() != null ? ft.getManualRetryLimit() : 0,
                ft.getLastErrorCode(),
                ft.getLastErrorMessage(),
                ft.getRetryable() != null && ft.getRetryable(),
                ft.getCorrelationId(),
                ft.getTakeoverBy(),
                ft.getTakeoverAt(),
                ft.getTakeoverWorkItemId(),
                ft.getRetryTaskId(),
                ft.getVersion() != null ? ft.getVersion() : 0L,
                ft.getCreatedAt(),
                ft.getUpdatedAt()
        );
    }
}
