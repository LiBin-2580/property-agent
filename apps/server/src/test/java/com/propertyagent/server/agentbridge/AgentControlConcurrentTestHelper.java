package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.AgentControlManagementService;
import com.propertyagent.server.agentbridge.application.AgentControlPauseIdempotencyService;
import com.propertyagent.server.agentbridge.repository.AgentIdempotencyMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * 测试辅助 Bean：为并发幂等测试提供 @Transactional 代理。
 *
 * <p>单独 @Component 以保证 @Transactional AOP 生效（避免 self-invocation 问题）。</p>
 */
@Component
public class AgentControlConcurrentTestHelper {

    private final AgentControlPauseIdempotencyService pauseIdempotencyService;
    private final AgentIdempotencyMapper idempotencyMapper;

    public AgentControlConcurrentTestHelper(
            AgentControlPauseIdempotencyService pauseIdempotencyService,
            AgentIdempotencyMapper idempotencyMapper) {
        this.pauseIdempotencyService = pauseIdempotencyService;
        this.idempotencyMapper = idempotencyMapper;
    }

    /**
     * 在 @Transactional 内执行幂等 pause（单线程场景）。
     */
    @Transactional
    public AgentControlManagementService.AgentControlResponse executeInTransaction(
            UUID tenantId, String rawKey, String requestHash,
            java.util.function.Supplier<AgentControlManagementService.AgentControlResponse> action) {
        return pauseIdempotencyService.execute(tenantId, rawKey, requestHash, action);
    }

    /**
     * Phase 1: 原子 claim 并提交（RUNNING 记录对其他事务可见）。
     *
     * @return 1=claim 成功，0=未过期记录已存在
     */
    @Transactional
    public int claimAndCommit(UUID tenantId, String storageKey, String requestHash) {
        return idempotencyMapper.atomicClaim(tenantId.toString(), storageKey, requestHash);
    }

    /**
     * Phase 2: 执行 supplier 并完成（COMMITTED 记录对其他事务可见）。
     *
     * <p>注意：complete 使用 requestHash 限定，确保只更新自己 claim 的记录。</p>
     */
    @Transactional
    public AgentControlManagementService.AgentControlResponse executeSupplierAndComplete(
            UUID tenantId, String storageKey, String requestHash,
            java.util.function.Supplier<AgentControlManagementService.AgentControlResponse> action) {
        try {
            AgentControlManagementService.AgentControlResponse result = action.get();
            String json = new tools.jackson.databind.ObjectMapper().writeValueAsString(result);
            int completed = idempotencyMapper.complete(tenantId.toString(), storageKey, requestHash, json);
            if (completed != 1) {
                throw new IllegalStateException("complete affected " + completed + " rows, expected 1");
            }
            return result;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("executeSupplierAndComplete failed", e);
        }
    }
}
