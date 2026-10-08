package com.propertyagent.server.identity;

import com.propertyagent.server.PropertyAgentServerApplication;
import com.propertyagent.server.identity.repository.OwnerAccountRepository;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.securityContext;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = PropertyAgentServerApplication.class)
@AutoConfigureMockMvc
class OwnerAccountStatisticsIntegrationTest {

    private static final UUID TENANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_A = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID COMMUNITY_B = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID COMMUNITY_OTHER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final Instant AS_OF = Instant.parse("2026-09-30T04:00:00Z");
    private static final Instant WEEK_START = Instant.parse("2026-09-27T16:00:00Z");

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

    @MockitoBean
    private MinioClient minioClient;

    @MockitoBean
    private Clock clock;

    @MockitoSpyBean
    private OwnerAccountRepository accountRepository;

    @Autowired
    private MockMvc mockMvc;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(AS_OF);
        seed.update("DELETE FROM owner_account WHERE phone LIKE '1390000000%'");
        seed.update("DELETE FROM owner_contact WHERE phone LIKE '1390000000%'");
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT DO NOTHING",
                COMMUNITY_B, TENANT_B, "Community B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE') ON CONFLICT DO NOTHING",
                COMMUNITY_OTHER, TENANT_A, "Other Community");
        addAccount(TENANT_A, COMMUNITY_A, WEEK_START, "13900000001", "ACTIVE");
        addAccount(TENANT_A, COMMUNITY_A, AS_OF.minusMillis(1), "13900000002", "DISABLED");
        addAccount(TENANT_A, COMMUNITY_A, AS_OF, "13900000003", "ACTIVE");
        addAccount(TENANT_A, COMMUNITY_A, AS_OF.plusSeconds(1), "13900000004", "ACTIVE");
        addAccount(TENANT_A, COMMUNITY_OTHER, AS_OF.minusSeconds(1), "13900000005", "ACTIVE");
        addAccount(TENANT_B, COMMUNITY_B, AS_OF.minusSeconds(1), "13900000006", "ACTIVE");
    }

    @Test
    void statistics_countsShanghaiWeekStartAndDisabledButExcludesAsOfAndOtherCommunities() throws Exception {
        mockMvc.perform(get("/api/v1/owner-accounts/statistics").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOf").value(AS_OF.toString()))
                .andExpect(jsonPath("$.weekStart").value(WEEK_START.toString()))
                .andExpect(jsonPath("$.thisWeekCreatedCount").value(2))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.phone").doesNotExist());
    }

    @Test
    void statistics_allowsRole002AndRejectsRole003() throws Exception {
        mockMvc.perform(get("/api/v1/owner-accounts/statistics").with(authenticatedUser("ROLE-002")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/owner-accounts/statistics").with(authenticatedUser("ROLE-003")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/owner-accounts/statistics").with(authenticatedUser("ROLE-004")))
                .andExpect(status().isForbidden());
    }

    @Test
    void statistics_requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/owner-accounts/statistics"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void statistics_returnsZeroWhenNoAccountFallsWithinWindow() throws Exception {
        seed.update("DELETE FROM owner_account WHERE phone LIKE '1390000000%'");
        mockMvc.perform(get("/api/v1/owner-accounts/statistics").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.thisWeekCreatedCount").value(0));
    }

    @Test
    void statistics_returnsProblem500WhenAggregationFails() throws Exception {
        doThrow(new IllegalStateException("forced aggregation failure"))
                .when(accountRepository).countCreated(any(UUID.class), any(UUID.class), any(Instant.class), any(Instant.class));
        mockMvc.perform(get("/api/v1/owner-accounts/statistics").with(authenticatedUser("ROLE-001")))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500));
    }

    private void addAccount(UUID tenantId, UUID communityId, Instant createdAt,
                            String phone, String state) {
        UUID contactId = UUID.randomUUID();
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                contactId, tenantId, communityId, "测试联系人", phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version,created_at)"
                        + " VALUES(?,?,?,?,?,'test-hash',?,0,?)",
                UUID.randomUUID(), tenantId, communityId, contactId, phone, state, Timestamp.from(createdAt));
    }

    private RequestPostProcessor authenticatedUser(String... roles) {
        var auth = new UsernamePasswordAuthenticationToken("test-user", null,
                Arrays.stream(roles).map(role -> (org.springframework.security.core.GrantedAuthority) () -> role).toList());
        auth.setDetails(new TenantContext(TENANT_A, COMMUNITY_A, UUID.randomUUID()));
        var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        return securityContext(context);
    }
}
