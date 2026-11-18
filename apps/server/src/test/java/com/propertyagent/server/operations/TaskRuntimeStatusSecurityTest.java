package com.propertyagent.server.operations;

import com.propertyagent.server.agentbridge.application.AgentRunTaskQueryPort;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.agentbridge.repository.AgentRunRepository;
import com.propertyagent.server.config.GlobalExceptionHandler;
import com.propertyagent.server.config.SecurityConfig;
import com.propertyagent.server.operations.api.TaskRuntimeStatusPort;
import com.propertyagent.server.operations.application.TaskQueryService;
import com.propertyagent.server.operations.controller.TaskController;
import com.propertyagent.server.shared.HmacServiceAuthFilter;
import com.propertyagent.server.shared.NonceStore;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.WorkOrderQueryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 使用真实 MVC 安全链和对象授权，替换数据库与 Runtime 传输。 */
@SpringJUnitWebConfig(TaskRuntimeStatusSecurityTest.Config.class)
class TaskRuntimeStatusSecurityTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OPERATOR = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final Instant CREATED = Instant.parse("2026-11-15T16:00:00Z");

    @Autowired private WebApplicationContext context;
    @Autowired private AgentRunRepository runs;
    @Autowired private WorkOrderQueryPort workOrders;
    @Autowired private TaskRuntimeStatusPort runtime;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(runs, workOrders, runtime);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void deniesMobileRolesEvenWhenOldTaskDetailIsVisible() throws Exception {
        UUID workOrderId = UUID.randomUUID();
        UUID runId = registeredRun("WORK_ORDER", "{\"workOrderId\":\"" + workOrderId + "\"}");
        when(workOrders.findAssignedRepairerId(TENANT, workOrderId)).thenReturn(Optional.of(OPERATOR));

        mvc.perform(get("/api/v1/tasks/{id}", runId).with(actor(TENANT, COMMUNITY, "ROLE-004")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId).with(actor(TENANT, COMMUNITY, "ROLE-004")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId).with(actor(TENANT, COMMUNITY, "ROLE-005")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(runtime);
    }

    @Test
    void checksTenantCommunityAndBusinessDomainBeforeReadingRuntime() throws Exception {
        UUID runId = registeredRun("COLLECTION", "{}");
        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId).with(actor(UUID.randomUUID(), COMMUNITY, "ROLE-001")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId).with(actor(TENANT, UUID.randomUUID(), "ROLE-001")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId).with(actor(TENANT, COMMUNITY, "ROLE-002")))
                .andExpect(status().isNotFound());
        verifyNoInteractions(runtime);
    }

    @Test
    void authorizesUsingSessionScopeAndMapsOnlyRuntimeFields() throws Exception {
        UUID runId = registeredRun("COLLECTION", "{}");
        var request = new TaskRuntimeStatusPort.ReadRequest(runId, TENANT, COMMUNITY, "COLLECTION");
        var snapshot = new TaskRuntimeStatusPort.Snapshot(
                TaskRuntimeStatusPort.RunStatus.WAITING_HUMAN, CREATED, CREATED, CREATED);
        when(runtime.read(request)).thenReturn(
                new TaskRuntimeStatusPort.RuntimeStatus(TaskRuntimeStatusPort.Availability.AVAILABLE, snapshot),
                new TaskRuntimeStatusPort.RuntimeStatus(TaskRuntimeStatusPort.Availability.UNAVAILABLE, null));

        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId)
                        .header("X-Tenant-Id", UUID.randomUUID())
                        .header("X-Community-Id", UUID.randomUUID())
                        .with(actor(TENANT, COMMUNITY, "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.snapshot.status").value("WAITING_HUMAN"))
                .andExpect(jsonPath("$.snapshot.createdAt").exists())
                .andExpect(jsonPath("$.snapshot.updatedAt").exists())
                .andExpect(jsonPath("$.snapshot.observedAt").exists())
                .andExpect(jsonPath("$.snapshot.payload").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.runId").doesNotHaveJsonPath());
        mvc.perform(get("/api/v1/tasks/{id}/runtime-status", runId).with(actor(TENANT, COMMUNITY, "ROLE-003")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availability").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.snapshot").value(org.hamcrest.Matchers.nullValue()));
    }

    private UUID registeredRun(String type, String payload) {
        UUID runId = UUID.randomUUID();
        var run = new AgentRun();
        run.setAgentRunId(runId);
        run.setTenantId(TENANT);
        run.setCommunityId(COMMUNITY);
        run.setAgentType(type);
        run.setPayload(payload);
        run.setCreatedAt(CREATED);
        run.setStatus("SUCCEEDED");
        when(runs.findByAgentRunId(TENANT, runId)).thenReturn(Optional.of(run));
        return runId;
    }

    private static RequestPostProcessor actor(UUID tenant, UUID community, String role) {
        var auth = new UsernamePasswordAuthenticationToken(
                "test-staff", null, List.of(new SimpleGrantedAuthority(role)));
        auth.setDetails(new TenantContext(tenant, community, OPERATOR));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        return securityContext(context);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, GlobalExceptionHandler.class, TaskController.class,
            TaskQueryService.class, AgentRunTaskQueryPort.class})
    static class Config {
        @Bean
        HmacServiceAuthFilter hmacServiceAuthFilter() {
            return new HmacServiceAuthFilter(mock(NonceStore.class), "test-signing-key", "");
        }

        @Bean
        AccessDeniedHandlerImpl internalAccountAccessDeniedHandler() {
            return new AccessDeniedHandlerImpl();
        }

        @Bean
        AgentRunRepository runs() {
            return mock(AgentRunRepository.class);
        }

        @Bean
        WorkOrderQueryPort workOrders() {
            return mock(WorkOrderQueryPort.class);
        }

        @Bean
        TaskRuntimeStatusPort runtime() {
            return mock(TaskRuntimeStatusPort.class);
        }
    }
}
