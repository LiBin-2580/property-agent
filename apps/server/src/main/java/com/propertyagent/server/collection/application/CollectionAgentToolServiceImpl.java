package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionAgentToolService;
import com.propertyagent.server.collection.api.CollectionReminderCommandService;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.PaymentPromise;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * 催缴 Agent 工具公共服务实现（走催缴状态机和安全门禁）。
 */
@Service
public class CollectionAgentToolServiceImpl implements CollectionAgentToolService {

    private static final Logger log = LoggerFactory.getLogger(CollectionAgentToolServiceImpl.class);

    /** Agent 可调用 send-reminder 的阶段（DAY_30 仅走审批，不直接发送）。 */
    private static final Set<Integer> SENDABLE_STAGES = Set.of(1, 7, 15);

    private final PaymentPromiseApplicationService promiseService;
    private final ServiceDisputeApplicationService disputeService;
    private final CollectionTaskRepository taskRepository;
    private final ServiceDisputeRepository disputeRepository;
    private final PaymentPromiseRepository promiseRepository;
    private final CollectionReminderCommandService reminderCommandService;

    public CollectionAgentToolServiceImpl(
            PaymentPromiseApplicationService promiseService,
            ServiceDisputeApplicationService disputeService,
            CollectionTaskRepository taskRepository,
            ServiceDisputeRepository disputeRepository,
            PaymentPromiseRepository promiseRepository,
            CollectionReminderCommandService reminderCommandService) {
        this.promiseService = promiseService;
        this.disputeService = disputeService;
        this.taskRepository = taskRepository;
        this.disputeRepository = disputeRepository;
        this.promiseRepository = promiseRepository;
        this.reminderCommandService = reminderCommandService;
    }

    @Override
    @Transactional
    public PromiseResult recordPromise(UUID tenantId, UUID communityId,
                                        UUID billId, UUID unitId, UUID ownerAccountId,
                                        LocalDate promisedDate, BigDecimal amount,
                                        UUID sourceMessageId) {
        CollectionDtos.PaymentPromiseResponse r = promiseService.createPromise(
                tenantId, communityId, billId, unitId, ownerAccountId,
                promisedDate, amount, sourceMessageId);
        return new PromiseResult(r.id(), r.billId(), r.billNo(), r.promisedDate(), r.amount(), r.status());
    }

    @Override
    @Transactional
    public DisputeResult pauseCollectionDispute(UUID tenantId, UUID communityId,
                                                 UUID unitId, UUID ownerAccountId,
                                                 String reason,
                                                 UUID sourceMessageId,
                                                 UUID relatedWorkOrderId) {
        CollectionDtos.ServiceDisputeResponse r = disputeService.createDispute(
                tenantId, communityId, unitId, ownerAccountId,
                reason, sourceMessageId, relatedWorkOrderId);
        return new DisputeResult(r.id(), r.unitId(), r.reason(), r.status());
    }

    @Override
    @Transactional
    public void suggestRecovery(UUID tenantId, UUID disputeId, String comment) {
        disputeService.markRecoveryPending(tenantId, disputeId, comment);
    }

    @Override
    @Transactional
    public UUID sendReminder(UUID tenantId, UUID communityId,
                              UUID collectionTaskId, int stage) {
        // 1. 验证 stage 合法
        if (!SENDABLE_STAGES.contains(stage)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "Agent 只能发送 DAY_1/7/15 提醒，DAY_30 走审批流程");
        }

        // 2. 验证任务存在且 ACTIVE
        CollectionTask task = taskRepository.findById(tenantId, collectionTaskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "催缴任务不存在"));
        if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "催缴任务非 ACTIVE 状态，不允许发送提醒");
        }

        // 3. 验证无 OPEN 争议
        if (disputeRepository.findOpenByUnitId(tenantId, task.getUnitId()).isPresent()) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "该房屋存在未关闭争议，催缴已暂停");
        }

        // 4. 通过公共服务 prepare + claimAndSend（与 Worker 同一路径）
        String templateId = "COL_REMIND_V1_D" + stage;
        String businessKey = "agent_reminder:" + tenantId + ":" + collectionTaskId + ":D" + stage;

        UUID reminderId = reminderCommandService.prepareReminder(
                tenantId, communityId,
                collectionTaskId, stage,
                templateId, null,
                "OWNER_WEB", businessKey);

        UUID messageId = reminderCommandService.claimAndSend(
                tenantId, communityId,
                reminderId,
                task.getOwnerAccountId(), task.getUnitId());

        log.info("Agent 发送催缴提醒 taskId={} stage=D{} messageId={}", collectionTaskId, stage, messageId);
        return messageId;
    }

    // ── 只读查询 ──

    @Override
    @Transactional(readOnly = true)
    public java.util.List<java.util.Map<String, Object>> listActiveTasksByUnit(UUID tenantId, UUID unitId) {
        return taskRepository.findByUnitId(tenantId, unitId).stream()
                .filter(t -> CollectionTask.STATUS_ACTIVE.equals(t.getStatus()))
                .map(t -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("taskId", t.getId().toString());
                    m.put("billId", t.getBillId() != null ? t.getBillId().toString() : null);
                    m.put("unitId", t.getUnitId() != null ? t.getUnitId().toString() : null);
                    m.put("ownerAccountId", t.getOwnerAccountId() != null ? t.getOwnerAccountId().toString() : null);
                    m.put("status", t.getStatus());
                    m.put("currentStage", t.getCurrentStage());
                    m.put("version", t.getVersion());
                    return m;
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<java.util.Map<String, Object>> listOpenDisputesByUnit(UUID tenantId, UUID unitId) {
        return disputeRepository.findByUnitId(tenantId, unitId).stream()
                .filter(d -> ServiceDispute.STATUS_OPEN.equals(d.getStatus())
                        || ServiceDispute.STATUS_SERVICE_RESOLVED.equals(d.getStatus())
                        || ServiceDispute.STATUS_RECOVERY_PENDING.equals(d.getStatus()))
                .map(d -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("disputeId", d.getId().toString());
                    m.put("unitId", d.getUnitId() != null ? d.getUnitId().toString() : null);
                    m.put("reason", d.getReason());
                    m.put("status", d.getStatus());
                    return m;
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<java.util.Map<String, Object>> listActivePromisesByUnit(UUID tenantId, UUID unitId) {
        return promiseRepository.findByUnitId(tenantId, unitId).stream()
                .filter(p -> PaymentPromise.STATUS_RECORDED.equals(p.getStatus())
                        || PaymentPromise.STATUS_DUE.equals(p.getStatus()))
                .map(p -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("promiseId", p.getId().toString());
                    m.put("billId", p.getBillId() != null ? p.getBillId().toString() : null);
                    m.put("promisedDate", p.getPromisedDate() != null ? p.getPromisedDate().toString() : null);
                    m.put("amount", p.getAmount());
                    m.put("status", p.getStatus());
                    return m;
                })
                .toList();
    }
}
