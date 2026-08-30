package com.propertyagent.server.workorder.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * 工单超时配置 DO（ENTITY-WO-005）。
 *
 * <p>work_order_id = NULL 表示 Tenant 默认配置，NOT NULL 表示单工单覆盖。
 * 每 Tenant 最多一条默认行（uk_wots_default 部分唯一）。</p>
 */
@TableName("work_order_timeout_settings")
public class WorkOrderTimeoutSettings {

    @TableId(type = IdType.INPUT)
    private UUID id;
    private UUID tenantId;
    private UUID communityId;
    private UUID workOrderId;
    private Integer acceptanceTimeoutMinutes;
    private Integer inspectionTimeoutHours;
    private UUID updatedBy;
    private Instant updatedAt;
    @Version
    private Long version;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getCommunityId() { return communityId; }
    public void setCommunityId(UUID communityId) { this.communityId = communityId; }
    public UUID getWorkOrderId() { return workOrderId; }
    public void setWorkOrderId(UUID workOrderId) { this.workOrderId = workOrderId; }
    public Integer getAcceptanceTimeoutMinutes() { return acceptanceTimeoutMinutes; }
    public void setAcceptanceTimeoutMinutes(Integer acceptanceTimeoutMinutes) { this.acceptanceTimeoutMinutes = acceptanceTimeoutMinutes; }
    public Integer getInspectionTimeoutHours() { return inspectionTimeoutHours; }
    public void setInspectionTimeoutHours(Integer inspectionTimeoutHours) { this.inspectionTimeoutHours = inspectionTimeoutHours; }
    public UUID getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(UUID updatedBy) { this.updatedBy = updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
