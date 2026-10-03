package com.propertyagent.server.operations.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 审计异常处置 Case 当前态（ENTITY-OPS-006 / STATE-EXC-001 / INV-019）。
 *
 * <p>处置历史只存在于只追加的 AuditEvent；本表仅保存当前态，没有 DELETE 命令。
 * source* 字段为 join 出的最小源事件摘要，不参与本表 CRUD。</p>
 */
@TableName("audit_exception_case")
public class AuditExceptionCase {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_CLOSED = "CLOSED";

    public static final String RESOLUTION_FIXED = "FIXED";
    public static final String RESOLUTION_FALSE_POSITIVE = "FALSE_POSITIVE";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;
    private UUID communityId;
    private UUID sourceAuditEventId;
    private String status;
    private UUID assigneeActorId;
    private String resolution;
    private String reason;
    private UUID createdByActorId;
    private UUID closedByActorId;
    private Instant closedAt;
    private Instant createdAt;
    private Instant updatedAt;
    private Long version;

    @TableField(exist = false)
    private Instant sourceOccurredAt;
    @TableField(exist = false)
    private String sourceBusinessDomain;
    @TableField(exist = false)
    private String sourceAction;
    @TableField(exist = false)
    private String sourceResult;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getCommunityId() { return communityId; }
    public void setCommunityId(UUID communityId) { this.communityId = communityId; }
    public UUID getSourceAuditEventId() { return sourceAuditEventId; }
    public void setSourceAuditEventId(UUID sourceAuditEventId) { this.sourceAuditEventId = sourceAuditEventId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public UUID getAssigneeActorId() { return assigneeActorId; }
    public void setAssigneeActorId(UUID assigneeActorId) { this.assigneeActorId = assigneeActorId; }
    public String getResolution() { return resolution; }
    public void setResolution(String resolution) { this.resolution = resolution; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public UUID getCreatedByActorId() { return createdByActorId; }
    public void setCreatedByActorId(UUID createdByActorId) { this.createdByActorId = createdByActorId; }
    public UUID getClosedByActorId() { return closedByActorId; }
    public void setClosedByActorId(UUID closedByActorId) { this.closedByActorId = closedByActorId; }
    public Instant getClosedAt() { return closedAt; }
    public void setClosedAt(Instant closedAt) { this.closedAt = closedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Instant getSourceOccurredAt() { return sourceOccurredAt; }
    public void setSourceOccurredAt(Instant sourceOccurredAt) { this.sourceOccurredAt = sourceOccurredAt; }
    public String getSourceBusinessDomain() { return sourceBusinessDomain; }
    public void setSourceBusinessDomain(String sourceBusinessDomain) { this.sourceBusinessDomain = sourceBusinessDomain; }
    public String getSourceAction() { return sourceAction; }
    public void setSourceAction(String sourceAction) { this.sourceAction = sourceAction; }
    public String getSourceResult() { return sourceResult; }
    public void setSourceResult(String sourceResult) { this.sourceResult = sourceResult; }
}
