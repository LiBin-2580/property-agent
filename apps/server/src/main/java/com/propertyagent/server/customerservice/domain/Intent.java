package com.propertyagent.server.customerservice.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * 意图 DO（Domain Model ENTITY-CS-003）。
 *
 * <p>决策 2（ExecPlan §13）：M3 仅建表对齐 V10，不建意图标注 API/UI，
 * 不写入业务数据；intent_type/status 枚举与业务关联对象由 M4 Agent
 * 意图识别接线。AGENT/STAFF/SYSTEM 三种创建者。</p>
 */
@TableName("intent")
public class Intent {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID messageId;

    /** 意图类型（咨询/报修/投诉/缴费/其他，枚举 M4 细化）。 */
    private String intentType;

    /** Agent 识别置信度（人工确认可空）。 */
    private BigDecimal confidence;

    /** 意图处理状态（M4 细化）。 */
    private String status;

    private UUID workOrderId;

    private UUID collectionTaskId;

    private UUID serviceDisputeId;

    /** AGENT/STAFF/SYSTEM。 */
    private String createdBy;

    private Instant createdAt;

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

    public UUID getMessageId() {
        return messageId;
    }

    public void setMessageId(UUID messageId) {
        this.messageId = messageId;
    }

    public String getIntentType() {
        return intentType;
    }

    public void setIntentType(String intentType) {
        this.intentType = intentType;
    }

    public BigDecimal getConfidence() {
        return confidence;
    }

    public void setConfidence(BigDecimal confidence) {
        this.confidence = confidence;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public UUID getWorkOrderId() {
        return workOrderId;
    }

    public void setWorkOrderId(UUID workOrderId) {
        this.workOrderId = workOrderId;
    }

    public UUID getCollectionTaskId() {
        return collectionTaskId;
    }

    public void setCollectionTaskId(UUID collectionTaskId) {
        this.collectionTaskId = collectionTaskId;
    }

    public UUID getServiceDisputeId() {
        return serviceDisputeId;
    }

    public void setServiceDisputeId(UUID serviceDisputeId) {
        this.serviceDisputeId = serviceDisputeId;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}