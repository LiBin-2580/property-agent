package com.propertyagent.server.agentbridge;

import com.propertyagent.server.agentbridge.application.AuditTarget;
import com.propertyagent.server.agentbridge.application.ControlGate;
import com.propertyagent.server.agentbridge.application.IdempotentCommand;
import com.propertyagent.server.agentbridge.application.ToolAuditLogger;
import com.propertyagent.server.agentbridge.application.ToolContext;
import com.propertyagent.server.agentbridge.application.ToolPipeline;
import com.propertyagent.server.agentbridge.application.ToolWhitelist;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolPipelineTest {

    private final ToolWhitelist toolWhitelist = mock(ToolWhitelist.class);
    private final Validator validator = mock(Validator.class);
    private final ControlGate controlGate = mock(ControlGate.class);
    private final IdempotentCommand idempotentCommand = mock(IdempotentCommand.class);
    private final ToolAuditLogger toolAuditLogger = mock(ToolAuditLogger.class);
    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final AuditEventService auditEventService = mock(AuditEventService.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);

    private ToolPipeline pipeline;
    private ToolContext context;
    private AuditTarget target;

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
        when(toolWhitelist.get("knowledge-search")).thenReturn(Optional.of(
                new ToolWhitelist.ToolSpec("knowledge-search", "L1", false, Set.of())));
        when(validator.validate(any())).thenReturn(Collections.emptySet());
        when(jdbcTemplate.queryForObject(anyString(), eq(String.class), any())).thenReturn("ok");

        pipeline = new ToolPipeline(toolWhitelist, validator, controlGate, idempotentCommand,
                toolAuditLogger, jdbcTemplate, auditEventService, eventPublisher);
        context = new ToolContext(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "CUSTOMER_SERVICE", "test-correlation");
        target = new AuditTarget("knowledge_article", UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void auditFailure_preservesOriginalBusinessException() {
        BusinessException original = new BusinessException(
                "STATE_CONFLICT", HttpStatus.CONFLICT, "业务异常");
        RuntimeException auditFailure = new RuntimeException("audit unavailable");
        when(auditEventService.appendIsolated(any())).thenThrow(auditFailure);

        BusinessException thrown = assertThrows(BusinessException.class, () ->
                pipeline.run(context, "knowledge-search", new Object(), target,
                        () -> { throw original; }));

        assertSame(original, thrown);
        assertEquals("STATE_CONFLICT", thrown.getCode());
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(auditFailure, thrown.getSuppressed()[0]);
    }

    @Test
    void auditFailure_preservesOriginalSystemException() {
        RuntimeException original = new RuntimeException("system failure");
        RuntimeException auditFailure = new RuntimeException("audit unavailable");
        when(auditEventService.appendIsolated(any())).thenThrow(auditFailure);

        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                pipeline.run(context, "knowledge-search", new Object(), target,
                        () -> { throw original; }));

        assertSame(original, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(auditFailure, thrown.getSuppressed()[0]);
    }
}
