package com.propertyagent.server.importjob.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 导入逐行错误 DO（契约 ImportErrorItem，FR-ADM-009）。
 *
 * <p>行号对应 Excel 数据行（≥1）；{@code errorCode} 取值参考契约
 * ImportErrorItem.code（REQUIRED_FIELD/INVALID_PHONE/DUPLICATE_UNIT/
 * NO_BUILDING 等）与 P003-M2-3 扩展（INVALID_AREA/INVALID_FORMAT/
 * DUPLICATE_ACCOUNT）；重新上传或重新校验不覆盖历史报告（契约描述）。</p>
 */
@TableName("import_error")
public class ImportError {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID batchId;

    private UUID tenantId;

    private UUID communityId;

    private Integer rowNo;

    private String field;

    private String errorCode;

    private String message;

    private String suggestion;

    private Instant createdAt;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getBatchId() {
        return batchId;
    }

    public void setBatchId(UUID batchId) {
        this.batchId = batchId;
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

    public Integer getRowNo() {
        return rowNo;
    }

    public void setRowNo(Integer rowNo) {
        this.rowNo = rowNo;
    }

    public String getField() {
        return field;
    }

    public void setField(String field) {
        this.field = field;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getSuggestion() {
        return suggestion;
    }

    public void setSuggestion(String suggestion) {
        this.suggestion = suggestion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}