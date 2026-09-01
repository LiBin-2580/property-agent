package com.propertyagent.server.operations.api;

import java.util.UUID;

/**
 * 失败任务登记服务接口（@NamedInterface，供 Dispatcher 业务错误路径调用）。
 *
 * <p>M8-1 Review follow-up round 3：接受可信 businessDomain，
 * 禁止通过 taskType 字符串猜测。无默认 OPERATIONS 兼容重载。</p>
 */
public interface FailedTaskService {

    /**
     * 登记失败任务（幂等：已存在直接返回已有记录 ID）。
     *
     * @param tenantId         租户 ID
     * @param communityId      小区 ID
     * @param taskId           关联 agent_run.agent_run_id
     * @param taskType         任务类型（agent_run）
     * @param attempts         尝试次数
     * @param maxAttempts      最大尝试次数
     * @param retryable        是否可重试
     * @param lastErrorCode    最后错误码
     * @param lastErrorMessage 最后错误信息
     * @param correlationId    关联 ID
     * @param businessDomain   可信业务域（由调用方传入）
     * @return 失败任务记录 ID
     */
    UUID register(UUID tenantId, UUID communityId, UUID taskId, String taskType,
                  int attempts, int maxAttempts, boolean retryable,
                  String lastErrorCode, String lastErrorMessage, String correlationId,
                  String businessDomain);
}
