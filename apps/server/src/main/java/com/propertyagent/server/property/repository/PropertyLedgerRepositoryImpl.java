package com.propertyagent.server.property.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.propertyagent.server.property.domain.Building;
import com.propertyagent.server.property.domain.Community;
import com.propertyagent.server.property.domain.OwnerContact;
import com.propertyagent.server.property.domain.OwnerContactUnit;
import com.propertyagent.server.property.domain.PropertyOwnerBinding;
import com.propertyagent.server.property.domain.PropertyUnit;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 台账仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>Wrapper 不传出 Repository 边界（编码约定 §2.6）；分页手写 LIMIT/OFFSET；
 * 查询一律 selectList（P003 §12 发现 1：selectOne 不触发 TenantSqlInterceptor，
 * 空上下文 GUC 空串强转 uuid 崩溃）。</p>
 */
@Repository
public class PropertyLedgerRepositoryImpl implements PropertyLedgerRepository {

    private final BuildingMapper buildingMapper;
    private final PropertyUnitMapper unitMapper;
    private final OwnerContactMapper contactMapper;
    private final OwnerContactUnitMapper contactUnitMapper;
    private final PropertyBindingMapper bindingMapper;
    private final CommunityMapper communityMapper;

    public PropertyLedgerRepositoryImpl(BuildingMapper buildingMapper,
                                        PropertyUnitMapper unitMapper,
                                        OwnerContactMapper contactMapper,
                                        OwnerContactUnitMapper contactUnitMapper,
                                        PropertyBindingMapper bindingMapper,
                                        CommunityMapper communityMapper) {
        this.buildingMapper = buildingMapper;
        this.unitMapper = unitMapper;
        this.contactMapper = contactMapper;
        this.contactUnitMapper = contactUnitMapper;
        this.bindingMapper = bindingMapper;
        this.communityMapper = communityMapper;
    }

    @Override
    public Optional<Community> findCommunityById(UUID tenantId, UUID communityId) {
        return communityMapper.selectList(new LambdaQueryWrapper<Community>()
                        .eq(Community::getTenantId, tenantId)
                        .eq(Community::getId, communityId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public int updateCommunity(Community community) {
        return communityMapper.updateById(community);
    }

    @Override
    public Instant findLastLedgerEdit(UUID tenantId, UUID communityId) {
        return communityMapper.selectLastLedgerEdit(tenantId, communityId);
    }

    @Override
    public Optional<Building> findBuildingById(UUID tenantId, UUID buildingId) {
        return buildingMapper.selectList(new LambdaQueryWrapper<Building>()
                        .eq(Building::getTenantId, tenantId)
                        .eq(Building::getId, buildingId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<Building> findBuildingByName(UUID tenantId, String name) {
        return buildingMapper.selectList(new LambdaQueryWrapper<Building>()
                        .eq(Building::getTenantId, tenantId)
                        .eq(Building::getName, name)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<Building> findBuildingByCode(UUID tenantId, String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return buildingMapper.selectList(new LambdaQueryWrapper<Building>()
                        .eq(Building::getTenantId, tenantId)
                        .eq(Building::getCode, code)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<Building> listBuildings(UUID tenantId) {
        return buildingMapper.selectList(new LambdaQueryWrapper<Building>()
                .eq(Building::getTenantId, tenantId)
                .orderByAsc(Building::getName));
    }

    @Override
    public void insertBuilding(Building building) {
        buildingMapper.insert(building);
    }

    @Override
    public int updateBuilding(Building building) {
        return buildingMapper.updateById(building);
    }

    @Override
    public Optional<PropertyUnit> findUnitById(UUID tenantId, UUID unitId) {
        return unitMapper.selectList(new LambdaQueryWrapper<PropertyUnit>()
                        .eq(PropertyUnit::getTenantId, tenantId)
                        .eq(PropertyUnit::getId, unitId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<PropertyUnit> findUnitByName(UUID tenantId, String name) {
        return unitMapper.selectList(new LambdaQueryWrapper<PropertyUnit>()
                        .eq(PropertyUnit::getTenantId, tenantId)
                        .eq(PropertyUnit::getName, name)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<PropertyUnit> listUnits(UUID tenantId, UUID buildingId, String keyword,
                                        long offset, int limit) {
        QueryWrapper<PropertyUnit> wrapper = new QueryWrapper<PropertyUnit>()
                .eq("tenant_id", tenantId);
        if (buildingId != null) {
            wrapper.eq("building_id", buildingId);
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like("name", keyword);
        }
        wrapper.orderByAsc("name");
        wrapper.last("LIMIT " + limit + " OFFSET " + offset);
        return unitMapper.selectList(wrapper);
    }

    @Override
    public long countUnits(UUID tenantId, UUID buildingId, String keyword) {
        LambdaQueryWrapper<PropertyUnit> wrapper = new LambdaQueryWrapper<PropertyUnit>()
                .eq(PropertyUnit::getTenantId, tenantId);
        if (buildingId != null) {
            wrapper.eq(PropertyUnit::getBuildingId, buildingId);
        }
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(PropertyUnit::getName, keyword);
        }
        return unitMapper.selectCount(wrapper);
    }

    @Override
    public void insertUnit(PropertyUnit unit) {
        unitMapper.insert(unit);
    }

    @Override
    public int updateUnit(PropertyUnit unit) {
        return unitMapper.updateById(unit);
    }

    @Override
    public Map<UUID, String> findUnitNames(UUID tenantId, Collection<UUID> unitIds) {
        if (unitIds.isEmpty()) {
            return Map.of();
        }
        return unitMapper.selectNamesByIds(tenantId, unitIds).stream()
                .collect(Collectors.toMap(
                        row -> (UUID) row.get("id"),
                        row -> (String) row.get("name"),
                        (a, b) -> a,
                        LinkedHashMap::new));
    }

    @Override
    public Optional<OwnerContact> findContactById(UUID tenantId, UUID contactId) {
        return contactMapper.selectList(new LambdaQueryWrapper<OwnerContact>()
                        .eq(OwnerContact::getTenantId, tenantId)
                        .eq(OwnerContact::getId, contactId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public Optional<OwnerContact> findContactByPhone(UUID tenantId, String phone) {
        return contactMapper.selectList(new LambdaQueryWrapper<OwnerContact>()
                        .eq(OwnerContact::getTenantId, tenantId)
                        .eq(OwnerContact::getPhone, phone)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<OwnerContact> listContacts(UUID tenantId, String keyword, long offset, int limit) {
        QueryWrapper<OwnerContact> wrapper = new QueryWrapper<OwnerContact>()
                .eq("tenant_id", tenantId);
        if (keyword != null && !keyword.isBlank()) {
            wrapper.and(w -> w.like("name", keyword).or().like("phone", keyword));
        }
        wrapper.orderByAsc("name");
        wrapper.last("LIMIT " + limit + " OFFSET " + offset);
        return contactMapper.selectList(wrapper);
    }

    @Override
    public long countContacts(UUID tenantId, String keyword) {
        LambdaQueryWrapper<OwnerContact> wrapper = new LambdaQueryWrapper<OwnerContact>()
                .eq(OwnerContact::getTenantId, tenantId);
        if (keyword != null && !keyword.isBlank()) {
            wrapper.and(w -> w.like(OwnerContact::getName, keyword)
                    .or().like(OwnerContact::getPhone, keyword));
        }
        return contactMapper.selectCount(wrapper);
    }

    @Override
    public void insertContact(OwnerContact contact) {
        contactMapper.insert(contact);
    }

    @Override
    public int updateContact(OwnerContact contact) {
        return contactMapper.updateById(contact);
    }

    @Override
    public void insertContactUnits(UUID tenantId, UUID communityId, UUID contactId,
                                   Collection<UUID> unitIds) {
        for (UUID unitId : unitIds) {
            OwnerContactUnit link = new OwnerContactUnit();
            link.setId(UUID.randomUUID());
            link.setTenantId(tenantId);
            link.setCommunityId(communityId);
            link.setContactId(contactId);
            link.setUnitId(unitId);
            contactUnitMapper.insert(link);
        }
    }

    @Override
    public List<UUID> findContactUnitIds(UUID tenantId, UUID contactId) {
        return contactUnitMapper.selectList(new LambdaQueryWrapper<OwnerContactUnit>()
                        .eq(OwnerContactUnit::getTenantId, tenantId)
                        .eq(OwnerContactUnit::getContactId, contactId)
                        .orderByAsc(OwnerContactUnit::getId))
                .stream().map(OwnerContactUnit::getUnitId).toList();
    }

    @Override
    public Map<UUID, String> findContactNames(UUID tenantId, Collection<UUID> contactIds) {
        if (contactIds.isEmpty()) {
            return Map.of();
        }
        return contactMapper.selectNamesByIds(tenantId, contactIds).stream()
                .collect(Collectors.toMap(
                        row -> (UUID) row.get("id"),
                        row -> (String) row.get("name"),
                        (a, b) -> a,
                        LinkedHashMap::new));
    }

    @Override
    public List<UUID> findUnitContactIds(UUID tenantId, UUID unitId) {
        return contactUnitMapper.selectList(new LambdaQueryWrapper<OwnerContactUnit>()
                        .eq(OwnerContactUnit::getTenantId, tenantId)
                        .eq(OwnerContactUnit::getUnitId, unitId))
                .stream().map(OwnerContactUnit::getContactId).toList();
    }

    @Override
    public Optional<PropertyOwnerBinding> findBindingById(UUID tenantId, UUID bindingId) {
        return bindingMapper.selectList(new LambdaQueryWrapper<PropertyOwnerBinding>()
                        .eq(PropertyOwnerBinding::getTenantId, tenantId)
                        .eq(PropertyOwnerBinding::getId, bindingId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<PropertyOwnerBinding> listBindingsByUnit(UUID tenantId, UUID unitId) {
        return bindingMapper.selectList(new LambdaQueryWrapper<PropertyOwnerBinding>()
                .eq(PropertyOwnerBinding::getTenantId, tenantId)
                .eq(PropertyOwnerBinding::getUnitId, unitId)
                .orderByDesc(PropertyOwnerBinding::getEffectiveFrom));
    }

    @Override
    public Optional<PropertyOwnerBinding> findPrimaryPayer(UUID tenantId, UUID unitId) {
        return bindingMapper.selectList(new LambdaQueryWrapper<PropertyOwnerBinding>()
                        .eq(PropertyOwnerBinding::getTenantId, tenantId)
                        .eq(PropertyOwnerBinding::getUnitId, unitId)
                        .eq(PropertyOwnerBinding::getIsPrimaryPayer, true)
                        .isNull(PropertyOwnerBinding::getEffectiveTo)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public void insertBinding(PropertyOwnerBinding binding) {
        bindingMapper.insert(binding);
    }

    @Override
    public int updateBinding(PropertyOwnerBinding binding) {
        return bindingMapper.updateById(binding);
    }

    @Override
    public int endPrimaryPayer(UUID tenantId, UUID unitId, LocalDate effectiveTo) {
        return bindingMapper.update(null, new LambdaUpdateWrapper<PropertyOwnerBinding>()
                .eq(PropertyOwnerBinding::getTenantId, tenantId)
                .eq(PropertyOwnerBinding::getUnitId, unitId)
                .eq(PropertyOwnerBinding::getIsPrimaryPayer, true)
                .isNull(PropertyOwnerBinding::getEffectiveTo)
                .set(PropertyOwnerBinding::getEffectiveTo, effectiveTo));
    }
}