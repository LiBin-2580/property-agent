package com.propertyagent.server.staffassistant;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.StaffReadToolSource;
import com.propertyagent.server.shared.StaffReadToolSource.Row;
import com.propertyagent.server.shared.StaffReadToolSource.Section;
import com.propertyagent.server.shared.StaffReadToolSource.Tool;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StaffAssistantServiceTest {
    private final StaffAssistantPlanner planner = mock(StaffAssistantPlanner.class);
    private final AuditEventService audit = mock(AuditEventService.class);
    private final StaffReadToolSource backend = mock(StaffReadToolSource.class);
    private StaffAssistantService service;

    @BeforeEach
    void setup() {
        when(backend.tools()).thenReturn(List.of(
                new Tool("bill_with_collection", "账单与催缴", List.of("ROLE-003"), Map.of("billNo", "编号")),
                new Tool("collection_tasks_for_bill", "账单关联催缴", List.of("ROLE-003"), Map.of("billId", "ID")),
                new Tool("conversation_list", "客服对话", List.of("ROLE-002"), Map.of("status", "状态"))));
        service = new StaffAssistantService(List.of(backend), planner, audit);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsReplayAfterRoleChangesWithoutCallingPlannerOrSource() {
        var result = service.query(new StaffAssistantController.Query("再看一下",
                new StaffAssistantController.Anchor("bill_with_collection", Map.of("billNo", "BILL-123")),
                2, true, null), authenticate("ROLE-002"));

        assertThat(result.status()).isEqualTo("FORBIDDEN");
        assertThat(result.sections()).isEmpty();
        verifyNoInteractions(planner, audit);
        verify(backend, never()).execute(anyString(), any(), any(Integer.class));
    }

    @Test
    void rejectsUnexpectedToolEvenWhenPlannerReturnsIt() {
        when(planner.plan(anyString(), anyString(), anyList(), isNull(), any())).thenReturn(
                new StaffAssistantPlanner.Plan("QUERY", null,
                        List.of(new StaffAssistantPlanner.Invocation("bill_with_collection", Map.of("billNo", "123")))));

        var result = service.query(new StaffAssistantController.Query("查看账单和催缴", null, null, false, null),
                authenticate("ROLE-002"));

        assertThat(result.status()).isEqualTo("FORBIDDEN");
        verify(backend, never()).execute(anyString(), any(), any(Integer.class));
        verify(planner).plan(anyString(), eq("查看账单和催缴"),
                eq(List.of(new Tool("conversation_list", "客服对话", List.of("ROLE-002"), Map.of("status", "状态")))),
                isNull(), any());
    }

    @Test
    void linksCollectionByBusinessBillIdAndAuditsOnlyMetadata() {
        String billId = UUID.randomUUID().toString();
        var billSection = new Section("账单详情", List.of(), List.of(new Row(Map.of("amount", "123.00"), billId)),
                1L, null, null, null, null);
        when(backend.execute("bill_with_collection", Map.of("billNo", "BILL-123"), 1)).thenReturn(List.of(billSection));
        when(backend.execute("collection_tasks_for_bill", Map.of("billId", billId), 1)).thenReturn(List.of());

        var result = service.query(new StaffAssistantController.Query("重查指定账单",
                new StaffAssistantController.Anchor("bill_with_collection", Map.of("billNo", "BILL-123")),
                null, true, null), authenticate("ROLE-003"));

        assertThat(result.status()).isEqualTo("RESULT");
        assertThat(result.calls()).extracting(StaffAssistantResult.Call::tool)
                .containsExactly("bill_with_collection", "collection_tasks_for_bill");
        verify(backend).execute("collection_tasks_for_bill", Map.of("billId", billId), 1);
        var events = ArgumentCaptor.forClass(OperationsEvent.class);
        verify(audit, org.mockito.Mockito.times(2)).appendIsolated(events.capture());
        assertThat(events.getAllValues()).allSatisfy(event -> {
            assertThat(event.correlationId()).isEqualTo(result.traceId());
            assertThat(event.context()).containsOnlyKeys("tool", "status");
        });
    }

    @Test
    void reportsModelFailureWithoutReportingZeroRows() {
        when(planner.plan(anyString(), anyString(), anyList(), isNull(), any()))
                .thenThrow(new ResourceAccessException("provider details"));

        var result = service.query(new StaffAssistantController.Query("找待处理对话", null, null, false, null),
                authenticate("ROLE-002"));

        assertThat(result.status()).isEqualTo("UNAVAILABLE");
        assertThat(result.calls()).isEmpty();
        assertThat(result.message()).doesNotContain("provider");
    }

    @Test
    void rejectsRequestFromTabOpenedUnderDifferentAccountBeforePlanning() {
        var result = service.query(new StaffAssistantController.Query("查待处理对话", null, null, false, UUID.randomUUID()),
                authenticate("ROLE-002"));

        assertThat(result.status()).isEqualTo("FORBIDDEN");
        assertThat(result.sections()).isEmpty();
        verifyNoInteractions(planner, audit);
        verify(backend, never()).execute(anyString(), any(), any(Integer.class));
    }

    @Test
    void partialSuccessUsesTheSuccessfulToolForFollowUp() {
        String bill = "bill_with_collection";
        String conversations = "conversation_list";
        when(planner.plan(anyString(), anyString(), anyList(), isNull(), any())).thenReturn(
                new StaffAssistantPlanner.Plan("QUERY", null, List.of(
                        new StaffAssistantPlanner.Invocation(bill, Map.of()),
                        new StaffAssistantPlanner.Invocation(conversations, Map.of("status", "OPEN")))));
        when(backend.execute(bill, Map.of(), 1))
                .thenThrow(new BusinessException("MISSING_BILL", HttpStatus.BAD_REQUEST, "需要账单编号。"));
        when(backend.execute(conversations, Map.of("status", "OPEN"), 1)).thenReturn(List.of(
                new Section("客服对话", List.of(), List.of(new Row(Map.of(), UUID.randomUUID().toString())),
                        1L, null, null, null, null)));

        var result = service.query(new StaffAssistantController.Query(
                "查看账单与催缴，并列出待处理对话", null, null, false, null), authenticate("ROLE-002", "ROLE-003"));

        assertThat(result.status()).isEqualTo("RESULT");
        assertThat(result.tool()).isEqualTo(conversations);
        assertThat(result.filters()).containsEntry("status", "OPEN");
        assertThat(result.calls()).extracting(StaffAssistantResult.Call::status).containsExactly("CLARIFY", "RESULT");
    }

    @Test
    void concealsRowsWhenTheirAuditCannotBeWritten() {
        String tool = "conversation_list";
        Map<String, Object> filters = Map.of("status", "OPEN");
        when(backend.execute(tool, filters, 1)).thenReturn(List.of(
                new Section("客服对话", List.of(), List.of(new Row(Map.of(), UUID.randomUUID().toString())),
                        1L, null, null, null, null)));
        when(audit.appendIsolated(any())).thenThrow(new IllegalStateException("database details"));

        var result = service.query(new StaffAssistantController.Query(
                "重查待处理对话", new StaffAssistantController.Anchor(tool, filters), null, true, null),
                authenticate("ROLE-002"));

        assertThat(result.status()).isEqualTo("UNAVAILABLE");
        assertThat(result.sections()).isEmpty();
        assertThat(result.calls()).extracting(StaffAssistantResult.Call::status).containsExactly("UNAVAILABLE");
    }

    @Test
    void rejectsBlankFiltersInsteadOfQueryingWithoutThem() {
        when(planner.plan(anyString(), anyString(), anyList(), isNull(), any())).thenReturn(
                new StaffAssistantPlanner.Plan("QUERY", null,
                        List.of(new StaffAssistantPlanner.Invocation("conversation_list", Map.of("status", " ")))));

        var result = service.query(new StaffAssistantController.Query(
                "查看待处理对话", null, null, false, null), authenticate("ROLE-002"));

        assertThat(result.status()).isEqualTo("CLARIFY");
        verify(backend, never()).execute(anyString(), any(), any(Integer.class));
    }

    private UsernamePasswordAuthenticationToken authenticate(String... roles) {
        var authorities = java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList();
        var auth = new UsernamePasswordAuthenticationToken("staff", null, authorities);
        auth.setDetails(new TenantContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(auth);
        return auth;
    }
}
