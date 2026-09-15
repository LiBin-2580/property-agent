package com.propertyagent.server.property.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.identity.api.OwnerUnitQueryService;
import com.propertyagent.server.property.domain.PropertyOwnerBinding;
import com.propertyagent.server.property.repository.PropertyBindingMapper;
import com.propertyagent.server.property.repository.PropertyUnitMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * {@link OwnerUnitQueryService} 实现（P003-M2-4 假设 3，依赖倒置：契约在 identity.api）。
 *
 * <p>有效绑定（effective_to IS NULL）+ 房屋名称批量组装；查询一律 selectList
 * （P003 §12 发现 1：selectOne 不触发 TenantSqlInterceptor）+ 显式租户条件双保险。</p>
 */
@Service
public class OwnerUnitQueryServiceImpl implements OwnerUnitQueryService {

    private final PropertyBindingMapper bindingMapper;
    private final PropertyUnitMapper unitMapper;

    public OwnerUnitQueryServiceImpl(PropertyBindingMapper bindingMapper,
                                     PropertyUnitMapper unitMapper) {
        this.bindingMapper = bindingMapper;
        this.unitMapper = unitMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public List<BoundUnit> listBoundUnits(UUID tenantId, UUID ownerAccountId) {
        return listBoundUnitsByOwnerAccountIds(tenantId, List.of(ownerAccountId))
                .getOrDefault(ownerAccountId, List.of());
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, List<BoundUnit>> listBoundUnitsByOwnerAccountIds(
            UUID tenantId, Collection<UUID> ownerAccountIds) {
        List<UUID> accountIds = ownerAccountIds == null ? List.of()
                : ownerAccountIds.stream().distinct().toList();
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        List<PropertyOwnerBinding> bindings = bindingMapper.selectList(
                new LambdaQueryWrapper<PropertyOwnerBinding>()
                        .eq(PropertyOwnerBinding::getTenantId, tenantId)
                        .in(PropertyOwnerBinding::getOwnerAccountId, accountIds)
                        .isNull(PropertyOwnerBinding::getEffectiveTo)
                        .orderByAsc(PropertyOwnerBinding::getOwnerAccountId)
                        .orderByAsc(PropertyOwnerBinding::getEffectiveFrom));
        if (bindings.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> unitNames = unitMapper.selectNamesByIds(tenantId,
                        bindings.stream().map(PropertyOwnerBinding::getUnitId).toList())
                .stream()
                .collect(Collectors.toMap(
                        row -> (UUID) row.get("id"),
                        row -> (String) row.get("name"),
                        (a, b) -> a));
        return bindings.stream().collect(Collectors.groupingBy(
                PropertyOwnerBinding::getOwnerAccountId,
                LinkedHashMap::new,
                Collectors.mapping(b -> new BoundUnit(b.getId(), b.getUnitId(),
                                unitNames.getOrDefault(b.getUnitId(), ""),
                                Boolean.TRUE.equals(b.getIsPrimaryPayer()),
                                b.getEffectiveFrom(), b.getEffectiveTo(),
                                b.getVersion() == null ? 0L : b.getVersion()),
                        Collectors.toList())));
    }
}
