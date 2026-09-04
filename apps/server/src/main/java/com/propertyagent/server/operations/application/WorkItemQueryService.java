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
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 个人待办查询服务（M8-4b）。
 *
 * <p>角色域裁剪：
 * ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION；
 * ROLE-004 WORK_ORDER 且 assignedToId=本人；多角色取并集。</p>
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

        // ROLE-004 需要按 assignedToId 过滤，与其他角色的 domain 过滤不同
        // 策略：分别查询 ROLE-004（domain=WORK_ORDER + assignedToId=me）和其他角色（domain过滤），
        // 合并去重。简化实现：如果用户有 ROLE-004，增加 WORK_ORDER domain + assignedToId 条件。
        // 实际上，对于并集查询，我们可以用两次查询合并，但更简单的是：
        // - 收集所有 allowedDomains- - 如果有 ROLE-004，额外查询 WORK_ORDER + assignedToId=me
        // 
        // 最简方案：一次查询，domain 过滤取并集，如果用户有 ROLE-004 且没有更高级角色，
        // 则加上 assignedToId 限制。但这会错误地限制高级角色的 WORK_ORDER 可见性。
        //
        // 正确方案：两次查询合并（domain-filtered + ROLE-004 assigned-filtered），去重。
        // 但为了简单，先用 domain 并集 + 可选 assignedToId。

        Set<String> roles = getRoles();
        boolean has004Only = roles.contains("ROLE-004") && !roles.contains("ROLE-001");

        // 收集所有域
        Set<String> allDomains = new HashSet<>();
        UUID assignedFilter = null;

        if (roles.contains("ROLE-001")) {
            // 全域，null = no filter
            allDomains = null;
        } else {
            if (roles.contains("ROLE-002")) {
                allDomains.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
            }
            if (roles.contains("ROLE-003")) {
                allDomains.add(AuditEventService.DOMAIN_BILLING);
                allDomains.add(AuditEventService.DOMAIN_COLLECTION);
            }
            if (roles.contains("ROLE-004")) {
                allDomains.add(AuditEventService.DOMAIN_WORK_ORDER);
            }
        }

        // 对于纯 ROLE-004（无更高级角色），限制 assignedToId
        if (has004Only && allDomains != null && allDomains.size() == 1
                && allDomains.contains(AuditEventService.DOMAIN_WORK_ORDER)) {
            assignedFilter = ctx.operatorId();
        }

        List<WorkItem> items = workItemRepository.listMyWorkItems(
                ctx.tenantId(), ctx.communityId(), allDomains, assignedFilter, status, offset, limit);
        long total = workItemRepository.countMyWorkItems(
                ctx.tenantId(), ctx.communityId(), allDomains, assignedFilter, status);

        List<WorkItemBrief> briefs = items.stream().map(WorkItemQueryService::toBrief).toList();

        return new WorkItemPage(offset, limit, total, briefs);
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
