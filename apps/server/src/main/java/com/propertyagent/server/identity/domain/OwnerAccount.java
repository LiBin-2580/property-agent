package com.propertyagent.server.identity.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * 业主账号 DO（Domain Model ENTITY-IDN-002，FR-ADM-006）。
 *
 * <p>归属 Tenant/Community；关联 OwnerContact（联系人资料）与房屋关系
 * （PropertyOwnerBinding）；手机号为登录标识，Tenant 内唯一；
 * 停用代替删除（BR-005）；{@code passwordHash} 为 Argon2id 哈希（NFR-SEC-003）。</p>
 */
@TableName("owner_account")
public class OwnerAccount {

    /** 状态枚举（BR-005）：正常。 */
    public static final String STATUS_ACTIVE = "ACTIVE";

    /** 状态枚举（BR-005）：停用（代替删除）。 */
    public static final String STATUS_DISABLED = "DISABLED";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID contactId;

    private String phone;

    private String passwordHash;

    /** ACTIVE / DISABLED（BR-005）。 */
    private String status;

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

    public UUID getContactId() {
        return contactId;
    }

    public void setContactId(UUID contactId) {
        this.contactId = contactId;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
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