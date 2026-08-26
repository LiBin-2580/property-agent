package com.propertyagent.server.billing.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 账单 DO（Domain Model ENTITY-BILL-002，最小摘要子集）。
 *
 * <p>M3 阶段仅含客服摘要所需字段（FR-CS-010、AC-031）；
 * M6 扩展收费标准/缴费/分配/更正字段，唯一约束（同房屋同费用类型同账期单有效账单）M6 建立（决策 1）；
 * version 乐观锁（M6 写端点用，M3 无更新端点，不做版本协商）。</p>
 */
@TableName("bill")
public class Bill {

    public static final String FEE_TYPE_PROPERTY_FEE = "PROPERTY_FEE";
    public static final String FEE_TYPE_PARKING_FEE = "PARKING_FEE";

    public static final String STATUS_DRAFT_PREVIEW = "DRAFT_PREVIEW";
    public static final String STATUS_CONFIRMED_UNPAID = "CONFIRMED_UNPAID";
    public static final String STATUS_PARTIALLY_PAID = "PARTIALLY_PAID";
    public static final String STATUS_PAID = "PAID";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    /** 涉及具体房屋关联（tenant 维度 FK，M2 风格，RESTRICT 防止删除有账单的房屋）。 */
    private UUID unitId;

    private String no;

    /** PROPERTY_FEE/PARKING_FEE（契约 FeeType）。 */
    private String feeType;

    private BigDecimal amount;

    private BigDecimal paidAmount;

    private BigDecimal unpaidAmount;

    private LocalDate periodStart;

    private LocalDate periodEnd;

    private LocalDate dueDate;

    private String basis;

    /** DRAFT_PREVIEW/CONFIRMED_UNPAID/PARTIALLY_PAID/PAID/CANCELLED（契约 BillStatus）。 */
    private String status;

    /** 欠费时长，可空（未欠费/未到期无值）。 */
    private Integer arrearsDays;

    private Instant confirmedAt;

    private Instant cancelledAt;

    private String cancelledReason;

    private UUID previewId;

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

    public UUID getUnitId() {
        return unitId;
    }

    public String getNo() {
        return no;
    }

    public void setNo(String no) {
        this.no = no;
    }

    public void setUnitId(UUID unitId) {
        this.unitId = unitId;
    }

    public String getFeeType() {
        return feeType;
    }

    public void setFeeType(String feeType) {
        this.feeType = feeType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public BigDecimal getPaidAmount() {
        return paidAmount;
    }

    public void setPaidAmount(BigDecimal paidAmount) {
        this.paidAmount = paidAmount;
    }

    public BigDecimal getUnpaidAmount() {
        return unpaidAmount;
    }

    public void setUnpaidAmount(BigDecimal unpaidAmount) {
        this.unpaidAmount = unpaidAmount;
    }

    public LocalDate getPeriodStart() {
        return periodStart;
    }

    public void setPeriodStart(LocalDate periodStart) {
        this.periodStart = periodStart;
    }

    public LocalDate getPeriodEnd() {
        return periodEnd;
    }

    public void setPeriodEnd(LocalDate periodEnd) {
        this.periodEnd = periodEnd;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public String getBasis() {
        return basis;
    }

    public void setBasis(String basis) {
        this.basis = basis;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getArrearsDays() {
        return arrearsDays;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public void setConfirmedAt(Instant confirmedAt) {
        this.confirmedAt = confirmedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public void setCancelledAt(Instant cancelledAt) {
        this.cancelledAt = cancelledAt;
    }

    public String getCancelledReason() {
        return cancelledReason;
    }

    public void setCancelledReason(String cancelledReason) {
        this.cancelledReason = cancelledReason;
    }

    public UUID getPreviewId() {
        return previewId;
    }

    public void setPreviewId(UUID previewId) {
        this.previewId = previewId;
    }

    public void setArrearsDays(Integer arrearsDays) {
        this.arrearsDays = arrearsDays;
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
