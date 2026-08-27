package com.propertyagent.server.workorder.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * 工单 DO（ENTITY-WO-001，契约 WorkOrderStatus / RiskLevel）。
 *
 * <p>状态机：PENDING_INFO → PENDING_ASSIGNMENT → PENDING_ACCEPTANCE → IN_PROGRESS
 * → PENDING_INSPECTION → CLOSED / CANCELLED / REJECTED。
 * risk_level：NORMAL（L1 自动派单）、EMERGENCY（L2 人工派单）、L3_RISK（L3 人工处理）。</p>
 */
@TableName("work_order")
public class WorkOrder {

    public static final String STATUS_PENDING_INFO = "PENDING_INFO";
    public static final String STATUS_PENDING_ASSIGNMENT = "PENDING_ASSIGNMENT";
    public static final String STATUS_PENDING_ACCEPTANCE = "PENDING_ACCEPTANCE";
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_PENDING_INSPECTION = "PENDING_INSPECTION";
    public static final String STATUS_CLOSED = "CLOSED";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String STATUS_REJECTED = "REJECTED";

    public static final String RISK_NORMAL = "NORMAL";
    public static final String RISK_EMERGENCY = "EMERGENCY";
    public static final String RISK_L3 = "L3_RISK";

    @TableId(type = IdType.INPUT)
    private UUID id;
    private UUID tenantId;
    private UUID communityId;
    private UUID unitId;
    private String no;
    private String category;
    private String description;
    private String contactPhone;
    private String status;
    private String riskLevel;
    private UUID assignedRepairerId;
    private UUID recommendedRepairerId;
    private String recommendationReason;
    private BigDecimal classificationConfidence;
    private String l3Reason;
    private Instant classifiedAt;
    private Instant expectedCompletionAt;
    private boolean cancelRequested;
    private String cancelRequestReason;
    private String rejectReason;
    private String ownerFeedback;
    private Boolean ownerFeedbackSatisfied;
    private boolean reopenRequested;
    private Instant reopenRequestedAt;
    private boolean closedWithoutOwnerConfirmation;
    private Instant completedAt;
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
    public String getNo() { return no; }
    public void setNo(String no) { this.no = no; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getContactPhone() { return contactPhone; }
    public void setContactPhone(String contactPhone) { this.contactPhone = contactPhone; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getRiskLevel() { return riskLevel; }
    public void setRiskLevel(String riskLevel) { this.riskLevel = riskLevel; }
    public UUID getAssignedRepairerId() { return assignedRepairerId; }
    public void setAssignedRepairerId(UUID assignedRepairerId) { this.assignedRepairerId = assignedRepairerId; }
    public UUID getRecommendedRepairerId() { return recommendedRepairerId; }
    public void setRecommendedRepairerId(UUID recommendedRepairerId) { this.recommendedRepairerId = recommendedRepairerId; }
    public String getRecommendationReason() { return recommendationReason; }
    public void setRecommendationReason(String recommendationReason) { this.recommendationReason = recommendationReason; }
    public BigDecimal getClassificationConfidence() { return classificationConfidence; }
    public void setClassificationConfidence(BigDecimal classificationConfidence) { this.classificationConfidence = classificationConfidence; }
    public String getL3Reason() { return l3Reason; }
    public void setL3Reason(String l3Reason) { this.l3Reason = l3Reason; }
    public Instant getClassifiedAt() { return classifiedAt; }
    public void setClassifiedAt(Instant classifiedAt) { this.classifiedAt = classifiedAt; }
    public Instant getExpectedCompletionAt() { return expectedCompletionAt; }
    public void setExpectedCompletionAt(Instant expectedCompletionAt) { this.expectedCompletionAt = expectedCompletionAt; }
    public boolean isCancelRequested() { return cancelRequested; }
    public void setCancelRequested(boolean cancelRequested) { this.cancelRequested = cancelRequested; }
    public String getCancelRequestReason() { return cancelRequestReason; }
    public void setCancelRequestReason(String cancelRequestReason) { this.cancelRequestReason = cancelRequestReason; }
    public String getRejectReason() { return rejectReason; }
    public void setRejectReason(String rejectReason) { this.rejectReason = rejectReason; }
    public String getOwnerFeedback() { return ownerFeedback; }
    public void setOwnerFeedback(String ownerFeedback) { this.ownerFeedback = ownerFeedback; }
    public Boolean getOwnerFeedbackSatisfied() { return ownerFeedbackSatisfied; }
    public void setOwnerFeedbackSatisfied(Boolean ownerFeedbackSatisfied) { this.ownerFeedbackSatisfied = ownerFeedbackSatisfied; }
    public boolean isReopenRequested() { return reopenRequested; }
    public void setReopenRequested(boolean reopenRequested) { this.reopenRequested = reopenRequested; }
    public Instant getReopenRequestedAt() { return reopenRequestedAt; }
    public void setReopenRequestedAt(Instant reopenRequestedAt) { this.reopenRequestedAt = reopenRequestedAt; }
    public boolean isClosedWithoutOwnerConfirmation() { return closedWithoutOwnerConfirmation; }
    public void setClosedWithoutOwnerConfirmation(boolean closedWithoutOwnerConfirmation) { this.closedWithoutOwnerConfirmation = closedWithoutOwnerConfirmation; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
