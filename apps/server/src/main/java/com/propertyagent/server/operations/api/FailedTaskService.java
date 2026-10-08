package com.propertyagent.server.operations.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 失败任务登记服务接口（@NamedInterface，供 Dispatcher 业务错误路径调用）。
 *
 * <p>接受可信 businessDomain 和 sourceType，禁止猜测。
 * 注册使用 INSERT ON CONFLICT（不 check-first）。</p>
 */
public interface FailedTaskService {

    /**
     * 登记失败任务（幂等：ON CONFLICT DO NOTHING + SELECT）。
     *
     * @param tenantId         租户 ID
     * @param communityId      小区 ID
     * @param sourceType       来源类型（AGENT_RUN / WORKFLOW_TASK）
     * @param sourceId         来源对象 ID
     * @param taskType         任务类型
     * @param attempts         尝试次数
     * @param maxAttempts      最大尝试次数
     * @param retryable        是否可重试
     * @param lastErrorCode    最后错误码
     * @param lastErrorMessage 最后错误信息
     * @param correlationId    关联 ID
     * @param businessDomain   可信业务域（由调用方传入）
     * @return 失败任务记录 ID
     */
    default UUID register(UUID tenantId, UUID communityId,
                  String sourceType, UUID sourceId,
                  String taskType,
                  int attempts, int maxAttempts, boolean retryable,
                  String lastErrorCode, String lastErrorMessage, String correlationId,
                  String businessDomain) {
        return register(tenantId, communityId, sourceType, sourceId, taskType,
                attempts, maxAttempts, retryable, lastErrorCode, lastErrorMessage,
                correlationId, businessDomain, 0);
    }

    UUID register(UUID tenantId, UUID communityId,
                  String sourceType, UUID sourceId,
                  String taskType,
                  int attempts, int maxAttempts, boolean retryable,
                  String lastErrorCode, String lastErrorMessage, String correlationId,
                  String businessDomain, int manualRetryLimit);

    /**
     * 按 retryTaskId 查找 RETRY_SUBMITTED 状态的失败任务。
     * 用于 Dispatcher 在重试任务到达终态时回写结果。
     *
     * @param retryTaskId 重试任务 ID
     * @return 失败任务引用（含 failedTaskId/tenantId/communityId），不存在返回 empty
     */
    Optional<FailedTaskRef> findSubmittedByRetryTaskId(UUID retryTaskId);

    /**
     * 失败任务引用（轻量，仅用于回写路由）。
     */
    record FailedTaskRef(UUID failedTaskId, UUID tenantId, UUID communityId) {}
}
