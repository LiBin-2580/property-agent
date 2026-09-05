package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.agentbridge.application.AgentControlPauseIdempotencyService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 测试辅助 Bean：为并发幂等测试提供 @Transactional 事务包装。
 *
 * <p>仅调用生产服务 AgentControlPauseIdempotencyService.execute()，
 * 不重新实现 claim/complete 状态机。</p>
 */
@Component
public class AgentControlConcurrentTestHelper {

    private final AgentControlPauseIdempotencyService pauseIdempotencyService;

    public AgentControlConcurrentTestHelper(AgentControlPauseIdempotencyService pauseIdempotencyService) {
        this.pauseIdempotencyService = pauseIdempotencyService;
    }

    /**
     * 在独立 @Transactional 中调用生产幂等服务。
     * TenantSqlInterceptor 在事务内注入 RLS GUCs。
     */
    @Transactional
    public AgentControlManagementService.AgentControlResponse executeInTransaction(
            UUID tenantId, String rawKey, String requestHash,
            java.util.function.Supplier<AgentControlManagementService.AgentControlResponse> action) {
        return pauseIdempotencyService.execute(tenantId, rawKey, requestHash, action);
    }
}
