package com.propertyagent.server.importjob.domain;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.propertyagent.server.shared.JsonbStringTypeHandler;

import java.time.Instant;
import java.util.UUID;

/**
 * 通用幂等记录 DO（System Design §9.1，TEST-CON-003）。
 *
 * <p>复合主键 (tenant_id, key)：不同租户可独立使用相同业务键；
 * status 三态 PENDING/RUNNING/COMPLETED；同 Key 同载荷重放返回
 * {@code response} 快照并置 {@code Idempotency-Replayed: true}，
 * 同 Key 不同载荷 409 {@code IDEMPOTENCY_CONFLICT}。</p>
 */
@TableName("idempotency_record")
public class IdempotencyRecord {

    /** 处理中（确认事务执行中）。 */
    public static final String STATUS_RUNNING = "RUNNING";

    /** 完成（重放时原样返回）。 */
    public static final String STATUS_COMPLETED = "COMPLETED";

    @TableId
    private UUID tenantId;

    private String key;

    private String requestHash;

    /** JSONB 列（P003-M2-3 发现 8：JDBC 需 PGobject 显式 jsonb 类型）。 */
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