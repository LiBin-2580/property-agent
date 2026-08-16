package com.propertyagent.server.property.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 房屋↔业主账号时态绑定 DO（Domain Model ENTITY-PROP-004，FR-ADM-010）。
 *
 * <p>同房屋同刻最多一个有效主要缴费责任人（INV-003，数据库侧部分唯一索引兜底）；
 * 关系通过失效时间结束，不物理删除、不覆盖历史（Domain Model §8）；</p>
 */
@TableName("property_owner_binding")
public class PropertyOwnerBinding {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID unitId;

    private UUID ownerAccountId;

    /** 是否当前主要缴费责任人（BR-023 敏感信息可见性依据）。 */
    private Boolean isPrimaryPayer;

    /** 生效日期（契约 format: date）。 */
    private LocalDate effectiveFrom;

    /** 失效日期；NULL = 当前有效。 */
    private LocalDate effectiveTo;

    /** 终止原因（契约 BindingTerminateRequest.reason，响应不含，仅审计）。 */
    private String terminatedReason;

    @Version
    private Long version;

    private UUID createdBy;

    private Instant createdAt;

    private UUID updatedBy;

    private Instant updatedAt;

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

    public UUID getUnitId() {
        return unitId;
    }

    public void setUnitId(UUID unitId) {
        this.unitId = unitId;
    }

    public UUID getOwnerAccountId() {
        return ownerAccountId;
    }

    public void setOwnerAccountId(UUID ownerAccountId) {
        this.ownerAccountId = ownerAccountId;
    }

    public Boolean getIsPrimaryPayer() {
        return isPrimaryPayer;
    }

    public void setIsPrimaryPayer(Boolean isPrimaryPayer) {
        this.isPrimaryPayer = isPrimaryPayer;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public void setEffectiveFrom(LocalDate effectiveFrom) {
        this.effectiveFrom = effectiveFrom;
    }

    public LocalDate getEffectiveTo() {
        return effectiveTo;
    }

    public void setEffectiveTo(LocalDate effectiveTo) {
        this.effectiveTo = effectiveTo;
    }

    public String getTerminatedReason() {
        return terminatedReason;
    }

    public void setTerminatedReason(String terminatedReason) {
        this.terminatedReason = terminatedReason;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(UUID createdBy) {
        this.createdBy = createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(UUID updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}