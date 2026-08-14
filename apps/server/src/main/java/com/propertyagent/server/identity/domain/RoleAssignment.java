package com.propertyagent.server.identity.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 账号-角色时态分配 DO（Domain Model ENTITY-IDN-003）。
 *
 * <p>记录账号、角色、生效与失效时间，不以兼岗隐式扩权；
 * {@code effectiveTo} 为 null 表示当前有效，同账号同角色同时最多一个有效分配
 * （部分唯一索引 uq_role_assignment_account_active）。</p>
 */
@TableName("role_assignment")
public class RoleAssignment {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID accountId;

    /** 冗余租户维度（V4 Migration 注释：RLS Policy 只依赖行值）。 */
    private UUID tenantId;

    /** V1 五角色枚举（内部账号分配限 ROLE-001~004，应用层校验）。 */
    private String role;

    private Instant effectiveFrom;

    private Instant effectiveTo;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public void setAccountId(UUID accountId) {
        this.accountId = accountId;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public void setTenantId(UUID tenantId) {
        this.tenantId = tenantId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public Instant getEffectiveFrom() {
        return effectiveFrom;
    }

    public void setEffectiveFrom(Instant effectiveFrom) {
        this.effectiveFrom = effectiveFrom;
    }

    public Instant getEffectiveTo() {
        return effectiveTo;
    }

    public void setEffectiveTo(Instant effectiveTo) {
        this.effectiveTo = effectiveTo;
    }
}