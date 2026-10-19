package com.propertyagent.server.customerservice.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * 对话 DO（Domain Model ENTITY-CS-001，FR-CS-002）。
 *
 * <p>业务状态 STATE-CS-001：OPEN/WAITING_OWNER/WAITING_STAFF/RESOLVED，
 * 消息驱动转换（业主消息回 OPEN、客服消息置 WAITING_OWNER）；
 * 控制状态 control_state 独立记录（AGENT_ACTIVE/HUMAN_TAKEOVER，
 * PAUSED 为 M4 AgentControl 可叠加状态，本表不含该值）；
 * version 乐观锁（消息发送更新状态时递增，System Design §8.1）。</p>
 */
@TableName("conversation")
public class Conversation {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_WAITING_OWNER = "WAITING_OWNER";
    public static final String STATUS_WAITING_STAFF = "WAITING_STAFF";
    public static final String STATUS_RESOLVED = "RESOLVED";

    public static final String CONTROL_AGENT_ACTIVE = "AGENT_ACTIVE";
    public static final String CONTROL_HUMAN_TAKEOVER = "HUMAN_TAKEOVER";

    // ==================== 会话来源（V34，27.d-S1） ====================
    /** 迁移前的历史会话。 */
    public static final String SOURCE_LEGACY = "LEGACY";
    /** 业主端新建的普通会话。 */
    public static final String SOURCE_OWNER = "OWNER";
    /** 客服新建的普通会话。 */
    public static final String SOURCE_STAFF = "STAFF";
    /** 系统催缴通知专用会话；不参与 Agent 自动化。 */
    public static final String SOURCE_COLLECTION_REMINDER = "COLLECTION_REMINDER";

    // ==================== Agent 处理状态常量（M4 processing_state） ====================
    public static final String PROCESSING_STATE_PROCESSING = "PROCESSING";
    public static final String PROCESSING_STATE_RESULT = "RESULT";
    public static final String PROCESSING_STATE_WAITING_HUMAN = "WAITING_HUMAN";
    public static final String PROCESSING_STATE_DEGRADED = "DEGRADED";
    public static final String PROCESSING_STATE_FAILED = "FAILED";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID ownerAccountId;

    /** 涉及具体房屋诉求时关联（可空，tenant 维度 FK，M2 风格）。 */
    private UUID unitId;

    /** OPEN/WAITING_OWNER/WAITING_STAFF/RESOLVED（STATE-CS-001 业务状态）。 */
    private String status;

    /** AGENT_ACTIVE/HUMAN_TAKEOVER（STATE-CS-001 控制状态）。 */
    private String controlState;

    /** Agent 处理状态：PROCESSING/RESULT/WAITING_HUMAN/DEGRADED/FAILED（M4 起由 agentbridge 更新）。 */
    private String processingState;

    /** 客服/Agent 消息到达时置 true，业主查看时置 false（V25）。 */
    private boolean hasUnreadForOwner;

    /** 会话来源（V34）：LEGACY/OWNER/STAFF/COLLECTION_REMINDER。 */
    private String source;

    /** 系统通知首次创建来源：批量批次与项（V34，仅 COLLECTION_REMINDER）。 */
    private UUID sourceBatchId;
    private UUID sourceItemId;
    /** 系统通知首次创建来源：催缴函审批（V34，仅 COLLECTION_REMINDER）。 */
    private UUID sourceApprovalId;

    @Version
    private Long version;

    private Instant createdAt;

    private Instant updatedAt;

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

    public UUID getOwnerAccountId() {
        return ownerAccountId;
    }

    public void setOwnerAccountId(UUID ownerAccountId) {
        this.ownerAccountId = ownerAccountId;
    }

    public UUID getUnitId() {
        return unitId;
    }

    public void setUnitId(UUID unitId) {
        this.unitId = unitId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getControlState() {
        return controlState;
    }

    public void setControlState(String controlState) {
        this.controlState = controlState;
    }

    public String getProcessingState() {
        return processingState;
    }

    public void setProcessingState(String processingState) {
        this.processingState = processingState;
    }

    public boolean isHasUnreadForOwner() {
        return hasUnreadForOwner;
    }

    public void setHasUnreadForOwner(boolean hasUnreadForOwner) {
        this.hasUnreadForOwner = hasUnreadForOwner;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public UUID getSourceBatchId() {
        return sourceBatchId;
    }

    public void setSourceBatchId(UUID sourceBatchId) {
        this.sourceBatchId = sourceBatchId;
    }

    public UUID getSourceItemId() {
        return sourceItemId;
    }

    public void setSourceItemId(UUID sourceItemId) {
        this.sourceItemId = sourceItemId;
    }

    public UUID getSourceApprovalId() {
        return sourceApprovalId;
    }

    public void setSourceApprovalId(UUID sourceApprovalId) {
        this.sourceApprovalId = sourceApprovalId;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}