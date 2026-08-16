package com.propertyagent.server.property.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.util.UUID;

/**
 * 联系人↔房屋关联 DO（契约 OwnerContactCreateRequest.unitIds / OwnerContactResponse.units）。
 *
 * <p>多对多关联仅在创建联系人时建立（契约 OwnerContactUpdateRequest 无 unitIds 字段，
 * P003-M2-2 假设 3，缺口已登记待决策）。</p>
 */
@TableName("owner_contact_unit")
public class OwnerContactUnit {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID contactId;

    private UUID unitId;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public void setTenantId(UUID tenantId) {
        this.tenantId = tenantId;
    }

    public UUID getCommunityId() {
        return communityId;
    }

    public void setCommunityId(UUID communityId) {
        this.communityId = communityId;
    }

    public UUID getContactId() {
        return contactId;
    }

    public void setContactId(UUID contactId) {
        this.contactId = contactId;
    }

    public UUID getUnitId() {
        return unitId;
    }

    public void setUnitId(UUID unitId) {
        this.unitId = unitId;
    }
}