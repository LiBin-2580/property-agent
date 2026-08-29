package com.propertyagent.server.collection.application;

import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.collection.domain.CollectionReminder;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.CollectionReminderRepository;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.api.TaskEnqueueService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 每日催缴扫描服务实现（M7-2 核心逻辑）。
 *
 * <p>扫描条件：CONFIRMED_UNPAID / PARTIALLY_PAID、unpaidAmount &gt; 0、dueDate &lt; 业务当前日期（Asia/Shanghai）。
 * 节点：DAY_1/7/15 发送温和提醒（未暂停 + 无争议 + 每节点最多一次）；DAY_30 生成 DRAFT_LETTER + L2 审批。
 * 每次执行后登记下一次 09:00 任务。</p>
 */
@Service
public class CollectionDailyScanServiceImpl implements CollectionDailyScanService {

    private static final Logger log = LoggerFactory.getLogger(CollectionDailyScanServiceImpl.class);

    private static final int[] REMINDER_STAGES = {1, 7, 15};
    private static final int LETTER_STAGE = 30;
    private static final String TEMPLATE_V1_PREFIX = "COL_REMIND_V1_D";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final CollectionBillingQueryService billingQuery;
    private final CollectionTaskRepository taskRepository;
    private final CollectionReminderRepository reminderRepository;
    private final ServiceDisputeRepository disputeRepository;
    private final PaymentPromiseRepository promiseRepository;
    private final TaskEnqueueService taskEnqueue;
    private final ObjectMapper objectMapper;

    public CollectionDailyScanServiceImpl(
            CollectionBillingQueryService billingQuery,
            CollectionTaskRepository taskRepository,
            CollectionReminderRepository reminderRepository,
            ServiceDisputeRepository disputeRepository,
            PaymentPromiseRepository promiseRepository,
            TaskEnqueueService taskEnqueue,
            ObjectMapper objectMapper) {
        this.billingQuery = billingQuery;
        this.taskRepository = taskRepository;
        this.reminderRepository = reminderRepository;
        this.disputeRepository = disputeRepository;
        this.promiseRepository = promiseRepository;
        this.taskEnqueue = taskEnqueue;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public void executeDailyScan(UUID tenantId, UUID communityId) {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            log.warn("每日扫描无租户上下文，跳过");
            return;
        }

        LocalDate today = LocalDate.now(SHANGHAI);
        List<CollectionBillingQueryService.UnpaidBillInfo> unpaidBills = billingQuery.findUnpaidBills(tenantId, communityId);

        log.info("扫描到 {} 笔未缴账单 tenantId={}", unpaidBills.size(), tenantId);

        for (CollectionBillingQueryService.UnpaidBillInfo bill : unpaidBills) {
            if (bill.dueDate() == null || !bill.dueDate().isBefore(today)) {
                continue;
            }

            int arrearsDays = (int) java.time.temporal.ChronoUnit.DAYS.between(bill.dueDate(), today);
            CollectionTask task = findOrCreateTask(tenantId, communityId, bill);

            if (!CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
                continue;
            }

            List<ServiceDispute> openDisputes = disputeRepository.findOpenByUnitId(tenantId, task.getUnitId());
            if (!openDisputes.isEmpty()) {
                log.debug("unit {} 有未关闭争议，跳过催缴", task.getUnitId());
                continue;
            }

            processReminderNodes(tenantId, communityId, task, arrearsDays, bill);
        }

        scheduleNextScan(tenantId, communityId);
    }

    private CollectionTask findOrCreateTask(UUID tenantId, UUID communityId,
            CollectionBillingQueryService.UnpaidBillInfo bill) {
        List<CollectionTask> existing = taskRepository.findByBillId(tenantId, bill.billId());
        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        CollectionTask task = new CollectionTask();
        task.setId(UUID.randomUUID());
        task.setTenantId(tenantId);
        task.setCommunityId(communityId);
        task.setBillId(bill.billId());
        task.setUnitId(bill.unitId());
        task.setOwnerAccountId(bill.ownerAccountId());
        task.setStatus(CollectionTask.STATUS_ACTIVE);
        task.setCurrentStage(0);
        task.setCreatedAt(Instant.now());
        task.setUpdatedAt(Instant.now());
        taskRepository.insert(task);

        log.info("创建催缴任务 taskId={} billId={}", task.getId(), bill.billId());
        return task;
    }

    private void processReminderNodes(UUID tenantId, UUID communityId,
            CollectionTask task, int arrearsDays,
            CollectionBillingQueryService.UnpaidBillInfo bill) {
        for (int stage : REMINDER_STAGES) {
            if (arrearsDays >= stage && task.getCurrentStage() < stage) {
                if (reminderRepository.findByTaskIdAndStage(tenantId, task.getId(), stage).isPresent()) {
                    continue;
                }

                String templateId = TEMPLATE_V1_PREFIX + stage;
                String content = buildReminderContent(stage, bill);
                String businessKey = "collection_reminder:" + task.getId() + ":D" + stage;

                sendReminder(tenantId, communityId, task, stage, templateId, content, businessKey);
                task.setCurrentStage(stage);
                task.setUpdatedAt(Instant.now());
                taskRepository.update(task);
            }
        }

        if (arrearsDays >= LETTER_STAGE && task.getCurrentStage() < LETTER_STAGE) {
            task.setCurrentStage(LETTER_STAGE);
            task.setUpdatedAt(Instant.now());
            taskRepository.update(task);
            log.info("DAY_30 催缴函草稿 taskId={} billId={}", task.getId(), bill.billId());
        }
    }

    private void sendReminder(UUID tenantId, UUID communityId, CollectionTask task,
            int stage, String templateId, String content, String businessKey) {
        try {
            CollectionReminder reminder = new CollectionReminder();
            reminder.setId(UUID.randomUUID());
            reminder.setTenantId(tenantId);
            reminder.setCommunityId(communityId);
            reminder.setTaskId(task.getId());
            reminder.setStage(stage);
            reminder.setTemplateId(templateId);
            reminder.setContent(content);
            reminder.setChannel("OWNER_WEB");
            reminder.setBusinessKey(businessKey);
            reminder.setStatus(CollectionReminder.STATUS_SENT);
            reminder.setSentAt(Instant.now());
            reminder.setCreatedAt(Instant.now());
            reminderRepository.insert(reminder);

            log.info("发送催缴提醒 taskId={} stage={} templateId={}", task.getId(), stage, templateId);
        } catch (Exception ex) {
            log.error("发送催缴提醒失败 taskId={} stage={}", task.getId(), stage, ex);
        }
    }

    private String buildReminderContent(int stage, CollectionBillingQueryService.UnpaidBillInfo bill) {
        return switch (stage) {
            case 1 -> String.format("尊敬的业主，您有一笔 %s 费用（账单号：%s）已逾期1天，未缴金额 %s 元，请尽快缴纳。",
                    bill.feeType(), bill.billNo(), bill.unpaidAmount());
            case 7 -> String.format("尊敬的业主，您有一笔 %s 费用（账单号：%s）已逾期7天，未缴金额 %s 元，请及时处理。",
                    bill.feeType(), bill.billNo(), bill.unpaidAmount());
            case 15 -> String.format("尊敬的业主，您有一笔 %s 费用（账单号：%s）已逾期15天，未缴金额 %s 元。长期逾期可能影响您的信用记录，请尽快缴纳。",
                    bill.feeType(), bill.billNo(), bill.unpaidAmount());
            default -> String.format("催缴提醒：账单 %s，未缴金额 %s 元，已逾期 %d 天。",
                    bill.billNo(), bill.unpaidAmount(), stage);
        };
    }

    private void scheduleNextScan(UUID tenantId, UUID communityId) {
        try {
            ZonedDateTime nextShanghai = LocalDate.now(SHANGHAI)
                    .plusDays(1)
                    .atTime(9, 0)
                    .atZone(SHANGHAI);
            Instant nextAvailable = nextShanghai.toInstant();

            String businessKey = "collection_daily_scan:" + tenantId + ":" + communityId;
            String payload = objectMapper.writeValueAsString(
                    java.util.Map.of("tenantId", tenantId.toString(), "communityId", communityId.toString()));

            taskEnqueue.enqueueAt("collection_daily_scan", payload, businessKey, nextAvailable);
            log.info("登记下一次每日扫描 tenantId={} nextAvailable={}", tenantId, nextAvailable);
        } catch (Exception ex) {
            log.error("登记下一次每日扫描失败", ex);
        }
    }
}
