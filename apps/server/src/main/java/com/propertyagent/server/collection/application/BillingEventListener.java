package com.propertyagent.server.collection.application;

import com.propertyagent.server.billing.api.BillCancelledEvent;
import com.propertyagent.server.billing.api.BillPaidEvent;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.PaymentPromiseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账单事件监听器（M7 集成）。
 *
 * <p>消费 billing 模块发布的 BillCancelledEvent / BillPaidEvent，
 * 在同一事务内完成催缴任务状态转换和缴费承诺履行。
 * 审批失效通过 JDBC 直连 approval_request 表（target_type 匹配）。</p>
 */
@Component
public class BillingEventListener {

    private static final Logger log = LoggerFactory.getLogger(BillingEventListener.class);

    private final CollectionTaskRepository taskRepository;
    private final PaymentPromiseRepository promiseRepository;
    private final PaymentPromiseApplicationService promiseService;
    private final JdbcTemplate jdbc;

    public BillingEventListener(CollectionTaskRepository taskRepository,
                                 PaymentPromiseRepository promiseRepository,
                                 PaymentPromiseApplicationService promiseService,
                                 JdbcTemplate jdbc) {
        this.taskRepository = taskRepository;
        this.promiseRepository = promiseRepository;
        this.promiseService = promiseService;
        this.jdbc = jdbc;
    }

    /**
     * 账单取消 → 取消催缴任务 + 失效催缴函审批。
     */
    @EventListener
    @Transactional
    public void onBillCancelled(BillCancelledEvent event) {
        int cancelled = taskRepository.cancelByBillId(event.tenantId(), event.billId());
        log.info("账单取消，催缴任务已取消 tenantId={} billId={} tasks={}",
                event.tenantId(), event.billId(), cancelled);

        // 失效该 billId 关联的催缴函审批请求
        int invalidated = jdbc.update(
                "UPDATE approval_request SET status='INVALIDATED', comment=?, updated_at=NOW(), version=version+1 "
                        + "WHERE tenant_id=? AND target_type='collectionTask' AND status='PENDING' "
                        + "AND target_id IN (SELECT id FROM collection_task WHERE tenant_id=? AND bill_id=?)",
                "账单已取消", event.tenantId(), event.tenantId(), event.billId());
        if (invalidated > 0) {
            log.info("催缴函审批已失效 tenantId={} billId={} approvals={}",
                    event.tenantId(), event.billId(), invalidated);
        }
    }

    /**
     * 账单缴清 → 完成催缴任务 + 履行缴费承诺。
     */
    @EventListener
    @Transactional
    public void onBillPaid(BillPaidEvent event) {
        int completed = taskRepository.completeByBillId(event.tenantId(), event.billId());
        log.info("账单缴清，催缴任务已完成 tenantId={} billId={} tasks={}",
                event.tenantId(), event.billId(), completed);

        // 履行该 billId 的所有活跃承诺
        promiseService.fulfillPromisesByBillId(event.tenantId(), event.billId());
    }
}
