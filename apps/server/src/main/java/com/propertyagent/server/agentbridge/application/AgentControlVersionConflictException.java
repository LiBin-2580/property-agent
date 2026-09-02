package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * VERSION_CONFLICT 异常，携带最新 AgentControlResponse。
 *
 * <p>通过异常处理器返回 ProblemDetails code=VERSION_CONFLICT + current 快照。</p>
 */
public class AgentControlVersionConflictException extends BusinessException {

    private final AgentControlManagementService.AgentControlResponse current;

    public AgentControlVersionConflictException(AgentControlManagementService.AgentControlResponse current) {
        super("VERSION_CONFLICT", HttpStatus.CONFLICT,
                current != null ? "版本冲突，当前版本=" + current.version() : "版本冲突");
        this.current = current;
    }

    public AgentControlManagementService.AgentControlResponse getCurrent() {
        return current;
    }
}
