package com.propertyagent.server.operations.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 失败任务来源处理器 SPI（M8-3a 来源 SPI 冻结）。
 *
 * <p>由 agentbridge（AGENT_RUN）和 workflow（WORKFLOW_TASK）分别实现。
 * operations 只依赖此接口，不直查来源表。
 * 通过 Spring 注入 {@code List<FailedTaskSourceHandler>} 按 sourceType 路由。</p>
 */
public interface FailedTaskSourceHandler {

    /**
     * 此处理器支持的来源类型。
     */
    FailedTaskSourceType sourceType();

    /**
     * 查询来源对象快照（脱敏）。
     *
     * @param tenantId    租户 ID
     * @param communityId 小区 ID
     * @param sourceId    来源对象 ID
     * @return 来源快照（不存在返回 empty）
     */
    Optional<SourceSnapshot> findSource(UUID tenantId, UUID communityId, UUID sourceId);

    /**
     * 提交重试（创建新任务，不复活旧任务）。
     *
     * @param command 重试命令
     * @return 重试提交结果
     */
    RetrySubmission submitRetry(FailedTaskRetryCommand command);
}
