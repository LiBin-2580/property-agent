package com.propertyagent.server.knowledge;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** P018 小区级知识外发安全开关：默认关闭、仅 ROLE-001、乐观锁与差量审计。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class KnowledgeOutboundSettingsIntegrationTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY = "22222222-2222-2222-2222-222222222222";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> TENANT);
        registry.add("app.seed.community-id", () -> COMMUNITY);
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwordEncoder;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    private Auth admin;
    private Auth customerService;

    @BeforeEach
    void seedUsersAndResetSettings() throws Exception {
        seed.update("DELETE FROM spring_session_attributes");
        seed.update("DELETE FROM spring_session");
        seed.update("UPDATE knowledge_outbound_setting SET curation_outbound_enabled = FALSE, "
                + "internal_wiki_outbound_enabled = FALSE, version = 0, updated_by = NULL "
                + "WHERE tenant_id = ? AND community_id = ?",
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY));
        String adminUser = "outbound-admin-" + UUID.randomUUID().toString().substring(0, 8);
        String csUser = "outbound-cs-" + UUID.randomUUID().toString().substring(0, 8);
        seedAccount(adminUser, "Admin@2026", "ROLE-001");
        seedAccount(csUser, "Cs@2026", "ROLE-002");
        admin = login(adminUser, "Admin@2026");
        customerService = login(csUser, "Cs@2026");
    }

    @Test
    void defaultsAreDisabledAndManagerCanUpdateWithAuditDiff() throws Exception {
        MvcResult initial = mvc.perform(get("/api/v1/knowledge/outbound-settings").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        JsonNode defaults = body(initial);
        assertEquals(false, defaults.get("curationOutboundEnabled").asBoolean());
        assertEquals(false, defaults.get("internalWikiOutboundEnabled").asBoolean());
        assertEquals(0, defaults.get("version").asLong());

        MvcResult updated = mvc.perform(put("/api/v1/knowledge/outbound-settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"curationOutboundEnabled\":true,"
                                + "\"internalWikiOutboundEnabled\":false,\"version\":0}")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        JsonNode after = body(updated);
        assertEquals(true, after.get("curationOutboundEnabled").asBoolean());
        assertEquals(false, after.get("internalWikiOutboundEnabled").asBoolean());
        assertEquals(1, after.get("version").asLong());

        Map<String, Object> audit = seed.queryForMap("SELECT action, "
                + "context->'before'->>'curationOutboundEnabled' AS before_value, "
                + "context->'after'->>'curationOutboundEnabled' AS after_value "
                + "FROM audit_event WHERE action = 'KNOWLEDGE_OUTBOUND_SETTINGS_UPDATED' "
                + "ORDER BY occurred_at DESC LIMIT 1");
        assertEquals("KNOWLEDGE_OUTBOUND_SETTINGS_UPDATED", audit.get("action"));
        assertEquals("false", audit.get("before_value"));
        assertEquals("true", audit.get("after_value"));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM knowledge_outbound_setting "
                + "WHERE tenant_id = ? AND community_id = ? AND curation_outbound_enabled = TRUE",
                Integer.class, UUID.fromString(TENANT), UUID.fromString(COMMUNITY)));
    }

    @Test
    void staleVersionReturnsConflictAndDoesNotWriteAudit() throws Exception {
        mvc.perform(put("/api/v1/knowledge/outbound-settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"curationOutboundEnabled\":true,"
                                + "\"internalWikiOutboundEnabled\":true,\"version\":0}")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk());
        int audits = seed.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action = 'KNOWLEDGE_OUTBOUND_SETTINGS_UPDATED'", Integer.class);

        MvcResult conflict = mvc.perform(put("/api/v1/knowledge/outbound-settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"curationOutboundEnabled\":false,"
                                + "\"internalWikiOutboundEnabled\":false,\"version\":0}")
                        .with(withXsrf(admin)))
                .andExpect(status().isConflict()).andReturn();
        assertTrue(body(conflict).toString().contains("VERSION_CONFLICT"));
        assertEquals(audits, seed.queryForObject("SELECT count(*) FROM audit_event "
                + "WHERE action = 'KNOWLEDGE_OUTBOUND_SETTINGS_UPDATED'", Integer.class));
        assertEquals(1L, seed.queryForObject("SELECT version FROM knowledge_outbound_setting "
                + "WHERE tenant_id = ? AND community_id = ?", Long.class,
                UUID.fromString(TENANT), UUID.fromString(COMMUNITY)));
    }

    @Test
    void onlyManagerMayReadOrWrite() throws Exception {
        mvc.perform(get("/api/v1/knowledge/outbound-settings").with(withXsrf(customerService)))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/knowledge/outbound-settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"curationOutboundEnabled\":true,"
                                + "\"internalWikiOutboundEnabled\":true,\"version\":0}")
                        .with(withXsrf(customerService)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/knowledge/outbound-settings"))
                .andExpect(status().isUnauthorized());
        assertEquals(false, seed.queryForObject("SELECT curation_outbound_enabled "
                + "FROM knowledge_outbound_setting WHERE tenant_id = ? AND community_id = ?",
                Boolean.class, UUID.fromString(TENANT), UUID.fromString(COMMUNITY)));
    }

    @Test
    void missingSwitchFieldsAreRejected() throws Exception {
        mvc.perform(put("/api/v1/knowledge/outbound-settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0}")
                        .with(withXsrf(admin)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void settingsAreInvisibleOutsideTrustedDoubleDomain() throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),
                "application_role", "app_placeholder_2026")) {
            connection.setAutoCommit(false);
            try (var setTenant = connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)");
                 var setCommunity = connection.prepareStatement("SELECT set_config('app.community_id', ?, true)");
                 var query = connection.prepareStatement(
                         "SELECT count(*) FROM knowledge_outbound_setting")) {
                setTenant.setString(1, TENANT);
                setTenant.execute();
                setCommunity.setString(1, "33333333-3333-3333-3333-333333333333");
                setCommunity.execute();
                try (var rows = query.executeQuery()) {
                    rows.next();
                    assertEquals(0, rows.getInt(1));
                }
                setCommunity.setString(1, COMMUNITY);
                setCommunity.execute();
                try (var rows = query.executeQuery()) {
                    rows.next();
                    assertEquals(1, rows.getInt(1));
                }
            }
            connection.rollback();
        }
    }

    private void seedAccount(String username, String password, String role) {
        UUID accountId = UUID.randomUUID();
        seed.update("INSERT INTO internal_account (id, tenant_id, community_id, username, display_name, "
                        + "password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                accountId, UUID.fromString(TENANT), UUID.fromString(COMMUNITY), username, "外发开关测试",
                passwordEncoder.encode(password));
        seed.update("INSERT INTO role_assignment (id, account_id, tenant_id, role) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), accountId, UUID.fromString(TENANT), role);
    }

    private Auth login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/internal/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        Cookie session = result.getResponse().getCookie("SESSION");
        assertNotNull(xsrf);
        assertNotNull(session);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf());
            return request;
        };
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private record Auth(String session, String xsrf) { }
}
