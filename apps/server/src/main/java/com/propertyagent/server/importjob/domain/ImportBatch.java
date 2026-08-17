package com.propertyagent.server.importjob.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import com.propertyagent.server.shared.JsonbStringTypeHandler;

import java.time.Instant;
import java.util.UUID;

/**
 * 台账导入批次 DO（Domain Model ENTITY-IMP-001，STATE-IMP-001）。
 *
 * <p>状态机 UPLOADED → VALIDATING → INVALID | READY → CONFIRMED | FAILED
 * （FAILED 为终态，无重试入口，P003-M2-3 假设 1）；
 * 原文件对象 Key 服务端生成且不可伪造（System Design §11.1）；
 * {@code summary} 为 JSONB（created/updated/conflicts，契约 ImportBatchSummary）。</p>
 */
@TableName("import_batch")
public class ImportBatch {

    /** 状态：已上传（等待校验任务）。 */
    public static final String STATUS_UPLOADED = "UPLOADED";

    /** 状态：校验中（异步任务执行）。 */
    public static final String STATUS_VALIDATING = "VALIDATING";

    /** 状态：存在阻塞错误，不可确认。 */
    public static final String STATUS_INVALID = "INVALID";

    /** 状态：校验通过，可确认。 */
    public static final String STATUS_READY = "READY";

    /** 状态：整批确认完成。 */
    public static final String STATUS_CONFIRMED = "CONFIRMED";

    /** 状态：确认失败（终态，无部分数据）。 */
    public static final String STATUS_FAILED = "FAILED";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private String fileName;

    private String templateVersion;

    private String status;

    private String objectKey;

    private Integer totalRows;

    private Integer validRows;

    private Integer errorCount;

    /** JSONB 列（P003-M2-3 发现 8：JDBC 需 PGobject 显式 jsonb 类型）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String summary;

    private UUID createdBy;

    @Version
    private Long version;

    private Instant createdAt;

    private Instant confirmedAt;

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

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getTemplateVersion() {
        return templateVersion;
    }

    public void setTemplateVersion(String templateVersion) {
        this.templateVersion = templateVersion;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public void setObjectKey(String objectKey) {
        this.objectKey = objectKey;
    }

    public Integer getTotalRows() {
        return totalRows;
    }

    public void setTotalRows(Integer totalRows) {
        this.totalRows = totalRows;
    }

    public Integer getValidRows() {
        return validRows;
    }

    public void setValidRows(Integer validRows) {
        this.validRows = validRows;
    }

    public Integer getErrorCount() {
        return errorCount;
    }

    public void setErrorCount(Integer errorCount) {
        this.errorCount = errorCount;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(UUID createdBy) {
        this.createdBy = createdBy;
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

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public void setConfirmedAt(Instant confirmedAt) {
        this.confirmedAt = confirmedAt;
    }
}