package com.propertyagent.server.workflow.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.propertyagent.server.shared.JsonbStringTypeHandler;

import java.time.Instant;
import java.util.UUID;

/**
 * 异步任务 DO（System Design §10，ADR-010，P003 决策 2 最小集）。
 *
 * <p>状态最小集 PENDING → RUNNING → SUCCEEDED | FAILED（RETRY_WAIT/CANCELLED
 * 留 M5 定时调度框架建立时扩展）；租约 {@code leaseUntil} 过期后 RUNNING 任务可
 * 被其他 Worker 重领（at-least-once，System Design §10.1）；{@code tenantId/
 * communityId} 记录任务归属，Worker 执行时据此重建 RLS 上下文（P003-M2-3 发现 4：
 * 本表不启用 RLS，基础设施表与 spring_session 一致）。</p>
 */
@TableName("workflow_task")
public class WorkflowTask {

    /** 状态：待领取。 */
    public static final String STATUS_PENDING = "PENDING";

    /** 状态：执行中（带租约）。 */
    public static final String STATUS_RUNNING = "RUNNING";

    /** 状态：成功。 */
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";

    /** 状态：失败（最小集无退避重试）。 */
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_RETRY_WAIT = "RETRY_WAIT";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private String type;

    /** JSONB 列（P003-M2-3 发现 8：JDBC 需 PGobject 显式 jsonb 类型）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String payload;

    private String payloadVersion;

    private String businessKey;

    private String status;

    private Integer attempts;

    private Instant leaseUntil;

    private String lastError;

    private String correlationId;

    private UUID createdBy;

    private Instant createdAt;

    private UUID updatedBy;

    private Instant updatedAt;

    /** M5-1：延迟可用时间（V18 扩展，可用前不被领取）。 */
    private Instant availableAt;

    /** M5-1：最大重试次数（V18 扩展，默认 10）。 */
    private Integer maxAttempts;

    private Instant completedAt;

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

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getPayloadVersion() {
        return payloadVersion;
    }

    public void setPayloadVersion(String payloadVersion) {
        this.payloadVersion = payloadVersion;
    }

    public String getBusinessKey() {
        return businessKey;
    }

    public void setBusinessKey(String businessKey) {
        this.businessKey = businessKey;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public void setAttempts(Integer attempts) {
        this.attempts = attempts;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public void setLeaseUntil(Instant leaseUntil) {
        this.leaseUntil = leaseUntil;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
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

    public Instant getAvailableAt() {
        return availableAt;
    }

    public void setAvailableAt(Instant availableAt) {
        this.availableAt = availableAt;
    }

    public Integer getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(Integer maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }
}
