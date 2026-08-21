package com.propertyagent.server.customerservice.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;
import java.util.UUID;

/**
 * 接管/归还控制事件 DO（STATE-CS-001 控制状态审计，FR-CS-008）。
 *
 * <p>只追加（System Design §8.3）；state_from/state_to 仅含
 * AGENT_ACTIVE/HUMAN_TAKEOVER（PAUSED 不经本事件，M4 由 AgentControl
 * 独立管理）；M3-2 仅建实体对齐 V10 表，写入在 P004-M3-3（takeover/release）。</p>
 */
@TableName("conversation_control_event")
public class ConversationControlEvent {

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    private UUID conversationId;

    private String stateFrom;

    private String stateTo;

    /** 操作人（内部账号 ID）。 */
    private UUID operatorId;

    /** 接管原因（契约 TakeoverRequest maxLength 500）。 */
    private String reason;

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

    public UUID getConversationId() {
        return conversationId;
    }

    public void setConversationId(UUID conversationId) {
        this.conversationId = conversationId;
    }

    public String getStateFrom() {
        return stateFrom;
    }

    public void setStateFrom(String stateFrom) {
        this.stateFrom = stateFrom;
    }

    public String getStateTo() {
        return stateTo;
    }

    public void setStateTo(String stateTo) {
        this.stateTo = stateTo;
    }

    public UUID getOperatorId() {
        return operatorId;
    }

    public void setOperatorId(UUID operatorId) {
        this.operatorId = operatorId;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }
}