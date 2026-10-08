package com.propertyagent.server.operations.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 失败任务登记（System Design §10.2，ENTITY-OPS-003）。
 *
 * <p>Dispatcher 业务错误时写入，唯一约束 (tenant_id, community_id, source_type, source_id) 兜底幂等。
 * 状态机：FAILED → TAKEN_OVER → (retry) RETRY_SUBMITTED → RECOVERED / 回退 FAILED。
 * 不可删除（trigger + application_role 无 DELETE 权限）。</p>
 */
@TableName("failed_task")
public class FailedTask {

    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_TAKEN_OVER = "TAKEN_OVER";
    public static final String STATUS_RETRY_SUBMITTED = "RETRY_SUBMITTED";
    public static final String STATUS_RECOVERED = "RECOVERED";

    public static final String SOURCE_TYPE_AGENT_RUN = "AGENT_RUN";
    public static final String SOURCE_TYPE_WORKFLOW_TASK = "WORKFLOW_TASK";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;
    private UUID communityId;
    private UUID sourceId;
    private String sourceType;
    private String taskType;
    private String businessDomain;
    private String status;
    private Integer attempts;
    private Integer maxAttempts;
    private Integer manualRetryCount;
    private Integer manualRetryLimit;
    private String lastErrorCode;
    private String lastErrorMessage;
    private Boolean retryable;
    private String correlationId;
    private UUID takeoverBy;
    private Instant takeoverAt;
    private UUID takeoverWorkItemId;
    private UUID retryTaskId;
    private Long version;
    private Instant createdAt;
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getCommunityId() { return communityId; }
    public void setCommunityId(UUID communityId) { this.communityId = communityId; }
    public UUID getSourceId() { return sourceId; }
    public void setSourceId(UUID sourceId) { this.sourceId = sourceId; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public String getTaskType() { return taskType; }
    public void setTaskType(String taskType) { this.taskType = taskType; }
    public String getBusinessDomain() { return businessDomain; }
    public void setBusinessDomain(String businessDomain) { this.businessDomain = businessDomain; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getAttempts() { return attempts; }
    public void setAttempts(Integer attempts) { this.attempts = attempts; }
    public Integer getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(Integer maxAttempts) { this.maxAttempts = maxAttempts; }
    public Integer getManualRetryCount() { return manualRetryCount; }
    public void setManualRetryCount(Integer manualRetryCount) { this.manualRetryCount = manualRetryCount; }
    public Integer getManualRetryLimit() { return manualRetryLimit; }
    public void setManualRetryLimit(Integer manualRetryLimit) { this.manualRetryLimit = manualRetryLimit; }
    public String getLastErrorCode() { return lastErrorCode; }
    public void setLastErrorCode(String lastErrorCode) { this.lastErrorCode = lastErrorCode; }
    public String getLastErrorMessage() { return lastErrorMessage; }
    public void setLastErrorMessage(String lastErrorMessage) { this.lastErrorMessage = lastErrorMessage; }
    public Boolean getRetryable() { return retryable; }
    public void setRetryable(Boolean retryable) { this.retryable = retryable; }
    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String correlationId) { this.correlationId = correlationId; }
    public UUID getTakeoverBy() { return takeoverBy; }
    public void setTakeoverBy(UUID takeoverBy) { this.takeoverBy = takeoverBy; }
    public Instant getTakeoverAt() { return takeoverAt; }
    public void setTakeoverAt(Instant takeoverAt) { this.takeoverAt = takeoverAt; }
    public UUID getTakeoverWorkItemId() { return takeoverWorkItemId; }
    public void setTakeoverWorkItemId(UUID takeoverWorkItemId) { this.takeoverWorkItemId = takeoverWorkItemId; }
    public UUID getRetryTaskId() { return retryTaskId; }
    public void setRetryTaskId(UUID retryTaskId) { this.retryTaskId = retryTaskId; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
