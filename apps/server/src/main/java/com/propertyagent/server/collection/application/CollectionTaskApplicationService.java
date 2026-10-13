package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.api.CollectionTaskService;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.PaymentPromise;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.CollectionTaskSearchRepository;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 催缴任务应用服务（M7-2/3/4）。
 */
@Service
public class CollectionTaskApplicationService implements CollectionTaskService {

    private static final Logger log = LoggerFactory.getLogger(CollectionTaskApplicationService.class);

    private final CollectionTaskRepository taskRepository;
    private final CollectionTaskSearchRepository searchRepository;
    private final CollectionReminderRepository reminderRepository;
    private final PaymentPromiseRepository promiseRepository;
    private final ServiceDisputeRepository disputeRepository;

    public CollectionTaskApplicationService(
            CollectionTaskRepository taskRepository,
            CollectionTaskSearchRepository searchRepository,
            CollectionReminderRepository reminderRepository,
            PaymentPromiseRepository promiseRepository,
            ServiceDisputeRepository disputeRepository) {
        this.taskRepository = taskRepository;
        this.searchRepository = searchRepository;
        this.reminderRepository = reminderRepository;
        this.promiseRepository = promiseRepository;
        this.disputeRepository = disputeRepository;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CollectionTaskPage list(String status, UUID unitId, LocalDate createdFrom,
                                   LocalDate createdTo, String keyword, long offset, int limit) {
        TenantContext ctx = context();
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new BusinessException("INVALID_PAGINATION", HttpStatus.BAD_REQUEST, "分页参数无效");
        }
        if (createdFrom != null && createdTo != null && createdTo.isBefore(createdFrom)) {
            throw new BusinessException("INVALID_DATE_RANGE", HttpStatus.BAD_REQUEST, "结束日期不得早于开始日期");
        }
        String effectiveStatus = status == null ? CollectionTask.STATUS_ACTIVE : status;
        if (!Set.of("ACTIVE", "PAUSED", "COMPLETED", "CANCELLED").contains(effectiveStatus)) {
            throw new BusinessException("INVALID_STATUS", HttpStatus.BAD_REQUEST, "催缴任务状态无效");
        }
        String term = keyword == null ? null : keyword.strip();
        if (term != null && term.length() > 100) {
            throw new BusinessException("INVALID_KEYWORD", HttpStatus.BAD_REQUEST, "关键词过长");
        }
        if (term != null && term.isEmpty()) term = null;
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        var from = createdFrom == null ? null : createdFrom.atStartOfDay(shanghai).toInstant();
        var until = createdTo == null ? null : createdTo.plusDays(1).atStartOfDay(shanghai).toInstant();
        return searchRepository.search(ctx, effectiveStatus, unitId, from, until, term, offset, limit);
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

    private TenantContext context() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证");
        }
        return ctx;
    }
}
