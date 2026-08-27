package com.propertyagent.server.property.application;

import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.property.repository.PropertyUnitMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * {@link ConversationUnitQueryService} 实现（依赖倒置：契约在 property.api，
 * 实现留在 property 内部，customerservice 只依赖命名空间接口）。
 *
 * <p>复用 PropertyUnitMapper.selectNamesByIds（P003-M2-4 同款组装）。</p>
 */
@Service
public class ConversationUnitQueryServiceImpl implements ConversationUnitQueryService {

    private final PropertyUnitMapper unitMapper;

    public ConversationUnitQueryServiceImpl(PropertyUnitMapper unitMapper) {
        this.unitMapper = unitMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findUnitIdsByUnitNameKeyword(UUID tenantId, String keyword) {
        return unitMapper.selectIdsByNameKeyword(tenantId, escapeLike(keyword));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> findUnitNames(UUID tenantId, List<UUID> unitIds) {
        if (unitIds == null || unitIds.isEmpty()) {
            return Map.of();
        }
        return unitMapper.selectNamesByIds(tenantId, unitIds).stream()
                .collect(Collectors.toMap(
                        row -> (UUID) row.get("id"),
                        row -> (String) row.get("name"),
                        (a, b) -> a));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findUnitIdsByBuildingId(UUID tenantId, UUID buildingId) {
        return unitMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.propertyagent.server.property.domain.PropertyUnit>()
                        .eq(com.propertyagent.server.property.domain.PropertyUnit::getTenantId, tenantId)
                        .eq(com.propertyagent.server.property.domain.PropertyUnit::getBuildingId, buildingId))
                .stream().map(com.propertyagent.server.property.domain.PropertyUnit::getId).toList();
    }

    /** LIKE 模式转义：\\ % _ 前缀反斜杠，配合 SQL ESCAPE '\\' 使用（与 customerservice 同规则）。 */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
