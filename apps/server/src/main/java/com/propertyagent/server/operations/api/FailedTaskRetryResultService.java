package com.propertyagent.server.operations.api;

import java.util.UUID;

/**
 * 失败任务重试结果回写端口（M8-3a SPI 冻结）。
 *
 * <p>由来源模块调用，通知 operations 重试最终结果。
 * 回写必须校验 failedTaskId + retryTaskId + 当前状态为 RETRY_SUBMITTED。
 * 重复或过期回调不得覆盖当前状态。</p>
 */
public interface FailedTaskRetryResultService {

    /**
     * 重试成功 → RECOVERED。
     *
     * @param tenantId     租户 ID
     * @param communityId  小区 ID
     * @param failedTaskId 失败任务 ID
     * @param retryTaskId  重试任务 ID
     */
    void recovered(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId);

    /**
     * 重试失败 → FAILED（回退）。
     *
     * @param tenantId       租户 ID
     * @param communityId    小区 ID
     * @param failedTaskId   失败任务 ID
     * @param retryTaskId    重试任务 ID
     * @param errorCode      错误码
     * @param errorMessage   错误信息
     */
    void failed(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId,
                String errorCode, String errorMessage);

    /**
     * 不可再次重试的终态失败 → FAILED（回退并强制 retryable=false）。
     */
    void failedNonRetryable(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId,
                            String errorCode, String errorMessage);
}
