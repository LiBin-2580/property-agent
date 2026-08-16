package com.propertyagent.server.property.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 小区 DO（Domain Model ENTITY-COM-001，FR-ADM-003）。
 *
 * <p>V3 种子表扩展：V6 新增 address 列（契约 CommunityResponse/UpdateRequest）；
 * 契约无 version 字段，不带乐观锁；单 Tenant 单 Community（BR-006，V3 部分唯一索引）。</p>
 */
@TableName("community")
public class Community {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private String name;

    private String address;

    private String status;

    private Instant createdAt;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}