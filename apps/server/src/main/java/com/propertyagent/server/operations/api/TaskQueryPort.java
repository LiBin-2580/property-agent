package com.propertyagent.server.operations.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 统一任务查询端口 SPI（M8-4c）。
 *
 * <p>由 workflow（WorkflowTask）、agentbridge（AgentRun）、importjob（ImportBatch）分别实现。
 * operations 通过此接口查询任务详情，不直查来源表。
 * 来源返回脱敏快照，不暴露完整 payload/Prompt/密钥。</p>
 */
public interface TaskQueryPort {

    /**
     * 此端口支持的来源类型。
     */
    String sourceType();

    /**
     * 按任务 ID 查询脱敏快照。
     *
     * @param tenantId    租户 ID
     * @param communityId 小区 ID
     * @param taskId      任务 ID
     * @return 脱敏快照（不存在或不匹配返回 empty）
     */
    Optional<TaskSnapshot> findById(UUID tenantId, UUID communityId, UUID taskId);
}
