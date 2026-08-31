package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.workorder.api.WorkOrderClosedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 工单事件监听器（M7 集成）。
 *
 * <p>消费 workorder 模块发布的 WorkOrderClosedEvent，
 * 将关联的 OPEN 争议标记为 SERVICE_RESOLVED。</p>
 */
@Component
public class WorkOrderEventListener {

    private static final Logger log = LoggerFactory.getLogger(WorkOrderEventListener.class);

    private final ServiceDisputeRepository disputeRepository;
    private final ServiceDisputeApplicationService disputeService;

    public WorkOrderEventListener(ServiceDisputeRepository disputeRepository,
                                   ServiceDisputeApplicationService disputeService) {
        this.disputeRepository = disputeRepository;
        this.disputeService = disputeService;
    }

    /**
     * 工单验收关闭 → 查找关联的 OPEN 争议并标记为 SERVICE_RESOLVED。
     */
    @TransactionalEventListener(phase = org.springframework.transaction.event.TransactionPhase.BEFORE_COMMIT)
    @Transactional
    public void onWorkOrderClosed(WorkOrderClosedEvent event) {
        disputeRepository.findByWorkOrderId(event.tenantId(), event.workOrderId())
                .filter(d -> ServiceDispute.STATUS_OPEN.equals(d.getStatus()))
                .ifPresent(dispute -> {
                    // 验证工单属于同 tenant/unit
                    if (dispute.getUnitId() != null && dispute.getUnitId().equals(event.unitId())) {
                        disputeService.markServiceResolved(event.tenantId(), dispute.getId());
                        log.info("工单关闭，争议自动标记为服务已解决 workOrderId={} disputeId={}",
                                event.workOrderId(), dispute.getId());
                    } else {
                        log.warn("工单关闭但争议 unitId 不匹配，跳过 workOrderId={} disputeUnitId={} eventUnitId={}",
                                event.workOrderId(), dispute.getUnitId(), event.unitId());
                    }
                });
    }
}
