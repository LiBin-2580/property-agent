package com.propertyagent.server.workorder.application;

import com.propertyagent.server.property.api.UnitOwnerBindingQueryService;
import com.propertyagent.server.workorder.api.WorkOrderQueryPort;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * WorkOrderQueryPort 实现（workorder 模块内部）。
 *
 * <p>工单查询使用 workorder 内部 Repository；
 * 业主绑定查询复用 property.api.UnitOwnerBindingQueryService（不直查 property 表）。</p>
 */
@Component
public class WorkOrderQueryPortImpl implements WorkOrderQueryPort {

    private final WorkOrderRepository workOrderRepository;
    private final UnitOwnerBindingQueryService bindingQueryService;

    public WorkOrderQueryPortImpl(WorkOrderRepository workOrderRepository,
                                   UnitOwnerBindingQueryService bindingQueryService) {
        this.workOrderRepository = workOrderRepository;
        this.bindingQueryService = bindingQueryService;
    }

    @Override
    public Optional<UUID> findAssignedRepairerId(UUID tenantId, UUID workOrderId) {
        return workOrderRepository.findWorkOrder(tenantId, workOrderId)
                .map(wo -> wo.getAssignedRepairerId());
    }

    @Override
    public Set<UUID> findOwnerAccountIds(UUID tenantId, UUID workOrderId) {
        Optional<UUID> unitIdOpt = workOrderRepository.findWorkOrder(tenantId, workOrderId)
                .map(wo -> wo.getUnitId());
        if (unitIdOpt.isEmpty()) return Set.of();

        // 复用 property 模块公开接口，不直查 property_owner_binding
        return new HashSet<>(bindingQueryService.listBoundOwnerAccountIds(tenantId, unitIdOpt.get()));
    }
}
