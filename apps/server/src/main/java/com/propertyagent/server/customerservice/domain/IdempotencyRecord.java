package com.propertyagent.server.customerservice.domain;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.propertyagent.server.shared.JsonbStringTypeHandler;

import java.time.Instant;
import java.util.UUID;

/**
 * 通用幂等记录 DO（System Design §9.1，TEST-CON-003）。
 *
 * <p>复用 M2-3 建的共享表 idempotency_record（(tenant_id,key) 复合主键、
 * request_hash、response JSONB、RUNNING/COMPLETED、24h 过期）；
 * customerservice 自建对同一张表的访问（Modulith 边界：不依赖 importjob 内部类），
 * 语义与 M2-3 完全同构（P004-M3-2 spec 假设 4）。</p>
 */
@TableName("idempotency_record")
public class IdempotencyRecord {

    public static final String STATUS_RUNNING = "RUNNING";

    public static final String STATUS_COMPLETED = "COMPLETED";

    @TableId
    private UUID tenantId;

    private String key;

    private String requestHash;

    /** JSONB 列（显式 typeHandler，P003-M2-3 发现 8/10）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String response;

    private String status;

    private Instant createdAt;

    private Instant expiresAt;

    public UUID getTenantId() {
        return tenantId;
    }

    public void setTenantId(UUID tenantId) {
        this.tenantId = tenantId;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public void setRequestHash(String requestHash) {
        this.requestHash = requestHash;
    }

    public String getResponse() {
        return response;
    }

    public void setResponse(String response) {
        this.response = response;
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

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}