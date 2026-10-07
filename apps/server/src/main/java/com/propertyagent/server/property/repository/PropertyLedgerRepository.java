package com.propertyagent.server.property.repository;

import com.propertyagent.server.property.domain.Building;
import com.propertyagent.server.property.domain.Community;
import com.propertyagent.server.property.domain.OwnerContact;
import com.propertyagent.server.property.domain.OwnerContactUnit;
import com.propertyagent.server.property.domain.PropertyOwnerBinding;
import com.propertyagent.server.property.domain.PropertyUnit;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 台账仓库接口（property 模块内部使用）。
 *
 * <p>所有查询显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * 唯一性依赖数据库约束 + 应用层预检（System Design §9.3）；
 * owner_account 表不在此仓库查询（P003-M2-2 假设 2，账号信息走 identity 公开服务）。</p>
 */
public interface PropertyLedgerRepository {

    // ---- 小区 ----
    Optional<Community> findCommunityById(UUID tenantId, UUID communityId);

    /** 无乐观锁更新（契约 CommunityResponse 无 version）。 */
    int updateCommunity(Community community);

    /**
     * 台账最近编辑时间（FR-ADM-013/AC-052）：可信范围内 Community/Building/PropertyUnit
     * `updatedAt` 的最大值；community 记录缺失时返回 null（数据完整性事故，应用层按契约 500 处理）。
     */
    Instant findLastLedgerEdit(UUID tenantId, UUID communityId);

    // ---- 楼栋 ----
    Optional<Building> findBuildingById(UUID tenantId, UUID buildingId);

    Optional<Building> findBuildingByName(UUID tenantId, String name);

    Optional<Building> findBuildingByCode(UUID tenantId, String code);

    List<Building> listBuildings(UUID tenantId);

    void insertBuilding(Building building);

    /** 无乐观锁更新（契约 BuildingResponse 无 version，假设 8）。 */
    int updateBuilding(Building building);

    // ---- 房屋 ----
    Optional<PropertyUnit> findUnitById(UUID tenantId, UUID unitId);

    Optional<PropertyUnit> findUnitByName(UUID tenantId, String name);

    List<PropertyUnit> listUnits(UUID tenantId, UUID buildingId, String keyword, long offset, int limit);

    long countUnits(UUID tenantId, UUID buildingId, String keyword);

    void insertUnit(PropertyUnit unit);

    int updateUnit(PropertyUnit unit);

    /** 批量查询房屋名称（供联系人 units 组装与 unitIds 存在性校验）。 */
    Map<UUID, String> findUnitNames(UUID tenantId, Collection<UUID> unitIds);

    // ---- 业主联系人 ----
    Optional<OwnerContact> findContactById(UUID tenantId, UUID contactId);

    Optional<OwnerContact> findContactByPhone(UUID tenantId, String phone);

    List<OwnerContact> listContacts(UUID tenantId, String keyword, long offset, int limit);

    long countContacts(UUID tenantId, String keyword);

    void insertContact(OwnerContact contact);

    int updateContact(OwnerContact contact);

    /** 联系人↔房屋关联（创建时建立，假设 3）。 */
    void insertContactUnits(UUID tenantId, UUID communityId, UUID contactId, Collection<UUID> unitIds);

    /** 查询联系人关联的房屋 ID 列表（按创建顺序）。 */
    List<UUID> findContactUnitIds(UUID tenantId, UUID contactId);

    /** 批量查询联系人姓名（供 BindingResponse.ownerName 组装）。 */
    Map<UUID, String> findContactNames(UUID tenantId, Collection<UUID> contactIds);

    /** 查询房屋关联的联系人 ID 列表（供联系人 units 校验/展示）。 */
    List<UUID> findUnitContactIds(UUID tenantId, UUID unitId);

    // ---- 房屋绑定 ----
    Optional<PropertyOwnerBinding> findBindingById(UUID tenantId, UUID bindingId);

    /** 房屋全部绑定（有效 + 历史，按生效时间倒序）。 */
    List<PropertyOwnerBinding> listBindingsByUnit(UUID tenantId, UUID unitId);

    /** 房屋当前有效主要缴费责任人绑定（effective_to IS NULL AND is_primary_payer）。 */
    Optional<PropertyOwnerBinding> findPrimaryPayer(UUID tenantId, UUID unitId);

    void insertBinding(PropertyOwnerBinding binding);

    int updateBinding(PropertyOwnerBinding binding);

    /** 结束当前有效主要缴费责任人（INV-003 切换：同事务结束原责任人）。 */
    int endPrimaryPayer(UUID tenantId, UUID unitId, LocalDate effectiveTo);
}