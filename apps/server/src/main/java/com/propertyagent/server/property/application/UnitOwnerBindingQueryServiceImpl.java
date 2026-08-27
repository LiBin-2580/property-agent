package com.propertyagent.server.property.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.property.api.UnitOwnerBindingQueryService;
import com.propertyagent.server.property.domain.PropertyOwnerBinding;
import com.propertyagent.server.property.domain.PropertyUnit;
import com.propertyagent.server.property.repository.PropertyBindingMapper;
import com.propertyagent.server.property.repository.PropertyUnitMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link UnitOwnerBindingQueryService} 实现（M5-1，workorder 模块跨模块校验）。
 */
@Service
public class UnitOwnerBindingQueryServiceImpl implements UnitOwnerBindingQueryService {

    private final PropertyUnitMapper unitMapper;
    private final PropertyBindingMapper bindingMapper;

    public UnitOwnerBindingQueryServiceImpl(PropertyUnitMapper unitMapper,
                                            PropertyBindingMapper bindingMapper) {
        this.unitMapper = unitMapper;
        this.bindingMapper = bindingMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findUnitInTenant(UUID tenantId, UUID unitId) {
        List<PropertyUnit> units = unitMapper.selectList(
                new LambdaQueryWrapper<PropertyUnit>()
                        .eq(PropertyUnit::getTenantId, tenantId)
                        .eq(PropertyUnit::getId, unitId));
        return units.isEmpty() ? Optional.empty() : Optional.of(unitId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isBound(UUID tenantId, UUID ownerAccountId, UUID unitId) {
        List<PropertyOwnerBinding> bindings = bindingMapper.selectList(
                new LambdaQueryWrapper<PropertyOwnerBinding>()
                        .eq(PropertyOwnerBinding::getTenantId, tenantId)
                        .eq(PropertyOwnerBinding::getOwnerAccountId, ownerAccountId)
                        .eq(PropertyOwnerBinding::getUnitId, unitId)
                        .isNull(PropertyOwnerBinding::getEffectiveTo));
        return !bindings.isEmpty();
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> listBoundUnitIds(UUID tenantId, UUID ownerAccountId) {
        return bindingMapper.selectList(
                new LambdaQueryWrapper<PropertyOwnerBinding>()
                        .eq(PropertyOwnerBinding::getTenantId, tenantId)
                        .eq(PropertyOwnerBinding::getOwnerAccountId, ownerAccountId)
                        .isNull(PropertyOwnerBinding::getEffectiveTo)
                        .orderByAsc(PropertyOwnerBinding::getEffectiveFrom))
                .stream().map(PropertyOwnerBinding::getUnitId).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> listBoundOwnerAccountIds(UUID tenantId, UUID unitId) {
        return bindingMapper.selectList(new LambdaQueryWrapper<PropertyOwnerBinding>()
                        .eq(PropertyOwnerBinding::getTenantId, tenantId)
                        .eq(PropertyOwnerBinding::getUnitId, unitId)
                        .isNull(PropertyOwnerBinding::getEffectiveTo))
                .stream().map(PropertyOwnerBinding::getOwnerAccountId).toList();
    }
}
