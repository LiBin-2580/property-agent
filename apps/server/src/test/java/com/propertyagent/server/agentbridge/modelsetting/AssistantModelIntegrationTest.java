package com.propertyagent.server.agentbridge.modelsetting;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.propertyagent.server.shared.TenantContext;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.background-dispatchers.scheduling-enabled=false")
@AutoConfigureMockMvc
class AssistantModelIntegrationTest {
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String SETTING = "/api/v1/staff-assistant/admin/model-setting";
    private static final String TURNS = "/api/v1/staff-assistant/turns";
    private static final String SESSION_HEADER = "X-Expected-Staff-Session";
    private static final String REVISION_HEADER = "X-Expected-Model-Revision";
    private static final String PASSWORD = "Test-Manager-2026";

    @Container
    static final PostgreSQLContainer<?> PG =
            new PostgreSQLContainer<>("postgres:18.4")
                    .withDatabaseName("property_app")
                    .withUsername("postgres")
                    .withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", PG::getJdbcUrl);
        p.add("spring.datasource.username", () -> "application_role");
        p.add("spring.datasource.password", () -> "app_placeholder_2026");
        p.add("spring.flyway.url", PG::getJdbcUrl);
        p.add("spring.flyway.user", PG::getUsername);
        p.add("spring.flyway.password", PG::getPassword);
        p.add(
                "P017_MODEL_CATALOG_PATH",
                () ->
                        Path.of("src/test/resources/model-catalog-p017-test.json")
                                .toAbsolutePath()
                                .toString());
        p.add("P017_DISPATCH_ADVICE_ENABLED", () -> "true");
        p.add("P017_DISPATCH_ADVICE_SCOPES", () -> TENANT + "/" + COMMUNITY);
        p.add("service-auth.active-secret", () -> "test-service-auth-secret");
        p.add("app.seed.tenant-id", TENANT::toString);
        p.add("app.seed.community-id", COMMUNITY::toString);
    }

    private static final String DEPLOYMENT = "a".repeat(64);
    @Autowired MockMvc web;
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired DispatchAdviceWorker adviceWorker;
    @Autowired DispatchAdviceService adviceService;
    @Autowired AssistantModelDispatcher dispatcher;
    @Autowired AssistantModelService service;
    @Autowired TransactionTemplate tx;
    @MockitoBean AssistantModelRuntime runtime;
    @MockitoBean AssistantModelRuntimeStatusClient readiness;
    JdbcTemplate root;
    UUID manager;
    String username;

    private record Auth(Cookie session, Cookie xsrf) {
        RequestPostProcessor apply() {
            return request -> {
                request.setCookies(session, xsrf);
                request.addHeader("X-XSRF-TOKEN", xsrf.getValue());
                return request;
            };
        }
    }

    @BeforeEach
    void setup() {
        root =
                new JdbcTemplate(
                        new DriverManagerDataSource(
                                PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        root.update("DELETE FROM assistant_dispatch_advice");
        root.update("DELETE FROM assistant_gateway_run");
        root.update("DELETE FROM assistant_turn");
        root.update(
                "UPDATE assistant_model_setting SET"
                    + " model_id='deepseek-flash',version=1,updated_by=NULL,verified_turn_id=NULL,deployment_fingerprint=NULL,capability_fingerprint=NULL");
        when(runtime.deploymentProfile(anyString()))
                .thenAnswer(
                        call -> {
                            assertFalse(
                                    org.springframework.transaction.support
                                            .TransactionSynchronizationManager
                                            .isActualTransactionActive());
                            return DEPLOYMENT;
                        });
        manager = UUID.randomUUID();
        username = "m-" + manager.toString().substring(0, 8);
        account(TENANT, COMMUNITY, manager, username, "ROLE-001");
    }

    UUID completedProof(TenantContext scope, long revision, String model) {
        var id = UUID.randomUUID();
        root.update(
                """
INSERT INTO assistant_turn(turn_id,tenant_id,community_id,actor_id,request_key,model_id,model_config_revision,purpose,gateway_protocol)
VALUES (?,?,?,?,?,?,?,'CANDIDATE_CHECK',2)
""",
                id,
                scope.tenantId(),
                scope.communityId(),
                scope.operatorId(),
                UUID.randomUUID(),
                model,
                revision);
        root.update(
                """
INSERT INTO assistant_gateway_run(run_id,tenant_id,community_id,actor_id,status,started_at,finished_at,verified_deployment_fingerprint,verified_capability_fingerprint)
VALUES (?,?,?,?,'SUCCEEDED',now(),now(),?,?)
""",
                id,
                scope.tenantId(),
                scope.communityId(),
                scope.operatorId(),
                DEPLOYMENT,
                catalog.capabilityFingerprint(model));
        return id;
    }

    void account(UUID tenant, UUID community, UUID actor, String name, String role) {
        root.update(
                """
INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)
VALUES (?,?,?,?,?,?,'ACTIVE',0)
""",
                actor,
                tenant,
                community,
                name,
                name,
                encoder.encode(PASSWORD));
        root.update(
                "INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES (?,?,?,?)",
                UUID.randomUUID(),
                actor,
                tenant,
                role);
    }

    @Test
    void staffCanAcceptAndTrackDispatchAdvice() throws Exception {
        UUID staff = UUID.randomUUID();
        account(TENANT, COMMUNITY, staff, "cs-" + staff.toString().substring(0, 8), "ROLE-002");
        Auth a = login("cs-" + staff.toString().substring(0, 8));
        String advice = "/api/v1/staff-assistant/dispatch-advice";
        JsonNode context =
                body(
                        web.perform(get(advice + "/context").with(a.apply()))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(context.get("enabled").asBoolean());
        JsonNode turn =
                body(
                        web.perform(
                                        post(advice + "/turns")
                                                .with(a.apply())
                                                .header(
                                                        SESSION_HEADER,
                                                        context.get("sessionContext").asString())
                                                .header("Idempotency-Key", UUID.randomUUID()))
                                .andExpect(status().isAccepted())
                                .andReturn());
        assertEquals("deepseek-flash", turn.get("modelId").asString());
        assertEquals("CHECK_PENDING", turn.get("phase").asString());
        web.perform(get(advice + "/turns/" + turn.get("turnId").asString()).with(a.apply()))
                .andExpect(status().isOk());
    }

    @Test
    void runtimeStatusIsManagerOnlyAndDoesNotReturnSecrets() throws Exception {
        when(readiness.read())
                .thenReturn(
                        new AssistantModelRuntimeStatusClient.RuntimeStatus(
                                AssistantModelRuntimeStatusClient.Availability.AVAILABLE,
                                "degraded",
                                "ok",
                                Instant.parse("2026-11-23T10:00:00Z"),
                                new AssistantModelRuntimeStatusClient.ModelStatus(
                                        "deepseek-flash",
                                        true,
                                        "ACTIVE",
                                        true,
                                        8192,
                                        DEPLOYMENT,
                                        true,
                                        "api.deepseek.com",
                                        true,
                                        "MISSING_DEPLOYMENT_KEY")));
        Auth managerAuth = login(username);
        var body =
                body(
                        web.perform(
                                        get("/api/v1/staff-assistant/admin/model-runtime")
                                                .with(managerAuth.apply()))
                                .andExpect(status().isOk())
                                .andReturn());
        assertEquals("AVAILABLE", body.get("availability").asString());
        assertEquals("MISSING_DEPLOYMENT_KEY", body.get("model").get("failureCode").asString());
        assertEquals(DEPLOYMENT, body.get("model").get("deploymentFingerprint").asString());
        assertEquals("api.deepseek.com", body.get("model").get("gatewayHost").asString());
        assertFalse(body.toString().contains("sk-"));

        UUID staff = UUID.randomUUID();
        account(
                TENANT,
                COMMUNITY,
                staff,
                "readiness-" + staff.toString().substring(0, 8),
                "ROLE-002");
        Auth staffAuth = login("readiness-" + staff.toString().substring(0, 8));
        web.perform(
                        get("/api/v1/staff-assistant/admin/model-runtime")
                                .with(staffAuth.apply()))
                .andExpect(status().isForbidden());
    }

    Auth login(String name) throws Exception {
        var response =
                web.perform(
                                post("/api/v1/auth/internal/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                json.writeValueAsString(
                                                        java.util.Map.of(
                                                                "username",
                                                                name,
                                                                "password",
                                                                PASSWORD))))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        assertNotNull(response.getCookie("SESSION"));
        assertNotNull(response.getCookie("XSRF-TOKEN"));
        return new Auth(response.getCookie("SESSION"), response.getCookie("XSRF-TOKEN"));
    }

    @Test
    void currentCandidatesAreScopedReadOnlyAndUseNoModel() throws Exception {
        String path = "/api/v1/staff-assistant/dispatch-advice/current";
        UUID staffId = UUID.randomUUID(), repairer = UUID.randomUUID();
        String staffName = "staff-" + staffId.toString().substring(0, 8);
        String repairName = "repair-" + repairer.toString().substring(0, 8);
        account(TENANT, COMMUNITY, staffId, staffName, "ROLE-002");
        account(TENANT, COMMUNITY, repairer, repairName, "ROLE-004");
        Auth staff = login(staffName);
        root.update(
                "DELETE FROM work_order WHERE tenant_id=? AND community_id=?", TENANT, COMMUNITY);
        var none =
                web.perform(get(path).with(staff.apply())).andExpect(status().isOk()).andReturn();
        assertEquals("no-store", none.getResponse().getHeader("Cache-Control"));
        var empty = body(none);
        assertFalse(empty.get("hasPendingAssignment").asBoolean());
        assertEquals(0, empty.get("candidateNames").size());
        assertNotNull(java.time.Instant.parse(empty.get("readAt").asString()));
        UUID order = pendingWorkOrder();
        try {
            var present =
                    body(
                            web.perform(get(path).with(staff.apply()))
                                    .andExpect(status().isOk())
                                    .andReturn());
            assertTrue(present.get("hasPendingAssignment").asBoolean());
            assertTrue(present.get("candidateNames").toString().contains(repairName));
            web.perform(get(path).with(login(repairName).apply()))
                    .andExpect(status().isForbidden());
            web.perform(get(path).with(staff.apply()).header("X-Expected-Overview-Scope", "other"))
                    .andExpect(status().isForbidden());
            assertEquals(
                    0, root.queryForObject("SELECT count(*) FROM assistant_turn", Integer.class));
            verifyNoInteractions(runtime);
        } finally {
            root.update("DELETE FROM work_order WHERE id=?", order);
        }
    }

    JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsByteArray());
    }

    String context(Auth auth) throws Exception {
        return body(web.perform(get(SETTING).with(auth.apply()))
                        .andExpect(status().isOk())
                        .andReturn())
                .get("sessionContext")
                .asString();
    }

    JsonNode accept(Auth auth, String context, UUID key) throws Exception {
        return body(
                web.perform(
                                post(TURNS)
                                        .with(auth.apply())
                                        .header(SESSION_HEADER, context)
                                        .header("Idempotency-Key", key)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"purpose\":\"MODEL_CHECK\"}"))
                        .andExpect(status().isAccepted())
                        .andReturn());
    }

    @Test
    void settingExplainsUnboundBootstrapAndVerifiedBindingWithoutReturningFingerprint()
            throws Exception {
        Auth admin = login(username);
        JsonNode initial =
                body(
                        web.perform(get(SETTING).with(admin.apply()))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(initial.path("deploymentBound").isBoolean());
        assertFalse(initial.path("deploymentBound").asBoolean());
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        service.save(scope, 1, "deepseek-fixture", completedProof(scope, 1, "deepseek-fixture"));
        JsonNode bound =
                body(
                        web.perform(get(SETTING).with(admin.apply()))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(bound.path("deploymentBound").asBoolean());
        assertFalse(bound.toString().contains(DEPLOYMENT));
    }

    @Test
    void receiptLookupIsReadOnlyPrivateAndPurposeScopedAcrossRelogin() throws Exception {
        String modelPath = "/api/v1/staff-assistant/turn-receipts/";
        String advicePath = "/api/v1/staff-assistant/dispatch-advice/turn-receipts/";
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        UUID diagnosticKey = UUID.randomUUID(),
                candidateKey = UUID.randomUUID(),
                adviceKey = UUID.randomUUID();
        Auth initial = login(username);
        web.perform(get(modelPath + diagnosticKey).with(initial.apply()))
                .andExpect(status().isNotFound());
        var diagnostic = service.accept(scope, diagnosticKey);
        var candidate = service.diagnostic(scope, candidateKey, "deepseek-fixture", 1L);
        var advice = adviceService.accept(scope, adviceKey);
        int audits =
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE object_type='ASSISTANT_TURN'",
                        Integer.class);
        Auth admin = login(username);
        for (var expected :
                java.util.Map.of(
                                modelPath + diagnosticKey, diagnostic.turnId().toString(),
                                modelPath + candidateKey, candidate.turnId().toString(),
                                advicePath + adviceKey, advice.turnId().toString())
                        .entrySet()) {
            var result =
                    web.perform(get(expected.getKey()).with(admin.apply()))
                            .andExpect(status().isOk())
                            .andReturn();
            assertEquals("no-store", result.getResponse().getHeader("Cache-Control"));
            assertEquals(1, body(result).size());
            assertEquals(expected.getValue(), body(result).path("turnId").asString());
        }
        web.perform(get(modelPath + adviceKey).with(admin.apply()))
                .andExpect(status().isNotFound());
        web.perform(get(advicePath + candidateKey).with(admin.apply()))
                .andExpect(status().isNotFound());
        String name = "other-" + username;
        account(TENANT, COMMUNITY, UUID.randomUUID(), name, "ROLE-001");
        Auth other = login(name);
        web.perform(get(modelPath + diagnosticKey).with(other.apply()))
                .andExpect(status().isNotFound());
        web.perform(get(advicePath + adviceKey).with(other.apply()))
                .andExpect(status().isNotFound());
        assertEquals(3, root.queryForObject("SELECT count(*) FROM assistant_turn", Integer.class));
        assertEquals(
                audits,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE object_type='ASSISTANT_TURN'",
                        Integer.class));
        verifyNoInteractions(runtime);
    }

    @Test
    void queuedTurnKeepsModelAcrossSwitchAndReplay() throws Exception {
        var a = login(username);
        String session = context(a);
        var key = UUID.randomUUID();
        var first = accept(a, session, key);
        assertEquals("deepseek-flash", first.get("modelId").asString());
        UUID proofId =
                completedProof(
                        new TenantContext(TENANT, COMMUNITY, manager), 1, "deepseek-fixture");
        var changed =
                web.perform(
                                put(SETTING)
                                        .with(a.apply())
                                        .header(SESSION_HEADER, session)
                                        .header(REVISION_HEADER, 1)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                json.writeValueAsString(
                                                        java.util.Map.of(
                                                                "modelId",
                                                                "deepseek-fixture",
                                                                "verifiedTurnId",
                                                                proofId))))
                        .andExpect(status().isOk())
                        .andReturn();
        assertTrue(body(changed).get("changed").asBoolean());
        assertEquals(first, accept(a, session, key));
        var next = accept(a, session, UUID.randomUUID());
        UUID id = UUID.fromString(first.get("turnId").asString());
        UUID other = UUID.fromString(next.get("turnId").asString());
        when(runtime.probe(
                        any(),
                        anyString(),
                        anyLong(),
                        nullable(String.class),
                        any(java.time.Instant.class)))
                .thenReturn(AssistantModelRuntime.Receipt.verified("SUCCEEDED", DEPLOYMENT));
        dispatcher.dispatchOne();
        dispatcher.dispatchOne();
        dispatcher.dispatchOne();
        verify(runtime).probe(id, "deepseek-flash", 1, null, acceptedAt(id));
        verify(runtime).probe(other, "deepseek-fixture", 2, DEPLOYMENT, acceptedAt(other));
        verify(runtime).deploymentProfile("deepseek-fixture");
        verifyNoMoreInteractions(runtime);
        assertEquals(
                "SUCCEEDED",
                body(web.perform(get(TURNS + "/" + id).with(a.apply()))
                                .andExpect(status().isOk())
                                .andReturn())
                        .get("status")
                        .asString());
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action='MODEL_SETTING_CHANGED' AND"
                                + " actor_id=?",
                        Integer.class,
                        manager));
    }

    @Test
    void candidateHttpVerificationPromotesOnlyTheTestedTarget() throws Exception {
        var auth = login(username);
        var token = context(auth);
        UUID key = UUID.randomUUID();
        var request =
                post(TURNS)
                        .with(auth.apply())
                        .header(SESSION_HEADER, token)
                        .header(REVISION_HEADER, 1)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON);
        var preview =
                body(
                        web.perform(
                                        request.content(
                                                "{\"purpose\":\"CANDIDATE_CHECK\",\"modelId\":\"deepseek-fixture\"}"))
                                .andExpect(status().isAccepted())
                                .andReturn());
        var id = UUID.fromString(preview.get("turnId").asString());
        assertEquals("deepseek-fixture", preview.get("modelId").asString());
        assertEquals(1, preview.get("modelConfigRevision").asInt());
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        assertEquals("deepseek-flash", service.setting(scope, "test").modelId());
        web.perform(request.content("{\"purpose\":\"MODEL_CHECK\"}"))
                .andExpect(status().isConflict());
        when(runtime.checkCandidate(id, "deepseek-fixture", 1))
                .thenReturn(AssistantModelRuntime.Receipt.verified("SUCCEEDED", DEPLOYMENT));
        dispatcher.dispatchOne();
        verify(runtime).checkCandidate(id, "deepseek-fixture", 1);
        verifyNoMoreInteractions(runtime);
        var done =
                body(
                        web.perform(get(TURNS + "/" + id).with(auth.apply()))
                                .andExpect(status().isOk())
                                .andReturn());
        assertNotNull(java.time.Instant.parse(done.get("verificationExpiresAt").asString()));
        var updated =
                body(
                        web.perform(
                                        put(SETTING)
                                                .with(auth.apply())
                                                .header(SESSION_HEADER, token)
                                                .header(REVISION_HEADER, 1)
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        json.writeValueAsString(
                                                                java.util.Map.of(
                                                                        "modelId",
                                                                        "deepseek-fixture",
                                                                        "verifiedTurnId",
                                                                        id))))
                                .andExpect(status().isOk())
                                .andReturn());
        assertEquals(2, updated.get("modelConfigRevision").asInt());
        assertEquals("deepseek-fixture", service.setting(scope, "test").modelId());
    }

    @Test
    void refusedReceiptHasSafeReasonAndCannotAuthorizePromotion() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        var preview = service.diagnostic(scope, UUID.randomUUID(), "deepseek-fixture", 1L);
        when(runtime.checkCandidate(preview.turnId(), "deepseek-fixture", 1))
                .thenReturn(AssistantModelRuntime.Receipt.failed(AssistantFailure.PROVIDER_AUTH));
        dispatcher.dispatchOne();
        var outcome = service.get(scope, preview.turnId());
        assertEquals(AssistantFailure.PROVIDER_AUTH, outcome.failureReason());
        assertNull(outcome.verificationExpiresAt());
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 1, "deepseek-fixture", preview.turnId()));
        assertEquals("deepseek-flash", service.setting(scope, "test").modelId());
        assertEquals(
                0,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE actor_id=? AND"
                                + " action='MODEL_SETTING_CHANGED'",
                        Integer.class,
                        manager));
    }

    private UUID pendingWorkOrder() {
        UUID building = UUID.randomUUID(), unit = UUID.randomUUID(), order = UUID.randomUUID();
        root.update(
                "INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building,
                TENANT,
                COMMUNITY,
                "合成楼栋-" + building,
                building.toString().substring(0, 8));
        root.update(
                "INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)"
                        + " VALUES(?,?,?,?,?,60,0)",
                unit,
                TENANT,
                COMMUNITY,
                building,
                "101-" + unit);
        root.update(
                "INSERT INTO"
                    + " work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone,status)"
                    + " VALUES(?,?,?,?,?,?,?,'PENDING_ASSIGNMENT')",
                order,
                TENANT,
                COMMUNITY,
                unit,
                order.toString().substring(0, 12),
                "合成报修",
                "synthetic");
        return order;
    }

    @Test
    void anAttemptPersistsItsSingleAuthorizedActionBeforeTheModelCanReply() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        var id = adviceService.accept(scope, UUID.randomUUID()).turnId();
        when(runtime.decide(
                        eq(id),
                        eq("deepseek-flash"),
                        eq(1L),
                        eq("CHECK_PENDING"),
                        isNull(),
                        eq("CHECK_PENDING"),
                        isNull(),
                        eq(acceptedAt(id))))
                .thenAnswer(
                        call -> {
                            assertEquals(
                                    "CHECK_PENDING",
                                    root.queryForObject(
                                            "SELECT permitted_action FROM assistant_dispatch_advice"
                                                    + " WHERE run_id=? AND stage='SENDING'",
                                            String.class,
                                            id));
                            return AssistantModelRuntime.Receipt.ok("FINISH");
                        });
        adviceWorker.dispatchOne();
        assertEquals(
                AssistantFailure.INVALID_MODEL_OUTPUT,
                adviceService.get(scope, id).failureReason());
        assertEquals(0, eventCount(id, "DISPATCH_ADVICE_TOOL_READ"));
    }

    @Test
    void aSuccessfulLegacyReceiptCannotAuthorizeANewDeployment() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        var candidate = service.diagnostic(scope, UUID.randomUUID(), "deepseek-fixture", 1L);
        root.update(
                "UPDATE assistant_gateway_run SET"
                        + " status='SUCCEEDED',started_at=now(),finished_at=now() WHERE run_id=?",
                candidate.turnId());
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 1, "deepseek-fixture", candidate.turnId()));
        assertEquals(1, service.setting(scope, "fixture-session").modelConfigRevision());
    }

    @Test
    void migratedCandidateCanDrainButCannotBecomeAPromotionProof() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        String model = "deepseek-fixture";
        UUID id = UUID.randomUUID();
        root.update(
                """
INSERT INTO assistant_turn(turn_id,tenant_id,community_id,actor_id,request_key,model_id,model_config_revision,purpose,gateway_protocol)
VALUES(?,?,?,?,?,?,1,'CANDIDATE_CHECK',1)
""",
                id,
                TENANT,
                COMMUNITY,
                manager,
                UUID.randomUUID(),
                model);
        root.update(
                "INSERT INTO assistant_gateway_run(run_id,tenant_id,community_id,actor_id)"
                    + " VALUES(?,?,?,?)",
                id,
                TENANT,
                COMMUNITY,
                manager);
        when(runtime.checkLegacyCandidate(id, model, 1))
                .thenReturn(AssistantModelRuntime.Receipt.ok("SUCCEEDED"));
        dispatcher.dispatchOne();
        verify(runtime).checkLegacyCandidate(id, model, 1);
        verifyNoMoreInteractions(runtime);
        var view = service.get(scope, id);
        assertEquals("SUCCEEDED", view.status());
        assertNull(view.verificationExpiresAt());
        assertNull(
                root.queryForObject(
                        "SELECT verified_deployment_fingerprint FROM assistant_gateway_run WHERE"
                            + " run_id=?",
                        String.class,
                        id));
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 1, model, id));
        assertEquals(1, service.setting(scope, "test").modelConfigRevision());
        // Even a historical row containing a recovered fingerprint cannot become a protocol-2
        // credential.
        root.update(
                "UPDATE assistant_gateway_run SET"
                    + " verified_deployment_fingerprint=?,verified_capability_fingerprint=? WHERE"
                    + " run_id=?",
                DEPLOYMENT,
                catalog.capabilityFingerprint(model),
                id);
        assertNull(service.get(scope, id).verificationExpiresAt());
    }

    @Test
    void deploymentDriftRejectsOldProofAndSameModelCanBeReverifiedAndPinned() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        String model = "deepseek-fixture", changed = "b".repeat(64);
        UUID first = completedProof(scope, 1, model);
        when(runtime.deploymentProfile(model)).thenReturn(changed);
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 1, model, first));
        assertEquals(1, service.setting(scope, "test").modelConfigRevision());

        when(runtime.deploymentProfile(model)).thenReturn(DEPLOYMENT);
        service.save(scope, 1, model, first);
        UUID olderRun = service.accept(scope, UUID.randomUUID()).turnId();
        when(runtime.deploymentProfile(model)).thenReturn(changed);
        var preview = service.diagnostic(scope, UUID.randomUUID(), model, 2L);
        // Claim and finish the earlier admitted diagnostic before the independent new probe.
        when(runtime.probe(olderRun, model, 2, DEPLOYMENT, acceptedAt(olderRun)))
                .thenReturn(
                        AssistantModelRuntime.Receipt.failed(AssistantFailure.DEPLOYMENT_CHANGED));
        when(runtime.checkCandidate(preview.turnId(), model, 2))
                .thenReturn(AssistantModelRuntime.Receipt.verified("SUCCEEDED", changed));
        dispatcher.dispatchOne();
        dispatcher.dispatchOne();
        assertEquals(
                AssistantFailure.DEPLOYMENT_CHANGED, service.get(scope, olderRun).failureReason());
        var rebound = service.save(scope, 2, model, preview.turnId());
        assertTrue(rebound.changed());
        assertEquals(3, rebound.modelConfigRevision());
        var newRun = service.accept(scope, UUID.randomUUID()).turnId();
        when(runtime.probe(newRun, model, 3, changed, acceptedAt(newRun)))
                .thenReturn(AssistantModelRuntime.Receipt.ok("SUCCEEDED"));
        dispatcher.dispatchOne();
        verify(runtime).probe(newRun, model, 3, changed, acceptedAt(newRun));
        assertEquals("SUCCEEDED", service.get(scope, newRun).status());
    }

    @Test
    void oldWritersCannotChangeConfigurationOrClaimNewProtectedWork() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        service.save(scope, 1, "deepseek-fixture", completedProof(scope, 1, "deepseek-fixture"));
        UUID accepted = service.accept(scope, UUID.randomUUID()).turnId();
        assertEquals(
                0,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_claim_model_check()", Integer.class));
        assertEquals(
                accepted,
                root.queryForObject(
                        "SELECT run_id FROM assistant_claim_model_check_v2()", UUID.class));
        assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () ->
                        tx.executeWithoutResult(
                                ignored -> {
                                    service.setScope(scope);
                                    applicationDb.update(
                                            "UPDATE assistant_model_setting SET"
                                                    + " model_id='deepseek-flash',version=version+1"
                                                    + " WHERE tenant_id=? AND community_id=?",
                                            TENANT,
                                            COMMUNITY);
                                }));
        assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () ->
                        tx.executeWithoutResult(
                                ignored -> {
                                    service.setScope(scope);
                                    applicationDb.update(
                                            """
INSERT INTO assistant_turn(turn_id,tenant_id,community_id,actor_id,request_key,model_id,model_config_revision)
VALUES(?,?,?,?,?,'deepseek-fixture',2)
""",
                                            UUID.randomUUID(),
                                            TENANT,
                                            COMMUNITY,
                                            manager,
                                            UUID.randomUUID());
                                }));
        assertEquals(2, service.setting(scope, "test").modelConfigRevision());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void confirmedToolsCanResumeAndBothDecisionsKeepTheAdmittedBinding(boolean pending) {
        UUID work = pending ? pendingWorkOrder() : null;
        UUID staff = UUID.randomUUID(), repairer = UUID.randomUUID();
        account(TENANT, COMMUNITY, staff, "cs-" + staff.toString().substring(0, 8), "ROLE-002");
        String candidate = "repair-" + repairer.toString().substring(0, 8);
        account(TENANT, COMMUNITY, repairer, candidate, "ROLE-004");
        var scope = new TenantContext(TENANT, COMMUNITY, staff);
        var admin = new TenantContext(TENANT, COMMUNITY, manager);
        try {
            var id = adviceService.accept(scope, UUID.randomUUID()).turnId();
            when(runtime.decide(
                            id,
                            "deepseek-flash",
                            1,
                            "CHECK_PENDING",
                            null,
                            "CHECK_PENDING",
                            null,
                            acceptedAt(id)))
                    .thenReturn(AssistantModelRuntime.Receipt.ok("CHECK_PENDING"));
            when(runtime.decide(
                            id,
                            "deepseek-flash",
                            1,
                            "SELECT_NEXT",
                            pending,
                            pending ? "LIST_CANDIDATES" : "FINISH",
                            null,
                            acceptedAt(id)))
                    .thenReturn(
                            AssistantModelRuntime.Receipt.ok(
                                    pending ? "LIST_CANDIDATES" : "FINISH"));
            adviceWorker.dispatchOne();
            assertEquals(
                    "READY_TOOL",
                    root.queryForObject(
                            "SELECT stage FROM assistant_dispatch_advice WHERE run_id=?",
                            String.class,
                            id));
            // The next invocation reads committed DB state, including the step receipt. It never
            // resends step one.
            adviceWorker.dispatchOne();
            var checkpoint = adviceService.get(scope, id);
            assertEquals("SELECT_NEXT", checkpoint.phase());
            assertEquals(pending, checkpoint.hasPendingAssignment());
            service.save(
                    admin, 1, "deepseek-fixture", completedProof(admin, 1, "deepseek-fixture"));
            adviceWorker.dispatchOne();
            adviceWorker.dispatchOne();
            var done = adviceService.get(scope, id);
            assertEquals("SUCCEEDED", done.status());
            assertEquals(pending, done.currentHasPendingAssignment());
            assertEquals(pending ? "READ" : null, done.candidateLookupStatus());
            assertEquals(2, eventCount(id, "DISPATCH_ADVICE_DECISION_CONFIRMED"));
            assertEquals(pending ? 2 : 1, eventCount(id, "DISPATCH_ADVICE_TOOL_READ"));
            assertEquals(0, eventCount(id, "DISPATCH_ADVICE_TOOL_SKIPPED"));
            if (pending) {
                assertTrue(done.candidateNames().contains(candidate));
                root.update("UPDATE internal_account SET status='DISABLED' WHERE id=?", repairer);
                assertFalse(adviceService.get(scope, id).candidateNames().contains(candidate));
                root.update("UPDATE work_order SET status='CLOSED' WHERE id=?", work);
                assertFalse(adviceService.get(scope, id).currentHasPendingAssignment());
                assertNull(adviceService.get(scope, id).candidateNames());
            } else assertNull(done.candidateNames());
            verify(runtime)
                    .decide(
                            id,
                            "deepseek-flash",
                            1,
                            "CHECK_PENDING",
                            null,
                            "CHECK_PENDING",
                            null,
                            acceptedAt(id));
            verify(runtime)
                    .decide(
                            id,
                            "deepseek-flash",
                            1,
                            "SELECT_NEXT",
                            pending,
                            pending ? "LIST_CANDIDATES" : "FINISH",
                            null,
                            acceptedAt(id));
            verify(runtime).deploymentProfile("deepseek-fixture");
            verifyNoMoreInteractions(runtime);
            assertEquals(
                    "deepseek-fixture", adviceService.accept(scope, UUID.randomUUID()).modelId());
        } finally {
            if (work != null) root.update("DELETE FROM work_order WHERE id=?", work);
        }
    }

    @Test
    void unknownAttemptStopsWithoutResendAndRevokedStaffCannotRead() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        UUID key = UUID.randomUUID(), id = adviceService.accept(scope, key).turnId();
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.accept(scope, key));
        root.update(
                "UPDATE assistant_dispatch_advice SET"
                    + " stage='SENDING',permitted_action='CHECK_PENDING',attempt_id=?,started_at=now()-interval"
                    + " '2 minutes' WHERE run_id=?",
                UUID.randomUUID(),
                id);
        adviceWorker.dispatchOne();
        adviceWorker.dispatchOne();
        assertEquals(AssistantFailure.RESULT_UNKNOWN, adviceService.get(scope, id).failureReason());
        assertEquals(id, adviceService.accept(scope, key).turnId());
        verifyNoInteractions(runtime);
        root.update("UPDATE role_assignment SET effective_to=now() WHERE account_id=?", manager);
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> adviceService.get(scope, id));
    }

    @Test
    void queueClearedBeforeCandidateLookupIsDistinctFromAnEmptyRead() throws Exception {
        UUID order = pendingWorkOrder();
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        try {
            var id = adviceService.accept(scope, UUID.randomUUID()).turnId();
            when(runtime.decide(
                            id,
                            "deepseek-flash",
                            1,
                            "CHECK_PENDING",
                            null,
                            "CHECK_PENDING",
                            null,
                            acceptedAt(id)))
                    .thenReturn(AssistantModelRuntime.Receipt.ok("CHECK_PENDING"));
            when(runtime.decide(
                            id,
                            "deepseek-flash",
                            1,
                            "SELECT_NEXT",
                            true,
                            "LIST_CANDIDATES",
                            null,
                            acceptedAt(id)))
                    .thenReturn(AssistantModelRuntime.Receipt.ok("LIST_CANDIDATES"));
            adviceWorker.dispatchOne();
            adviceWorker.dispatchOne();
            adviceWorker.dispatchOne();
            root.update("UPDATE work_order SET status='CLOSED' WHERE id=?", order);
            adviceWorker.dispatchOne();
            root.update("UPDATE work_order SET status='PENDING_ASSIGNMENT' WHERE id=?", order);
            adviceWorker.dispatchOne();
            var result =
                    body(
                            web.perform(
                                            get("/api/v1/staff-assistant/dispatch-advice/turns/"
                                                            + id)
                                                    .with(login(username).apply()))
                                    .andExpect(status().isOk())
                                    .andReturn());
            assertTrue(result.get("hasPendingAssignment").asBoolean());
            assertTrue(result.get("currentHasPendingAssignment").asBoolean());
            assertNull(result.get("candidateNames"));
            assertAll(
                    () ->
                            assertEquals(
                                    "SKIPPED_QUEUE_CLEARED",
                                    result.path("candidateLookupStatus").asString("")),
                    () -> assertEquals(2, eventCount(id, "DISPATCH_ADVICE_DECISION_CONFIRMED")),
                    () -> assertEquals(1, eventCount(id, "DISPATCH_ADVICE_TOOL_READ")),
                    () -> assertEquals(1, eventCount(id, "DISPATCH_ADVICE_TOOL_SKIPPED")));
        } finally {
            root.update("DELETE FROM work_order WHERE id=?", order);
        }
    }

    private java.time.Instant acceptedAt(UUID turn) {
        return root.queryForObject(
                        "SELECT created_at FROM assistant_turn WHERE turn_id=?",
                        java.sql.Timestamp.class,
                        turn)
                .toInstant();
    }

    private int eventCount(UUID turn, String action) {
        return root.queryForObject(
                "SELECT count(*) FROM audit_event WHERE object_id=? AND action=?",
                Integer.class,
                turn,
                action);
    }

    @Test
    void toolAuditAndCheckpointRollbackAndRecoverTogether() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        var id = adviceService.accept(scope, UUID.randomUUID()).turnId();
        when(runtime.decide(
                        id,
                        "deepseek-flash",
                        1,
                        "CHECK_PENDING",
                        null,
                        "CHECK_PENDING",
                        null,
                        acceptedAt(id)))
                .thenReturn(AssistantModelRuntime.Receipt.ok("CHECK_PENDING"));
        adviceWorker.dispatchOne();
        root.execute(
                """
CREATE FUNCTION fail_p017_tool_audit() RETURNS trigger LANGUAGE plpgsql AS $$
  BEGIN IF NEW.action='DISPATCH_ADVICE_TOOL_READ' THEN RAISE EXCEPTION 'fixture'; END IF; RETURN NEW; END $$;
CREATE TRIGGER fail_p017_tool BEFORE INSERT ON audit_event FOR EACH ROW EXECUTE FUNCTION fail_p017_tool_audit()
""");
        try {
            assertThrows(
                    org.springframework.dao.DataAccessException.class, adviceWorker::dispatchOne);
            assertEquals(
                    "READY_TOOL",
                    root.queryForObject(
                            "SELECT stage FROM assistant_dispatch_advice WHERE run_id=?",
                            String.class,
                            id));
            assertEquals(1, eventCount(id, "DISPATCH_ADVICE_DECISION_CONFIRMED"));
            assertEquals(0, eventCount(id, "DISPATCH_ADVICE_TOOL_READ"));
        } finally {
            root.execute("DROP TRIGGER fail_p017_tool ON audit_event");
            root.execute("DROP FUNCTION fail_p017_tool_audit()");
        }
        var replacement =
                new DispatchAdviceWorker(
                        applicationDb, tx, adviceService, service, catalog, runtime, audit, false);
        try {
            replacement.dispatchOne();
        } finally {
            replacement.close();
        }
        assertEquals("SELECT_NEXT", adviceService.get(scope, id).phase());
        assertEquals(1, eventCount(id, "DISPATCH_ADVICE_TOOL_READ"));
        verify(runtime)
                .decide(
                        id,
                        "deepseek-flash",
                        1,
                        "CHECK_PENDING",
                        null,
                        "CHECK_PENDING",
                        null,
                        acceptedAt(id));
        verifyNoMoreInteractions(runtime);
    }

    @Test
    void revocationBeforeNextDecisionClosesWithoutSendingTheObservation() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        var id = adviceService.accept(scope, UUID.randomUUID()).turnId();
        when(runtime.decide(
                        id,
                        "deepseek-flash",
                        1,
                        "CHECK_PENDING",
                        null,
                        "CHECK_PENDING",
                        null,
                        acceptedAt(id)))
                .thenReturn(AssistantModelRuntime.Receipt.ok("CHECK_PENDING"));
        adviceWorker.dispatchOne();
        adviceWorker.dispatchOne();
        assertEquals("SELECT_NEXT", adviceService.get(scope, id).phase());
        root.update("UPDATE role_assignment SET effective_to=now() WHERE account_id=?", manager);
        adviceWorker.dispatchOne();
        assertEquals(
                "ACCESS_CHANGED",
                root.queryForObject(
                        "SELECT failure_reason FROM assistant_dispatch_advice WHERE run_id=?",
                        String.class,
                        id));
        verify(runtime)
                .decide(
                        id,
                        "deepseek-flash",
                        1,
                        "CHECK_PENDING",
                        null,
                        "CHECK_PENDING",
                        null,
                        acceptedAt(id));
        verifyNoMoreInteractions(runtime);
    }

    @Test
    void policyMustExplicitlyNameCurrentTenantAndCommunity() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        assertTrue(adviceService.permits(scope));
        assertFalse(adviceService.permits(new TenantContext(TENANT, UUID.randomUUID(), manager)));
        for (String invalid :
                java.util.List.of("", TENANT + "/*", TENANT + "/" + COMMUNITY + ",bad")) {
            assertFalse(
                    new DispatchAdviceService(applicationDb, service, null, null, true, invalid)
                            .permits(scope));
        }
    }

    @Test
    void promotingRequiresSuccessfulCurrentCandidateProofFromSameActorWithinTenMinutes() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        String model = "deepseek-fixture";
        UUID key = UUID.randomUUID();
        var preview = service.diagnostic(scope, key, model, 1L);
        assertEquals("deepseek-flash", service.setting(scope, "test").modelId());
        assertNull(preview.verificationExpiresAt());
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 1, model, null));
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 1, model, preview.turnId()));
        when(runtime.checkCandidate(preview.turnId(), model, 1))
                .thenReturn(AssistantModelRuntime.Receipt.verified("SUCCEEDED", DEPLOYMENT));
        dispatcher.dispatchOne();
        assertNotNull(service.get(scope, preview.turnId()).verificationExpiresAt());
        assertEquals(preview.turnId(), service.diagnostic(scope, key, model, 1L).turnId());
        var alternate = UUID.randomUUID();
        account(
                TENANT,
                COMMUNITY,
                alternate,
                "other-" + alternate.toString().substring(0, 8),
                "ROLE-001");
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () ->
                        service.save(
                                new TenantContext(TENANT, COMMUNITY, alternate),
                                1,
                                model,
                                preview.turnId()));
        var saved = service.save(scope, 1, model, preview.turnId());
        assertEquals(2, saved.modelConfigRevision());
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 1, model, preview.turnId()));
        UUID stale = completedProof(scope, 2, "deepseek-flash");
        root.update(
                "UPDATE assistant_gateway_run SET finished_at=now()-interval '11 minutes' WHERE"
                        + " run_id=?",
                stale);
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.save(scope, 2, "deepseek-flash", stale));
        assertEquals(2, service.setting(scope, "test").modelConfigRevision());
    }

    @Test
    void ambiguousWritesHaveNoConfigurationAuditOrRunEffects() throws Exception {
        var auth = login(username);
        var token = context(auth);
        var cookie =
                auth.session().getName()
                        + "="
                        + auth.session().getValue()
                        + "; "
                        + auth.xsrf().getName()
                        + "="
                        + auth.xsrf().getValue();
        var client = HttpClient.newHttpClient();
        var template =
                HttpRequest.newBuilder()
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json")
                        .header("Cookie", cookie)
                        .header("X-XSRF-TOKEN", auth.xsrf().getValue())
                        .header(SESSION_HEADER, token);
        var setting =
                template.copy()
                        .uri(URI.create("http://127.0.0.1:" + port + SETTING))
                        .header(REVISION_HEADER, "1")
                        .PUT(
                                HttpRequest.BodyPublishers.ofString(
                                        "{\"modelId\":\"deepseek-flash\",\"modelId\":\"deepseek-fixture\"}"))
                        .build();
        var turn =
                template.copy()
                        .uri(URI.create("http://127.0.0.1:" + port + TURNS))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .POST(
                                HttpRequest.BodyPublishers.ofString(
                                        "{\"purpose\":\"UNSUPPORTED\",\"purpose\":\"MODEL_CHECK\"}"))
                        .build();
        var settingStatus =
                client.send(setting, HttpResponse.BodyHandlers.discarding()).statusCode();
        var turnStatus = client.send(turn, HttpResponse.BodyHandlers.discarding()).statusCode();
        assertAll(
                () -> assertEquals(400, settingStatus),
                () -> assertEquals(400, turnStatus),
                () ->
                        assertEquals(
                                1L,
                                root.queryForObject(
                                        "SELECT version FROM assistant_model_setting WHERE"
                                                + " tenant_id=? AND community_id=?",
                                        Long.class,
                                        TENANT,
                                        COMMUNITY)),
                () ->
                        assertEquals(
                                0,
                                root.queryForObject(
                                        "SELECT count(*) FROM audit_event WHERE actor_id=? AND"
                                            + " action IN"
                                            + " ('MODEL_SETTING_CHANGED','MODEL_CHECK_ACCEPTED')",
                                        Integer.class,
                                        manager)),
                () ->
                        assertEquals(
                                0,
                                root.queryForObject(
                                        "SELECT count(*) FROM assistant_gateway_run WHERE"
                                                + " actor_id=?",
                                        Integer.class,
                                        manager)));
    }

    @Test
    void rejectsStaleScopeOrVersionAndDoesNotBumpForNoop() throws Exception {
        var a = login(username);
        var token = context(a);
        var fresh = login(username);
        web.perform(
                        put(SETTING)
                                .with(fresh.apply())
                                .header(SESSION_HEADER, token)
                                .header(REVISION_HEADER, 1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"modelId\":\"deepseek-fixture\"}"))
                .andExpect(status().isForbidden());
        web.perform(get(SETTING).with(a.apply()).header("X-Expected-Overview-Scope", "other"))
                .andExpect(status().isForbidden());
        var saved =
                web.perform(
                                put(SETTING)
                                        .with(a.apply())
                                        .header(SESSION_HEADER, token)
                                        .header(REVISION_HEADER, 1)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"modelId\":\"deepseek-flash\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        assertFalse(body(saved).get("changed").asBoolean());
        web.perform(
                        put(SETTING)
                                .with(a.apply())
                                .header(SESSION_HEADER, token)
                                .header(REVISION_HEADER, 2)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"modelId\":\"deepseek-fixture\"}"))
                .andExpect(status().isConflict());
        web.perform(
                        put(SETTING)
                                .with(a.apply())
                                .header(SESSION_HEADER, token)
                                .header(REVISION_HEADER, 1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"modelId\":\"deepseek-retired\"}"))
                .andExpect(status().isUnprocessableEntity());
        web.perform(
                        put(SETTING)
                                .with(a.apply())
                                .header(SESSION_HEADER, token)
                                .header(REVISION_HEADER, 1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"modelId\":\"deepseek-fixture\",\"tenantId\":\"other\"}"))
                .andExpect(status().isUnprocessableEntity());
        web.perform(
                        put(SETTING)
                                .cookie(a.session())
                                .header(SESSION_HEADER, token)
                                .header(REVISION_HEADER, 1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"modelId\":\"deepseek-fixture\"}"))
                .andExpect(status().isForbidden());
        assertEquals(
                0,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action='MODEL_SETTING_CHANGED' AND"
                                + " actor_id=?",
                        Integer.class,
                        manager));
    }

    @Test
    void unauthorizedUsersCannotReadSetOrExecuteAndManagerCannotReadAnotherTurn() throws Exception {
        var a = login(username);
        var token = context(a);
        var turn = accept(a, token, UUID.randomUUID()).get("turnId").asString();
        String b = "b-" + username, c = "c-" + username;
        account(TENANT, COMMUNITY, UUID.randomUUID(), b, "ROLE-001");
        account(TENANT, COMMUNITY, UUID.randomUUID(), c, "ROLE-003");
        var other = login(b);
        var finance = login(c);
        web.perform(get(SETTING).with(finance.apply())).andExpect(status().isForbidden());
        web.perform(
                        post(TURNS)
                                .with(finance.apply())
                                .header(SESSION_HEADER, token)
                                .header("Idempotency-Key", UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"purpose\":\"MODEL_CHECK\"}"))
                .andExpect(status().isForbidden());
        web.perform(get(TURNS + "/" + turn).with(other.apply())).andExpect(status().isNotFound());
        root.update("UPDATE role_assignment SET effective_to=now() WHERE account_id=?", manager);
        dispatcher.dispatchOne();
        verifyNoInteractions(runtime);
        assertEquals(
                "FAILED",
                root.queryForObject(
                        "SELECT status FROM assistant_gateway_run WHERE run_id=?",
                        String.class,
                        UUID.fromString(turn)));
    }

    @Test
    void competingTransactionsPinTheModelAtCommitInEitherOrder() throws Exception {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (boolean acceptFirst : new boolean[] {true, false}) {
                long revision = acceptFirst ? 1 : 2;
                String destination = acceptFirst ? "deepseek-fixture" : "deepseek-flash";
                UUID proofId = completedProof(scope, revision, destination);
                var ready = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                var otherStarted = new CountDownLatch(1);
                var pid = new java.util.concurrent.atomic.AtomicInteger();
                var writerPid = new java.util.concurrent.atomic.AtomicInteger();
                var turn =
                        new java.util.concurrent.atomic.AtomicReference<
                                AssistantModelService.Turn>();
                try {
                    var first =
                            pool.submit(
                                    () ->
                                            tx.executeWithoutResult(
                                                    unused -> {
                                                        pid.set(appPid());
                                                        if (acceptFirst)
                                                            turn.set(
                                                                    service.accept(
                                                                            scope,
                                                                            UUID.randomUUID()));
                                                        else
                                                            service.save(
                                                                    scope,
                                                                    revision,
                                                                    destination,
                                                                    proofId);
                                                        ready.countDown();
                                                        await(release);
                                                    }));
                    await(ready);
                    var second =
                            pool.submit(
                                    () ->
                                            tx.executeWithoutResult(
                                                    unused -> {
                                                        writerPid.set(appPid());
                                                        otherStarted.countDown();
                                                        if (acceptFirst)
                                                            service.save(
                                                                    scope,
                                                                    revision,
                                                                    destination,
                                                                    proofId);
                                                        else
                                                            turn.set(
                                                                    service.accept(
                                                                            scope,
                                                                            UUID.randomUUID()));
                                                    }));
                    await(otherStarted);
                    long until = System.nanoTime() + Duration.ofSeconds(7).toNanos();
                    while (!Boolean.TRUE.equals(
                            root.queryForObject(
                                    "SELECT ?=ANY(pg_blocking_pids(?))",
                                    Boolean.class,
                                    pid.get(),
                                    writerPid.get()))) {
                        if (System.nanoTime() > until)
                            fail("expected concurrent caller to block on the scope setting");
                        Thread.sleep(15);
                    }
                    release.countDown();
                    first.get(8, TimeUnit.SECONDS);
                    second.get(8, TimeUnit.SECONDS);
                    assertEquals("deepseek-flash", turn.get().modelId());
                    assertEquals(acceptFirst ? 1 : 3, turn.get().modelConfigRevision());
                } finally {
                    release.countDown();
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Autowired JdbcTemplate applicationDb;

    private int appPid() {
        return applicationDb.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private static void await(CountDownLatch l) {
        try {
            assertTrue(l.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void auditFailureRollsBackSettingAndExpiredClaimIsNeverResent() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        root.execute(
                """
CREATE FUNCTION fail_p017_test_audit() RETURNS trigger LANGUAGE plpgsql AS $$
  BEGIN IF NEW.action='MODEL_SETTING_CHANGED' THEN RAISE EXCEPTION 'injected audit failure'; END IF; RETURN NEW; END $$;
CREATE TRIGGER fail_p017_test BEFORE INSERT ON audit_event FOR EACH ROW EXECUTE FUNCTION fail_p017_test_audit()
""");
        try {
            assertThrows(
                    org.springframework.dao.DataAccessException.class,
                    () ->
                            service.save(
                                    scope,
                                    1,
                                    "deepseek-fixture",
                                    completedProof(scope, 1, "deepseek-fixture")));
        } finally {
            root.execute("DROP TRIGGER fail_p017_test ON audit_event");
            root.execute("DROP FUNCTION fail_p017_test_audit()");
        }
        assertEquals(1, service.setting(scope, "test").modelConfigRevision());
        var id = service.accept(scope, UUID.randomUUID()).turnId();
        root.update(
                "UPDATE assistant_gateway_run SET status='RUNNING',started_at=now()-interval '2"
                        + " minutes' WHERE run_id=?",
                id);
        dispatcher.dispatchOne();
        verify(runtime).deploymentProfile("deepseek-fixture");
        verifyNoMoreInteractions(runtime);
        assertEquals("FAILED", service.get(scope, id).status());
    }

    @Test
    void deletingAnEmptyCommunityRemovesOnlyItsPreprovisionedSetting() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        service.save(scope, 1, "deepseek-fixture", completedProof(scope, 1, "deepseek-fixture"));
        var turn = service.accept(scope, UUID.randomUUID());
        var tenant = UUID.randomUUID();
        var community = UUID.randomUUID();
        root.update("INSERT INTO tenant(id,name) VALUES (?,'temporary')", tenant);
        root.update(
                "INSERT INTO community(id,tenant_id,name) VALUES (?,?,'temporary')",
                community,
                tenant);
        String ownSetting =
                "SELECT count(*) FROM assistant_model_setting WHERE tenant_id=? AND community_id=?";
        assertEquals(1, root.queryForObject(ownSetting, Integer.class, tenant, community));
        assertEquals(
                1,
                root.update("DELETE FROM community WHERE id=? AND tenant_id=?", community, tenant));
        assertEquals(0, root.queryForObject(ownSetting, Integer.class, tenant, community));
        assertEquals(2, service.setting(scope, "test").modelConfigRevision());
        assertEquals(turn, service.get(scope, turn.turnId()));
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE action='MODEL_SETTING_CHANGED' AND"
                                + " actor_id=?",
                        Integer.class,
                        manager));
    }

    @Test
    void isolatedCommunityCannotSeeOrChangeAnotherCommunityAndLostReplyStaysFailed() {
        var ours = new TenantContext(TENANT, COMMUNITY, manager);
        var tenant = UUID.randomUUID();
        var community = UUID.randomUUID();
        var actor = UUID.randomUUID();
        root.update("INSERT INTO tenant(id,name) VALUES (?,'other')", tenant);
        root.update(
                "INSERT INTO community(id,tenant_id,name) VALUES (?,?,'other')", community, tenant);
        account(tenant, community, actor, "other-" + username, "ROLE-001");
        var other = new TenantContext(tenant, community, actor);
        assertEquals("deepseek-flash", service.setting(other, "test").modelId());
        service.save(other, 1, "deepseek-fixture", completedProof(other, 1, "deepseek-fixture"));
        root.update("UPDATE community SET status='INACTIVE' WHERE id=?", community);
        root.update("UPDATE community SET status='ACTIVE' WHERE id=?", community);
        assertEquals(2, service.setting(other, "test").modelConfigRevision());
        root.update("DELETE FROM assistant_model_setting WHERE community_id=?", community);
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.accept(other, UUID.randomUUID()));
        root.update(
                "INSERT INTO assistant_model_setting(tenant_id,community_id,model_id) VALUES"
                        + " (?,?,'deepseek-fixture')",
                tenant,
                community);
        var original = service.accept(ours, UUID.randomUUID());
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> service.get(other, original.turnId()));
        assertEquals("deepseek-fixture", service.setting(other, "test").modelId());
        assertEquals("deepseek-flash", service.setting(ours, "test").modelId());
        when(runtime.probe(
                        any(),
                        anyString(),
                        anyLong(),
                        nullable(String.class),
                        any(java.time.Instant.class)))
                .thenReturn(AssistantModelRuntime.Receipt.failed(AssistantFailure.RESULT_UNKNOWN));
        dispatcher.dispatchOne();
        dispatcher.dispatchOne();
        verify(runtime, times(1))
                .probe(original.turnId(), "deepseek-flash", 1, null, acceptedAt(original.turnId()));
        assertEquals("FAILED", service.get(ours, original.turnId()).status());
    }

    @Autowired AssistantModelCatalog catalog;
    @Autowired com.propertyagent.server.operations.api.AuditEventService audit;

    @Test
    void admissionSwitchDrainsKnownRunsAndAllTablesDenyMissingScope() {
        var scope = new TenantContext(TENANT, COMMUNITY, manager);
        UUID key = UUID.randomUUID();
        var accepted = service.accept(scope, key);
        var stopped =
                new AssistantModelService(
                        applicationDb,
                        catalog,
                        audit,
                        runtime,
                        mock(AssistantModelRuntimeStatusClient.class),
                        tx,
                        false);
        assertEquals(accepted.turnId(), tx.execute(status -> stopped.accept(scope, key)).turnId());
        assertThrows(
                com.propertyagent.server.shared.BusinessException.class,
                () -> tx.execute(status -> stopped.accept(scope, UUID.randomUUID())));
        for (String table :
                java.util.List.of(
                        "assistant_model_setting", "assistant_turn", "assistant_gateway_run")) {
            assertEquals(
                    0,
                    applicationDb.queryForObject("SELECT count(*) FROM " + table, Integer.class));
        }
        when(runtime.probe(
                        accepted.turnId(),
                        accepted.modelId(),
                        accepted.modelConfigRevision(),
                        null,
                        acceptedAt(accepted.turnId())))
                .thenReturn(AssistantModelRuntime.Receipt.verified("SUCCEEDED", DEPLOYMENT));
        dispatcher.dispatchOne();
        assertEquals("SUCCEEDED", service.get(scope, accepted.turnId()).status());
    }
}
