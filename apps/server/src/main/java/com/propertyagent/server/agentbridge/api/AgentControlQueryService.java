package com.propertyagent.server.agentbridge.api;

import java.util.UUID;

/**
 * AgentControl 只读查询服务（@NamedInterface，供 ControlGate 调用）。
 *
 * <p>检查指定范围是否存在 PAUSED 记录（P006-M4-3）。</p>
 */
public interface AgentControlQueryService {

    /**
     * 检查指定范围是否处于暂停状态。
     *
     * @param scopeType 范围类型
     * @param scopeId   范围 ID
     * @return 存在 PAUSED 记录返回 true
     */
    boolean isPaused(ScopeType scopeType, UUID scopeId);
}
