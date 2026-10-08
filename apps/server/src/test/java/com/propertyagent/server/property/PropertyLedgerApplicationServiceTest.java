package com.propertyagent.server.property;

import com.propertyagent.server.identity.api.OwnerAccountQueryService;
import com.propertyagent.server.property.application.PropertyLedgerApplicationService;
import com.propertyagent.server.property.domain.Building;
import com.propertyagent.server.property.domain.Community;
import com.propertyagent.server.property.domain.PropertyUnit;
import com.propertyagent.server.property.dto.BuildingUpdateRequest;
import com.propertyagent.server.property.dto.CommunityUpdateRequest;
import com.propertyagent.server.property.dto.UnitResponse;
import com.propertyagent.server.property.dto.UnitUpdateRequest;
import com.propertyagent.server.property.repository.PropertyLedgerRepository;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 台账应用服务 no-op/并发语义单元测试（FR-ADM-013/AC-052，04.b Review 修正项）。
 *
 * <p>集成测试受 MockMvc 请求事务边界限制，无法在"读取"与"提交"之间注入并发修改；
 * 本测试用 mock Repository 确定性覆盖服务层分支：updateUnit 返回 0 → 409
 * VERSION_CONFLICT（no-op 与实际修改两路径）、no-op 实体仅携带 id+version、
 * no-op 成功后响应版本与库内一致、community/building 同值跳过写入。</p>
 */
class PropertyLedgerApplicationServiceTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID communityId = UUID.randomUUID();
    private final UUID operatorId = UUID.randomUUID();
    private final UUID unitId = UUID.randomUUID();
    private final UUID buildingId = UUID.randomUUID();

    private final PropertyLedgerRepository repository = mock(PropertyLedgerRepository.class);
    private final PropertyLedgerApplicationService service =
            new PropertyLedgerApplicationService(repository, mock(OwnerAccountQueryService.class));

    private PropertyUnit unit(long version, String name, String area, String remark) {
        PropertyUnit unit = new PropertyUnit();
        unit.setId(unitId);
        unit.setTenantId(tenantId);
        unit.setCommunityId(communityId);
        unit.setBuildingId(UUID.randomUUID());
        unit.setName(name);
        unit.setArea(area == null ? null : new BigDecimal(area));
        unit.setRemark(remark);
        unit.setVersion(version);
        unit.setUpdatedAt(Instant.parse("2026-10-07T00:00:00Z"));
        return unit;
    }

    private UnitResponse updateUnitInTenantContext(UnitUpdateRequest request) {
        try (TenantContext.Scope ignored = TenantContext.bind(
                new TenantContext(tenantId, communityId, operatorId))) {
            return service.updateUnit(unitId, request);
        }
    }

    @Test
    void updateUnitNoOpSendsVersionOnlyEntityAndReturnsFreshVersion() {
        when(repository.findUnitById(tenantId, unitId))
                .thenReturn(Optional.of(unit(5, "1-101", "89.50", null)));
        when(repository.updateUnit(any(PropertyUnit.class))).thenReturn(1);

        UnitResponse response = updateUnitInTenantContext(
                new UnitUpdateRequest("1-101", new BigDecimal("89.50"), null));

        // no-op UPDATE 实体必须仅携带 id 与读取版本（SET 不含 updated_at/updated_by 等任何业务列）
        ArgumentCaptor<PropertyUnit> sent = ArgumentCaptor.forClass(PropertyUnit.class);
        verify(repository).updateUnit(sent.capture());
        assertEquals(unitId, sent.getValue().getId());
        assertEquals(5L, sent.getValue().getVersion());
        assertNull(sent.getValue().getUpdatedAt(), "no-op 实体不得携带 updatedAt");
        assertNull(sent.getValue().getUpdatedBy(), "no-op 实体不得携带 updatedBy");
        assertNull(sent.getValue().getName(), "no-op 实体不得携带业务字段");
        assertNull(sent.getValue().getArea(), "no-op 实体不得携带业务字段");
        // 响应必须携带库内新版本（读取值+1），不得回传滞后版本
        assertEquals("6", response.version());
        assertEquals("1-101", response.name());
    }

    @Test
    void updateUnitNoOpZeroRowsMapsTo409VersionConflict() {
        when(repository.findUnitById(tenantId, unitId))
                .thenReturn(Optional.of(unit(5, "1-101", "89.50", null)));
        when(repository.updateUnit(any(PropertyUnit.class))).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class, () -> updateUnitInTenantContext(
                new UnitUpdateRequest("1-101", new BigDecimal("89.50"), null)));
        assertEquals("VERSION_CONFLICT", ex.getCode(), "no-op 路径 0 行必须映射 409 VERSION_CONFLICT");
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void updateUnitActualChangeZeroRowsMapsTo409VersionConflict() {
        when(repository.findUnitById(tenantId, unitId))
                .thenReturn(Optional.of(unit(5, "1-101", "89.50", null)));
        when(repository.updateUnit(any(PropertyUnit.class))).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class, () -> updateUnitInTenantContext(
                new UnitUpdateRequest("1-101", new BigDecimal("95.00"), null)));
        assertEquals("VERSION_CONFLICT", ex.getCode(), "实际修改路径 0 行必须映射 409 VERSION_CONFLICT");
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void updateCommunityAndBuildingNoOpSkipWrites() {
        Community storedCommunity = new Community();
        storedCommunity.setId(communityId);
        storedCommunity.setTenantId(tenantId);
        storedCommunity.setName("演示小区");
        storedCommunity.setAddress(null);
        when(repository.findCommunityById(tenantId, communityId)).thenReturn(Optional.of(storedCommunity));

        Building storedBuilding = new Building();
        storedBuilding.setId(buildingId);
        storedBuilding.setTenantId(tenantId);
        storedBuilding.setName("1 号楼");
        storedBuilding.setCode("B01");
        when(repository.findBuildingById(tenantId, buildingId)).thenReturn(Optional.of(storedBuilding));

        try (TenantContext.Scope ignored = TenantContext.bind(
                new TenantContext(tenantId, communityId, operatorId))) {
            service.updateCommunity(new CommunityUpdateRequest("演示小区", null));
            service.updateBuilding(buildingId, new BuildingUpdateRequest("1 号楼", "B01"));
        }

        verify(repository, never()).updateCommunity(any());
        verify(repository, never()).updateBuilding(any());
        verify(repository, never()).updateUnit(any());
    }
}
