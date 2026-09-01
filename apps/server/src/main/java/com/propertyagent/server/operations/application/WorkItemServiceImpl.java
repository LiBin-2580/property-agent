package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.api.WorkItemService;
import com.propertyagent.server.operations.domain.WorkItem;
import com.propertyagent.server.operations.repository.WorkItemRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.Optional;

/**
 * WorkItemService 实现（M4-3，假设 5）。
 *
 * <p>参数校验 → insert（status=PENDING）→ 返回 ID。
 * 幂等由工具端点 IdempotentCommand 保证（M4-2）。</p>
 */
@Service
public class WorkItemServiceImpl implements WorkItemService {

    private static final Logger log = LoggerFactory.getLogger(WorkItemServiceImpl.class);

    private static final Set<String> VALID_TYPES = Set.of(
            "CONVERSATION", "WORK_ORDER_INSPECTION", "COLLECTION",
            "APPROVAL", "FAILED_TASK", "L3_CASE", "AGENT_RECOVERY", "WORK_ORDER_TIMEOUT"
    );

    private static final int MAX_SUMMARY_LENGTH = 2000;

    private final WorkItemRepository workItemRepository;
    private final AuditEventService auditEventService;

    public WorkItemServiceImpl(WorkItemRepository workItemRepository, AuditEventService auditEventService) {
        this.workItemRepository = workItemRepository;
        this.auditEventService = auditEventService;
    }

    @Override
    @Transactional
    public UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                               UUID objectId, String summary, UUID assignedToId) {
        return createWorkItem(tenantId, communityId, type, objectId, summary, assignedToId, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findByBusinessKey(UUID tenantId, String businessKey) {
        return workItemRepository.findByBusinessKey(tenantId, businessKey);
    }

    @Override
    @Transactional
    public UUID createWorkItem(UUID tenantId, UUID communityId, String type,
                               UUID objectId, String summary, UUID assignedToId, String businessKey) {
        // 参数校验
        if (type == null || !VALID_TYPES.contains(type)) {
            throw new BusinessException("INVALID_WORK_ITEM_TYPE", HttpStatus.BAD_REQUEST,
                    "无效的工单类型: " + type);
        }
        if (summary == null || summary.isBlank()) {
            throw new BusinessException("INVALID_SUMMARY", HttpStatus.BAD_REQUEST,
                    "工单摘要不能为空");
        }
        if (summary.length() > MAX_SUMMARY_LENGTH) {
            throw new BusinessException("SUMMARY_TOO_LONG", HttpStatus.BAD_REQUEST,
                    "工单摘要长度不能超过 " + MAX_SUMMARY_LENGTH + " 字符");
        }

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
        workItem.setCreatedAt(Instant.now());
        workItem.setUpdatedAt(Instant.now());

        workItemRepository.insert(workItem);

        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(),
                tenantId, communityId,
                Instant.now(),
                AuditEventService.DOMAIN_OPERATIONS,
                AuditEventService.ACTOR_SYSTEM,
                null, "系统",
                assignedToId,
                "WORK_ITEM_CREATED", null,
                "work_item", workItem.getId(),
                null, WorkItem.STATUS_PENDING,
                AuditEventService.RESULT_SUCCESS,
                null,
                businessKey != null && businessKey.length() > 64 ? businessKey.substring(0, 64) : businessKey,
                null));

        log.info("work_item_created id={} type={} tenantId={}", workItem.getId(), type, tenantId);
        return workItem.getId();
    }

    @Override
    @Transactional
    public UUID createWorkItemIfAbsent(UUID tenantId, UUID communityId, String type,
                                       UUID objectId, String summary, UUID assignedToId, String businessKey) {
        if (businessKey == null || businessKey.isBlank()) return createWorkItem(tenantId, communityId, type, objectId, summary, assignedToId, null);
        if (type == null || !VALID_TYPES.contains(type)) throw new BusinessException("INVALID_WORK_ITEM_TYPE", HttpStatus.BAD_REQUEST, "无效的工单类型: " + type);
        if (summary == null || summary.isBlank()) throw new BusinessException("INVALID_SUMMARY", HttpStatus.BAD_REQUEST, "工单摘要不能为空");
        if (summary.length() > MAX_SUMMARY_LENGTH) throw new BusinessException("SUMMARY_TOO_LONG", HttpStatus.BAD_REQUEST, "工单摘要长度不能超过 " + MAX_SUMMARY_LENGTH + " 字符");
        Instant now = Instant.now();
        WorkItem item = new WorkItem(); item.setId(UUID.randomUUID()); item.setTenantId(tenantId); item.setCommunityId(communityId); item.setType(type); item.setStatus(WorkItem.STATUS_PENDING); item.setObjectId(objectId); item.setSummary(summary); item.setAssignedToId(assignedToId); item.setBusinessKey(businessKey); item.setCreatedAt(now); item.setUpdatedAt(now);
        if (workItemRepository.insertIfAbsent(item) == 1) {
            auditEventService.append(new OperationsEvent(
                    UUID.randomUUID(),
                    tenantId, communityId,
                    Instant.now(),
                    AuditEventService.DOMAIN_OPERATIONS,
                    AuditEventService.ACTOR_SYSTEM,
                    null, "系统",
                    assignedToId,
                    "WORK_ITEM_CREATED", null,
                    "work_item", item.getId(),
                    null, WorkItem.STATUS_PENDING,
                    AuditEventService.RESULT_SUCCESS,
                    null,
                    businessKey != null && businessKey.length() > 64 ? businessKey.substring(0, 64) : businessKey,
                    null));
            return item.getId();
        }
        return workItemRepository.findByBusinessKey(tenantId, businessKey).orElseThrow(() -> new IllegalStateException("幂等 WorkItem 插入后无法读取"));
    }
}
