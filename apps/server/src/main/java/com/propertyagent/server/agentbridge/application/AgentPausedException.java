package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * Agent scope 暂停门禁异常。
 *
 * <p>对外继续使用既有 {@code STATE_CONFLICT} 契约；ToolPipeline 通过异常类型
 * 识别稳定审计原因 {@code AGENT_PAUSED}，并为指定工具返回 NEEDS_HUMAN。</p>
 */
final class AgentPausedException extends BusinessException {

    AgentPausedException() {
        super("STATE_CONFLICT", HttpStatus.CONFLICT, "Agent 已暂停，写操作被拒绝");
    }
}
