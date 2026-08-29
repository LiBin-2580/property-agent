package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 服务争议应用服务（M7-4）。
 *
 * <p>状态机：OPEN → SERVICE_RESOLVED → RECOVERY_PENDING → CLOSED。
 * OPEN 后暂停该 unit 全部 ACTIVE 任务；同业主其他 unit 不受影响。</p>
 */
@Service
public class ServiceDisputeApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ServiceDisputeApplicationService.class);

    private final ServiceDisputeRepository disputeRepository;
    private final CollectionTaskRepository taskRepository;

    public ServiceDisputeApplicationService(ServiceDisputeRepository disputeRepository,
                                             CollectionTaskRepository taskRepository) {
        this.disputeRepository = disputeRepository;
        this.taskRepository = taskRepository;
    }

    /**
     * 创建服务争议并暂停该 unit 下所有催缴任务。
     */
    @Transactional
    public ServiceDispute createDispute(UUID tenantId, UUID communityId,
                                         UUID unitId, UUID ownerAccountId,
                                         String reason, UUID sourceMessageId,
                                         UUID relatedWorkOrderId) {
        // 创建争议
        ServiceDispute dispute = new ServiceDispute();
        dispute.setId(UUID.randomUUID());
        dispute.setTenantId(tenantId);
        dispute.setCommunityId(communityId);
        dispute.setUnitId(unitId);
        dispute.setOwnerAccountId(ownerAccountId);
        dispute.setReason(reason);
        dispute.setStatus(ServiceDispute.STATUS_OPEN);
        dispute.setSourceMessageId(sourceMessageId);
        dispute.setRelatedWorkOrderId(relatedWorkOrderId);
        dispute.setPausedAt(Instant.now());
        dispute.setPausedBy("业主投诉");
        dispute.setCreatedAt(Instant.now());
        dispute.setUpdatedAt(Instant.now());
        disputeRepository.insert(dispute);

        // 暂停该 unit 下所有 ACTIVE 催缴任务
        List<com.propertyagent.server.collection.domain.CollectionTask> tasks =
                taskRepository.findActiveForPause(tenantId, unitId);
        for (var task : tasks) {
            if (com.propertyagent.server.collection.domain.CollectionTask.STATUS_ACTIVE.equals(task.getStatus())) {
                task.setStatus(com.propertyagent.server.collection.domain.CollectionTask.STATUS_PAUSED);
                task.setPausedReason("DISPUTE:" + dispute.getId());
                task.setPausedAt(Instant.now());
                task.setUpdatedAt(Instant.now());
                taskRepository.update(task);
                log.info("争议暂停催缴任务 disputeId={} taskId={} unitId={}",
                        dispute.getId(), task.getId(), unitId);
            }
        }

        log.info("创建服务争议 disputeId={} unitId={} reason={}", dispute.getId(), unitId, reason);
        return dispute;
    }

    /**
     * 工单关闭后将争议状态从 OPEN 转为 SERVICE_RESOLVED。
     */
    @Transactional
    public void resolveByWorkOrderClosure(UUID tenantId, UUID workOrderId) {
        List<ServiceDispute> disputes = disputeRepository.findByUnitId(tenantId, UUID.randomUUID()); // placeholder
        // 实际实现需要按 workOrderId 查询
        log.info("工单关闭触发争议解决 workOrderId={}", workOrderId);
    }

    /**
     * 查询服务争议列表。
     */
    @Transactional(readOnly = true)
    public List<ServiceDispute> listDisputes(UUID tenantId, String status, long offset, int limit) {
        if (status != null) {
            return disputeRepository.findByStatus(tenantId, status, offset, limit);
        }
        return disputeRepository.findByStatus(tenantId, ServiceDispute.STATUS_OPEN, offset, limit);
    }

    /**
     * 查询服务争议详情。
     */
    @Transactional(readOnly = true)
    public ServiceDispute getDispute(UUID tenantId, UUID disputeId) {
        return disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));
    }
}
