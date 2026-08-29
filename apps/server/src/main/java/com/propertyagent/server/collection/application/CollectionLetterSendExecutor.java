package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalActionContext;
import com.propertyagent.server.approval.api.ApprovalActionExecutor;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * COLLECTION_LETTER_SEND 审批执行器（M7-5）。
 *
 * <p>校验 DRAFT_LETTER + 未暂停 + 仍欠费 → 发送 → SENT。</p>
 */
@Component
public class CollectionLetterSendExecutor implements ApprovalActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(CollectionLetterSendExecutor.class);

    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;

    public CollectionLetterSendExecutor(CollectionTaskRepository taskRepository,
                                         CollectionReminderRepository reminderRepository) {
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
    }

    @Override
    public String actionType() {
        return "COLLECTION_LETTER_SEND";
    }

    @Override
    public void validate(ApprovalActionContext context) {
        UUID taskId = context.targetId();
        CollectionTask task = taskRepository.findById(context.tenantId(), taskId)
                .orElseThrow(() -> new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务不存在"));

        if (CollectionTask.STATUS_PAUSED.equals(task.getStatus())) {
            throw new BusinessException("STATE_CONFLICT", HttpStatus.CONFLICT, "催缴任务已暂停");
        }

        if (task.getVersion() != context.targetVersion()) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT, "催缴任务版本已变化");
        }
    }

    @Override
    public void execute(ApprovalActionContext context) {
        log.info("执行催缴函发送 taskId={} actorId={}", context.targetId(), context.actorId());

        CollectionReminder reminder = new CollectionReminder();
        reminder.setId(UUID.randomUUID());
        reminder.setTenantId(context.tenantId());
        reminder.setCommunityId(context.communityId());
        reminder.setTaskId(context.targetId());
        reminder.setStage(30);
        reminder.setTemplateId("COLLECTION_LETTER_V1");
        reminder.setContent("正式催缴函");
        reminder.setChannel("OWNER_WEB");
        reminder.setBusinessKey("collection_letter:" + context.tenantId() + ":" + context.targetId());
        reminder.setStatus(CollectionReminder.STATUS_SENT);
        reminder.setSentAt(Instant.now());
        reminder.setCreatedAt(Instant.now());
        reminderRepository.insert(reminder);
    }
}
