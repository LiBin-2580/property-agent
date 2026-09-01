package com.propertyagent.server.operations.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.propertyagent.server.shared.JsonbStringTypeHandler;

import java.time.Instant;
import java.util.UUID;

/**
 * 只追加审计事件（ENTITY-OPS-002）。
 *
 * <p>不可变：UPDATE/DELETE 由数据库 trigger 兜底拒绝。
 * businessDomain 用于角色域授权裁剪；context 只存脱敏摘要。</p>
 */
@TableName("audit_event")
public class AuditEvent {

    public static final String RESULT_SUCCESS = "SUCCESS";
    public static final String RESULT_FAILURE = "FAILURE";
    public static final String RESULT_REJECTED = "REJECTED";

    // BusinessDomain 枚举值
    public static final String DOMAIN_IDENTITY = "IDENTITY";
    public static final String DOMAIN_PROPERTY = "PROPERTY";
    public static final String DOMAIN_CUSTOMER_SERVICE = "CUSTOMER_SERVICE";
    public static final String DOMAIN_WORK_ORDER = "WORK_ORDER";
    public static final String DOMAIN_BILLING = "BILLING";
    public static final String DOMAIN_COLLECTION = "COLLECTION";
    public static final String DOMAIN_APPROVAL = "APPROVAL";
    public static final String DOMAIN_AGENT = "AGENT";
    public static final String DOMAIN_OPERATIONS = "OPERATIONS";
    public static final String DOMAIN_SECURITY = "SECURITY";

    // ActorType 枚举值
    public static final String ACTOR_STAFF = "STAFF";
    public static final String ACTOR_OWNER = "OWNER";
    public static final String ACTOR_AGENT = "AGENT";
    public static final String ACTOR_SYSTEM = "SYSTEM";
    public static final String ACTOR_WORKER = "WORKER";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;
    private UUID communityId;
    private String businessDomain;
    private Instant occurredAt;
    private String actorType;
    private UUID actorId;
    private String actorName;
    private UUID subjectActorId;
    private String action;
    private String riskLevel;
    private String objectType;
    private UUID objectId;
    private String fromState;
    private String toState;
    private String result;
    private String reason;
    private String correlationId;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String context;  // JSONB stored as String
    @TableField("event_hash")
    private String eventHash;
    private Instant createdAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getCommunityId() { return communityId; }
    public void setCommunityId(UUID communityId) { this.communityId = communityId; }
    public String getBusinessDomain() { return businessDomain; }
    public void setBusinessDomain(String businessDomain) { this.businessDomain = businessDomain; }
    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
    public String getActorType() { return actorType; }
    public void setActorType(String actorType) { this.actorType = actorType; }
    public UUID getActorId() { return actorId; }
    public void setActorId(UUID actorId) { this.actorId = actorId; }
    public String getActorName() { return actorName; }
    public void setActorName(String actorName) { this.actorName = actorName; }
    public UUID getSubjectActorId() { return subjectActorId; }
    public void setSubjectActorId(UUID subjectActorId) { this.subjectActorId = subjectActorId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getRiskLevel() { return riskLevel; }
    public void setRiskLevel(String riskLevel) { this.riskLevel = riskLevel; }
    public String getObjectType() { return objectType; }
    public void setObjectType(String objectType) { this.objectType = objectType; }
    public UUID getObjectId() { return objectId; }
    public void setObjectId(UUID objectId) { this.objectId = objectId; }
    public String getFromState() { return fromState; }
    public void setFromState(String fromState) { this.fromState = fromState; }
    public String getToState() { return toState; }
    public void setToState(String toState) { this.toState = toState; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String correlationId) { this.correlationId = correlationId; }
    public String getContext() { return context; }
    public void setContext(String context) { this.context = context; }
    public String getEventHash() { return eventHash; }
    public void setEventHash(String eventHash) { this.eventHash = eventHash; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
