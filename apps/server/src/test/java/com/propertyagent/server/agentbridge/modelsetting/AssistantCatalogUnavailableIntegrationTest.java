package com.propertyagent.server.agentbridge.modelsetting;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import jakarta.servlet.http.Cookie;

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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
        properties = {
            "app.background-dispatchers.scheduling-enabled=false",
            "P017_MODEL_CATALOG_PATH=target/p017-absent/catalog.json"
        })
@AutoConfigureMockMvc
class AssistantCatalogUnavailableIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> PG =
            new PostgreSQLContainer<>("postgres:18.4")
                    .withDatabaseName("property_app")
                    .withUsername("postgres")
                    .withPassword("test");

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", PG::getJdbcUrl);
        p.add("spring.datasource.username", () -> "application_role");
        p.add("spring.datasource.password", () -> "app_placeholder_2026");
        p.add("spring.flyway.url", PG::getJdbcUrl);
        p.add("spring.flyway.user", PG::getUsername);
        p.add("spring.flyway.password", PG::getPassword);
        p.add("service-auth.active-secret", () -> "test-service-auth-secret");
        p.add("app.seed.tenant-id", TENANT::toString);
        p.add("app.seed.community-id", COMMUNITY::toString);
    }

    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired AssistantModelCatalog catalog;

    @Test
    void existingLoginAndHistoryWorkWhileNewRunsAndSettingChangesAreRejected() throws Exception {
        assertFalse(catalog.available());
        var seed =
                new JdbcTemplate(
                        new DriverManagerDataSource(
                                PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        var account = UUID.randomUUID();
        String password = "Catalog-Test-2026";
        seed.update(
                """
INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)
VALUES (?,?,?,'gateway-admin','manager',?,'ACTIVE',0)
""",
                account,
                TENANT,
                COMMUNITY,
                passwords.encode(password));
        seed.update(
                "INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES"
                    + " (?,?,?,'ROLE-001')",
                UUID.randomUUID(),
                account,
                TENANT);
        var turn = UUID.randomUUID();
        var acceptedKey = UUID.randomUUID();
        seed.update(
                """
INSERT INTO assistant_turn(turn_id,tenant_id,community_id,actor_id,request_key,model_id,model_config_revision)
VALUES (?,?,?,?,?,'deepseek-flash',1)
""",
                turn,
                TENANT,
                COMMUNITY,
                account,
                acceptedKey);
        seed.update(
                """
INSERT INTO assistant_gateway_run(run_id,tenant_id,community_id,actor_id,status,started_at,finished_at)
VALUES (?,?,?,?,'SUCCEEDED',now(),now())
""",
                turn,
                TENANT,
                COMMUNITY,
                account);
        var login =
                web.perform(
                                post("/api/v1/auth/internal/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                json.writeValueAsString(
                                                        Map.of(
                                                                "username",
                                                                "gateway-admin",
                                                                "password",
                                                                password))))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        Cookie session = login.getCookie("SESSION");
        Cookie csrf = login.getCookie("XSRF-TOKEN");
        assertNotNull(session);
        assertNotNull(csrf);
        web.perform(get("/api/v1/auth/internal/me").cookie(session)).andExpect(status().isOk());
        String settings = "/api/v1/staff-assistant/admin/model-setting",
                turns = "/api/v1/staff-assistant/turns";
        var saved =
                web.perform(get(settings).cookie(session))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.modelId").value("deepseek-flash"))
                        .andExpect(jsonPath("$.allowedModels").isEmpty())
                        .andReturn()
                        .getResponse();
        String expected =
                json.readTree(saved.getContentAsByteArray()).get("sessionContext").asString();
        web.perform(get(turns + "/" + turn).cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        web.perform(
                        post(turns)
                                .cookie(session, csrf)
                                .header("X-XSRF-TOKEN", csrf.getValue())
                                .header("X-Expected-Staff-Session", expected)
                                .header("Idempotency-Key", acceptedKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"purpose\":\"MODEL_CHECK\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.turnId").value(turn.toString()));
        web.perform(
                        post(turns)
                                .cookie(session, csrf)
                                .header("X-XSRF-TOKEN", csrf.getValue())
                                .header("X-Expected-Staff-Session", expected)
                                .header("Idempotency-Key", UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"purpose\":\"MODEL_CHECK\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MODEL_UNAVAILABLE"));
        web.perform(
                        put(settings)
                                .cookie(session, csrf)
                                .header("X-XSRF-TOKEN", csrf.getValue())
                                .header("X-Expected-Staff-Session", expected)
                                .header("X-Expected-Model-Revision", 1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"modelId\":\"deepseek-fixture\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MODEL_UNAVAILABLE"));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM assistant_turn", Integer.class));
        assertEquals(
                1,
                seed.queryForObject(
                        "SELECT version FROM assistant_model_setting WHERE community_id=?",
                        Long.class,
                        COMMUNITY));
    }
}
