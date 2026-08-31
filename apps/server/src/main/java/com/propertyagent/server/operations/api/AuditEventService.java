package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 审计事件写入服务（@NamedInterface，供业务模块发布脱敏事件）。
 *
 * <p>只追加，无 update/delete。写入失败不得产生"业务成功但关键审计缺失"的不可识别状态。
 * 安全与财务关键操作应使用同事务 BEFORE_COMMIT；展示投影可 AFTER_COMMIT 重试。</p>
 */
public interface AuditEventService {

    // BusinessDomain 常量
    String DOMAIN_IDENTITY = "IDENTITY";
    String DOMAIN_PROPERTY = "PROPERTY";
    String DOMAIN_CUSTOMER_SERVICE = "CUSTOMER_SERVICE";
    String DOMAIN_WORK_ORDER = "WORK_ORDER";
    String DOMAIN_BILLING = "BILLING";
    String DOMAIN_COLLECTION = "COLLECTION";
    String DOMAIN_APPROVAL = "APPROVAL";
    String DOMAIN_AGENT = "AGENT";
    String DOMAIN_OPERATIONS = "OPERATIONS";
    String DOMAIN_SECURITY = "SECURITY";

    // ActorType 常量
    String ACTOR_STAFF = "STAFF";
    String ACTOR_OWNER = "OWNER";
    String ACTOR_AGENT = "AGENT";
    String ACTOR_SYSTEM = "SYSTEM";
    String ACTOR_WORKER = "WORKER";

    // Result 常量
    String RESULT_SUCCESS = "SUCCESS";
    String RESULT_FAILURE = "FAILURE";
    String RESULT_REJECTED = "REJECTED";

    /**
     * 追加审计事件。
     *
     * @param tenantId       租户 ID
     * @param communityId    小区 ID
     * @param businessDomain 业务域（IDENTITY/PROPERTY/CUSTOMER_SERVICE/WORK_ORDER/BILLING/COLLECTION/APPROVAL/AGENT/OPERATIONS/SECURITY）
     * @param occurredAt     发生时间
     * @param actorType      操作者类型（STAFF/OWNER/AGENT/SYSTEM/WORKER）
     * @param actorId        操作者 ID（SYSTEM/WORKER 可为 null）
     * @param actorName      操作者名称
     * @param subjectActorId 被操作者 ID（可为 null）
     * @param action         动作标识
     * @param riskLevel      风险等级（L1/L2/L3，可为 null）
     * @param objectType     目标对象类型
     * @param objectId       目标对象 ID
     * @param fromState      来源状态（可为 null）
     * @param toState        目标状态（可为 null）
     * @param result         结果（SUCCESS/FAILURE/REJECTED）
     * @param reason         原因（可为 null）
     * @param correlationId  关联 ID（可为 null）
     * @param context        脱敏上下文 JSON（可为 null，禁止消息全文/附件/凭据/Prompt）
     * @return 审计事件 ID
     */
    UUID append(UUID tenantId, UUID communityId, String businessDomain,
                Instant occurredAt, String actorType, UUID actorId, String actorName,
                UUID subjectActorId, String action, String riskLevel,
                String objectType, UUID objectId,
                String fromState, String toState, String result,
                String reason, String correlationId, String context);
}
