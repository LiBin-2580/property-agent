package com.propertyagent.server.knowledge.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 知识库发布/停用事件 DO（STATE-KB-001 审计）。
 *
 * <p>只追加（spec 假设 5 边界：事件表除 RLS 外不做更新/删除）；version 记录
 * 触发事件时条目的 version 值，供审计回溯，非事件表自身的乐观锁。</p>
 */
@TableName("knowledge_article_event")
public class KnowledgeArticleEvent {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID articleId;

    /** PUBLISHED/DISABLED。 */
    private String action;

    private String fromStatus;

    private String toStatus;

    private UUID operatedBy;

    private Integer version;

    private String note;

    private Instant occurredAt;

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

    public UUID getArticleId() {
        return articleId;
    }

    public void setArticleId(UUID articleId) {
        this.articleId = articleId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getFromStatus() {
        return fromStatus;
    }

    public void setFromStatus(String fromStatus) {
        this.fromStatus = fromStatus;
    }

    public String getToStatus() {
        return toStatus;
    }

    public void setToStatus(String toStatus) {
        this.toStatus = toStatus;
    }

    public UUID getOperatedBy() {
        return operatedBy;
    }

    public void setOperatedBy(UUID operatedBy) {
        this.operatedBy = operatedBy;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }
}