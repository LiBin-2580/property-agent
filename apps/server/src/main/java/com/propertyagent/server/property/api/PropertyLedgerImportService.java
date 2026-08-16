package com.propertyagent.server.property.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * 台账导入写入服务（property.api 命名空间，P003-M2-3 发现 5）。
 *
 * <p>importjob confirmImport 在单事务内跨模块写入 building/property_unit/
 * owner_contact/owner_contact_unit/property_owner_binding——按决策 7 推广，
 * importjob 不直查 property 内部仓库，经本接口完成写入；实现参与调用方
 * 事务（MANDATORY，禁止脱离调用方事务独立提交）。</p>
 */
public interface PropertyLedgerImportService {

    /** 写入结果（upsert 判定：created=true 表示新建）。 */
    record WriteResult(UUID id, boolean created) {
    }

    /**
     * 按名称精确匹配 upsert 楼栋（P003-M2-3 假设 1：名称唯一匹配键，
     * 编码仅在名称匹配后作为更新字段）。
     */
    WriteResult upsertBuildingByName(UUID tenantId, UUID communityId, String name,
                                     String code, UUID operatorId);

    /** upsert 房屋（Community 内编号唯一，外键 building_id）。 */
    WriteResult upsertUnit(UUID tenantId, UUID communityId, UUID buildingId,
                           String unitNo, BigDecimal area, String remark, UUID operatorId);

    /** upsert 联系人（手机号匹配；同一联系人可关联多房屋）。 */
    WriteResult upsertContactByPhone(UUID tenantId, UUID communityId, String name,
                                     String phone, UUID operatorId);

    /** 建立联系人↔房屋关联（幂等：已存在不重复插入）。 */
    void linkContactUnit(UUID tenantId, UUID communityId, UUID contactId,
                         UUID unitId, UUID operatorId);

    /** upsert 房屋↔账号绑定（同房屋同账号不重复；isPrimaryPayer 更新）。 */
    WriteResult upsertBinding(UUID tenantId, UUID communityId, UUID unitId,
                              UUID ownerAccountId, boolean isPrimaryPayer, UUID operatorId);
}