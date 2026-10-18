package com.propertyagent.server.collection.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * 催缴任务 DO（STATE-COL-001）。
 *
 * <p>状态机：ACTIVE → PAUSED | COMPLETED | CANCELLED。
 * current_stage 记录已执行的最大有效节点（1/7/15/30）；
 * 每日扫描按逾期天数驱动节点推进，每节点最多一次有效提醒。</p>
 *
 * <p>source 区分任务来源：SCAN 为每日扫描生成，MANUAL 为财务人工创建；
 * 两者共用同一状态机与同账单唯一有效任务约束。</p>
 */
@TableName("collection_task")
public class CollectionTask {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_PAUSED = "PAUSED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    public static final String SOURCE_SCAN = "SCAN";
    public static final String SOURCE_MANUAL = "MANUAL";

    @TableId(type = IdType.INPUT)
    private UUID id;
    private UUID tenantId;
    private UUID communityId;
    private UUID billId;
    private UUID unitId;
    private UUID ownerAccountId;
    private String status;
    private String source;
    private Integer currentStage;
    private String pausedReason;
    private Instant pausedAt;
    private Instant nextActionAt;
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
    public UUID getBillId() { return billId; }
    public void setBillId(UUID billId) { this.billId = billId; }
    public UUID getUnitId() { return unitId; }
    public void setUnitId(UUID unitId) { this.unitId = unitId; }
    public UUID getOwnerAccountId() { return ownerAccountId; }
    public void setOwnerAccountId(UUID ownerAccountId) { this.ownerAccountId = ownerAccountId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public Integer getCurrentStage() { return currentStage; }
    public void setCurrentStage(Integer currentStage) { this.currentStage = currentStage; }
    public String getPausedReason() { return pausedReason; }
    public void setPausedReason(String pausedReason) { this.pausedReason = pausedReason; }
    public Instant getPausedAt() { return pausedAt; }
    public void setPausedAt(Instant pausedAt) { this.pausedAt = pausedAt; }
    public Instant getNextActionAt() { return nextActionAt; }
    public void setNextActionAt(Instant nextActionAt) { this.nextActionAt = nextActionAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
