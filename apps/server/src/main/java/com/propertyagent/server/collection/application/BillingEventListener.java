package com.propertyagent.server.collection.application;

import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.billing.api.BillCancelledEvent;
import com.propertyagent.server.billing.api.BillPaidEvent;
import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.UUID;

/**
 * 账单事件监听器（M7 集成）。
 *
 * <p>消费 billing 模块发布的 BillCancelledEvent / BillPaidEvent，
 * 使用 @TransactionalEventListener(BEFORE_COMMIT) 保证同事务语义。
 * 审批失效通过 ApprovalRequestService API（不直接写 approval 表）。</p>
 */
@Component
public class BillingEventListener {

    private static final Logger log = LoggerFactory.getLogger(BillingEventListener.class);

    private final CollectionTaskRepository taskRepository;
    private final PaymentPromiseApplicationService promiseService;
    private final ApprovalRequestService approvalRequestService;

    public BillingEventListener(CollectionTaskRepository taskRepository,
                                 PaymentPromiseApplicationService promiseService,
                                 ApprovalRequestService approvalRequestService) {
        this.taskRepository = taskRepository;
        this.promiseService = promiseService;
        this.approvalRequestService = approvalRequestService;
    }

    /**
     * 账单取消 → 取消催缴任务 + 失效催缴函审批。
     */
    @TransactionalEventListener(phase = org.springframework.transaction.event.TransactionPhase.BEFORE_COMMIT)
    @Transactional
    public void onBillCancelled(BillCancelledEvent event) {
        // 先查出关联 task ID（取消前收集，避免 cancelByBillId 后查不到）
        List<UUID> taskIds = taskRepository.findByBillId(event.tenantId(), event.billId()).stream()
                .map(CollectionTask::getId).toList();

        int cancelled = taskRepository.cancelByBillId(event.tenantId(), event.billId());
        log.info("账单取消，催缴任务已取消 tenantId={} billId={} tasks={}",
                event.tenantId(), event.billId(), cancelled);

        if (!taskIds.isEmpty()) {
            int invalidated = approvalRequestService.invalidatePendingByTargetIds(
                    event.tenantId(), taskIds, "账单已取消");
            if (invalidated > 0) {
                log.info("催缴函审批已失效 tenantId={} billId={} approvals={}",
                        event.tenantId(), event.billId(), invalidated);
            }
        }
    }

    /**
     * 账单缴清 → 完成催缴任务 + 履行缴费承诺。
     */
    @TransactionalEventListener(phase = org.springframework.transaction.event.TransactionPhase.BEFORE_COMMIT)
    @Transactional
    public void onBillPaid(BillPaidEvent event) {
        int completed = taskRepository.completeByBillId(event.tenantId(), event.billId());
        log.info("账单缴清，催缴任务已完成 tenantId={} billId={} tasks={}",
                event.tenantId(), event.billId(), completed);

        promiseService.fulfillPromisesByBillId(event.tenantId(), event.billId());
    }
}
