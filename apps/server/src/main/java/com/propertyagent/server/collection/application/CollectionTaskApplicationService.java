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
import com.propertyagent.server.customerservice.api.CommunicationSummaryQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneId;
import java.time.Instant;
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
    private final CommunicationSummaryQueryService communicationSummaryQuery;

    public CollectionTaskApplicationService(
            CollectionTaskRepository taskRepository,
            CollectionTaskSearchRepository searchRepository,
            CollectionReminderRepository reminderRepository,
            PaymentPromiseRepository promiseRepository,
            ServiceDisputeRepository disputeRepository,
            CommunicationSummaryQueryService communicationSummaryQuery) {
        this.taskRepository = taskRepository;
        this.searchRepository = searchRepository;
        this.reminderRepository = reminderRepository;
        this.promiseRepository = promiseRepository;
        this.disputeRepository = disputeRepository;
        this.communicationSummaryQuery = communicationSummaryQuery;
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
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CollectionTaskDetail getDetail(UUID taskId) {
        TenantContext ctx = context();
        searchRepository.configureScope(ctx);
        CollectionTask task = taskRepository.findById(ctx.tenantId(), taskId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "催缴任务不存在"));
        if (!ctx.communityId().equals(task.getCommunityId())) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "催缴任务不存在");
        }

        List<ReminderBrief> reminders = reminderRepository
                .findByTaskId(ctx.tenantId(), taskId).stream()
                .map(CollectionTaskApplicationService::reminderBrief)
                .toList();

        List<PromiseBrief> promises = promiseRepository
                .findByTaskId(ctx.tenantId(), taskId).stream()
                .map(p -> new PromiseBrief(p.getId(), p.getPromisedDate(), p.getAmount(), p.getStatus()))
                .toList();

        List<DisputeBrief> disputes = disputeRepository
                .findByUnitId(ctx.tenantId(), task.getUnitId()).stream()
                .map(d -> new DisputeBrief(d.getId(), d.getUnitId(), d.getReason(), d.getStatus(), d.getCreatedAt()))
                .toList();

        // 14.f 沟通摘要：窗口起点 = max(任务创建时间, 近30天)；无绑定业主时摘要不可用（null）
        CommunicationSummaryBrief summary = null;
        if (task.getOwnerAccountId() != null) {
            Instant thirtyDaysAgo = Instant.now().minus(java.time.Duration.ofDays(30));
            Instant since = task.getCreatedAt() != null && task.getCreatedAt().isAfter(thirtyDaysAgo)
                    ? task.getCreatedAt() : thirtyDaysAgo;
            var raw = communicationSummaryQuery.summary(ctx.tenantId(), ctx.communityId(),
                    task.getOwnerAccountId(), task.getUnitId(), since);
            summary = new CommunicationSummaryBrief(raw.notificationMessageCount(),
                    raw.notificationLastMessageAt(), raw.notificationLastDirection(),
                    raw.recentMessageCount(), raw.recentLastMessageAt());
        }

        return new CollectionTaskDetail(
                task.getId(), task.getBillId(), null,
                task.getUnitId(), null,
                task.getOwnerAccountId(), null,
                task.getStatus(), task.getSource(), task.getPausedReason(), task.getCurrentStage(),
                task.getNextActionAt(), task.getCreatedAt(), task.getVersion(),
                reminders, promises, disputes,
                null, null, null, summary);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReminderPage queryReminders(UUID taskId, String status, LocalDate createdFrom,
                                       LocalDate createdTo, long offset, int limit) {
        TenantContext ctx = context();
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new BusinessException("INVALID_PAGINATION", HttpStatus.BAD_REQUEST, "分页参数无效");
        }
        Set<String> statuses = Set.of("PENDING", "SENDING", "SENT", "SKIPPED", "FAILED", "RETRY", "DRAFT_LETTER");
        if (status != null && !statuses.contains(status)) {
            throw new BusinessException("INVALID_STATUS", HttpStatus.BAD_REQUEST, "提醒状态无效");
        }
        if (createdFrom != null && createdTo != null && createdTo.isBefore(createdFrom)) {
            throw new BusinessException("INVALID_DATE_RANGE", HttpStatus.BAD_REQUEST, "结束日期不得早于开始日期");
        }
        if ((createdFrom != null && (createdFrom.getYear() < 1 || createdFrom.getYear() > 9999))
                || (createdTo != null && (createdTo.getYear() < 1 || createdTo.getYear() > 9999))) {
            throw new BusinessException("INVALID_DATE_RANGE", HttpStatus.BAD_REQUEST, "日期超出可查询范围");
        }

        searchRepository.configureScope(ctx);
        CollectionTask task = taskRepository.findById(ctx.tenantId(), taskId)
                .filter(value -> ctx.communityId().equals(value.getCommunityId()))
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND,
                        "催缴任务不存在"));
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        Instant from = createdFrom == null ? null : createdFrom.atStartOfDay(shanghai).toInstant();
        Instant until = createdTo == null ? null : createdTo.plusDays(1).atStartOfDay(shanghai).toInstant();
        var result = reminderRepository.queryByTask(ctx.tenantId(), ctx.communityId(), task.getId(), status,
                from, until, offset, limit);
        return new ReminderPage(offset, limit, result.total(),
                result.items().stream().map(CollectionTaskApplicationService::reminderBrief).toList(),
                result.sentCount(), result.failedCount(), result.retryCount());
    }

    private static ReminderBrief reminderBrief(CollectionReminder reminder) {
        Integer stage = reminder.getStage();
        return new ReminderBrief(reminder.getId(), stage, stage, stage, reminder.getTemplateId(),
                reminder.getContent(), reminder.getStatus(), reminder.getSentAt(), reminder.getSkipReason(),
                reminder.getChannel(), reminder.getCreatedAt(), "UNAVAILABLE");
    }

    private TenantContext context() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证");
        }
        return ctx;
    }
}
