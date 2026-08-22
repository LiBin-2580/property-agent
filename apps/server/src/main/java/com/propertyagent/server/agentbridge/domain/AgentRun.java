package com.propertyagent.server.agentbridge.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import com.propertyagent.server.shared.JsonbStringTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.time.Instant;
import java.util.UUID;

/**
 * Agent Run 登记载体（Outbox 模式，System Design §10.1）。
 *
 * <p>状态机 AgentRunStatus：QUEUED → RUNNING → WAITING_APPROVAL/WAITING_HUMAN → SUCCEEDED/FAILED/CANCELLED；
 * agent_run_id 为稳定幂等标识（UUID，重复提交返回同一 Run）；
 * registration_key 为业务去重键（conversation:{id}:message:{id}，数据库兜底防重放）；
 * version 乐观锁（System Design §8.1）。</p>
 */
@TableName("agent_run")
public class AgentRun {

    // ==================== 状态常量（契约 AgentRunState） ====================
    public static final String STATUS_QUEUED = "QUEUED";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_WAITING_APPROVAL = "WAITING_APPROVAL";
    public static final String STATUS_WAITING_HUMAN = "WAITING_HUMAN";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    // ==================== Agent 类型常量（契约 AgentRunCreateRequest.agentType） ====================
    public static final String TYPE_CUSTOMER_SERVICE = "CUSTOMER_SERVICE";
    public static final String TYPE_WORK_ORDER = "WORK_ORDER";
    public static final String TYPE_COLLECTION = "COLLECTION";
    public static final String TYPE_ORCHESTRATOR = "ORCHESTRATOR";

    // ==================== 字段 ====================

    @TableId(type = IdType.INPUT)
    private UUID id;

    private UUID tenantId;

    private UUID communityId;

    /** 稳定幂等标识（重复提交返回同一 Run）。 */
    private UUID agentRunId;

    /** CUSTOMER_SERVICE/WORK_ORDER/COLLECTION/ORCHESTRATOR。 */
    private String agentType;

    /** QUEUED/RUNNING/WAITING_APPROVAL/WAITING_HUMAN/SUCCEEDED/FAILED/CANCELLED。 */
    private String status;

    /** 载荷版本（如 "agent-run-v1"）。 */
    private String payloadVersion;

    /** 载荷内容（JSON 字符串，conversationId/messageId 等）。 */
    @TableField(typeHandler = JsonbStringTypeHandler.class, jdbcType = JdbcType.OTHER)
    private String payload;

    /** 业务去重键（conversation:{id}:message:{id}）。 */
    private String registrationKey;

    /** 关联 ID（可空）。 */
    private String correlationId;

    /** 投递尝试次数（M4-1b Dispatcher 用）。 */
    private Integer attempts;

    /** Dispatcher 租约（M4-1b 用）。 */
    private Instant leaseUntil;

    /** 最后错误信息。 */
    private String lastError;

    @Version
    private Long version;

    private Instant createdAt;

    private Instant updatedAt;

    // ==================== Getter/Setter ====================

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

    public UUID getAgentRunId() {
        return agentRunId;
    }

    public void setAgentRunId(UUID agentRunId) {
        this.agentRunId = agentRunId;
    }

    public String getAgentType() {
        return agentType;
    }

    public void setAgentType(String agentType) {
        this.agentType = agentType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getPayloadVersion() {
        return payloadVersion;
    }

    public void setPayloadVersion(String payloadVersion) {
        this.payloadVersion = payloadVersion;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getRegistrationKey() {
        return registrationKey;
    }

    public void setRegistrationKey(String registrationKey) {
        this.registrationKey = registrationKey;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public void setAttempts(Integer attempts) {
        this.attempts = attempts;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public void setLeaseUntil(Instant leaseUntil) {
        this.leaseUntil = leaseUntil;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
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
