package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.domain.CollectionTask;
import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.CollectionTaskRepository;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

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

    @Transactional(readOnly = true)
    public CollectionDtos.ServiceDisputePage listDisputes(UUID tenantId, String status, long offset, int limit) {
        List<String> statuses = status != null ? List.of(status) :
                List.of(ServiceDispute.STATUS_OPEN, ServiceDispute.STATUS_SERVICE_RESOLVED,
                        ServiceDispute.STATUS_RECOVERY_PENDING);
        long total = disputeRepository.countByStatuses(tenantId, statuses);
        List<CollectionDtos.ServiceDisputeResponse> items = disputeRepository
                .findByStatuses(tenantId, statuses, offset, limit).stream()
                .map(this::toResponse)
                .toList();
        return new CollectionDtos.ServiceDisputePage(offset, limit, total, items);
    }

    @Transactional(readOnly = true)
    public CollectionDtos.ServiceDisputeResponse getDispute(UUID tenantId, UUID disputeId) {
        ServiceDispute d = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));
        return toResponse(d);
    }

    @Transactional
    public void closeDisputeAndResume(UUID tenantId, UUID disputeId, UUID actorId) {
        ServiceDispute dispute = disputeRepository.findById(tenantId, disputeId)
                .orElseThrow(() -> new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "争议不存在"));

        dispute.setStatus(ServiceDispute.STATUS_CLOSED);
        dispute.setDecisionOutcome("APPROVED");
        dispute.setDecidedBy(actorId != null ? actorId.toString() : "系统");
        dispute.setDecidedAt(Instant.now());
        dispute.setUpdatedAt(Instant.now());
        disputeRepository.update(dispute);

        List<CollectionTask> tasks = taskRepository.findByUnitId(tenantId, dispute.getUnitId());
        for (CollectionTask task : tasks) {
            if (CollectionTask.STATUS_PAUSED.equals(task.getStatus())) {
                task.setStatus(CollectionTask.STATUS_ACTIVE);
                task.setPausedReason(null);
                task.setPausedAt(null);
                task.setUpdatedAt(Instant.now());
                taskRepository.update(task);
                log.info("恢复催缴任务 taskId={}", task.getId());
            }
        }

        log.info("争议已关闭并恢复催缴 disputeId={} tenantId={}", disputeId, tenantId);
    }

    private CollectionDtos.ServiceDisputeResponse toResponse(ServiceDispute d) {
        CollectionDtos.Decision decision = null;
        if (d.getDecisionOutcome() != null) {
            decision = new CollectionDtos.Decision(
                    d.getDecisionOutcome(), d.getDecidedBy(), d.getDecidedAt());
        }
        return new CollectionDtos.ServiceDisputeResponse(
                d.getId(), d.getUnitId(), null, d.getReason(), d.getStatus(),
                d.getSourceMessageId(), d.getRelatedWorkOrderId(),
                d.getPausedAt(), d.getPausedBy(),
                d.getRecoverySuggestion(), d.getRecoverySuggestedAt(),
                decision, String.valueOf(d.getVersion()), d.getCreatedAt());
    }
}
