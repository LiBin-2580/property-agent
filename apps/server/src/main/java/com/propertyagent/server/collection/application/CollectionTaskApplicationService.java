package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionTaskService;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.PaymentPromise;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    public CollectionTaskPage list(String status, UUID unitId, long offset, int limit) {
        TenantContext ctx = context();
        List<CollectionTask> tasks;
        long total;
        if (unitId != null) {
            tasks = taskRepository.findByUnitId(ctx.tenantId(), unitId);
            total = tasks.size();
        } else {
            String effectiveStatus = status != null ? status : CollectionTask.STATUS_ACTIVE;
            tasks = taskRepository.findByStatus(ctx.tenantId(), effectiveStatus, offset, limit);
            total = taskRepository.countByStatus(ctx.tenantId(), effectiveStatus);
        }
        List<CollectionTaskBrief> items = tasks.stream()
                .map(this::toBrief)
                .toList();
        return new CollectionTaskPage(offset, limit, total, items);
    }

    @Override
    @Transactional(readOnly = true)
    public CollectionTaskDetail getDetail(UUID taskId) {
        TenantContext ctx = context();
        CollectionTask task = taskRepository.findById(ctx.tenantId(), taskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "催缴任务不存在"));

        List<ReminderBrief> reminders = reminderRepository
                .findByTaskId(ctx.tenantId(), taskId).stream()
                .map(r -> new ReminderBrief(r.getId(), r.getStage(), r.getTemplateId(),
                        r.getContent(), r.getStatus(), r.getSentAt(), r.getSkipReason()))
                .toList();

        List<PromiseBrief> promises = promiseRepository
                .findByTaskId(ctx.tenantId(), taskId).stream()
                .map(p -> new PromiseBrief(p.getId(), p.getPromisedDate(), p.getAmount(), p.getStatus()))
                .toList();

        List<DisputeBrief> disputes = disputeRepository
                .findByUnitId(ctx.tenantId(), task.getUnitId()).stream()
                .map(d -> new DisputeBrief(d.getId(), d.getUnitId(), d.getReason(), d.getStatus(), d.getCreatedAt()))
                .toList();

        return new CollectionTaskDetail(
                task.getId(), task.getBillId(), null,
                task.getUnitId(), null,
                task.getOwnerAccountId(), null,
                task.getStatus(), task.getPausedReason(), task.getCurrentStage(),
                task.getNextActionAt(), task.getCreatedAt(), task.getVersion(),
                reminders, promises, disputes,
                null, null, null);
    }

    private CollectionTaskBrief toBrief(CollectionTask t) {
        return new CollectionTaskBrief(
                t.getId(), t.getBillId(), null, null, null,
                t.getStatus(), t.getPausedReason(), t.getNextActionAt(),
                t.getCreatedAt(), t.getVersion());
    }

    private TenantContext context() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证");
        }
        return ctx;
    }
}
