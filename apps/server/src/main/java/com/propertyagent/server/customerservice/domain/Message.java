package com.propertyagent.server.customerservice.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.propertyagent.server.shared.JsonbStringTypeHandler;

import java.time.Instant;
import java.util.UUID;

/**
 * 消息 DO（Domain Model ENTITY-CS-002，FR-CS-009）。
 *
 * <p>不可变原始消息：数据库层 BEFORE UPDATE/DELETE 触发器拒绝变更（V10），
 * 应用层不提供更新/删除方法；sender_name 为发送时快照（事后改名不回写）；
 * attachment_ids / related_object_ids M3 恒空（附件与关联对象 M4+ 接线）。</p>
 */
@TableName("message")
public class Message {

    public static final String SENDER_OWNER = "OWNER";
    public static final String SENDER_STAFF = "STAFF";
    public static final String SENDER_AGENT = "AGENT";
    public static final String SENDER_SYSTEM = "SYSTEM";

    /** 契约 MessageChannel：网页渠道（业主端与客服端共用）。 */
    public static final String CHANNEL_OWNER_WEB = "OWNER_WEB";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID conversationId;

    /** OWNER/STAFF/AGENT/SYSTEM（契约 SenderType）。 */
    private String senderType;

    /** 发送方账号 ID（AGENT/SYSTEM 可空）。 */
    private UUID senderId;

    /** 发送时姓名快照（消息不可变，BR-001）。 */
    private String senderName;

    /** OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER（契约 MessageChannel，客服补录必填）。 */
    private String channel;

    private String content;

    /** M3 恒空（契约字段保留，消息附件 M4+ 接线，假设 5）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String attachmentIds;

    /** M3 恒空（工单/账单/争议/催缴关联，M4+ 接线）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String relatedObjectIds;

    /** Agent 回复类型：ANSWER/CLARIFY（V13_1，人工/业主消息为 null）。 */
    private String replyKind;

    /** 追问问题列表（仅 kind=CLARIFY 有业务意义，V13_1）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String followUpQuestions;

    /** 来源引用（知识条目或业务查询结果，V13_1）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String sources;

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

    public UUID getConversationId() {
        return conversationId;
    }

    public void setConversationId(UUID conversationId) {
        this.conversationId = conversationId;
    }

    public String getSenderType() {
        return senderType;
    }

    public void setSenderType(String senderType) {
        this.senderType = senderType;
    }

    public UUID getSenderId() {
        return senderId;
    }

    public void setSenderId(UUID senderId) {
        this.senderId = senderId;
    }

    public String getSenderName() {
        return senderName;
    }

    public void setSenderName(String senderName) {
        this.senderName = senderName;
    }

    public String getChannel() {
        return channel;
    }

    public void setChannel(String channel) {
        this.channel = channel;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getAttachmentIds() {
        return attachmentIds;
    }

    public void setAttachmentIds(String attachmentIds) {
        this.attachmentIds = attachmentIds;
    }

    public String getRelatedObjectIds() {
        return relatedObjectIds;
    }

    public void setRelatedObjectIds(String relatedObjectIds) {
        this.relatedObjectIds = relatedObjectIds;
    }

    public String getReplyKind() {
        return replyKind;
    }

    public void setReplyKind(String replyKind) {
        this.replyKind = replyKind;
    }

    public String getFollowUpQuestions() {
        return followUpQuestions;
    }

    public void setFollowUpQuestions(String followUpQuestions) {
        this.followUpQuestions = followUpQuestions;
    }

    public String getSources() {
        return sources;
    }

    public void setSources(String sources) {
        this.sources = sources;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}