package com.propertyagent.server.collection.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * 服务争议 DO（STATE-DSP-001，FR-COL-006）。
 *
 * <p>状态机：OPEN → SERVICE_RESOLVED → RECOVERY_PENDING → CLOSED。
 * OPEN 后暂停该 unit 全部 ACTIVE 催缴任务；同业主其他 unit 不受影响。
 * 恢复需 ROLE-003 审批，仅在工单验收关闭后允许（FR-COL-008）。</p>
 */
@TableName("service_dispute")
public class ServiceDispute {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_SERVICE_RESOLVED = "SERVICE_RESOLVED";
    public static final String STATUS_RECOVERY_PENDING = "RECOVERY_PENDING";
    public static final String STATUS_CLOSED = "CLOSED";

    @TableId(type = IdType.INPUT)
    private UUID id;
    private UUID tenantId;
    private UUID communityId;
    private UUID unitId;
    private UUID ownerAccountId;
    private UUID sourceMessageId;
    private UUID relatedWorkOrderId;
    private String reason;
    private String status;
    private Instant pausedAt;
    private String pausedBy;
    private String recoverySuggestion;
    private Instant recoverySuggestedAt;
    private String decisionOutcome;
    @TableField("decision_decided_by")
    private String decidedBy;
    @TableField("decision_decided_at")
    private Instant decidedAt;
    @Version
    private Long version;
    private Instant createdAt;
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getCommunityId() { return communityId; }
    public void setCommunityId(UUID communityId) { this.communityId = communityId; }
    public UUID getUnitId() { return unitId; }
    public void setUnitId(UUID unitId) { this.unitId = unitId; }
    public UUID getOwnerAccountId() { return ownerAccountId; }
    public void setOwnerAccountId(UUID ownerAccountId) { this.ownerAccountId = ownerAccountId; }
    public UUID getSourceMessageId() { return sourceMessageId; }
    public void setSourceMessageId(UUID sourceMessageId) { this.sourceMessageId = sourceMessageId; }
    public UUID getRelatedWorkOrderId() { return relatedWorkOrderId; }
    public void setRelatedWorkOrderId(UUID relatedWorkOrderId) { this.relatedWorkOrderId = relatedWorkOrderId; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getStatus() { return status; }
    public Instant getPausedAt() { return pausedAt; }
    public void setPausedAt(Instant pausedAt) { this.pausedAt = pausedAt; }
    public String getPausedBy() { return pausedBy; }
    public void setPausedBy(String pausedBy) { this.pausedBy = pausedBy; }
    public void setStatus(String status) { this.status = status; }
    public String getRecoverySuggestion() { return recoverySuggestion; }
    public void setRecoverySuggestion(String recoverySuggestion) { this.recoverySuggestion = recoverySuggestion; }
    public Instant getRecoverySuggestedAt() { return recoverySuggestedAt; }
    public void setRecoverySuggestedAt(Instant recoverySuggestedAt) { this.recoverySuggestedAt = recoverySuggestedAt; }
    public String getDecisionOutcome() { return decisionOutcome; }
    public void setDecisionOutcome(String decisionOutcome) { this.decisionOutcome = decisionOutcome; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String decidedBy) { this.decidedBy = decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
