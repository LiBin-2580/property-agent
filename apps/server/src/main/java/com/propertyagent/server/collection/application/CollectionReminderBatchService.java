package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.api.CollectionReminderCommandService;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.dto.CollectionReminderBatchDtos;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import org.springframework.dao.DataAccessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 批量催缴的持久化受理与逐项执行；发送仍通过公共催缴命令服务。 */
@Service
public class CollectionReminderBatchService {
    private static final Logger log = LoggerFactory.getLogger(CollectionReminderBatchService.class);
    public static final String TASK_TYPE = "collection_reminder_batch";
    private static final int MAX_ITEMS = 100;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate jdbc;
    private final CollectionBillingQueryService billing;
    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;
    private final ServiceDisputeRepository disputeRepository;
    private final CollectionReminderCommandService reminderCommands;
    private final CollectionUnitLockService unitLocks;
    private final CollectionReminderTemplates templates;
    private final ApprovalRequestService approvals;
    private final AuditEventService audits;
    private final TaskEnqueueService tasks;
    private final ObjectMapper mapper;
    private final CollectionStrategyService strategyService;
    private final TransactionTemplate itemTransactions;

    public CollectionReminderBatchService(JdbcTemplate jdbc, CollectionBillingQueryService billing,
            CollectionTaskRepository taskRepository, CollectionReminderRepository reminderRepository,
            ServiceDisputeRepository disputeRepository, CollectionReminderCommandService reminderCommands,
            CollectionUnitLockService unitLocks, CollectionReminderTemplates templates,
            ApprovalRequestService approvals, AuditEventService audits, TaskEnqueueService tasks,
            ObjectMapper mapper, CollectionStrategyService strategyService,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.billing = billing;
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.disputeRepository = disputeRepository;
        this.reminderCommands = reminderCommands;
        this.unitLocks = unitLocks;
        this.templates = templates;
        this.approvals = approvals;
        this.audits = audits;
        this.tasks = tasks;
        this.mapper = mapper;
        this.strategyService = strategyService;
        this.itemTransactions = new TransactionTemplate(transactionManager);
        this.itemTransactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional
    public CollectionReminderBatchDtos.Submission submit(CollectionReminderBatchDtos.SubmitRequest request,
            String idempotencyKey) {
        TenantContext context = requireFinanceContext();
        validateKey(idempotencyKey);
        List<UUID> taskIds = normalizedIds(request == null ? null : request.taskIds());
        String keyHash = hash("27d:v1:submit:" + idempotencyKey);
        String requestHash = hash("submit:" + String.join(",", taskIds.stream().map(UUID::toString).toList()));
        lockIdempotencyKey(context, keyHash);
        Optional<UUID> replay = findByKey(context, keyHash, requestHash);
        if (replay.isPresent()) return new CollectionReminderBatchDtos.Submission(get(context, replay.get()), true);

        List<BatchTask> selected = new ArrayList<>();
        for (UUID taskId : taskIds) {
            CollectionTask task = taskRepository.findById(context.tenantId(), taskId)
                    .filter(value -> context.communityId().equals(value.getCommunityId()))
                    .orElseThrow(CollectionReminderBatchService::notFound);
            CollectionBillingQueryService.BillInfo billInfo = billing.findBill(context.tenantId(), task.getBillId())
                    .filter(value -> task.getUnitId().equals(value.unitId()))
                    .orElseThrow(CollectionReminderBatchService::notFound);
            selected.add(new BatchTask(taskId, eligibleStage(billInfo.dueDate(), LocalDate.now(SHANGHAI))));
        }
        UUID batchId = createBatch(context, keyHash, requestHash, null, selected);
        enqueue(batchId);
        auditBatch(context, batchId, "COLLECTION_REMINDER_BATCH_ACCEPTED", null, "RUNNING",
                Map.of("total", selected.size()));
        return new CollectionReminderBatchDtos.Submission(get(context, batchId), false);
    }

    @Transactional
    public CollectionReminderBatchDtos.Submission retry(UUID parentBatchId, String idempotencyKey) {
        TenantContext context = requireFinanceContext();
        validateKey(idempotencyKey);
        String keyHash = hash("27d:v1:retry:" + idempotencyKey);
        String requestHash = hash("retry:" + parentBatchId);
        lockIdempotencyKey(context, keyHash);
        Optional<UUID> replay = findByKey(context, keyHash, requestHash);
        if (replay.isPresent()) return new CollectionReminderBatchDtos.Submission(get(context, replay.get()), true);

        List<Map<String, Object>> parentRows = jdbc.queryForList("SELECT status FROM collection_reminder_batch "
                + "WHERE tenant_id=? AND community_id=? AND id=? FOR UPDATE",
                context.tenantId(), context.communityId(), parentBatchId);
        if (parentRows.isEmpty()) throw notFound();
        String parentStatus = (String) parentRows.get(0).get("status");
        if (!"COMPLETED".equals(parentStatus) && !"INTERRUPTED".equals(parentStatus))
            throw problem("STATE_CONFLICT", HttpStatus.CONFLICT, "批次仍在处理中，不能重试");
        List<BatchTask> retryItems = jdbc.query("SELECT task_id,stage FROM collection_reminder_batch_item "
                        + "WHERE tenant_id=? AND community_id=? AND batch_id=? "
                        + "AND (status='FAILED' OR (status='PENDING' AND ?='INTERRUPTED')) ORDER BY task_id",
                (rs, row) -> new BatchTask(rs.getObject("task_id", UUID.class),
                        (Integer) rs.getObject("stage")), context.tenantId(), context.communityId(),
                parentBatchId, parentStatus);
        if (retryItems.isEmpty()) throw problem("STATE_CONFLICT", HttpStatus.CONFLICT, "批次没有符合条件的可重试项");
        UUID batchId = createBatch(context, keyHash, requestHash, parentBatchId, retryItems);
        enqueue(batchId);
        auditBatch(context, batchId, "COLLECTION_REMINDER_BATCH_RETRY_ACCEPTED", null, "RUNNING",
                Map.of("total", retryItems.size(), "parentBatchId", parentBatchId.toString()));
        return new CollectionReminderBatchDtos.Submission(get(context, batchId), false);
    }

    @Transactional(readOnly = true)
    public List<CollectionReminderBatchDtos.Summary> listRecent() {
        TenantContext context = requireFinanceContext();
        scope(context.tenantId(), context.communityId());
        List<UUID> ids = jdbc.query("SELECT id FROM collection_reminder_batch WHERE tenant_id=? AND community_id=? "
                        + "ORDER BY created_at DESC,id DESC LIMIT 20",
                (rs, row) -> rs.getObject(1, UUID.class), context.tenantId(), context.communityId());
        return ids.stream().map(id -> toSummary(getInternal(context, id))).toList();
    }

    @Transactional(readOnly = true)
    public CollectionReminderBatchDtos.Batch get(UUID batchId) {
        TenantContext context = requireFinanceContext();
        return get(context, batchId);
    }

    /** Worker 以逐项独立事务处理，保证已提交项不因后续失败回滚。 */
    public void process(UUID tenantId, UUID communityId, UUID batchId) {
        List<UUID> pending = itemTransactions.execute(status -> {
            scope(tenantId, communityId);
            return jdbc.query("SELECT task_id FROM collection_reminder_batch_item "
                            + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND status='PENDING' ORDER BY task_id",
                    (rs, row) -> rs.getObject(1, UUID.class), tenantId, communityId, batchId);
        });
        for (UUID taskId : pending) {
            try {
                itemTransactions.executeWithoutResult(status -> processOne(tenantId, communityId, batchId, taskId));
            } catch (org.springframework.dao.DataIntegrityViolationException itemConstraintFailure) {
                itemTransactions.executeWithoutResult(status -> failItemSafely(
                        tenantId, communityId, batchId, taskId, "ITEM_CONSTRAINT_FAILED"));
            } catch (DataAccessException infrastructureFailure) {
                throw infrastructureFailure;
            } catch (RuntimeException itemFailure) {
                log.warn("批量催缴项处理失败 batchId={} taskId={} errorType={}", batchId, taskId,
                        itemFailure.getClass().getSimpleName());
                itemTransactions.executeWithoutResult(status -> failItemSafely(
                        tenantId, communityId, batchId, taskId, "PROCESSING_FAILED"));
            }
        }
        itemTransactions.executeWithoutResult(status -> completeIfNoPending(tenantId, communityId, batchId));
    }

    @Transactional
    public boolean completed(UUID tenantId, UUID communityId, UUID batchId) {
        scope(tenantId, communityId);
        completeIfNoPending(tenantId, communityId, batchId);
        return "COMPLETED".equals(batchStatus(tenantId, communityId, batchId));
    }

    @Transactional
    public void interrupt(UUID tenantId, UUID communityId, UUID batchId) {
        scope(tenantId, communityId);
        List<BatchActor> batches = jdbc.query("SELECT created_by,status FROM collection_reminder_batch "
                        + "WHERE tenant_id=? AND community_id=? AND id=? FOR UPDATE",
                (rs, row) -> new BatchActor(rs.getObject(1, UUID.class), rs.getString(2)),
                tenantId, communityId, batchId);
        if (batches.isEmpty() || !"RUNNING".equals(batches.get(0).status())) return;
        jdbc.update("UPDATE collection_reminder_batch SET status='INTERRUPTED',completed_at=now() "
                + "WHERE tenant_id=? AND community_id=? AND id=? AND status='RUNNING'",
                tenantId, communityId, batchId);
        auditBatch(batches.get(0).createdBy(), tenantId, communityId, batchId,
                "COLLECTION_REMINDER_BATCH_INTERRUPTED", "RUNNING", "INTERRUPTED",
                countAttributes(counts(tenantId, communityId, batchId)));
    }

    private void processOne(UUID tenantId, UUID communityId, UUID batchId, UUID taskId) {
        scope(tenantId, communityId);
        List<ItemLock> rows = jdbc.query("SELECT i.id,i.stage,i.status,b.created_by FROM collection_reminder_batch_item i "
                        + "JOIN collection_reminder_batch b ON b.tenant_id=i.tenant_id AND b.community_id=i.community_id "
                        + "AND b.id=i.batch_id WHERE i.tenant_id=? AND i.community_id=? AND i.batch_id=? "
                        + "AND i.task_id=? AND b.status='RUNNING' AND i.status='PENDING' FOR UPDATE OF i",
                (rs, row) -> new ItemLock(rs.getObject("id", UUID.class), (Integer) rs.getObject("stage"),
                        rs.getString("status"), rs.getObject("created_by", UUID.class)),
                tenantId, communityId, batchId, taskId);
        if (rows.isEmpty()) return;
        ItemLock item = rows.get(0);
        CollectionTask initial = taskRepository.findById(tenantId, taskId).orElseThrow(CollectionReminderBatchService::notFound);
        CollectionBillingQueryService.BillInfo bill = billing.findBillForCollectionForUpdate(
                tenantId, communityId, initial.getBillId()).orElseThrow(CollectionReminderBatchService::notFound);
        unitLocks.lock(tenantId, initial.getUnitId());
        CollectionTask task = taskRepository.lockByIdInCommunity(tenantId, communityId, taskId)
                .orElseThrow(CollectionReminderBatchService::notFound);
        if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
            finishItem(tenantId, communityId, batchId, taskId, item.stage(), "SKIPPED",
                    "PAUSED".equals(task.getStatus()) ? "TASK_PAUSED" : "TASK_TERMINAL", null, null, null, item.createdBy());
            return;
        }
        if (!isCollectible(bill)) {
            finishItem(tenantId, communityId, batchId, taskId, item.stage(), "SKIPPED",
                    "BILL_NOT_COLLECTIBLE", null, null, null, item.createdBy());
            return;
        }
        if (!task.getUnitId().equals(bill.unitId()) || !task.getOwnerAccountId().equals(bill.ownerAccountId())) {
            finishItem(tenantId, communityId, batchId, taskId, item.stage(), "SKIPPED",
                    "BILL_TASK_MISMATCH", null, null, null, item.createdBy());
            return;
        }
        if (disputeRepository.findOpenByUnitId(tenantId, task.getUnitId()).isPresent()) {
            finishItem(tenantId, communityId, batchId, taskId, item.stage(), "SKIPPED",
                    "OPEN_DISPUTE", null, null, null, item.createdBy());
            return;
        }
        Integer currentHighest = eligibleStage(bill.dueDate(), LocalDate.now(SHANGHAI));
        if (item.stage() == null || !item.stage().equals(currentHighest)) {
            finishItem(tenantId, communityId, batchId, taskId, item.stage(), "SKIPPED",
                    item.stage() == null ? "NO_ELIGIBLE_STAGE" : "STAGE_CHANGED", null, null, null, item.createdBy());
            return;
        }
        int stage = item.stage();
        // 15.c/29 催缴策略：停用节点不触达，逐项以 NODE_DISABLED 跳过，不重发不推进
        if (!strategyService.isEnabled(tenantId, communityId, stage)) {
            finishItem(tenantId, communityId, batchId, taskId, stage, "SKIPPED", "NODE_DISABLED",
                    null, null, null, item.createdBy());
            return;
        }
        // 节点以 bill+stage 的 businessKey 防重：账单冲销后重建任务时仍复用同一节点，不重复发送。
        // 当前任务自己的终态/进行中提醒优先，避免被旧任务的可重试节点覆盖。
        String businessKey = templates.businessKey(tenantId, bill, stage);
        Optional<CollectionReminder> byTask = reminderRepository.findByTaskIdAndStage(tenantId, taskId, stage);
        Optional<CollectionReminder> byKey = reminderRepository.findByBusinessKey(tenantId, businessKey);
        Optional<CollectionReminder> oldReminder = byKey;
        if (byTask.isPresent() && (isTerminalOrInProgress(byTask.get()) || byKey.isEmpty())) {
            oldReminder = byTask;
        }
        if (oldReminder.isPresent()) {
            CollectionReminder reminder = oldReminder.get();
            switch (reminder.getStatus()) {
                case CollectionReminder.STATUS_SENT, CollectionReminder.STATUS_SKIPPED -> {
                    finishItem(tenantId, communityId, batchId, taskId, stage, "SKIPPED", "NODE_ALREADY_PROCESSED",
                            reminder.getId(), null, null, item.createdBy());
                    return;
                }
                case CollectionReminder.STATUS_SENDING -> {
                    finishItem(tenantId, communityId, batchId, taskId, stage, "SKIPPED", "IN_PROGRESS",
                            reminder.getId(), null, null, item.createdBy());
                    return;
                }
                case CollectionReminder.STATUS_DRAFT_LETTER -> {
                    Optional<UUID> approvalId = approvals.findPendingCollectionLetterSend(
                            tenantId, communityId, taskId, task.getVersion());
                    if (approvalId.isEmpty()) {
                        finishItem(tenantId, communityId, batchId, taskId, stage, "SKIPPED", "APPROVAL_NOT_PENDING",
                                reminder.getId(), null, null, item.createdBy());
                    } else {
                        finishItem(tenantId, communityId, batchId, taskId, stage, "AWAITING_APPROVAL", null,
                                reminder.getId(), approvalId.get(), null, item.createdBy());
                    }
                    return;
                }
                default -> { }
            }
        }
        boolean retryableExistingNode = oldReminder.map(reminder ->
                CollectionReminder.STATUS_FAILED.equals(reminder.getStatus())
                        || CollectionReminder.STATUS_RETRY.equals(reminder.getStatus())
                        || CollectionReminder.STATUS_PENDING.equals(reminder.getStatus())).orElse(false);
        if (!retryableExistingNode && task.getCurrentStage() != null && task.getCurrentStage() >= stage) {
            finishItem(tenantId, communityId, batchId, taskId, stage, "SKIPPED", "NODE_ALREADY_PROCESSED",
                    oldReminder.map(CollectionReminder::getId).orElse(null), null, null, item.createdBy());
            return;
        }
        if (stage == 30) {
            task.setCurrentStage(stage);
            task.setUpdatedAt(Instant.now());
            if (taskRepository.update(task) != 1) throw new IllegalStateException("COLLECTION_TASK_VERSION_CONFLICT");
            CollectionTask advanced = taskRepository.findById(tenantId, taskId)
                    .orElseThrow(CollectionReminderBatchService::notFound);
            UUID approvalId = reminderCommands.createLetterDraftAndApprove(tenantId, communityId, taskId,
                    advanced.getVersion(), stage, templates.templateId(stage), templates.content(stage, bill),
                    businessKey, "催缴函草稿 billId=" + bill.billId(), ApprovalRequestService.RequesterType.STAFF,
                    item.createdBy(), "财务人员");
            UUID reminderId = reminderRepository.findByBusinessKey(tenantId, businessKey)
                    .or(() -> reminderRepository.findByTaskIdAndStage(tenantId, taskId, stage))
                    .map(CollectionReminder::getId).orElseThrow(() -> new IllegalStateException("COLLECTION_REMINDER_MISSING"));
            finishItem(tenantId, communityId, batchId, taskId, stage, "AWAITING_APPROVAL", null,
                    reminderId, approvalId, null, item.createdBy());
            return;
        }
        String content = templates.content(stage, bill);
        if (oldReminder.isPresent() && (CollectionReminder.STATUS_PENDING.equals(oldReminder.get().getStatus())
                || CollectionReminder.STATUS_FAILED.equals(oldReminder.get().getStatus())
                || CollectionReminder.STATUS_RETRY.equals(oldReminder.get().getStatus()))) {
            int refreshed = reminderCommands.refreshRetryableReminder(tenantId, communityId,
                    oldReminder.get().getTaskId(),
                    oldReminder.get().getId(), oldReminder.get().getStatus(),
                    templates.templateId(stage), content, "OWNER_WEB");
            if (refreshed != 1) throw new IllegalStateException("COLLECTION_REMINDER_REFRESH_CONFLICT");
        }
        UUID reminderId = reminderCommands.prepareReminder(tenantId, communityId, taskId, stage,
                templates.templateId(stage), content, "OWNER_WEB", businessKey);
        CollectionReminderCommandService.ReminderSendResult sendResult = reminderCommands.claimAndSend(
                tenantId, communityId, reminderId, task.getOwnerAccountId(), task.getUnitId(),
                CollectionReminderCommandService.SendPolicy.AUTO_CREATE,
                com.propertyagent.server.customerservice.api.SystemNotificationOrigin.batchReminder(
                        batchId, item.id()));
        UUID messageId = sendResult.messageId();
        if (messageId == null) {
            boolean humanFollowup = "HUMAN_FOLLOWUP_PENDING".equals(sendResult.reasonCode());
            finishItem(tenantId, communityId, batchId, taskId, stage,
                    humanFollowup ? "SKIPPED" : "FAILED",
                    humanFollowup ? "HUMAN_FOLLOWUP_PENDING" : "MESSAGE_NOT_CREATED",
                    reminderId, null, null, item.createdBy());
            return;
        }
        task.setCurrentStage(stage);
        task.setUpdatedAt(Instant.now());
        if (taskRepository.update(task) != 1) throw new IllegalStateException("COLLECTION_TASK_VERSION_CONFLICT");
        finishItem(tenantId, communityId, batchId, taskId, stage, "SENT", null,
                reminderId, null, messageId, item.createdBy());
    }

    private static boolean isTerminalOrInProgress(CollectionReminder reminder) {
        return CollectionReminder.STATUS_SENT.equals(reminder.getStatus())
                || CollectionReminder.STATUS_SKIPPED.equals(reminder.getStatus())
                || CollectionReminder.STATUS_SENDING.equals(reminder.getStatus())
                || CollectionReminder.STATUS_DRAFT_LETTER.equals(reminder.getStatus());
    }

    private void finishItem(UUID tenantId, UUID communityId, UUID batchId, UUID taskId, Integer stage,
            String status, String reason, UUID reminderId, UUID approvalId, UUID messageId, UUID actor) {
        int changed = jdbc.update("UPDATE collection_reminder_batch_item SET stage=?,status=?,reason_code=?,"
                        + "reminder_id=?,approval_id=?,message_id=?,processed_at=now() WHERE tenant_id=? "
                        + "AND community_id=? AND batch_id=? AND task_id=? AND status='PENDING'",
                stage, status, reason, reminderId, approvalId, messageId, tenantId, communityId, batchId, taskId);
        if (changed != 1) throw new IllegalStateException("COLLECTION_REMINDER_BATCH_ITEM_CHANGED");
        audits.append(new OperationsEvent(UUID.randomUUID(), tenantId, communityId, Instant.now(),
                AuditEventService.DOMAIN_COLLECTION, AuditEventService.ACTOR_STAFF, actor, "财务人员", null,
                "COLLECTION_REMINDER_BATCH_ITEM_" + status, "L2", "collectionTask", taskId,
                "PENDING", status, "FAILED".equals(status) ? AuditEventService.RESULT_FAILURE
                        : AuditEventService.RESULT_SUCCESS, reason, batchId.toString(),
                Map.of("batchId", batchId.toString(), "stage", stage == null ? 0 : stage,
                        "reasonCode", reason == null ? "NONE" : reason)));
    }

    private void failItemSafely(UUID tenantId, UUID communityId, UUID batchId, UUID taskId, String reason) {
        scope(tenantId, communityId);
        List<UUID> actors = jdbc.query("SELECT created_by FROM collection_reminder_batch WHERE tenant_id=? "
                        + "AND community_id=? AND id=? AND status='RUNNING'",
                (rs, row) -> rs.getObject(1, UUID.class), tenantId, communityId, batchId);
        if (actors.isEmpty()) return;
        int changed = jdbc.update("UPDATE collection_reminder_batch_item SET status='FAILED',reason_code=?,processed_at=now() "
                        + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND task_id=? AND status='PENDING'",
                reason, tenantId, communityId, batchId, taskId);
        if (changed == 1) {
            audits.append(new OperationsEvent(UUID.randomUUID(), tenantId, communityId, Instant.now(),
                    AuditEventService.DOMAIN_COLLECTION, AuditEventService.ACTOR_STAFF, actors.get(0), "财务人员",
                    null, "COLLECTION_REMINDER_BATCH_ITEM_FAILED", "L2", "collectionTask", taskId,
                    "PENDING", "FAILED", AuditEventService.RESULT_FAILURE, reason, batchId.toString(),
                    Map.of("batchId", batchId.toString(), "reasonCode", reason)));
        }
    }

    private void completeIfNoPending(UUID tenantId, UUID communityId, UUID batchId) {
        scope(tenantId, communityId);
        List<BatchActor> batches = jdbc.query("SELECT created_by,status FROM collection_reminder_batch "
                        + "WHERE tenant_id=? AND community_id=? AND id=? FOR UPDATE",
                (rs, row) -> new BatchActor(rs.getObject(1, UUID.class), rs.getString(2)),
                tenantId, communityId, batchId);
        if (batches.isEmpty() || !"RUNNING".equals(batches.get(0).status())) return;
        Integer pending = jdbc.queryForObject("SELECT count(*) FROM collection_reminder_batch_item "
                + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND status='PENDING'",
                Integer.class, tenantId, communityId, batchId);
        if (pending == null || pending != 0) return;
        jdbc.update("UPDATE collection_reminder_batch SET status='COMPLETED',completed_at=now() "
                + "WHERE tenant_id=? AND community_id=? AND id=? AND status='RUNNING'",
                tenantId, communityId, batchId);
        auditBatch(batches.get(0).createdBy(), tenantId, communityId, batchId,
                "COLLECTION_REMINDER_BATCH_COMPLETED", "RUNNING", "COMPLETED",
                countAttributes(counts(tenantId, communityId, batchId)));
    }

    private UUID createBatch(TenantContext context, String keyHash, String requestHash, UUID parentId,
            List<BatchTask> items) {
        UUID batchId = UUID.randomUUID();
        jdbc.update("INSERT INTO collection_reminder_batch(id,tenant_id,community_id,created_by,key_hash,request_hash,"
                        + "parent_batch_id,status,created_at) VALUES(?,?,?,?,?,?,?,'RUNNING',now()) "
                        + "ON CONFLICT (tenant_id,community_id,created_by,key_hash) DO NOTHING",
                batchId, context.tenantId(), context.communityId(), context.operatorId(), keyHash,
                requestHash, parentId);
        List<UUID> existing = jdbc.query("SELECT id FROM collection_reminder_batch WHERE tenant_id=? "
                        + "AND community_id=? AND created_by=? AND key_hash=? FOR UPDATE",
                (rs, row) -> rs.getObject(1, UUID.class), context.tenantId(), context.communityId(),
                context.operatorId(), keyHash);
        if (existing.isEmpty()) throw new IllegalStateException("COLLECTION_REMINDER_BATCH_INSERT_FAILED");
        if (!batchId.equals(existing.get(0))) {
            String actual = jdbc.queryForObject("SELECT request_hash FROM collection_reminder_batch WHERE id=?",
                    String.class, existing.get(0));
            if (!requestHash.equals(actual)) throw problem("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                    "同一请求键对应不同批量请求");
            throw new ExistingBatchException(existing.get(0));
        }
        for (BatchTask item : items) {
            jdbc.update("INSERT INTO collection_reminder_batch_item(tenant_id,community_id,batch_id,task_id,stage,status) "
                    + "VALUES(?,?,?,?,?,'PENDING')", context.tenantId(), context.communityId(), batchId,
                    item.taskId(), item.stage());
        }
        return batchId;
    }

    private void enqueue(UUID batchId) {
        try {
            String payload = mapper.writeValueAsString(Map.of("batchId", batchId.toString(), "schemaVersion", "v1"));
            tasks.enqueue(TASK_TYPE, payload, TASK_TYPE + ":" + batchId);
        } catch (Exception ex) {
            throw new IllegalStateException("COLLECTION_REMINDER_BATCH_ENQUEUE_FAILED", ex);
        }
    }

    private Optional<UUID> findByKey(TenantContext context, String keyHash, String requestHash) {
        List<BatchKey> rows = jdbc.query("SELECT id,request_hash FROM collection_reminder_batch WHERE tenant_id=? "
                        + "AND community_id=? AND created_by=? AND key_hash=? FOR UPDATE",
                (rs, row) -> new BatchKey(rs.getObject("id", UUID.class), rs.getString("request_hash")),
                context.tenantId(), context.communityId(), context.operatorId(), keyHash);
        if (rows.isEmpty()) return Optional.empty();
        if (!requestHash.equals(rows.get(0).requestHash()))
            throw problem("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "同一请求键对应不同批量请求");
        return Optional.of(rows.get(0).id());
    }

    private void lockIdempotencyKey(TenantContext context, String keyHash) {
        String lockKey = context.tenantId() + ":" + context.communityId() + ":"
                + context.operatorId() + ":" + keyHash;
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> null, lockKey);
    }

    private CollectionReminderBatchDtos.Batch get(TenantContext context, UUID batchId) {
        scope(context.tenantId(), context.communityId());
        return getInternal(context, batchId);
    }

    private CollectionReminderBatchDtos.Batch getInternal(TenantContext context, UUID batchId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id,status,created_at,created_by,parent_batch_id,completed_at "
                + "FROM collection_reminder_batch WHERE tenant_id=? AND community_id=? AND id=?",
                context.tenantId(), context.communityId(), batchId);
        if (rows.isEmpty()) throw notFound();
        Map<String, Object> batch = rows.get(0);
        List<CollectionReminderBatchDtos.Item> items = jdbc.query("SELECT task_id,stage,status,reason_code,reminder_id,"
                        + "approval_id,message_id,processed_at FROM collection_reminder_batch_item WHERE tenant_id=? "
                        + "AND community_id=? AND batch_id=? ORDER BY task_id",
                (rs, row) -> new CollectionReminderBatchDtos.Item(rs.getObject("task_id", UUID.class),
                        (Integer) rs.getObject("stage"), rs.getString("status"), rs.getString("reason_code"),
                        rs.getObject("reminder_id", UUID.class), rs.getObject("approval_id", UUID.class),
                        rs.getObject("message_id", UUID.class), instant(rs.getTimestamp("processed_at"))),
                context.tenantId(), context.communityId(), batchId);
        return new CollectionReminderBatchDtos.Batch(batchId, (String) batch.get("status"), counts(items),
                instant((java.sql.Timestamp) batch.get("created_at")), (UUID) batch.get("created_by"),
                (UUID) batch.get("parent_batch_id"), instant((java.sql.Timestamp) batch.get("completed_at")), items);
    }

    private CollectionReminderBatchDtos.Counts counts(UUID tenantId, UUID communityId, UUID batchId) {
        return jdbc.query("SELECT count(*),count(*) FILTER (WHERE status='SENT'),"
                        + "count(*) FILTER (WHERE status='AWAITING_APPROVAL'),count(*) FILTER (WHERE status='SKIPPED'),"
                        + "count(*) FILTER (WHERE status='FAILED'),count(*) FILTER (WHERE status='PENDING') "
                        + "FROM collection_reminder_batch_item WHERE tenant_id=? AND community_id=? AND batch_id=?",
                rs -> { rs.next(); return new CollectionReminderBatchDtos.Counts(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4),
                        rs.getInt(5), rs.getInt(6)); }, tenantId, communityId, batchId);
    }

    private CollectionReminderBatchDtos.Counts counts(List<CollectionReminderBatchDtos.Item> items) {
        return new CollectionReminderBatchDtos.Counts(items.size(), count(items, "SENT"), count(items, "AWAITING_APPROVAL"),
                count(items, "SKIPPED"), count(items, "FAILED"), count(items, "PENDING"));
    }

    private Map<String, Object> countAttributes(CollectionReminderBatchDtos.Counts counts) {
        return Map.of("total", counts.total(), "sent", counts.sent(), "awaitingApproval", counts.awaitingApproval(),
                "skipped", counts.skipped(), "failed", counts.failed(), "pending", counts.pending());
    }

    private int count(List<CollectionReminderBatchDtos.Item> items, String status) {
        return (int) items.stream().filter(item -> status.equals(item.status())).count();
    }

    private CollectionReminderBatchDtos.Summary toSummary(CollectionReminderBatchDtos.Batch batch) {
        return new CollectionReminderBatchDtos.Summary(batch.id(), batch.status(), batch.counts(),
                batch.createdAt(), batch.createdBy(), batch.parentBatchId(), batch.completedAt());
    }

    private String batchStatus(UUID tenantId, UUID communityId, UUID batchId) {
        return jdbc.query("SELECT status FROM collection_reminder_batch WHERE tenant_id=? AND community_id=? AND id=?",
                rs -> rs.next() ? rs.getString(1) : null, tenantId, communityId, batchId);
    }

    private void auditBatch(TenantContext context, UUID batchId, String action, String from, String to,
            Map<String, Object> attributes) {
        auditBatch(context.operatorId(), context.tenantId(), context.communityId(), batchId,
                action, from, to, attributes);
    }

    private void auditBatch(UUID actor, UUID tenantId, UUID communityId, UUID batchId, String action,
            String from, String to, Map<String, Object> attributes) {
        audits.append(new OperationsEvent(UUID.randomUUID(), tenantId, communityId, Instant.now(),
                AuditEventService.DOMAIN_COLLECTION, AuditEventService.ACTOR_STAFF, actor, "财务人员", null,
                action, "L2", "collectionReminderBatch", batchId, from, to,
                AuditEventService.RESULT_SUCCESS, null, batchId.toString(), attributes));
    }

    private List<UUID> normalizedIds(List<UUID> values) {
        if (values == null || values.isEmpty() || values.size() > MAX_ITEMS || values.stream().anyMatch(v -> v == null))
            throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "任务 ID 数量必须为 1 到 100 个");
        return values.stream().distinct().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    private void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64)
            throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "Idempotency-Key 无效");
    }

    private Integer eligibleStage(LocalDate dueDate, LocalDate today) {
        if (dueDate == null) return null;
        long days = java.time.temporal.ChronoUnit.DAYS.between(dueDate, today);
        if (days >= 30) return 30;
        if (days >= 15) return 15;
        if (days >= 7) return 7;
        if (days >= 1) return 1;
        return null;
    }

    private boolean isCollectible(CollectionBillingQueryService.BillInfo bill) {
        return bill.unpaidAmount() != null && bill.unpaidAmount().signum() > 0 && bill.dueDate() != null
                && ("CONFIRMED_UNPAID".equals(bill.status()) || "PARTIALLY_PAID".equals(bill.status()));
    }

    private TenantContext requireFinanceContext() {
        TenantContext context = TenantContext.current();
        boolean finance = SecurityContextHolder.getContext().getAuthentication() != null
                && SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(authority -> "ROLE-003".equals(authority.getAuthority()));
        if (context == null || context.operatorId() == null)
            throw problem("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        if (!finance) throw problem("FORBIDDEN", HttpStatus.FORBIDDEN, "仅财务人员可操作催缴批次");
        scope(context.tenantId(), context.communityId());
        return context;
    }

    private void scope(UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
    }

    private static String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Instant instant(java.sql.Timestamp value) { return value == null ? null : value.toInstant(); }
    private static BusinessException notFound() {
        return problem("NOT_FOUND", HttpStatus.NOT_FOUND, "催缴批次或任务不存在");
    }
    private static BusinessException problem(String code, HttpStatus status, String message) {
        return new BusinessException(code, status, message);
    }

    private record BatchTask(UUID taskId, Integer stage) { }
    private record BatchKey(UUID id, String requestHash) { }
    private record BatchActor(UUID createdBy, String status) { }
    private record ItemLock(UUID id, Integer stage, String status, UUID createdBy) { }
    private static final class ExistingBatchException extends RuntimeException {
        private ExistingBatchException(UUID id) { super(id.toString()); }
    }
}
