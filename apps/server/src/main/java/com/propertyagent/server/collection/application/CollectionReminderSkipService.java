package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class CollectionReminderSkipService {
    private final CollectionReminderRepository reminders;
    private final CollectionUnitLockService unitLocks;
    private final JdbcTemplate jdbc;
    private final AuditEventService audit;
    private final ApprovalRequestService approvals;

    public CollectionReminderSkipService(CollectionReminderRepository reminders, CollectionUnitLockService unitLocks,
            JdbcTemplate jdbc, AuditEventService audit, ApprovalRequestService approvals) {
        this.reminders = reminders; this.unitLocks = unitLocks; this.jdbc = jdbc;
        this.audit = audit; this.approvals = approvals;
    }

    @Transactional
    public CollectionDtos.ReminderRecord skip(UUID taskId, UUID reminderId, String rawReason) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未认证");
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, ctx.tenantId().toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, ctx.communityId().toString());
        var auth = SecurityContextHolder.getContext().getAuthentication();
        boolean finance = auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE-003".equals(a.getAuthority()));
        if (!finance) throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "无权跳过催缴提醒");
        if (rawReason == null || rawReason.codePointCount(0, rawReason.length()) > 500 || trimJs(rawReason).isEmpty()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "跳过原因不能为空且不得超过 500 个字符");
        }
        String reason = trimJs(rawReason);
        UUID unitId = jdbc.query("SELECT unit_id FROM collection_task WHERE tenant_id=? AND community_id=? AND id=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, ctx.tenantId(), ctx.communityId(), taskId);
        if (unitId == null) throw notFound();
        unitLocks.lock(ctx.tenantId(), unitId);
        String taskStatus = jdbc.query("SELECT status FROM collection_task WHERE tenant_id=? AND community_id=? AND id=? AND unit_id=? FOR UPDATE",
                rs -> rs.next() ? rs.getString(1) : null, ctx.tenantId(), ctx.communityId(), taskId, unitId);
        if (taskStatus == null) throw notFound();
        CollectionReminder reminder = reminders.findByIdForUpdate(ctx.tenantId(), ctx.communityId(), taskId, reminderId)
                .orElseThrow(CollectionReminderSkipService::notFound);
        if (!"ACTIVE".equals(taskStatus) && !"PAUSED".equals(taskStatus)) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前催缴任务状态不允许跳过提醒");
        }
        if (!CollectionReminder.STATUS_PENDING.equals(reminder.getStatus())
                && !CollectionReminder.STATUS_DRAFT_LETTER.equals(reminder.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "当前提醒状态不允许跳过");
        }
        if (reminders.skipPendingOrDraft(ctx.tenantId(), ctx.communityId(), taskId, reminderId, reason) != 1) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "提醒状态已变化，请刷新后重试");
        }
        if (CollectionReminder.STATUS_DRAFT_LETTER.equals(reminder.getStatus())) {
            approvals.invalidatePendingCollectionLetterSend(ctx.tenantId(), ctx.communityId(), taskId, "催缴提醒已人工跳过");
        }
        audit.append(new OperationsEvent(UUID.randomUUID(), ctx.tenantId(), ctx.communityId(), Instant.now(),
                AuditEventService.DOMAIN_COLLECTION, AuditEventService.ACTOR_STAFF, ctx.operatorId(), "财务人员",
                null, "COLLECTION_REMINDER_SKIPPED", "L2", "collectionReminder", reminderId,
                reminder.getStatus(), "SKIPPED", AuditEventService.RESULT_SUCCESS, "人工跳过单次计划提醒", null,
                Map.of("taskId", taskId.toString())));
        CollectionReminder updated = reminders.findById(ctx.tenantId(), reminderId).orElseThrow(CollectionReminderSkipService::notFound);
        return new CollectionDtos.ReminderRecord(updated.getId(), updated.getStage(), updated.getStage(), updated.getStage(),
                updated.getTemplateId(), updated.getContent(), updated.getSentAt(), updated.getStatus(), updated.getSkipReason(),
                updated.getChannel(), updated.getCreatedAt(), "UNAVAILABLE");
    }

    private static String trimJs(String value) {
        int start = 0, end = value.length();
        while (start < end) { int cp = value.codePointAt(start); if (!jsWhitespace(cp)) break; start += Character.charCount(cp); }
        while (start < end) { int cp = value.codePointBefore(end); if (!jsWhitespace(cp)) break; end -= Character.charCount(cp); }
        return value.substring(start, end);
    }

    private static boolean jsWhitespace(int cp) {
        return cp == 0x0009 || cp == 0x000A || cp == 0x000B || cp == 0x000C || cp == 0x000D
                || cp == 0x0020 || cp == 0x00A0 || cp == 0x1680
                || cp >= 0x2000 && cp <= 0x200A || cp == 0x2028 || cp == 0x2029
                || cp == 0x202F || cp == 0x205F || cp == 0x3000 || cp == 0xFEFF;
    }

    private static BusinessException notFound() {
        return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "催缴提醒不存在");
    }
}
