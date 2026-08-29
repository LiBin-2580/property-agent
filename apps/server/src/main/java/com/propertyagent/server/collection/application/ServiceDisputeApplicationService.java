package com.propertyagent.server.collection.application;

import com.propertyagent.server.collection.domain.ServiceDispute;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.collection.repository.ServiceDisputeRepository;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 服务争议应用服务（M7-4）。
 */
@Service
public class ServiceDisputeApplicationService {

    private final ServiceDisputeRepository disputeRepository;

    public ServiceDisputeApplicationService(ServiceDisputeRepository disputeRepository) {
        this.disputeRepository = disputeRepository;
    }

    @Transactional(readOnly = true)
    public CollectionDtos.ServiceDisputePage listDisputes(UUID tenantId, String status, long offset, int limit) {
        List<String> statuses = status != null ? List.of(status) : List.of(ServiceDispute.STATUS_OPEN);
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

    private CollectionDtos.ServiceDisputeResponse toResponse(ServiceDispute d) {
        CollectionDtos.Decision decision = null;
        if (d.getDecisionOutcome() != null) {
            decision = new CollectionDtos.Decision(
                    d.getDecisionOutcome(), d.getDecisionDecidedBy(), d.getDecisionDecidedAt());
        }
        return new CollectionDtos.ServiceDisputeResponse(
                d.getId(), d.getUnitId(), null, d.getReason(), d.getStatus(),
                d.getSourceMessageId(), d.getRelatedWorkOrderId(),
                d.getPausedAt(), d.getPausedBy(),
                d.getRecoverySuggestion(), d.getRecoverySuggestedAt(),
                decision, String.valueOf(d.getVersion()), d.getCreatedAt());
    }
}
