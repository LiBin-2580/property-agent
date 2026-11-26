package com.propertyagent.server.knowledge.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * 知识页 DO（Domain Model ENTITY-KB-001，FR-CS-001；P018 §1 规范术语）。
 *
 * <p>本行只承载知识页身份与运营元数据：{@code slug} 路由标识、{@code page_type}、
 * 受众在 {@code knowledge_article_audience}，正文快照在不可变的
 * {@code knowledge_article_version}。{@code title/content/category} 是旧 API 的
 * 当前可见投影列：已发布页保持当前 PUBLISHED 修订版内容，纯草稿页同步草稿。</p>
 *
 * <p>{@code version} 是乐观锁版本（Lock Version），仅用于页面级并发控制与制度对照
 * 来源一致性校验；工作草稿编辑不递增（I8）。</p>
 */
@TableName("knowledge_article")
public class KnowledgeArticle {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    /** 路由标识，同 (tenant, community) 唯一（P018）。 */
    private String slug;

    /** FAQ/POLICY/SOP/TROUBLESHOOTING/GLOSSARY（P018，可空）。 */
    private String pageType;

    private UUID ownerId;

    private Instant reviewDueAt;

    /** 当前已发布修订版；PUBLISHED ⇔ 非空（I3）。 */
    private UUID publishedVersionId;

    private String title;

    private String content;

    private String category;

    /** DRAFT/PUBLISHED/DISABLED（STATE-KB-001）。 */
    private String status;

    @Version
    private Long version;

    private Instant publishedAt;

    private UUID publishedBy;

    private UUID createdBy;

    private Instant createdAt;

    private UUID updatedBy;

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

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getPageType() {
        return pageType;
    }

    public void setPageType(String pageType) {
        this.pageType = pageType;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(UUID ownerId) {
        this.ownerId = ownerId;
    }

    public Instant getReviewDueAt() {
        return reviewDueAt;
    }

    public void setReviewDueAt(Instant reviewDueAt) {
        this.reviewDueAt = reviewDueAt;
    }

    public UUID getPublishedVersionId() {
        return publishedVersionId;
    }

    public void setPublishedVersionId(UUID publishedVersionId) {
        this.publishedVersionId = publishedVersionId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

    public UUID getPublishedBy() {
        return publishedBy;
    }

    public void setPublishedBy(UUID publishedBy) {
        this.publishedBy = publishedBy;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(UUID createdBy) {
        this.createdBy = createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(UUID updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}