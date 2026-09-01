package com.propertyagent.server.operations;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 测试辅助 Bean：提供事务回滚场景的代理方法。
 *
 * <p>单独 @Component 以保证 @Transactional AOP 生效（避免 self-invocation 问题）。</p>
 */
@Component
public class AuditTestTransactionHelper {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final AuditEventService auditEventService;

    public AuditTestTransactionHelper(AuditEventService auditEventService) {
        this.auditEventService = auditEventService;
    }

    @Transactional
    public void doInRollbackingTransaction(UUID eventId) {
        ensureContext();
        auditEventService.append(new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT,
                UUID.randomUUID(), "agent", null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null));
        throw new RuntimeException("模拟事务回滚");
    }

    @Transactional
    public void doAppendIsolatedInRollbackingTransaction(UUID eventId) {
        ensureContext();
        auditEventService.appendIsolated(new OperationsEvent(
                eventId, TENANT_A, COMMUNITY_A, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF,
                null, "test-user",
                UUID.nameUUIDFromBytes("unknown:test-user".getBytes(StandardCharsets.UTF_8)),
                "LOGIN_FAILED", null,
                "internal_account", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_FAILURE,
                "账号或密码错误", null, null));
        throw new RuntimeException("模拟外层事务回滚");
    }

    private void ensureContext() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            var token = new UsernamePasswordAuthenticationToken("test-user", null, List.of());
            token.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
            SecurityContextHolder.getContext().setAuthentication(token);
        }
    }
}
