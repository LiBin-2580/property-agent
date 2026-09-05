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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 个人待办查询服务（M8-4b）。
 *
 * <p>角色域裁剪：
 * ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION；
 * ROLE-004 WORK_ORDER 且 assignedToId=本人；多角色取并集。
 * 当用户同时拥有 ROLE-004 和其他角色时，WORK_ORDER 域仍然限制 assignedToId=本人。</p>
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

        // ROLE-001: 全域，无过滤
        if (roles.contains("ROLE-001")) {
            List<WorkItem> items = workItemRepository.listMyWorkItems(
                    ctx.tenantId(), ctx.communityId(), null, null, status, offset, limit);
            long total = workItemRepository.countMyWorkItems(
                    ctx.tenantId(), ctx.communityId(), null, null, status);
            return new WorkItemPage(offset, limit, total, items.stream().map(WorkItemQueryService::toBrief).toList());
        }

        // 收集非 WORK_ORDER 域
        Set<String> nonWorkOrderDomains = new HashSet<>();
        if (roles.contains("ROLE-002")) {
            nonWorkOrderDomains.add(AuditEventService.DOMAIN_CUSTOMER_SERVICE);
        }
        if (roles.contains("ROLE-003")) {
            nonWorkOrderDomains.add(AuditEventService.DOMAIN_BILLING);
            nonWorkOrderDomains.add(AuditEventService.DOMAIN_COLLECTION);
        }

        boolean hasRole004 = roles.contains("ROLE-004");

        // 两查询合并策略：
        // 查询 A: 非 WORK_ORDER 域，assignedToId=null
        // 查询 B: WORK_ORDER 域，assignedToId=me（仅当用户有 ROLE-004）
        List<WorkItem> allItems = new ArrayList<>();
        long totalA = 0;
        long totalB = 0;

        if (!nonWorkOrderDomains.isEmpty()) {
            totalA = workItemRepository.countMyWorkItems(
                    ctx.tenantId(), ctx.communityId(), nonWorkOrderDomains, null, status);
            // 取足够多的 A 结果用于合并排序
            List<WorkItem> itemsA = workItemRepository.listMyWorkItems(
                    ctx.tenantId(), ctx.communityId(), nonWorkOrderDomains, null, status, 0, (int) (offset + limit));
            allItems.addAll(itemsA);
        }

        if (hasRole004) {
            Set<String> workOrderDomain = Set.of(AuditEventService.DOMAIN_WORK_ORDER);
            totalB = workItemRepository.countMyWorkItems(
                    ctx.tenantId(), ctx.communityId(), workOrderDomain, ctx.operatorId(), status);
            List<WorkItem> itemsB = workItemRepository.listMyWorkItems(
                    ctx.tenantId(), ctx.communityId(), workOrderDomain, ctx.operatorId(), status, 0, (int) (offset + limit));
            allItems.addAll(itemsB);
        }

        long total = totalA + totalB;

        // 去重（同一 WorkItem 不应出现在两个查询中，但防御性去重）
        Set<UUID> seen = new LinkedHashSet<>();
        List<WorkItem> deduped = new ArrayList<>();
        for (WorkItem wi : allItems) {
            if (seen.add(wi.getId())) {
                deduped.add(wi);
            }
        }

        // 排序：dueAt ASC NULLS LAST, createdAt DESC, id DESC
        deduped.sort(Comparator
                .comparing(WorkItem::getDueAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(WorkItem::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(WorkItem::getId, Comparator.reverseOrder()));

        // 分页
        int start = (int) Math.min(offset, deduped.size());
        int end = (int) Math.min(start + limit, deduped.size());
        List<WorkItem> page = deduped.subList(start, end);

        return new WorkItemPage(offset, limit, total, page.stream().map(WorkItemQueryService::toBrief).toList());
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
