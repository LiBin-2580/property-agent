package com.propertyagent.server.operations;

import com.propertyagent.server.PropertyAgentServerApplication;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = PropertyAgentServerApplication.class)
@AutoConfigureMockMvc
class AuditEventStatisticsIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> TENANT_A.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_A.toString());
    }

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID OPERATOR_ID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final Instant AS_OF = Instant.parse("2026-09-30T04:00:00Z");

    @MockitoBean
    private MinioClient minioClient;

    @MockitoBean
    private CurrentActorService currentActorService;

    @MockitoBean
    private Clock clock;

    @Autowired
    private MockMvc mockMvc;

    private JdbcTemplate seed;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(AS_OF);
        when(currentActorService.currentInternalActor()).thenReturn(java.util.Optional.of(
                new CurrentActorService.InternalActor(OPERATOR_ID, "测试管理员", List.of("ROLE-001"))));
        if (seed == null) {
            seed = new JdbcTemplate(new DriverManagerDataSource(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        seed.execute("TRUNCATE TABLE audit_event CASCADE");
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE') ON CONFLICT DO NOTHING",
                COMMUNITY_OTHER, TENANT_A, "Inactive Community");
    }

    private static final UUID COMMUNITY_OTHER = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Test
    void statistics_role001ReturnsSixMonthBucketsAndExcludesAsOfBoundary() throws Exception {
        Instant monthStart = Instant.parse("2026-03-31T16:00:00Z"); // 2026-04-01 00:00 Asia/Shanghai
        appendEvent(TENANT_A, COMMUNITY_A, monthStart, "AGENT", "SUCCESS", UUID.randomUUID());
        appendEvent(TENANT_A, COMMUNITY_A, AS_OF.minusMillis(1), "AGENT", "SUCCESS", UUID.randomUUID());
        appendEvent(TENANT_A, COMMUNITY_A, AS_OF, "AGENT", "SUCCESS", UUID.randomUUID());
        appendEvent(TENANT_A, COMMUNITY_A, AS_OF.plusSeconds(1), "AGENT", "SUCCESS", UUID.randomUUID());
        appendEvent(TENANT_B, COMMUNITY_B, AS_OF.minusSeconds(1), "AGENT", "SUCCESS", UUID.randomUUID());
        appendEvent(TENANT_A, COMMUNITY_OTHER, AS_OF.minusSeconds(1), "AGENT", "SUCCESS", UUID.randomUUID());

        mockMvc.perform(get("/api/v1/audit-events/statistics").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOf").value(AS_OF.toString()))
                .andExpect(jsonPath("$.timezone").value("Asia/Shanghai"))
                .andExpect(jsonPath("$.monthlyEventCounts.length()").value(6))
                .andExpect(jsonPath("$.monthlyEventCounts[0].month").value("2026-04"))
                .andExpect(jsonPath("$.monthlyEventCounts[0].eventCount").value(1))
                .andExpect(jsonPath("$.monthlyEventCounts[5].month").value("2026-09"))
                .andExpect(jsonPath("$.monthlyEventCounts[5].eventCount").value(1))
                .andExpect(jsonPath("$.monthlyEventCounts[5].currentMonth").value(true))
                .andExpect(jsonPath("$.suspectedAnomalyAccountCount").value(0))
                .andExpect(jsonPath("$.monthlyEventCounts[0].actorId").doesNotExist());
    }

    @Test
    void statistics_countsOnlyAccountsWithFiveFailuresWithinTenMinutes() throws Exception {
        Instant windowStart = AS_OF.minusSeconds(30L * 24 * 60 * 60);
        UUID exactTenMinuteAccount = UUID.randomUUID();
        UUID overTenMinuteAccount = UUID.randomUUID();
        UUID belowThresholdAccount = UUID.randomUUID();

        for (int i = 0; i < 5; i++) {
            appendLoginFailure(exactTenMinuteAccount, windowStart.plusSeconds(i * 150L));
            appendLoginFailure(overTenMinuteAccount, windowStart.plusSeconds(i * 165L));
        }
        for (int i = 0; i < 4; i++) {
            appendLoginFailure(belowThresholdAccount, windowStart.plusSeconds(i * 30L));
            appendLoginFailure(null, windowStart.plusSeconds(i * 30L));
        }
        appendLoginFailure(null, windowStart.plusSeconds(150));

        mockMvc.perform(get("/api/v1/audit-events/statistics").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anomalyWindowStart").value(windowStart.toString()))
                .andExpect(jsonPath("$.suspectedAnomalyAccountCount").value(1));
    }

    @Test
    void statistics_returnsSixZeroBucketsWhenNoEventsExist() throws Exception {
        mockMvc.perform(get("/api/v1/audit-events/statistics").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.monthlyEventCounts[0].eventCount").value(0))
                .andExpect(jsonPath("$.monthlyEventCounts[1].eventCount").value(0))
                .andExpect(jsonPath("$.monthlyEventCounts[2].eventCount").value(0))
                .andExpect(jsonPath("$.monthlyEventCounts[3].eventCount").value(0))
                .andExpect(jsonPath("$.monthlyEventCounts[4].eventCount").value(0))
                .andExpect(jsonPath("$.monthlyEventCounts[5].eventCount").value(0))
                .andExpect(jsonPath("$.suspectedAnomalyAccountCount").value(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE-002", "ROLE-003", "ROLE-004"})
    void statistics_rejectsNonAdminRoles(String role) throws Exception {
        mockMvc.perform(get("/api/v1/audit-events/statistics").with(authenticatedUser(role)))
                .andExpect(status().isForbidden());
    }

    private void appendLoginFailure(UUID actorId, Instant occurredAt) {
        UUID objectId = actorId == null ? UUID.randomUUID() : actorId;
        appendEvent(TENANT_A, COMMUNITY_A, occurredAt, "SECURITY", "FAILURE", actorId,
                "STAFF", "LOGIN_FAILED", "internal_account", objectId);
    }

    private void appendEvent(UUID tenantId, UUID communityId, Instant occurredAt,
                             String domain, String result, UUID actorId) {
        appendEvent(tenantId, communityId, occurredAt, domain, result, actorId,
                "SYSTEM", "TEST_ACTION", "test_object", UUID.randomUUID());
    }

    private void appendEvent(UUID tenantId, UUID communityId, Instant occurredAt,
                             String domain, String result, UUID actorId, String actorType,
                             String action, String objectType, UUID objectId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO audit_event(id,tenant_id,community_id,business_domain,occurred_at,"
                        + "actor_type,actor_id,action,object_type,object_id,result,event_hash)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                id, tenantId, communityId, domain, Timestamp.from(occurredAt), actorType, actorId, action,
                objectType, objectId, result,
                String.format("%064x", new java.math.BigInteger(id.toString().replace("-", ""), 16)));
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor authenticatedUser(String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-admin", null,
                Arrays.stream(roles).map(role -> (org.springframework.security.core.GrantedAuthority) () -> role).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, OPERATOR_ID));
        var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        return securityContext(context);
    }
}
