package com.propertyagent.server.agentbridge.queryloop;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.propertyagent.server.agentbridge.financechat.FinanceChatService;
import com.propertyagent.server.agentbridge.toolapi.StaffFinanceToolController;
import com.propertyagent.server.approval.api.StaffApprovalQueryPort;
import com.propertyagent.server.billing.api.StaffBillingQueryPort;
import com.propertyagent.server.billing.api.StaffLoopBillingQuery;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.collection.api.StaffCollectionTaskQuery;
import com.propertyagent.server.customerservice.api.StaffConversationStatsPort;
import com.propertyagent.server.knowledge.api.KnowledgeSearchService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.operations.api.StaffAuditExceptionQueryPort;
import com.propertyagent.server.operations.api.StaffAuditQueryPort;
import com.propertyagent.server.operations.api.StaffDashboardQueryPort;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.workorder.api.StaffWorkOrderQueryPort;

import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.*;
import java.util.*;

class StaffFinanceToolControllerTest {
    final UUID turn = UUID.randomUUID(),
            tenant = UUID.randomUUID(),
            community = UUID.randomUUID(),
            actor = UUID.randomUUID();
    final LoopToolAuthority authority = mock(LoopToolAuthority.class);
    final StaffLoopBillingQuery billing = mock(StaffLoopBillingQuery.class);
    final StaffCollectionTaskQuery tasks = mock(StaffCollectionTaskQuery.class);
    final StaffAuditQueryPort auditEvents = mock(StaffAuditQueryPort.class);
    final StaffApprovalQueryPort approvals = mock(StaffApprovalQueryPort.class);
    final StaffAuditExceptionQueryPort auditExceptions = mock(StaffAuditExceptionQueryPort.class);
    final StaffBillingQueryPort billingDetails = mock(StaffBillingQueryPort.class);
    final StaffDashboardQueryPort dashboard = mock(StaffDashboardQueryPort.class);
    final KnowledgeSearchService knowledge = mock(KnowledgeSearchService.class);
    final StaffWorkOrderQueryPort workOrders = mock(StaffWorkOrderQueryPort.class);
    final StaffConversationStatsPort conversations = mock(StaffConversationStatsPort.class);
    final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    final LocalDate fixed = LocalDate.of(2026, 4, 20);
    final StaffFinanceToolController api =
            new StaffFinanceToolController(
                    authority,
                    new StaffToolCatalog(""),
                    billing,
                    tasks,
                    auditEvents,
                    approvals,
                    auditExceptions,
                    billingDetails,
                    dashboard,
                    knowledge,
                    workOrders,
                    conversations,
                    manager,
                    mock(JdbcTemplate.class),
                    UUID.randomUUID().toString(),
                    "");

    String envelope() {
        return "{\"turnId\":\""
                + turn
                + "\",\"tenantId\":\""
                + tenant
                + "\",\"communityId\":\""
                + community
                + "\",\"actorId\":\""
                + actor
                + "\"}";
    }

    String body(String args) {
        String s = envelope();
        return s.substring(0, s.length() - 1) + ",\"stepNo\":1,\"arguments\":" + args + "}";
    }

    @BeforeEach
    void setup() {
        when(manager.getTransaction(any())).thenAnswer(i -> new SimpleTransactionStatus());
        var grant = new LoopToolAuthority.Grant("ROLE-003", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(grant);
    }

    @Test
    void sendPermissionRequiresTheRuntimeAndFreshAuthority() {
        assertThrows(BusinessException.class, () -> api.maySend("java-api", envelope()));
        verifyNoInteractions(authority);
        assertEquals(Map.of("allowed", true), api.maySend("agent-runtime", envelope()).getBody());
        verify(authority).recheck(turn, tenant, community, actor);
        when(authority.recheck(turn, tenant, community, actor))
                .thenThrow(LoopToolAuthority.denied());
        assertThrows(BusinessException.class, () -> api.maySend("agent-runtime", envelope()));
        assertThrows(BusinessException.class, () -> api.maySend("agent-runtime", body("{}")));
        verifyNoInteractions(billing, tasks);
    }

    @Test
    void inheritedRetryCriteriaWinOverChangedModelArguments() {
        var original = new FinanceChatService.Filters("2026-03", "PROPERTY_FEE", fixed, 15);
        var grant = new LoopToolAuthority.Grant("ROLE-003", fixed.plusDays(10), original, original);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        var result = new StaffUnpaidQuery.Result(0, 0, "0.00", 0, "0.00", List.of(), Instant.now());
        when(billing.unpaid(YearMonth.of(2026, 3), fixed, 15))
                .thenReturn(new StaffLoopBillingQuery.Unpaid(result, List.of()));
        var reply =
                api.read(
                        StaffToolCatalog.UNPAID,
                        "agent-runtime",
                        body("{\"period\":\"2026-04\",\"minArrearsDays\":0}"));
        assertEquals(0, reply.getBody().rows());
        verify(authority).rememberUnpaid(turn, 1, original);
        verify(authority).recheck(turn, tenant, community, actor);
    }

    @Test
    void incompleteOrNonSyntheticSelectionsAreNeverRememberedAsAHistorySet() {
        var grant = new LoopToolAuthority.Grant("ROLE-003", fixed, null, null, true, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        var filters = new FinanceChatService.Filters("2026-03", "PROPERTY_FEE", fixed, null);
        for (var fixture :
                List.of(
                        List.<String>of(),
                        List.of("M01"),
                        List.of("M01", "M01"),
                        List.of("M01", "PRODUCTION-REFERENCE"),
                        List.of("M01", "M02"))) {
            long count = fixture.isEmpty() ? 0 : 2;
            var total =
                    new StaffUnpaidQuery.Result(
                            count, count, "0.00", 0, "0.00", fixture, Instant.now());
            var lines =
                    fixture.stream()
                            .map(
                                    n ->
                                            new StaffLoopBillingQuery.BillLine(
                                                    n, null, null, fixed, "0.00"))
                            .toList();
            when(billing.unpaid(YearMonth.of(2026, 3), fixed, null))
                    .thenReturn(new StaffLoopBillingQuery.Unpaid(total, lines));
            api.read(StaffToolCatalog.UNPAID, "agent-runtime", body("{\"period\":\"2026-03\"}"));
        }
        verify(authority, times(4)).rememberUnpaid(turn, 1, filters, null);
        verify(authority).rememberUnpaid(turn, 1, filters, List.of("M01", "M02"));
    }

    @Test
    void noReceiptDataReleasedOnMidReadRoleLoss() {
        when(billing.receipts(YearMonth.of(2026, 3)))
                .thenReturn(
                        new StaffLoopBillingQuery.Receipts(
                                "2026-03", "PAYMENT_DATE", "20", "0", "20", Instant.now()));
        when(authority.recheck(turn, tenant, community, actor))
                .thenThrow(LoopToolAuthority.denied());
        assertThrows(
                BusinessException.class,
                () ->
                        api.read(
                                StaffToolCatalog.RECEIPTS,
                                "agent-runtime",
                                body("{\"period\":\"2026-03\"}")));
        verify(billing).receipts(YearMonth.of(2026, 3));
    }

    @Test
    void invalidArgsOrRolerejectedBeforeReadingLedger() {
        assertThrows(
                BusinessException.class,
                () ->
                        api.read(
                                StaffToolCatalog.RECEIPTS,
                                "agent-runtime",
                                body("{\"period\":\"2026-03\",\"tenantId\":\"other\"}")));
        when(authority.authorize(turn, tenant, community, actor))
                .thenReturn(new LoopToolAuthority.Grant("ROLE-002", fixed, null, null));
        assertThrows(
                BusinessException.class,
                () ->
                        api.read(
                                StaffToolCatalog.UNPAID,
                                "agent-runtime",
                                body("{\"period\":\"2026-03\"}")));
        verifyNoInteractions(billing, tasks);
    }

    @Test
    void workOrderOverviewIsWhitelistedForRole002AndUsesOnlyToolRoles() {
        var union =
                new LoopToolAuthority.Grant(
                        "ROLE-003", fixed, null, null, false, null,
                        List.of("ROLE-003", "ROLE-002"));
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(union);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(union);
        var created = Instant.parse("2026-11-24T01:00:00Z");
        var item =
                new StaffWorkOrderQueryPort.Item(
                        "WO-1", "REPAIR", "PENDING_ASSIGNMENT", "NORMAL", false,
                        null, created, created, "UNASSIGNED");
        var result =
                new StaffWorkOrderQueryPort.Result(
                        1, 1, 0,
                        List.of(new StaffWorkOrderQueryPort.DailyCreated(LocalDate.of(2026, 4, 20), 1)),
                        List.of(item));
        when(workOrders.queryWorkOrderOverview(Set.of("ROLE-002"), actor, null, null))
                .thenReturn(result);
        @SuppressWarnings("unchecked")
        var data =
                (Map<String, Object>)
                        api.read(StaffToolCatalog.WORK_ORDER, "agent-runtime", body("{}"))
                                .getBody()
                                .data();
        assertEquals(Set.of("filters", "total", "overdueCount", "incompleteTimeFactCount",
                "dailyCreatedTrend", "items", "truncated"), data.keySet());
        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) data.get("items");
        assertEquals(Set.of("workOrderNo", "category", "status", "riskLevel", "cancelRequested",
                "expectedCompletionAt", "createdAt", "updatedAt", "assignmentState"),
                items.get(0).keySet());
        verify(workOrders).queryWorkOrderOverview(Set.of("ROLE-002"), actor, null, null);
    }

    @Test
    void conversationOverviewReturnsAggregatesOnlyForRole002() {
        var grant = new LoopToolAuthority.Grant("ROLE-002", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(grant);
        var stats =
                new StaffConversationStatsPort.Result(
                        LocalDate.of(2026, 4, 20), "Asia/Shanghai", 10, 3, 2, 5, 2, 12.5, 4,
                        Map.of("OWNER_WEB", 6L, "WECHAT", 4L));
        when(conversations.queryConversationOverview(Set.of("ROLE-002"), null, null, null))
                .thenReturn(stats);
        @SuppressWarnings("unchecked")
        var data =
                (Map<String, Object>)
                        api.read(StaffToolCatalog.CONVERSATION, "agent-runtime", body("{}"))
                                .getBody()
                                .data();
        assertEquals(Set.of("statDate", "timeZone", "totalCount", "openCount",
                "humanTakeoverCount", "resolvedCount", "unansweredCount",
                "firstResponseMedianSeconds", "firstResponseSampleCount", "sourceCounts"),
                data.keySet());
        assertEquals(10L, data.get("totalCount"));
        assertEquals(12.5, data.get("firstResponseMedianSeconds"));
        verify(conversations).queryConversationOverview(Set.of("ROLE-002"), null, null, null);
    }

    @Test
    void conversationOverviewRejectsInvalidCalendarDateBeforeReading() {
        var grant = new LoopToolAuthority.Grant("ROLE-002", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(grant);
        var invalid =
                assertThrows(
                        BusinessException.class,
                        () ->
                                api.read(
                                        StaffToolCatalog.CONVERSATION,
                                        "agent-runtime",
                                        body("{\"statDate\":\"2026-02-31\"}")));
        assertEquals(422, invalid.getStatus().value());
        assertEquals("INVALID_TOOL_ARGUMENT", invalid.getCode());
        verifyNoInteractions(conversations);
    }

    @Test
    void auditToolIsDeniedForRole003WithoutReading() {
        // setup() 默认 ROLE-003；ops.audit.query 仅 ROLE-001
        assertThrows(
                BusinessException.class,
                () ->
                        api.read(
                                StaffToolCatalog.AUDIT,
                                "agent-runtime",
                                body("{}")));
        verifyNoInteractions(auditEvents, approvals);
    }

    @Test
    void auditToolRejectsSecurityDomainAndOverlongWindowBeforeReading() {
        when(authority.authorize(turn, tenant, community, actor))
                .thenReturn(new LoopToolAuthority.Grant("ROLE-001", fixed, null, null));
        // SECURITY 域不在枚举 → catalog 422
        assertThrows(
                BusinessException.class,
                () ->
                        api.read(
                                StaffToolCatalog.AUDIT,
                                "agent-runtime",
                                body("{\"businessDomain\":\"SECURITY\"}")));
        // 跨度超过 31 天 → 422
        assertThrows(
                BusinessException.class,
                () ->
                        api.read(
                                StaffToolCatalog.AUDIT,
                                "agent-runtime",
                                body(
                                        "{\"from\":\"2026-01-01T00:00:00Z\","
                                                + "\"to\":\"2026-02-02T00:00:00Z\"}")));
        verifyNoInteractions(auditEvents);
    }

    @Test
    void auditToolReturnsWhitelistedFieldsOnly() {
        var manager = new LoopToolAuthority.Grant("ROLE-001", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(manager);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(manager);
        var occurredAt = Instant.parse("2026-11-23T01:00:00Z");
        var item =
                new StaffAuditQueryPort.Item(
                        occurredAt,
                        "BILLING",
                        "BILL_CREATED",
                        "FAILURE");
        when(auditEvents.queryAuditForTool(eq(Set.of("ROLE-001")), eq(actor), isNull(),
                eq("FAILURE"), any(Instant.class), any(Instant.class), eq(0L), eq(20)))
                .thenReturn(new StaffAuditQueryPort.Result(1L, List.of(item)));
        var reply =
                api.read(
                        StaffToolCatalog.AUDIT,
                        "agent-runtime",
                        body("{\"result\":\"FAILURE\"}"));
        assertEquals(1, reply.getBody().rows());
        var data = (Map<?, ?>) reply.getBody().data();
        var rows = (List<?>) data.get("items");
        assertEquals(1, rows.size());
        var first = (Map<?, ?>) rows.get(0);
        assertEquals(Set.of("occurredAt", "businessDomain", "action", "result"), first.keySet());
        assertEquals("FAILURE", first.get("result"));
        assertFalse(first.containsKey("actorName"));
        assertFalse(first.containsKey("objectId"));
        verify(auditEvents)
                .queryAuditForTool(
                        eq(Set.of("ROLE-001")), eq(actor), isNull(), eq("FAILURE"),
                        any(Instant.class), any(Instant.class), eq(0L), eq(20));
    }

    @Test
    void approvalToolReturnsWhitelistedFieldsAndIsVisibleToRole003() {
        var createdAt = Instant.parse("2026-11-23T01:00:00Z");
        var id = UUID.randomUUID();
        var item =
                new StaffApprovalQueryPort.Item(
                        id,
                        "COLLECTION_LETTER_SEND",
                        "PENDING",
                        "L2",
                        createdAt);
        when(approvals.queryApprovalsForTool(isNull(), eq("pending"), isNull(), isNull(), eq(0L), eq(20),
                eq(Set.of("ROLE-003")), eq(actor)))
                .thenReturn(
                        new StaffApprovalQueryPort.Result(
                                1L, List.of(item)));
        var reply =
                api.read(
                        StaffToolCatalog.APPROVAL,
                        "agent-runtime",
                        body("{\"view\":\"pending\"}"));
        assertEquals(1, reply.getBody().rows());
        var data = (Map<?, ?>) reply.getBody().data();
        var rows = (List<?>) data.get("items");
        var first = (Map<?, ?>) rows.get(0);
        assertEquals(
                Set.of("approvalRequestId", "actionType", "status", "riskLevel", "createdAt"),
                first.keySet());
        assertEquals(id, first.get("approvalRequestId"));
        assertEquals("COLLECTION_LETTER_SEND", first.get("actionType"));
        assertFalse(first.containsKey("requesterId"));
        assertFalse(first.containsKey("reason"));
    }

    @Test
    void approvalToolRejectsInvertedDatesWith422() {
        var ex = assertThrows(BusinessException.class, () ->
                api.read(
                        StaffToolCatalog.APPROVAL,
                        "agent-runtime",
                        body("{\"view\":\"pending\",\"createdFrom\":\"2026-11-20\",\"createdTo\":\"2026-11-10\"}")));
        assertEquals(422, ex.getStatus().value());
        assertEquals("INVALID_TOOL_ARGUMENT", ex.getCode());
    }

    @Test
    void approvalToolRejectsOverspanDatesWith422() {
        var ex = assertThrows(BusinessException.class, () ->
                api.read(
                        StaffToolCatalog.APPROVAL,
                        "agent-runtime",
                        body("{\"view\":\"pending\",\"createdFrom\":\"2026-10-01\",\"createdTo\":\"2026-11-15\"}")));
        assertEquals(422, ex.getStatus().value());
        assertEquals("INVALID_TOOL_ARGUMENT", ex.getCode());
    }

    @Test
    void approvalToolClampsSingleSidedDates() {
        when(approvals.queryApprovalsForTool(isNull(), eq("pending"), eq(LocalDate.of(2026, 11, 1)), eq(LocalDate.of(2026, 12, 1)), eq(0L), eq(20),
                eq(Set.of("ROLE-003")), eq(actor)))
                .thenReturn(new StaffApprovalQueryPort.Result(0L, List.of()));
        var replyFrom = api.read(
                StaffToolCatalog.APPROVAL,
                "agent-runtime",
                body("{\"view\":\"pending\",\"createdFrom\":\"2026-11-01\"}"));
        assertEquals(0, replyFrom.getBody().rows());

        when(approvals.queryApprovalsForTool(isNull(), eq("pending"), eq(LocalDate.of(2026, 10, 21)), eq(LocalDate.of(2026, 11, 20)), eq(0L), eq(20),
                eq(Set.of("ROLE-003")), eq(actor)))
                .thenReturn(new StaffApprovalQueryPort.Result(0L, List.of()));
        var replyTo = api.read(
                StaffToolCatalog.APPROVAL,
                "agent-runtime",
                body("{\"view\":\"pending\",\"createdTo\":\"2026-11-20\"}"));
        assertEquals(0, replyTo.getBody().rows());
    }

    @Test
    void auditExceptionToolIsDeniedForRole003WithoutReading() {
        // setup() 默认 ROLE-003；ops.audit_exception.query 仅 ROLE-001
        assertThrows(
                BusinessException.class,
                () -> api.read(StaffToolCatalog.AUDIT_EXCEPTION, "agent-runtime", body("{}")));
        verifyNoInteractions(auditExceptions);
    }

    @Test
    void auditExceptionToolRejectsOutOfEnumArguments() {
        var grant = new LoopToolAuthority.Grant("ROLE-001", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        for (String invalid :
                new String[] {
                    "{\"status\":\"UNKNOWN\"}",
                    "{\"assignment\":\"other\"}",
                    "{\"assigneeActorId\":\"" + UUID.randomUUID() + "\"}"
                }) {
            var ex = assertThrows(
                    BusinessException.class,
                    () -> api.read(StaffToolCatalog.AUDIT_EXCEPTION, "agent-runtime", body(invalid)));
            assertEquals(422, ex.getStatus().value());
        }
        verifyNoInteractions(auditExceptions);
    }

    @Test
    void auditExceptionToolReturnsWhitelistedFieldsAndDerivedAssigneeState() {
        var grant = new LoopToolAuthority.Grant("ROLE-001", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(grant);
        var caseId = UUID.randomUUID();
        var occurredAt = Instant.parse("2026-11-24T01:00:00Z");
        var updatedAt = Instant.parse("2026-11-24T02:00:00Z");
        when(auditExceptions.queryCasesForTool(eq(Set.of("ROLE-001")), eq(actor), isNull(),
                eq("all"), eq(0L), eq(20)))
                .thenReturn(new StaffAuditExceptionQueryPort.Result(1L, List.of(
                        new StaffAuditExceptionQueryPort.Item(
                                caseId, "CLOSED", "MINE", occurredAt, "BILLING",
                                "BILL_CREATED", "SUCCESS", "FIXED", occurredAt, updatedAt))));
        var reply =
                api.read(StaffToolCatalog.AUDIT_EXCEPTION, "agent-runtime", body("{}"));
        assertEquals(1, reply.getBody().rows());
        @SuppressWarnings("unchecked")
        var data = (Map<String, Object>) reply.getBody().data();
        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) data.get("items");
        assertEquals(
                Set.of("caseId", "status", "assigneeState", "sourceOccurredAt",
                        "sourceBusinessDomain", "sourceAction", "sourceResult", "resolution",
                        "createdAt", "updatedAt"),
                items.get(0).keySet());
        assertEquals("MINE", items.get(0).get("assigneeState"));
        assertEquals("FIXED", items.get(0).get("resolution"));
        assertFalse(items.get(0).containsKey("assigneeActorId"));
        assertFalse(items.get(0).containsKey("reason"));
        assertFalse(items.get(0).containsKey("version"));
    }

    @Test
    void auditExceptionToolPassesOperatorForMineAssignment() {
        var grant = new LoopToolAuthority.Grant("ROLE-001", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(grant);
        when(auditExceptions.queryCasesForTool(eq(Set.of("ROLE-001")), eq(actor), isNull(),
                eq("mine"), eq(0L), eq(20)))
                .thenReturn(new StaffAuditExceptionQueryPort.Result(0L, List.of()));

        var reply = api.read(StaffToolCatalog.AUDIT_EXCEPTION, "agent-runtime",
                body("{\"assignment\":\"mine\"}"));

        assertEquals(0, reply.getBody().rows());
        verify(auditExceptions).queryCasesForTool(eq(Set.of("ROLE-001")), eq(actor), isNull(),
                eq("mine"), eq(0L), eq(20));
    }

    @Test
    void financeDetailToolsReturnWhitelistedProjectionForRole003() {
        var start = LocalDate.of(2026, 11, 1);
        var end = LocalDate.of(2026, 11, 30);
        when(billingDetails.queryBills(
                Set.of("ROLE-003"), actor, "PROPERTY_FEE", "CONFIRMED_UNPAID", start, end))
                .thenReturn(new StaffBillingQueryPort.BillResult(1L, List.of(
                        new StaffBillingQueryPort.Bill(
                                "B001", "PROPERTY_FEE", start, end, "300.00", "0.00",
                                "300.00", LocalDate.of(2026, 11, 30), "CONFIRMED_UNPAID"))));
        @SuppressWarnings("unchecked")
        var bills = (Map<String, Object>)
                api.read(StaffToolCatalog.BILLS, "agent-runtime",
                        body("{\"feeType\":\"PROPERTY_FEE\",\"status\":\"CONFIRMED_UNPAID\","
                                + "\"periodStart\":\"2026-11-01\",\"periodEnd\":\"2026-11-30\"}"))
                        .getBody().data();
        var billItems = (List<?>) bills.get("items");
        assertEquals(
                Set.of("billNo", "feeType", "periodStart", "periodEnd", "amount", "paidAmount",
                        "unpaidAmount", "dueDate", "status"),
                ((Map<?, ?>) billItems.get(0)).keySet());
        assertFalse(((Map<?, ?>) billItems.get(0)).containsKey("unitName"));
        assertFalse(((Map<?, ?>) billItems.get(0)).containsKey("ownerName"));

        when(billingDetails.queryArrears(Set.of("ROLE-003"), actor, null))
                .thenReturn(new StaffBillingQueryPort.ArrearsResult(
                        fixed,
                        1L,
                        new StaffBillingQueryPort.ArrearsStageCounts(0, 0, 0, 1),
                        List.of(new StaffBillingQueryPort.ArrearsItem(
                                "B001", "PROPERTY_FEE", LocalDate.of(2026, 3, 1), "300.00", 50))));
        @SuppressWarnings("unchecked")
        var arrears = (Map<String, Object>)
                api.read(StaffToolCatalog.ARREARS, "agent-runtime", body("{}")).getBody().data();
        var arrearsItems = (List<?>) arrears.get("items");
        assertEquals(
                Set.of("billNo", "feeType", "dueDate", "unpaidAmount", "arrearsDays"),
                ((Map<?, ?>) arrearsItems.get(0)).keySet());
        assertFalse(((Map<?, ?>) arrearsItems.get(0)).containsKey("collectionStatus"));

        when(billingDetails.queryChargeStandards(Set.of("ROLE-003"), actor, null, "ACTIVE", true))
                .thenReturn(new StaffBillingQueryPort.ChargeStandardResult(
                        1L,
                        List.of(new StaffBillingQueryPort.ChargeStandard(
                                "物业费", "PROPERTY_FEE", "2.50", "MONTH", "ACTIVE",
                                LocalDate.of(2026, 1, 1), null)),
                        List.of(new StaffBillingQueryPort.ChargeStandardHistory(
                                "物业费", "PROPERTY_FEE", "2.00", "2.50",
                                LocalDate.of(2026, 1, 1), Instant.parse("2026-01-01T00:00:00Z"))),
                        false));
        @SuppressWarnings("unchecked")
        var standards = (Map<String, Object>)
                api.read(StaffToolCatalog.CHARGE_STANDARD, "agent-runtime",
                        body("{\"status\":\"ACTIVE\",\"includeHistory\":true}")).getBody().data();
        var history = (List<?>) standards.get("history");
        assertEquals(
                Set.of("standardName", "feeType", "oldUnitPrice", "newUnitPrice",
                        "effectiveFrom", "createdAt"),
                ((Map<?, ?>) history.get(0)).keySet());
        assertFalse(((Map<?, ?>) history.get(0)).containsKey("decidedBy"));
        assertFalse(standards.get("items").toString().contains("approvalId"));
        verify(billingDetails).queryBills(
                Set.of("ROLE-003"), actor, "PROPERTY_FEE", "CONFIRMED_UNPAID", start, end);
        verify(billingDetails).queryArrears(Set.of("ROLE-003"), actor, null);
        verify(billingDetails).queryChargeStandards(Set.of("ROLE-003"), actor, null, "ACTIVE", true);
    }

    @Test
    void financeDetailRejectsPartialOrOverlongPeriodBeforeReading() {
        for (String invalid :
                new String[] {
                    "{\"periodStart\":\"2026-11-01\"}",
                    "{\"periodStart\":\"2026-11-01\",\"periodEnd\":\"2026-12-03\"}"
                }) {
            var ex = assertThrows(
                    BusinessException.class,
                    () -> api.read(StaffToolCatalog.BILLS, "agent-runtime", body(invalid)));
            assertEquals(422, ex.getStatus().value());
        }
        verifyNoInteractions(billingDetails);
    }

    @Test
    void financeDetailRejectsRole002BeforeReading() {
        var grant = new LoopToolAuthority.Grant("ROLE-002", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        var ex = assertThrows(
                BusinessException.class,
                () -> api.read(StaffToolCatalog.BILLS, "agent-runtime", body("{}")));
        assertEquals(403, ex.getStatus().value());
        verifyNoInteractions(billingDetails);
    }

    @Test
    void dashboardProjectionKeepsNullMetricsAndDropsPausedAgents() {
        var grant = new LoopToolAuthority.Grant("ROLE-001", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(grant);
        when(dashboard.queryOverview(Set.of("ROLE-001"), actor, true))
                .thenReturn(new StaffDashboardQueryPort.Result(
                        Instant.parse("2026-11-25T01:00:00Z"),
                        "ATTENTION",
                        new StaffDashboardQueryPort.Metrics(3, 1, 2, 0, null, null),
                        true,
                        true,
                        List.of(new StaffDashboardQueryPort.ActivityItem(
                                "BILL_REGISTERED", Instant.parse("2026-11-25T00:30:00Z")))));
        @SuppressWarnings("unchecked")
        var data = (Map<String, Object>)
                api.read(StaffToolCatalog.DASHBOARD, "agent-runtime",
                        body("{\"includeActivity\":true}")).getBody().data();
        assertEquals("ATTENTION", data.get("health"));
        assertTrue(data.containsKey("activity"));
        assertEquals(true, data.get("activityAvailable"));
        @SuppressWarnings("unchecked")
        var metrics = (Map<String, Object>) data.get("metrics");
        assertNull(metrics.get("arrearsBillCount"));
        assertNull(metrics.get("arrearsAmount"));
        assertFalse(data.containsKey("pausedAgents"));
        assertFalse(data.containsKey("unavailableMetrics"));
        verify(dashboard).queryOverview(Set.of("ROLE-001"), actor, true);
    }

    @Test
    void dashboardUsesAllAdmittedRolesForApprovalUnion() {
        var union =
                new LoopToolAuthority.Grant(
                        "ROLE-001", fixed, null, null, false, null,
                        List.of("ROLE-001", "ROLE-003"));
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(union);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(union);
        when(dashboard.queryOverview(Set.of("ROLE-001", "ROLE-003"), actor, false))
                .thenReturn(new StaffDashboardQueryPort.Result(
                        Instant.parse("2026-11-25T01:00:00Z"),
                        "NO_ALERT",
                        new StaffDashboardQueryPort.Metrics(0, 0, 2, 0, 0, "0.00"),
                        false,
                        false,
                        List.of()));
        api.read(StaffToolCatalog.DASHBOARD, "agent-runtime", body("{}"));
        verify(dashboard).queryOverview(Set.of("ROLE-001", "ROLE-003"), actor, false);
    }

    @Test
    void knowledgeSearchSupportsRole001To003WithPageTypeAndOutboundFlag() {
        var grant = new LoopToolAuthority.Grant("ROLE-001", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(grant);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(grant);
        when(knowledge.searchPublishedForStaff(tenant, community, Set.of("ROLE-001"), "装修押金", "POLICY", 5))
                .thenReturn(new KnowledgeSearchService.StaffWikiSearchOutcome(
                        List.of(new KnowledgeSearchService.WikiSearchHit(
                                UUID.randomUUID(), "装修押金规定", "装修前需缴纳押金。", "装修",
                                "POLICY", 2, List.of("OWNER"), "押金标准", "sec-1")),
                        true));
        @SuppressWarnings("unchecked")
        var data = (Map<String, Object>)
                api.read(StaffToolCatalog.KNOWLEDGE, "agent-runtime",
                        body("{\"keyword\":\"装修押金\",\"pageType\":\"POLICY\"}")).getBody().data();
        var items = (List<?>) data.get("items");
        assertEquals(
                Set.of("articleId", "title", "category", "pageType", "revisionNo",
                        "audiences", "sectionHeading", "sectionAnchor", "snippet"),
                ((Map<?, ?>) items.get(0)).keySet());
        assertEquals(1, data.get("total"));
        assertEquals(Boolean.TRUE, data.get("internalWikiExcluded"));
        assertEquals("POLICY", data.get("pageType"));

        var finance = new LoopToolAuthority.Grant("ROLE-003", fixed, null, null);
        when(authority.authorize(turn, tenant, community, actor)).thenReturn(finance);
        when(authority.recheck(turn, tenant, community, actor)).thenReturn(finance);
        when(knowledge.searchPublishedForStaff(tenant, community, Set.of("ROLE-003"), "装修押金", null, 5))
                .thenReturn(new KnowledgeSearchService.StaffWikiSearchOutcome(List.of(), false));
        @SuppressWarnings("unchecked")
        var financeData = (Map<String, Object>)
                api.read(StaffToolCatalog.KNOWLEDGE, "agent-runtime",
                        body("{\"keyword\":\"装修押金\"}")).getBody().data();
        assertEquals(Boolean.FALSE, financeData.get("internalWikiExcluded"));
        verify(knowledge).searchPublishedForStaff(tenant, community, Set.of("ROLE-001"), "装修押金", "POLICY", 5);
        verify(knowledge).searchPublishedForStaff(tenant, community, Set.of("ROLE-003"), "装修押金", null, 5);
    }
}
