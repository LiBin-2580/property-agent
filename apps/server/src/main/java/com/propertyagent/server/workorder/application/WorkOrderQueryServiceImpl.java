package com.propertyagent.server.workorder.application;

import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link WorkOrderQueryService} 跨模块查询实现。
 */
@Service
public class WorkOrderQueryServiceImpl implements WorkOrderQueryService {

    private final WorkOrderRepository repository;
    private final ConversationUnitQueryService unitQueryService;

    public WorkOrderQueryServiceImpl(WorkOrderRepository repository,
                                     ConversationUnitQueryService unitQueryService) {
        this.repository = repository;
        this.unitQueryService = unitQueryService;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasPendingAssignment(UUID tenantId, UUID communityId) {
        repository.activateContext(tenantId, communityId);
        return repository.hasPendingAssignment(tenantId, communityId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WorkOrderBrief> findBrief(UUID tenantId, UUID communityId, UUID workOrderId) {
        repository.activateContext(tenantId, communityId);
        return repository.findWorkOrder(tenantId, workOrderId)
                .map(wo -> {
                    // 查询 unitName（跨 property 模块，只读）
                    String unitName = null;
                    if (wo.getUnitId() != null) {
                        Map<UUID, String> names = unitQueryService.findUnitNames(
                                tenantId, List.of(wo.getUnitId()));
                        unitName = names.get(wo.getUnitId());
                    }
                    return new WorkOrderBrief(
                            wo.getId(), wo.getCommunityId(), wo.getNo(), wo.getStatus(), wo.getRiskLevel(),
                            wo.getCategory(), wo.getUnitId(), unitName, wo.getDescription(), wo.getContactPhone(),
                            wo.getAssignedRepairerId(), wo.getExpectedCompletionAt(), wo.getVersion());
                });
    }

    @Override
    @Transactional(readOnly = true)
    public List<AssignmentRecord> listAssignments(UUID tenantId, UUID workOrderId) {
        return repository.listAssignments(tenantId, workOrderId).stream()
                .map(a -> new AssignmentRecord(a.getRepairerId(), a.getStatus()))
                .toList();
    }
}
