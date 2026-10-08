package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.domain.WorkItem;
import com.propertyagent.server.operations.dto.WorkItemBrief;
import com.propertyagent.server.operations.dto.WorkItemPage;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 个人待办查询服务（M8-4b，FR-OPS-004）。
 *
 * <p>“我的待办”按当前账号的角色可见范围返回，多角色取可见域并集：
 * ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION；
 * ROLE-004 WORK_ORDER。V1 不提供逐条个人指派（WorkItem 写入侧没有人工指派来源），
 * 因此不按 assignedToId 过滤；负责人已于 2026-09-30 确认该语义并关闭
 * C01-BLK-001（PRD FR-OPS-004 / Product Design PAGE-HOME-001）。</p>
 */
@Service
public class WorkItemQueryService {

    private final WorkItemRepository workItemRepository;

    public WorkItemQueryService(WorkItemRepository workItemRepository) {
        this.workItemRepository = workItemRepository;
    }

    @Transactional(readOnly = true)
    public WorkItemPage listMyWorkItems(String status, long offset, int limit) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            return new WorkItemPage(offset, limit, 0, List.of());
        }

        Set<String> roles = getRoles();

        // ROLE-001：全域待办，无业务域过滤
        if (roles.contains("ROLE-001")) {
            return page(ctx, null, status, offset, limit);
        }

        // 其他角色：可见业务域并集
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
        if (allowedDomains.isEmpty()) {
            return new WorkItemPage(offset, limit, 0, List.of());
        }
        return page(ctx, allowedDomains, status, offset, limit);
    }

    private WorkItemPage page(TenantContext ctx, Set<String> allowedDomains, String status, long offset, int limit) {
        List<WorkItem> items = workItemRepository.listMyWorkItems(
                ctx.tenantId(), ctx.communityId(), allowedDomains, null, status, offset, limit);
        long total = workItemRepository.countMyWorkItems(
                ctx.tenantId(), ctx.communityId(), allowedDomains, null, status);
        return new WorkItemPage(offset, limit, total, items.stream().map(WorkItemQueryService::toBrief).toList());
    }

    private static Set<String> getRoles() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return Set.of();
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    static WorkItemBrief toBrief(WorkItem wi) {
        return new WorkItemBrief(
                wi.getId(),
                wi.getType(),
                wi.getStatus(),
                wi.getObjectId(),
                wi.getSummary(),
                wi.getAssignedToId(),
                wi.getAssignedToName(),
                wi.getBusinessDomain(),
                wi.getDueAt(),
                wi.getCreatedAt()
        );
    }
}
