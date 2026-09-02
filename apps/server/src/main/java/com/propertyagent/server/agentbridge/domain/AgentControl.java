package com.propertyagent.server.agentbridge.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;
import java.util.UUID;

/**
 * Agent/业主/对话/催缴的暂停/接管控制（ENTITY-AGT-002，契约 AgentControlScope/AgentControlState）。
 *
 * <p>scope_type：AGENT/OWNER/CONVERSATION/COLLECTION。
 * state：ACTIVE/PAUSED。
 * 部分唯一索引 uq_agent_control_paused 防重复暂停。</p>
 */
@TableName("agent_control")
public class AgentControl {

    public static final String STATE_ACTIVE = "ACTIVE";
    public static final String STATE_PAUSED = "PAUSED";

    public static final String SCOPE_AGENT = "AGENT";
    public static final String SCOPE_OWNER = "OWNER";
    public static final String SCOPE_CONVERSATION = "CONVERSATION";
    public static final String SCOPE_COLLECTION = "COLLECTION";

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;
    private UUID communityId;
    private String scopeType;
    private UUID scopeId;
    private String state;
    private String reason;
    private UUID operatedBy;
    private Instant operatedAt;

    @Version
    private Long version;

    private String businessKey;
    private Instant createdAt;
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getTenantId() { return tenantId; }
    public void setTenantId(UUID tenantId) { this.tenantId = tenantId; }
    public UUID getCommunityId() { return communityId; }
    public void setCommunityId(UUID communityId) { this.communityId = communityId; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String scopeType) { this.scopeType = scopeType; }
    public UUID getScopeId() { return scopeId; }
    public void setScopeId(UUID scopeId) { this.scopeId = scopeId; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public UUID getOperatedBy() { return operatedBy; }
    public void setOperatedBy(UUID operatedBy) { this.operatedBy = operatedBy; }
    public Instant getOperatedAt() { return operatedAt; }
    public void setOperatedAt(Instant operatedAt) { this.operatedAt = operatedAt; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public String getBusinessKey() { return businessKey; }
    public void setBusinessKey(String businessKey) { this.businessKey = businessKey; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
