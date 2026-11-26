package com.propertyagent.server.agentbridge.queryloop;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.propertyagent.server.agentbridge.toolapi.StaffFinanceToolController;
import com.propertyagent.server.approval.api.StaffApprovalQueryPort;
import com.propertyagent.server.billing.api.StaffBillingQueryPort;
import com.propertyagent.server.billing.api.StaffLoopBillingQuery;
import com.propertyagent.server.collection.api.StaffCollectionTaskQuery;
import com.propertyagent.server.customerservice.api.StaffConversationStatsPort;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.operations.api.StaffAuditExceptionQueryPort;
import com.propertyagent.server.operations.api.StaffAuditQueryPort;
import com.propertyagent.server.operations.api.StaffDashboardQueryPort;
import com.propertyagent.server.workorder.api.StaffWorkOrderQueryPort;
import com.propertyagent.server.shared.BusinessException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Spec §9.11 Golden 对照测试：
 * 验证同账号、同筛选条件下，模型工具与公共读端口产生严格等价的可观察结果集，
 * 且工具返回严格限制在白名单子集，排除敏感身份与对象标识。
 */
class StaffToolEquivalenceGoldenTest {

    final UUID turnId = UUID.randomUUID();
    final UUID tenantId = UUID.randomUUID();
    final UUID communityId = UUID.randomUUID();
    final UUID adminActor = UUID.randomUUID();
    final UUID financeActor = UUID.randomUUID();

    final LoopToolAuthority authority = mock(LoopToolAuthority.class);
    final StaffAuditQueryPort auditPort = mock(StaffAuditQueryPort.class);
    final StaffApprovalQueryPort approvalPort = mock(StaffApprovalQueryPort.class);
    final StaffAuditExceptionQueryPort auditExceptionPort = mock(StaffAuditExceptionQueryPort.class);
    final StaffBillingQueryPort billingDetailPort = mock(StaffBillingQueryPort.class);
    final StaffDashboardQueryPort dashboardPort = mock(StaffDashboardQueryPort.class);
    final KnowledgeSearchService knowledgeService = mock(KnowledgeSearchService.class);
    final StaffWorkOrderQueryPort workOrderPort = mock(StaffWorkOrderQueryPort.class);
    final StaffConversationStatsPort conversationPort = mock(StaffConversationStatsPort.class);
    final StaffLoopBillingQuery billing = mock(StaffLoopBillingQuery.class);
    final StaffCollectionTaskQuery tasks = mock(StaffCollectionTaskQuery.class);
    final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    final JdbcTemplate db = mock(JdbcTemplate.class);
    final LocalDate fixed = LocalDate.of(2026, 4, 20);

    StaffFinanceToolController controller;

    @BeforeEach
    void setUp() {
        when(manager.getTransaction(any())).thenAnswer(i -> new SimpleTransactionStatus());

        var adminGrant = new LoopToolAuthority.Grant("ROLE-001", fixed, null, null);
        var financeGrant = new LoopToolAuthority.Grant("ROLE-003", fixed, null, null);

        when(authority.authorize(turnId, tenantId, communityId, adminActor)).thenReturn(adminGrant);
        when(authority.recheck(turnId, tenantId, communityId, adminActor)).thenReturn(adminGrant);

        when(authority.authorize(turnId, tenantId, communityId, financeActor)).thenReturn(financeGrant);
        when(authority.recheck(turnId, tenantId, communityId, financeActor)).thenReturn(financeGrant);

        controller = new StaffFinanceToolController(
                authority,
                new StaffToolCatalog(""),
                billing,
                tasks,
                auditPort,
                approvalPort,
                auditExceptionPort,
                billingDetailPort,
                dashboardPort,
                knowledgeService,
                workOrderPort,
                conversationPort,
                manager,
                db,
                UUID.randomUUID().toString(),
                "");
    }

    private String body(UUID actor, String argsJson) {
        return "{\"turnId\":\""
                + turnId
                + "\",\"tenantId\":\""
                + tenantId
                + "\",\"communityId\":\""
                + communityId
                + "\",\"actorId\":\""
                + actor
                + "\",\"stepNo\":1,\"arguments\":"
                + argsJson
                + "}";
    }

    @Test
    void auditToolMatchesPageServiceTotalAndExcludesSensitiveIdentifiers() {
        var now = Instant.parse("2026-11-24T00:00:00Z");
        var auditItem = new StaffAuditQueryPort.Item(
                now.minusSeconds(3600),
                "CUSTOMER_SERVICE",
                "CREATE_TICKET",
                "SUCCESS");

        // 端口读服务返回
        var pageResult = new StaffAuditQueryPort.Result(1L, List.of(auditItem));
        when(auditPort.queryAuditForTool(
                eq(Set.of("ROLE-001")), eq(adminActor), eq("CUSTOMER_SERVICE"), eq("SUCCESS"),
                any(Instant.class), any(Instant.class), eq(0L), eq(20)))
                .thenReturn(pageResult);

        // 工具调用
        var reply = controller.read(
                StaffToolCatalog.AUDIT,
                "agent-runtime",
                body(adminActor, "{\"businessDomain\":\"CUSTOMER_SERVICE\",\"result\":\"SUCCESS\"}"));

        assertNotNull(reply.getBody());
        assertEquals(1, reply.getBody().rows());

        @SuppressWarnings("unchecked")
        var data = (Map<String, Object>) reply.getBody().data();
        assertEquals(1L, data.get("total"));

        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) data.get("items");
        assertEquals(1, items.size());

        var toolFirst = items.get(0);
        // 白名单验证：仅允许 occurredAt, businessDomain, action, result
        assertEquals(Set.of("occurredAt", "businessDomain", "action", "result"), toolFirst.keySet());
        assertEquals("CUSTOMER_SERVICE", toolFirst.get("businessDomain"));
        assertEquals("CREATE_TICKET", toolFirst.get("action"));
        assertEquals("SUCCESS", toolFirst.get("result"));

        // 绝不外发敏感标识
        assertFalse(toolFirst.containsKey("actorName"));
        assertFalse(toolFirst.containsKey("actorId"));
        assertFalse(toolFirst.containsKey("subjectActorId"));
        assertFalse(toolFirst.containsKey("objectId"));
        assertFalse(toolFirst.containsKey("objectType"));
        assertFalse(toolFirst.containsKey("id"));
        assertFalse(toolFirst.containsKey("payload"));
    }

    @Test
    void approvalToolMatchesPageServiceScopeAndExcludesTargetDetails() {
        var approvalId = UUID.randomUUID();
        var now = Instant.parse("2026-11-23T12:00:00Z");
        var approvalItem = new StaffApprovalQueryPort.Item(
                approvalId,
                "COLLECTION_LETTER_SEND",
                "PENDING",
                "L2",
                now);

        // 页面服务返回（ROLE-003 可见范围）
        var pageResult = new StaffApprovalQueryPort.Result(1L, List.of(approvalItem));
        when(approvalPort.queryApprovalsForTool(
                isNull(), eq("pending"), isNull(), isNull(), eq(0L), eq(20),
                eq(Set.of("ROLE-003")), eq(financeActor)))
                .thenReturn(pageResult);

        // 工具调用（ROLE-003 view=pending）
        var reply = controller.read(
                StaffToolCatalog.APPROVAL,
                "agent-runtime",
                body(financeActor, "{\"view\":\"pending\"}"));

        assertNotNull(reply.getBody());
        assertEquals(1, reply.getBody().rows());

        @SuppressWarnings("unchecked")
        var data = (Map<String, Object>) reply.getBody().data();
        assertEquals(1L, data.get("total"));

        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) data.get("items");
        assertEquals(1, items.size());

        var toolFirst = items.get(0);
        // 白名单验证：仅允许 approvalRequestId, actionType, status, riskLevel, createdAt
        assertEquals(
                Set.of("approvalRequestId", "actionType", "status", "riskLevel", "createdAt"),
                toolFirst.keySet());
        assertEquals(approvalId, toolFirst.get("approvalRequestId"));
        assertEquals("COLLECTION_LETTER_SEND", toolFirst.get("actionType"));
        assertEquals("PENDING", toolFirst.get("status"));
        assertEquals("L2", toolFirst.get("riskLevel"));

        // 绝不外发审批目标摘要、申请人或原因
        assertFalse(toolFirst.containsKey("targetSummary"));
        assertFalse(toolFirst.containsKey("targetId"));
        assertFalse(toolFirst.containsKey("requesterId"));
        assertFalse(toolFirst.containsKey("reason"));
    }

    @Test
    void nonAdminCannotQueryAuditToolAndSecurityDomainIsHardRejected() {
        // ROLE-003 请求 audit 工具直接报 TOOL_DENIED (403)
        var ex = assertThrows(BusinessException.class, () ->
                controller.read(
                        StaffToolCatalog.AUDIT,
                        "agent-runtime",
                        body(financeActor, "{}")));
        assertEquals(403, ex.getStatus().value());
        assertEquals("TOOL_DENIED", ex.getCode());

        // ROLE-001 请求 SECURITY 域直接报 UNPROCESSABLE_ENTITY (422)
        var secEx = assertThrows(BusinessException.class, () ->
                controller.read(
                        StaffToolCatalog.AUDIT,
                        "agent-runtime",
                        body(adminActor, "{\"businessDomain\":\"SECURITY\"}")));
        assertEquals(422, secEx.getStatus().value());
        assertEquals("INVALID_TOOL_ARGUMENT", secEx.getCode());
    }
}
