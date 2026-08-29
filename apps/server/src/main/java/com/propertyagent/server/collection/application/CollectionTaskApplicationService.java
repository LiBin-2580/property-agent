package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionTaskService;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.PaymentPromise;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 催缴任务应用服务（M7-2/3/4）。
 */
@Service
public class CollectionTaskApplicationService implements CollectionTaskService {

    private static final Logger log = LoggerFactory.getLogger(CollectionTaskApplicationService.class);

    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;
    private final PaymentPromiseRepository promiseRepository;
    private final ServiceDisputeRepository disputeRepository;

    public CollectionTaskApplicationService(
            CollectionTaskRepository taskRepository,
            CollectionReminderRepository reminderRepository,
            PaymentPromiseRepository promiseRepository,
            ServiceDisputeRepository disputeRepository) {
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.promiseRepository = promiseRepository;
        this.disputeRepository = disputeRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public CollectionDtos.CollectionTaskPage listTasks(UUID tenantId, String status, UUID unitId,
                                                       long offset, int limit) {
        List<CollectionTask> tasks;
        long total;
        if (unitId != null) {
            tasks = taskRepository.findByUnitId(tenantId, unitId);
            total = tasks.size();
        } else {
            String effectiveStatus = status != null ? status : CollectionTask.STATUS_ACTIVE;
            tasks = taskRepository.findByStatus(tenantId, effectiveStatus, offset, limit);
            total = taskRepository.countByStatus(tenantId, effectiveStatus);
        }
        List<CollectionDtos.CollectionTaskResponse> items = tasks.stream()
                .map(this::toResponse)
                .toList();
        return new CollectionDtos.CollectionTaskPage(offset, limit, total, items);
    }

    @Override
    @Transactional(readOnly = true)
    public CollectionDtos.CollectionTaskDetail getTask(UUID tenantId, UUID taskId) {
        CollectionTask task = taskRepository.findById(tenantId, taskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "催缴任务不存在"));

        List<CollectionDtos.ReminderRecord> reminders = reminderRepository
                .findByTaskId(tenantId, taskId).stream()
                .map(this::toReminderRecord)
                .toList();

        List<CollectionDtos.PaymentPromiseResponse> promises = promiseRepository
                .findByTaskId(tenantId, taskId).stream()
                .map(this::toPromiseResponse)
                .toList();

        List<CollectionDtos.ServiceDisputeResponse> disputes = disputeRepository
                .findByUnitId(tenantId, task.getUnitId()).stream()
                .map(this::toDisputeResponse)
                .toList();

        return new CollectionDtos.CollectionTaskDetail(
                task.getId(), task.getBillId(), null, null, null,
                task.getStatus(), task.getCurrentStage(), task.getPausedReason(),
                task.getNextActionAt(), reminders, promises, disputes,
                null, null, null, task.getCreatedAt(),
                String.valueOf(task.getVersion()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CollectionDtos.ReminderRecord> listReminders(UUID tenantId, UUID taskId) {
        return reminderRepository.findByTaskId(tenantId, taskId).stream()
                .map(this::toReminderRecord)
                .toList();
    }

    @Override
    @Transactional
    public CollectionDtos.ReminderRecord skipReminder(UUID tenantId, UUID taskId,
                                                       UUID reminderId, String reason) {
        CollectionReminder reminder = reminderRepository.findById(tenantId, reminderId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "提醒记录不存在"));

        if (!reminder.getCollectionTaskId().equals(taskId)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "提醒不属于该催缴任务");
        }

        if (!CollectionReminder.STATUS_PENDING.equals(reminder.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT,
                    "提醒不在待发送状态");
        }

        reminder.setStatus(CollectionReminder.STATUS_SKIPPED);
        reminder.setSkipReason(reason);
        reminder.setUpdatedAt(Instant.now());
        reminderRepository.update(reminder);

        log.info("跳过催缴提醒 reminderId={} taskId={} reason={}", reminderId, taskId, reason);
        return toReminderRecord(reminder);
    }

    private CollectionDtos.CollectionTaskResponse toResponse(CollectionTask task) {
        return new CollectionDtos.CollectionTaskResponse(
                task.getId(), task.getBillId(), null, null, null,
                task.getStatus(), task.getPausedReason(), task.getNextActionAt(),
                task.getCreatedAt(), String.valueOf(task.getVersion()));
    }

    private CollectionDtos.ReminderRecord toReminderRecord(CollectionReminder r) {
        return new CollectionDtos.ReminderRecord(
                r.getId(), r.getStage(), r.getTemplateId(), r.getContent(),
                r.getChannel(), r.getStatus(), r.getSentAt(), r.getSkipReason(),
                r.getCreatedAt());
    }

    private CollectionDtos.PaymentPromiseResponse toPromiseResponse(PaymentPromise p) {
        return new CollectionDtos.PaymentPromiseResponse(
                p.getId(), p.getBillId(), null, null, null,
                p.getPromisedDate(), p.getAmount(), p.getSourceMessageId(),
                p.getStatus(), p.getFollowUpTaskId(), p.getCreatedAt());
    }

    private CollectionDtos.ServiceDisputeResponse toDisputeResponse(ServiceDispute d) {
        CollectionDtos.Decision decision = null;
        if (d.getDecisionOutcome() != null) {
            decision = new CollectionDtos.Decision(
                    d.getDecisionOutcome(), d.getDecisionDecidedBy(), d.getDecisionDecidedAt());
        }
        return new CollectionDtos.ServiceDisputeResponse(
                d.getId(), d.getUnitId(), null, d.getReason(), d.getStatus(),
                d.getSourceMessageId(), d.getRelatedWorkOrderId(),
                d.getPausedAt(), d.getPausedBy(),
                d.getRecoverySuggestion(), d.getRecoverySuggestedAt(),
                decision, String.valueOf(d.getVersion()), d.getCreatedAt());
    }
}
