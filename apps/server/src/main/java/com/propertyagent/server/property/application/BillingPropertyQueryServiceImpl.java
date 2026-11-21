package com.propertyagent.server.property.application;

import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.property.api.BillingPropertyQueryService;
import com.propertyagent.server.property.domain.PropertyOwnerBinding;
import com.propertyagent.server.property.domain.PropertyUnit;
import com.propertyagent.server.property.repository.PropertyBindingMapper;
import com.propertyagent.server.property.repository.PropertyUnitMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** property 模块对 billing 暴露的最小只读查询实现。 */
@Service
public class BillingPropertyQueryServiceImpl implements BillingPropertyQueryService {

    @Override
    public Map<UUID, UUID> primaryBindingIds(UUID tenantId, Collection<UUID> unitIds, UUID payerId) {
        if (unitIds.isEmpty()) return Map.of();
        return bindingMapper.selectPrimaryPayers(tenantId, unitIds).stream()
                .filter(row -> payerId.equals(row.getOwnerAccountId()))
                .collect(Collectors.toMap(PropertyOwnerBinding::getUnitId, PropertyOwnerBinding::getId));
    }

    @Override
    public Map<UUID, UUID> primaryPayers(UUID tenantId, Collection<UUID> unitIds) {
        if (unitIds.isEmpty()) return Map.of();
        return bindingMapper.selectPrimaryPayers(tenantId, unitIds).stream().collect(
                Collectors.toMap(PropertyOwnerBinding::getUnitId, PropertyOwnerBinding::getOwnerAccountId));
    }

    private final PropertyUnitMapper unitMapper;
    private final PropertyBindingMapper bindingMapper;
    private final OwnerAccountQueryService ownerAccountQueryService;

    public BillingPropertyQueryServiceImpl(PropertyUnitMapper unitMapper,
                                           PropertyBindingMapper bindingMapper,
                                           OwnerAccountQueryService ownerAccountQueryService) {
        this.unitMapper = unitMapper;
        this.bindingMapper = bindingMapper;
        this.ownerAccountQueryService = ownerAccountQueryService;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UnitBillingBrief> listUnits(UUID tenantId, Collection<UUID> unitIds) {
        List<PropertyUnit> units = unitIds == null || unitIds.isEmpty()
                ? unitMapper.selectAllForBilling(tenantId)
                : unitMapper.selectByIdsForBilling(tenantId, unitIds);
        if (units.isEmpty()) {
            return List.of();
        }
        List<PropertyOwnerBinding> payers = bindingMapper.selectPrimaryPayers(
                tenantId, units.stream().map(PropertyUnit::getId).toList());
        Map<UUID, PropertyOwnerBinding> payerByUnit = payers.stream().collect(Collectors.toMap(
                PropertyOwnerBinding::getUnitId, Function.identity(), (a, b) -> a));
        Map<UUID, OwnerAccountBrief> owners = ownerAccountQueryService.findBriefs(tenantId,
                payers.stream().map(PropertyOwnerBinding::getOwnerAccountId).toList());
        return units.stream().map(unit -> {
            PropertyOwnerBinding payer = payerByUnit.get(unit.getId());
            OwnerAccountBrief owner = payer == null ? null : owners.get(payer.getOwnerAccountId());
            return new UnitBillingBrief(unit.getId(), unit.getName(), unit.getArea(),
                    payer == null ? null : payer.getOwnerAccountId(),
                    owner == null ? null : owner.contactName());
        }).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<OwnerUnitAccess> listOwnerUnits(UUID tenantId, UUID ownerAccountId) {
        List<PropertyOwnerBinding> bindings = bindingMapper.selectOwnerBindings(tenantId, ownerAccountId);
        if (bindings.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> names = unitMapper.selectNamesByIds(tenantId,
                        bindings.stream().map(PropertyOwnerBinding::getUnitId).toList())
                .stream().collect(Collectors.toMap(
                        row -> (UUID) row.get("id"), row -> (String) row.get("name"), (a, b) -> a));
        return bindings.stream().map(binding -> new OwnerUnitAccess(
                binding.getUnitId(), names.getOrDefault(binding.getUnitId(), ""),
                Boolean.TRUE.equals(binding.getIsPrimaryPayer()))).toList();
    }
}

