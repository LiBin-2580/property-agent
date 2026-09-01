package com.propertyagent.server.collection.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 缴费承诺 DO（STATE-COL-002，FR-COL-005）。
 *
 * <p>状态机：RECORDED → DUE → FULFILLED | BROKEN | CANCELLED。
 * 承诺不修改 Bill 余额（BR-015），只有真实 Payment 使承诺 FULFILLED。</p>
 */
@TableName("payment_promise")
public class PaymentPromise {

    public static final String STATUS_RECORDED = "RECORDED";
    public static final String STATUS_DUE = "DUE";
    public static final String STATUS_FULFILLED = "FULFILLED";
    public static final String STATUS_BROKEN = "BROKEN";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(type = IdType.INPUT)
    private UUID id;
    private UUID tenantId;
    private UUID communityId;
    @TableField("collection_task_id")
    private UUID taskId;
    private UUID billId;
    private UUID unitId;
    private UUID ownerAccountId;
    private UUID sourceMessageId;
    private LocalDate promisedDate;
    private BigDecimal amount;
    private String status;
    private UUID followUpTaskId;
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
    public UUID getTaskId() { return taskId; }
    public void setTaskId(UUID taskId) { this.taskId = taskId; }
    public UUID getBillId() { return billId; }
    public void setBillId(UUID billId) { this.billId = billId; }
    public UUID getUnitId() { return unitId; }
    public void setUnitId(UUID unitId) { this.unitId = unitId; }
    public UUID getOwnerAccountId() { return ownerAccountId; }
    public void setOwnerAccountId(UUID ownerAccountId) { this.ownerAccountId = ownerAccountId; }
    public UUID getSourceMessageId() { return sourceMessageId; }
    public void setSourceMessageId(UUID sourceMessageId) { this.sourceMessageId = sourceMessageId; }
    public LocalDate getPromisedDate() { return promisedDate; }
    public void setPromisedDate(LocalDate promisedDate) { this.promisedDate = promisedDate; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public UUID getFollowUpTaskId() { return followUpTaskId; }
    public void setFollowUpTaskId(UUID followUpTaskId) { this.followUpTaskId = followUpTaskId; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
