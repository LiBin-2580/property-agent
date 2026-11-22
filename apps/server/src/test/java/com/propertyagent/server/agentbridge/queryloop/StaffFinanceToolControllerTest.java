package com.propertyagent.server.agentbridge.queryloop;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.propertyagent.server.agentbridge.financechat.FinanceChatService;
import com.propertyagent.server.agentbridge.toolapi.StaffFinanceToolController;
import com.propertyagent.server.billing.api.StaffLoopBillingQuery;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.collection.api.StaffCollectionTaskQuery;
import com.propertyagent.server.shared.BusinessException;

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
    final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    final LocalDate fixed = LocalDate.of(2026, 4, 20);
    final StaffFinanceToolController api =
            new StaffFinanceToolController(
                    authority,
                    new StaffToolCatalog(""),
                    billing,
                    tasks,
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
}
