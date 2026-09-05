package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.TaskQueryPort;
import com.propertyagent.server.operations.api.TaskSnapshot;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 统一任务查询服务（M8-4c）。
 *
 * <p>通过 TaskQueryPort SPI 路由到正确的来源模块查询。
 * 查询后校验对象级授权（角色域 + ROLE-004 本人范围）。</p>
 */
@Service
public class TaskQueryService {

    private final Map<String, TaskQueryPort> ports;

    public TaskQueryService(List<TaskQueryPort> portList) {
        this.ports = portList.stream()
                .collect(Collectors.toMap(TaskQueryPort::sourceType, Function.identity()));
    }

    @Transactional(readOnly = true)
    public TaskSnapshot getTask(UUID taskId) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new IllegalStateException("TenantContext not available");
        }

        for (TaskQueryPort port : ports.values()) {
            java.util.Optional<TaskSnapshot> snapshot = port.findById(
                    ctx.tenantId(), ctx.communityId(), taskId);
            if (snapshot.isPresent()) {
                checkDomainAccess(snapshot.get());
                return snapshot.get();
            }
        }

        throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                "任务不存在或不属于当前 Tenant");
    }

    @Transactional(readOnly = true)
    public TaskSnapshot getTask(UUID taskId, String sourceType) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new IllegalStateException("TenantContext not available");
        }

        TaskQueryPort port = ports.get(sourceType);
        if (port == null) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                    "未知的来源类型: " + sourceType);
        }

        TaskSnapshot snapshot = port.findById(ctx.tenantId(), ctx.communityId(), taskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "任务不存在或不属于当前 Tenant"));
        checkDomainAccess(snapshot);
        return snapshot;
    }

    /**
     * 对象级授权：校验当前用户的角色域是否包含任务的业务域。
     * ROLE-001 全域；ROLE-004/005 在 WORK_ORDER 域需校验 subjectActorId。
     * 跨域统一 404（不泄露存在性）。
     */
    private void checkDomainAccess(TaskSnapshot snapshot) {
        Set<String> roles = getRoles();
        if (roles.contains("ROLE-001")) return;

        Set<String> allowedDomains = new HashSet<>();
        if (roles.contains("ROLE-002")) {
            allowedDomains.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        }
        if (roles.contains("ROLE-003")) {
            allowedDomains.add(AuditEventService.DOMAIN_BILLING);
            allowedDomains.add(AuditEventService.DOMAIN_COLLECTION);
        }
        if (roles.contains("ROLE-004")) {
            allowedDomains.add(AuditEventService.DOMAIN_WORK_ORDER);
        }
        if (roles.contains("ROLE-005")) {
            allowedDomains.add(AuditEventService.DOMAIN_WORK_ORDER);
        }

        String taskDomain = snapshot.businessDomain();
        if (taskDomain != null && !allowedDomains.contains(taskDomain)) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                    "任务不存在或不属于当前 Tenant");
        }

        // WORK_ORDER 域对象级授权：ROLE-004（维修人员）或 ROLE-005（业主）按并集授权
        if (AuditEventService.DOMAIN_WORK_ORDER.equals(taskDomain)
                && (roles.contains("ROLE-004") || roles.contains("ROLE-005"))) {
            TenantContext ctx = TenantContext.current();
            boolean authorized = false;

            // ROLE-004：assignedRepairerId == operatorId
            if (roles.contains("ROLE-004") && ctx != null
                    && snapshot.assignedRepairerId() != null
                    && snapshot.assignedRepairerId().equals(ctx.operatorId())) {
                authorized = true;
            }

            // ROLE-005：operatorId 在 ownerAccountIds 集合中
            if (roles.contains("ROLE-005") && ctx != null
                    && snapshot.ownerAccountIds() != null
                    && snapshot.ownerAccountIds().contains(ctx.operatorId())) {
                authorized = true;
            }

            if (!authorized) {
                throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "任务不存在或不属于当前 Tenant");
            }
        }
    }

    private static Set<String> getRoles() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return Set.of();
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }
}
