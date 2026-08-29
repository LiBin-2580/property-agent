package com.propertyagent.server.workorder.application;

import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import com.propertyagent.server.workorder.domain.WorkOrder;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link WorkOrderQueryService} 跨模块查询实现。
 */
@Service
public class WorkOrderQueryServiceImpl implements WorkOrderQueryService {

    private final WorkOrderRepository repository;

    public WorkOrderQueryServiceImpl(WorkOrderRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkOrderBrief> findBrief(UUID tenantId, UUID communityId, UUID workOrderId) {
        repository.activateContext(tenantId, communityId);
        return repository.findWorkOrder(tenantId, workOrderId)
                .map(wo -> new WorkOrderBrief(
                        wo.getId(), wo.getCommunityId(), wo.getNo(), wo.getStatus(), wo.getRiskLevel(),
                        wo.getCategory(), wo.getUnitId(), null, wo.getDescription(), wo.getContactPhone(),
                        wo.getAssignedRepairerId(), wo.getExpectedCompletionAt(), wo.getVersion()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssignmentRecord> listAssignments(UUID tenantId, UUID workOrderId) {
        return repository.listAssignments(tenantId, workOrderId).stream()
                .map(a -> new AssignmentRecord(a.getRepairerId(), a.getStatus()))
                .toList();
    }
}
