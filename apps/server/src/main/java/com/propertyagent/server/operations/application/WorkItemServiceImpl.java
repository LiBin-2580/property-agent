package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.operations.domain.WorkItem;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.Optional;

/**
 * WorkItemService 实现。
 *
 * <p>M8-1 Review follow-up round 3：共享类型（L3_CASE/APPROVAL/FAILED_TASK）
 * 必须传可信 businessDomain，仅无歧义类型允许内部映射。</p>
 */
@Service
public class WorkItemServiceImpl implements WorkItemService {

    private static final Logger log = LoggerFactory.getLogger(WorkItemServiceImpl.class);

    /** 无歧义类型（内部映射 domain）。 */
    private static final Set<String> UNAMBIGUOUS_TYPES = Set.of(
            "CONVERSATION", "WORK_ORDER_INSPECTION", "COLLECTION",
            "AGENT_RECOVERY", "WORK_ORDER_TIMEOUT"
    );

    /** 共享类型（必须传 businessDomain）。 */
    private static final Set<String> SHARED_TYPES = Set.of(
            "L3_CASE", "APPROVAL", "FAILED_TASK"
    );

    private static final Set<String> ALL_VALID_TYPES;
    static {
        var s = new java.util.HashSet<>(UNAMBIGUOUS_TYPES);
        s.addAll(SHARED_TYPES);
        ALL_VALID_TYPES = Set.copyOf(s);
    }

    private static final int MAX_SUMMARY_LENGTH = 2000;

    private final WorkItemRepository workItemRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final AuditEventService auditEventService;

    public WorkItemServiceImpl(WorkItemRepository workItemRepository,
                               ApplicationEventPublisher eventPublisher,
                               AuditEventService auditEventService) {
        this.workItemRepository = workItemRepository;
        this.eventPublisher = eventPublisher;
        this.auditEventService = auditEventService;
    }

    @Override
    @Transactional
    public UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                               UUID objectId, String summary, UUID assignedToId) {
        return createWorkItem(tenantId, communityId, type, objectId, summary, assignedToId, null);
    }

    @Override
    @Transactional
    public UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                               UUID objectId, String summary, UUID assignedToId, String businessKey) {
        return createWorkItem(tenantId, communityId, type, objectId, summary, assignedToId, businessKey, null);
    }

    @Override
    @Transactional
    public UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                               UUID objectId, String summary, UUID assignedToId, String businessKey,
                               String businessDomain) {
        validateType(type);
        if (SHARED_TYPES.contains(type) && (businessDomain == null || businessDomain.isBlank())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "共享类型 " + type + " 必须传可信 businessDomain");
        }
        validateSummary(summary);

        WorkItem workItem = new WorkItem();
        workItem.setId(UUID.randomUUID());
        workItem.setTenantId(tenantId);
        workItem.setCommunityId(communityId);
        workItem.setType(type);
        workItem.setStatus(WorkItem.STATUS_PENDING);
        workItem.setObjectId(objectId);
        workItem.setSummary(summary);
        workItem.setAssignedToId(assignedToId);
        workItem.setBusinessKey(businessKey);
        String domain = businessDomain != null ? businessDomain : resolveUnambiguousDomain(type);
        workItem.setBusinessDomain(domain);
        workItem.setCreatedAt(Instant.now());
        workItem.setUpdatedAt(Instant.now());

        workItemRepository.insert(workItem);

        String corrId = businessKey != null && businessKey.length() > 64
                ? businessKey.substring(0, 64) : businessKey;
        eventPublisher.publishEvent(new OperationsEvent(
                UUID.randomUUID(),
                tenantId, communityId,
                Instant.now(),
                domain,
                AuditEventService.ACTOR_SYSTEM,
                null, "系统",
                assignedToId,
                "WORK_ITEM_CREATED", null,
                "work_item", workItem.getId(),
                null, WorkItem.STATUS_PENDING,
                AuditEventService.RESULT_SUCCESS,
                null, corrId, null));

        log.info("work_item_created id={} type={} domain={} tenantId={}", workItem.getId(), type, domain, tenantId);
        return workItem.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findByBusinessKey(UUID tenantId, String businessKey) {
        return workItemRepository.findByBusinessKey(tenantId, businessKey);
    }

    @Override
    @Transactional
    public boolean completeIfActive(UUID tenantId, UUID workItemId, String reason) {
        Optional<WorkItem> existing = workItemRepository.findById(tenantId, workItemId);
        if (existing.isEmpty()) {
            log.warn("work_item_complete_skipped reason=not_found id={} tenantId={}", workItemId, tenantId);
            return false;
        }
        WorkItem item = existing.get();
        if (workItemRepository.completeIfActive(tenantId, workItemId, Instant.now()) != 1) {
            return false;
        }
        String corrId = item.getBusinessKey() != null && item.getBusinessKey().length() > 64
                ? item.getBusinessKey().substring(0, 64) : item.getBusinessKey();
        // completeIfActive 可能在另一个 BEFORE_COMMIT 监听器中执行（例如真实 Payment → BillPaidEvent）。
        // 此处必须直接加入当前事务，不能再次发布嵌套事务事件，否则该轮 BEFORE_COMMIT 不会消费。
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(),
                tenantId, item.getCommunityId(),
                Instant.now(), item.getBusinessDomain(),
                AuditEventService.ACTOR_SYSTEM,
                null, "系统", item.getAssignedToId(),
                "WORK_ITEM_COMPLETED", null,
                "work_item", workItemId,
                item.getStatus(), WorkItem.STATUS_DONE,
                AuditEventService.RESULT_SUCCESS,
                reason, corrId, null));
        log.info("work_item_completed id={} type={} tenantId={} reason={}",
                workItemId, item.getType(), tenantId, reason);
        return true;
    }

    @Override
    @Transactional
    public UUID createWorkItemIfAbsent(UUID tenantId, UUID communityId, String type,
                                       UUID objectId, String summary, UUID assignedToId, String businessKey) {
        return createWorkItemIfAbsent(tenantId, communityId, type, objectId, summary, assignedToId, businessKey, null);
    }

    @Override
    @Transactional
    public UUID createWorkItemIfAbsent(UUID tenantId, UUID communityId, String type,
                                       UUID objectId, String summary, UUID assignedToId, String businessKey,
                                       String businessDomain) {
        if (businessKey == null || businessKey.isBlank())
            return createWorkItem(tenantId, communityId, type, objectId, summary, assignedToId, null, businessDomain);
        validateType(type);
        if (SHARED_TYPES.contains(type) && (businessDomain == null || businessDomain.isBlank())) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "共享类型 " + type + " 必须传可信 businessDomain");
        }
        validateSummary(summary);

        Instant now = Instant.now();
        WorkItem item = new WorkItem();
        item.setId(UUID.randomUUID());
        item.setTenantId(tenantId);
        item.setCommunityId(communityId);
        item.setType(type);
        item.setStatus(WorkItem.STATUS_PENDING);
        item.setObjectId(objectId);
        item.setSummary(summary);
        item.setAssignedToId(assignedToId);
        item.setBusinessKey(businessKey);
        String domain = businessDomain != null ? businessDomain : resolveUnambiguousDomain(type);
        item.setBusinessDomain(domain);
        item.setCreatedAt(now);
        item.setUpdatedAt(now);

        if (workItemRepository.insertIfAbsent(item) == 1) {
            String corrId = businessKey.length() > 64 ? businessKey.substring(0, 64) : businessKey;
            eventPublisher.publishEvent(new OperationsEvent(
                    UUID.randomUUID(),
                    tenantId, communityId,
                    Instant.now(),
                    domain,
                    AuditEventService.ACTOR_SYSTEM,
                    null, "系统",
                    assignedToId,
                    "WORK_ITEM_CREATED", null,
                    "work_item", item.getId(),
                    null, WorkItem.STATUS_PENDING,
                    AuditEventService.RESULT_SUCCESS,
                    null, corrId, null));
            return item.getId();
        }
        return workItemRepository.findByBusinessKey(tenantId, businessKey)
                .orElseThrow(() -> new IllegalStateException("幂等 WorkItem 插入后无法读取"));
    }

    private void validateType(String type) {
        if (type == null || !ALL_VALID_TYPES.contains(type)) {
            throw new BusinessException("INVALID_WORK_ITEM_TYPE", HttpStatus.BAD_REQUEST,
                    "无效的工单类型: " + type);
        }
    }

    private void validateSummary(String summary) {
        if (summary == null || summary.isBlank()) {
            throw new BusinessException("INVALID_SUMMARY", HttpStatus.BAD_REQUEST, "工单摘要不能为空");
        }
        if (summary.length() > MAX_SUMMARY_LENGTH) {
            throw new BusinessException("SUMMARY_TOO_LONG", HttpStatus.BAD_REQUEST,
                    "工单摘要长度不能超过 " + MAX_SUMMARY_LENGTH + " 字符");
        }
    }

    /** 无歧义类型内部映射。 */
    private static String resolveUnambiguousDomain(String type) {
        if (type == null) return AuditEventService.DOMAIN_OPERATIONS;
        return switch (type) {
            case "CONVERSATION" -> AuditEventService.DOMAIN_CUSTOMER_SERVICE;
            case "WORK_ORDER_INSPECTION", "WORK_ORDER_TIMEOUT" -> AuditEventService.DOMAIN_WORK_ORDER;
            case "COLLECTION" -> AuditEventService.DOMAIN_COLLECTION;
            case "AGENT_RECOVERY" -> AuditEventService.DOMAIN_AGENT;
            default -> AuditEventService.DOMAIN_OPERATIONS;
        };
    }
}
