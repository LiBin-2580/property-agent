package com.propertyagent.server.workorder.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 派单记录 DO（ENTITY-WO-002，契约 AssignmentStatus）。
 *
 * <p>状态机：ASSIGNED → ACCEPTED / REJECTED。
 * 一次工单可有多条派单记录（重新派单场景）。</p>
 */
@TableName("work_order_assignment")
public class WorkOrderAssignment {

    public static final String STATUS_ASSIGNED = "ASSIGNED";
    public static final String STATUS_ACCEPTED = "ACCEPTED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String ASSIGNED_BY_STAFF = "STAFF";
    public static final String ASSIGNED_BY_AGENT = "AGENT";
    public static final String ASSIGNED_BY_SYSTEM = "SYSTEM";

    @TableId(type = IdType.INPUT)
    private UUID id;
    private UUID tenantId;
    private UUID communityId;
    private UUID workOrderId;
    private UUID repairerId;
    private String assignedByType;
    private UUID assignedBy;
    private String reason;
    private Instant assignedAt;
    private String status;
    private Instant acceptedAt;
    private Instant rejectedAt;
    private String rejectReason;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getCommunityId() { return communityId; }
    public void setCommunityId(UUID communityId) { this.communityId = communityId; }
    public UUID getWorkOrderId() { return workOrderId; }
    public void setWorkOrderId(UUID workOrderId) { this.workOrderId = workOrderId; }
    public UUID getRepairerId() { return repairerId; }
    public void setRepairerId(UUID repairerId) { this.repairerId = repairerId; }
    public UUID getAssignedBy() { return assignedBy; }
    public void setAssignedBy(UUID assignedBy) { this.assignedBy = assignedBy; }
    public String getAssignedByType() { return assignedByType; }
    public void setAssignedByType(String assignedByType) { this.assignedByType = assignedByType; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public Instant getAssignedAt() { return assignedAt; }
    public void setAssignedAt(Instant assignedAt) { this.assignedAt = assignedAt; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public void setAcceptedAt(Instant acceptedAt) { this.acceptedAt = acceptedAt; }
    public Instant getRejectedAt() { return rejectedAt; }
    public void setRejectedAt(Instant rejectedAt) { this.rejectedAt = rejectedAt; }
    public String getRejectReason() { return rejectReason; }
    public void setRejectReason(String rejectReason) { this.rejectReason = rejectReason; }
}
