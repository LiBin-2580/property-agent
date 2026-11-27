package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.UUID;

/**
 * 审计事件写入服务（@NamedInterface，供业务模块发布脱敏事件）。
 *
 * <p>只追加，无 update/delete。写入失败不得产生"业务成功但关键审计缺失"的不可识别状态。
 * 安全与财务关键操作应使用同事务 BEFORE_COMMIT；展示投影可 AFTER_COMMIT 重试。</p>
 *
 * <p>M8-1 Review follow-up：使用类型安全 {@link OperationsEvent} 替代 18 位置参数。</p>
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
     * 追加审计事件（加入当前业务事务）。
     *
     * <p>用于成功业务状态和关键同事务审计。
     * 事件通过 {@link OperationsEvent} 类型安全传入。</p>
     *
     * @param event 审计事件
     * @return 审计事件 ID
     */
    UUID append(OperationsEvent event);

    /**
     * 以独立事务追加审计事件（REQUIRES_NEW）。
     *
     * <p>用于 LOGIN_FAILED 等外层即将抛异常回滚的拒绝路径。
     * 必须真正通过 Spring Proxy 执行 REQUIRES_NEW，禁止同类 self invocation。</p>
     *
     * @param event 审计事件
     * @return 审计事件 ID
     */
    UUID appendIsolated(OperationsEvent event);

    /**
     * 统计当前可信双域内自 {@code since} 起指定 {@code action} 的审计记录数（只读）。
     *
     * <p>供无 Redis 限流（ADR-005，如 P018 Phase 2 检索调试沙盒）按双域口径查询近期调用频次。</p>
     */
    default long countRecentByAction(UUID tenantId, UUID communityId, String action, Instant since) {
        return 0L;
    }
}
