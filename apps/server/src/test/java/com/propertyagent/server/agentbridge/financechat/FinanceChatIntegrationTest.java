package com.propertyagent.server.agentbridge.financechat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.propertyagent.server.agentbridge.queryloop.LoopToolAuthority;
import com.propertyagent.server.agentbridge.queryloop.AssistantChatQuota;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.*;
import com.propertyagent.server.agentbridge.queryloop.StaffToolCatalog;
import com.propertyagent.server.agentbridge.toolapi.StaffFinanceToolController;
import com.propertyagent.server.billing.api.StaffBillDrilldownQuery;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "app.background-dispatchers.scheduling-enabled=false")
@AutoConfigureMockMvc
class FinanceChatIntegrationTest {
    static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    static final UUID ORIGINAL_TENANT = UUID.randomUUID(), ORIGINAL_COMMUNITY = UUID.randomUUID();
    static final UUID OTHER_COMMUNITY = UUID.randomUUID(), OTHER_TENANT = UUID.randomUUID();
    static final UUID OTHER_TENANT_COMMUNITY = UUID.randomUUID();
    static final String BASE = "/api/v1/staff-assistant/finance-chat";
    static final String PASSWORD = UUID.randomUUID().toString();

    @Container
    static final PostgreSQLContainer<?> PG =
            new PostgreSQLContainer<>("postgres:18.4")
                    .withDatabaseName("property_app")
                    .withUsername("postgres")
                    .withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry p) {
        String historyScopes = TENANT + "/" + COMMUNITY + "," + TENANT + "/" + OTHER_COMMUNITY
                + "," + OTHER_TENANT + "/" + OTHER_TENANT_COMMUNITY;
        p.add("P017_CHAT_HISTORY_SCOPES", () -> historyScopes);
        p.add("P017_CHAT_CONTEXT_SCOPES", () -> TENANT + "/" + COMMUNITY);
        p.add("P017_CHAT_CLARIFY_ENABLED", () -> true);
        p.add("P017_CHAT_STREAM_ENABLED", () -> true);
        p.add("P017_QUERY_LOOP_SCOPES", () -> historyScopes);
        p.add(
                "P017_FINANCE_CHAT_SCOPES",
                () -> historyScopes + "," + ORIGINAL_TENANT + "/" + ORIGINAL_COMMUNITY);
        p.add("spring.datasource.url", PG::getJdbcUrl);
        p.add("spring.datasource.username", () -> "application_role");
        p.add("spring.datasource.password", () -> "app_placeholder_2026");
        p.add("spring.flyway.url", PG::getJdbcUrl);
        p.add("spring.flyway.user", PG::getUsername);
        p.add("spring.flyway.password", PG::getPassword);
        p.add("service-auth.active-secret", () -> "test-service-auth-secret");
        p.add("app.seed.tenant-id", TENANT::toString);
        p.add("app.seed.community-id", COMMUNITY::toString);
        p.add(
                "P017_MODEL_CATALOG_PATH",
                () ->
                        Path.of("src/test/resources/model-catalog-p017-chat-test.json")
                                .toAbsolutePath()
                                .toString());
    }

    @Autowired MockMvc web;
    @Autowired JdbcTemplate app;
    @Autowired FinanceChatService chat;
    @MockitoBean StaffQueryLoopClient runtime;
    @MockitoSpyBean LoopToolAuthority authority;
    @Autowired StaffToolCatalog catalog;
    @Autowired StaffFinanceToolController tools;
    @Autowired PlatformTransactionManager transactions;
    static final String FP = "a".repeat(64);
    @MockitoSpyBean StaffUnpaidQuery billing;
    @MockitoBean StaffBillDrilldownQuery drill;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    JdbcTemplate root;

    @BeforeEach
    void rootConnection() {
        when(runtime.profile(anyString())).thenReturn(FP);
        root =
                new JdbcTemplate(
                        new DriverManagerDataSource(
                                PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
    }

    record Actor(UUID id, Cookie session, Cookie csrf, String token) {
        RequestPostProcessor auth() {
            return r -> {
                r.setCookies(session, csrf);
                r.addHeader("X-XSRF-TOKEN", csrf.getValue());
                return r;
            };
        }
    }

    Actor login(String role) throws Exception {
        return loginRoles(role);
    }

    Actor loginRoles(String... roles) throws Exception {
        UUID id = UUID.randomUUID();
        return authenticate(
                id, seedAccount(new TenantContext(TENANT, COMMUNITY, id), roles), roles[0]);
    }

    private String seedAccount(TenantContext scope, String... roles) {
        String name = "t03-" + scope.operatorId().toString().substring(0, 8);
        root.update(
                "INSERT INTO"
                    + " internal_account(id,tenant_id,community_id,username,display_name,password_hash,status)"
                    + " VALUES(?,?,?,?,?,?,'ACTIVE')",
                scope.operatorId(),
                scope.tenantId(),
                scope.communityId(),
                name,
                name,
                encoder.encode(PASSWORD));
        for (String role : roles) {
            root.update(
                    "INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                    UUID.randomUUID(),
                    scope.operatorId(),
                    scope.tenantId(),
                    role);
        }
        return name;
    }

    private Actor authenticate(UUID id, String name, String role) throws Exception {
        var response =
                web.perform(
                                post("/api/v1/auth/internal/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                json.writeValueAsBytes(
                                                        Map.of(
                                                                "username",
                                                                name,
                                                                "password",
                                                                PASSWORD))))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        var auth =
                new Actor(
                        id, response.getCookie("SESSION"), response.getCookie("XSRF-TOKEN"), null);
        var context =
                json.readTree(
                        web.perform(get(BASE + "/context").with(auth.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertTrue(context.path("enabled").asBoolean());
        assertEquals(!role.equals("ROLE-002"), context.get("canQuery").asBoolean());
        return new Actor(id, auth.session, auth.csrf, context.get("sessionContext").asString());
    }

    @Test
    void customerCanUseReadOnlyWorkOrderToolsButCannotReadFinancialDetails() throws Exception {
        var staff = login("ROLE-002");
        var turn =
                UUID.fromString(
                        postTurn(
                                        staff,
                                        UUID.randomUUID(),
                                        ask(
                                                Map.of(
                                                        "question", "查今天逾期工单",
                                                        "startConversation", true)),
                                        202)
                                .get("turnId")
                                .asString());
        var denied =
                assertThrows(
                        BusinessException.class,
                        () ->
                                tools.read(
                                        StaffToolCatalog.UNPAID,
                                        "agent-runtime",
                                        envelope(staff, turn, Map.of("period", "2026-03"))));
        assertEquals(403, denied.getStatus().value());
        web.perform(get(BASE + "/turns/" + UUID.randomUUID()).with(staff.auth()))
                .andExpect(status().isNotFound());
    }

    JsonNode postTurn(Actor actor, UUID key, String body, int expected) throws Exception {
        var response =
                web.perform(
                                post(BASE + "/turns")
                                        .with(actor.auth())
                                        .header("Idempotency-Key", key.toString())
                                        .header("X-Expected-Staff-Session", actor.token())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().is(expected))
                        .andReturn()
                        .getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    @Test
    void limitedAdmissionIsConcurrentAndCountsDownstreamFailureWithoutChargingReplays() throws Exception {
        var actor = login("ROLE-003");
        var first = UUID.randomUUID();
        String question = ask(Map.of("question", "查2026-03未缴物业费"));
        when(runtime.profile(anyString())).thenThrow(new RemoteFailure("SERVICE_UNAVAILABLE", true));
        var one = postTurn(actor, first, question, 200);
        assertEquals("FAILED", one.path("status").asString());

        var executor = Executors.newFixedThreadPool(11);
        var ready = new CountDownLatch(1);
        int accepted = 0;
        try {
            var futures = new ArrayList<Future<org.springframework.mock.web.MockHttpServletResponse>>();
            for (int i = 0; i < 11; i++) {
                futures.add(executor.submit(() -> {
                    ready.await();
                    return web.perform(post(BASE + "/turns").with(actor.auth())
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .header("X-Expected-Staff-Session", actor.token())
                                    .contentType(MediaType.APPLICATION_JSON).content(question))
                            .andReturn().getResponse();
                }));
            }
            ready.countDown();
            for (var future : futures) {
                var result = future.get(30, TimeUnit.SECONDS);
                if (result.getStatus() == 200) {
                    assertEquals("FAILED", json.readTree(result.getContentAsByteArray()).path("status").asString());
                    accepted++;
                } else {
                    assertEquals(429, result.getStatus());
                    assertEquals("RATE_LIMITED", json.readTree(result.getContentAsByteArray()).path("code").asString());
                    assertTrue(Integer.parseInt(result.getHeader("Retry-After")) > 0);
                }
            }
        } finally {
            executor.shutdownNow();
        }
        assertEquals(9, accepted);
        assertEquals(one.path("turnId"), postTurn(actor, first, question, 200).path("turnId"));
        assertEquals(10L, root.queryForObject(
                "SELECT count(*) FROM assistant_chat_quota_event WHERE actor_id=? AND step_no=0",
                Long.class, actor.id()));
        verify(runtime, times(10)).profile("deepseek-flash");
        verify(runtime, never()).start(any());
    }

    @Test
    void actorHourlyAndDailyWindowsBlockAfterTheShorterWindowsClear() throws Exception {
        var hourly = login("ROLE-003");
        var daily = login("ROLE-003");
        String seed = """
                INSERT INTO assistant_chat_quota_event(tenant_id,community_id,actor_id,bucket_id,turn_id,step_no,occurred_at)
                SELECT ?,?,?,'00000000-0000-0000-0000-000000000000',gen_random_uuid(),0,
                       statement_timestamp()-make_interval(mins=>?)
                FROM generate_series(1,?)
                """;
        root.update(seed, TENANT, COMMUNITY, hourly.id(), 5, 120);
        root.update(seed, TENANT, COMMUNITY, daily.id(), 120, 600);
        for (var actor : List.of(hourly, daily)) {
            var response = web.perform(post(BASE + "/turns").with(actor.auth())
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .header("X-Expected-Staff-Session", actor.token())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(ask(Map.of("question", "查2026-03未缴"))))
                    .andExpect(status().isTooManyRequests()).andReturn().getResponse();
            var retry = Long.parseLong(response.getHeader("Retry-After"));
            assertTrue(actor == hourly ? retry > 3200 && retry <= 3300
                    : retry > 79000 && retry <= 79200);
        }
        verify(runtime, never()).profile(anyString());
    }

    @Test
    void terminalModelAuditAndHistoryAreStoredOnceAndCascadeWithTheTurn() throws Exception {
        var actor = login("ROLE-003");
        UUID turn = UUID.fromString(postTurn(actor, UUID.randomUUID(),
                ask(Map.of("startConversation", true, "question", "三月未缴")),
                202).path("turnId").asString());
        var call = new ModelCall(1, null, "deepseek-flash", "staff-query-loop-reason-v2",
                null, 7, 120, "stop", "FINAL", false);
        when(runtime.poll(turn)).thenReturn(new Progress(turn, "SUCCEEDED", List.of(), 1,
                "合成答复", null, null, null, List.of(call)));
        assertEquals("合成答复", read(actor, turn, 200).path("displayContent").asString());
        assertEquals("合成答复", read(actor, turn, 200).path("displayContent").asString());
        assertEquals(List.of("合成答复", "三月未缴"), root.queryForList(
                "SELECT content FROM assistant_chat_message WHERE turn_id=? ORDER BY role", String.class, turn));
        assertNull(root.queryForObject(
                "SELECT display_question FROM assistant_finance_chat_turn WHERE turn_id=?", String.class, turn));
        awaitModelCalls(turn, 1);
        assertNull(root.queryForObject(
                "SELECT input_tokens FROM assistant_chat_model_call WHERE turn_id=?", Integer.class, turn));
        assertEquals(7, root.queryForObject(
                "SELECT output_tokens FROM assistant_chat_model_call WHERE turn_id=?", Integer.class, turn));
        assertEquals(0L, app.queryForObject(
                "SELECT count(*) FROM assistant_chat_model_call WHERE turn_id=?", Long.class, turn));
        root.update("DELETE FROM assistant_finance_chat_turn WHERE turn_id=?", turn);
        assertEquals(0L, root.queryForObject(
                "SELECT count(*) FROM assistant_chat_conversation WHERE conversation_id=?", Long.class, turn));
        assertEquals(0L, root.queryForObject(
                "SELECT count(*) FROM assistant_chat_message WHERE turn_id=?", Long.class, turn));
        assertEquals(0L, root.queryForObject(
                "SELECT count(*) FROM assistant_chat_model_call WHERE turn_id=?", Long.class, turn));
    }

    @Test
    void typedOverdueAnswerRestoresCardAndRetainsOriginalPeriod() throws Exception {
        var actor = login("ROLE-003");
        UUID first = UUID.fromString(postTurn(actor, UUID.randomUUID(),
                ask(Map.of("startConversation", true, "question", "查2026年三月逾期未缴人数")),
                202).path("turnId").asString());
        var card = Clarification.overdue(List.of("15", "30"));
        when(runtime.poll(first)).thenReturn(
                new Progress(first, "CLARIFY", List.of(), 1, null, null, null, card));
        assertEquals("minArrearsDays", read(actor, first, 200).path("clarification").path("field").asString());
        assertEquals("15", read(actor, first, 200).path("clarification").path("options").get(0).asString());
        postTurn(actor, UUID.randomUUID(), ask(Map.of(
                "conversationId", first, "sourceTurnId", first, "clarificationAnswer", "3651")), 422);
        postTurn(actor, UUID.randomUUID(), ask(Map.of(
                "conversationId", first, "sourceTurnId", first, "clarificationAnswer", "30天")), 202);
        verify(runtime).start(argThat(launch -> "查2026-03的至少逾期30天的未缴物业费".equals(launch.question())));
    }

    @Test
    void periodAnswerPreservesStrictOverdueThreshold() throws Exception {
        var actor = login("ROLE-003");
        UUID first = UUID.fromString(postTurn(actor, UUID.randomUUID(),
                ask(Map.of("startConversation", true, "question", "查逾期超过30天的未缴人数")),
                202).path("turnId").asString());
        when(runtime.poll(first)).thenReturn(new Progress(first, "CLARIFY", List.of(), 1,
                null, null, null, Clarification.period(List.of("2026-03"))));
        assertEquals("period", read(actor, first, 200).path("clarification").path("field").asString());
        postTurn(actor, UUID.randomUUID(), ask(Map.of(
                "conversationId", first, "sourceTurnId", first, "clarificationAnswer", "2026年三月")), 202);
        verify(runtime).start(argThat(launch -> "查2026-03的至少逾期31天的未缴物业费".equals(launch.question())));
    }

    @Test
    void spacedYearAndMonthSurviveOverdueClarification() throws Exception {
        var actor = login("ROLE-001");
        String question = "查2025 年 3\u3000月逾期未缴人数";
        var first = start(actor, question);
        verify(runtime).start(argThat(launch -> first.equals(launch.turnId()) && question.equals(launch.question())));
        when(runtime.poll(first)).thenReturn(new Progress(first, "CLARIFY", List.of(), 1,
                null, null, null, Clarification.overdue(List.of("15", "30"))));
        assertEquals("minArrearsDays", read(actor, first, 200).path("clarification").path("field").asString());
        postTurn(actor, UUID.randomUUID(), ask(Map.of(
                "conversationId", first, "sourceTurnId", first, "clarificationAnswer", "30天")), 202);
        verify(runtime).start(argThat(launch -> "查2025-03的至少逾期30天的未缴物业费".equals(launch.question())));
    }

    @Test
    void typedSpacedMonthAnswerPreservesStrictOverdueThreshold() throws Exception {
        var actor = login("ROLE-003");
        var first = start(actor, "查逾期超过30天的未缴人数");
        when(runtime.poll(first)).thenReturn(new Progress(first, "CLARIFY", List.of(), 1,
                null, null, null, Clarification.period(List.of("2026-03"))));
        assertEquals("period", read(actor, first, 200).path("clarification").path("field").asString());
        postTurn(actor, UUID.randomUUID(), ask(Map.of(
                "conversationId", first, "sourceTurnId", first, "clarificationAnswer", "2026 年 3 月")), 202);
        verify(runtime).start(argThat(launch -> "查2026-03的至少逾期31天的未缴物业费".equals(launch.question())));
    }

    @Test
    void spacedExplicitMonthDoesNotSelectPriorMonthFilters() throws Exception {
        var actor = login("ROLE-001");
        var april = start(actor, "查2026-04未缴物业费");
        tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                envelope(actor, april, Map.of("period", "2026-04")));
        finish(actor, april, StaffToolCatalog.UNPAID);

        String question = "现在 3 月还欠多少物业费";
        var march = follow(actor, april, april, question);
        verify(runtime).start(argThat(launch -> march.equals(launch.turnId())
                && question.equals(launch.question())
                && launch.conversationContext() != null
                && launch.conversationContext().sourceIndex() == null));
    }

    @Test
    void overdueAnswerAfterUnpaidStepKeepsTheCollectionLookupIntent() throws Exception {
        var actor = login("ROLE-003");
        var first = start(actor, "查2026-03未缴物业费，然后看超期账单的催缴任务");
        tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                envelope(actor, first, Map.of("period", "2026-03")));
        var verified = new Step(1, StaffToolCatalog.UNPAID, FP, "OK", 1, "staff-query-loop-reason-v2");
        when(runtime.poll(first)).thenReturn(new Progress(first, "CLARIFY", List.of(verified), 2,
                null, null, null, Clarification.overdue(List.of("15", "30"))));
        var view = read(actor, first, 200);
        assertEquals("CLARIFY", view.path("status").asString());
        assertEquals("2026-03", view.path("filters").path("period").asString());
        assertEquals(StaffToolCatalog.UNPAID, view.path("steps").get(0).path("toolId").asString());
        assertFalse(view.hasNonNull("result"));

        postTurn(actor, UUID.randomUUID(), ask(Map.of(
                "conversationId", first, "sourceTurnId", first, "clarificationAnswer", "30")), 202);
        verify(runtime).start(argThat(launch ->
                "查2026-03的至少逾期30天的未缴物业费，如果有未缴，再查这些账单的催缴任务".equals(launch.question())
                        && launch.conversationContext() == null));
    }

    @Test
    void conversationToolCapDoesNotChargeSameTurnStepTwice() throws Exception {
        var actor = login("ROLE-003");
        UUID turn = UUID.fromString(postTurn(actor, UUID.randomUUID(),
                ask(Map.of("startConversation", true, "question", "查三月收款")), 202)
                .path("turnId").asString());
        root.update("""
                INSERT INTO assistant_chat_quota_event(tenant_id,community_id,actor_id,bucket_id,turn_id,step_no,
                    intent_digest,occurred_at)
                SELECT ?,?,?,?,gen_random_uuid(),1,repeat('a',64),statement_timestamp() FROM generate_series(1,29)
                """, TENANT, COMMUNITY, actor.id(), turn);
        var args = Map.of("period", "2026-03");
        var request = Map.of("turnId", turn, "tenantId", TENANT, "communityId", COMMUNITY,
                "actorId", actor.id(), "stepNo", 1, "arguments", args);
        String raw = json.writeValueAsString(request);
        try (Connection connection = root.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("LOCK TABLE bill IN ACCESS EXCLUSIVE MODE");
            }
            var businessFailure = assertThrows(BusinessException.class,
                    () -> tools.read(StaffToolCatalog.UNPAID, "agent-runtime", raw));
            assertEquals("SERVICE_UNAVAILABLE", businessFailure.getCode());
            connection.rollback();
        }
        tools.read(StaffToolCatalog.UNPAID, "agent-runtime", raw);
        var changed = assertThrows(BusinessException.class,
                () -> tools.read(StaffToolCatalog.RECEIPTS, "agent-runtime", raw));
        assertEquals("TOOL_STEP_CONFLICT", changed.getCode());
        var denied = assertThrows(AssistantChatQuota.LimitExceeded.class, () ->
                tools.read(StaffToolCatalog.RECEIPTS, "agent-runtime", json.writeValueAsString(Map.of(
                        "turnId", turn, "tenantId", TENANT, "communityId", COMMUNITY,
                        "actorId", actor.id(), "stepNo", 2, "arguments", args))));
        assertEquals(429, tools.limited(denied).getStatusCode().value());
        assertTrue(denied.retryAfter() > 0);
        assertEquals(30L, root.queryForObject(
                "SELECT count(*) FROM assistant_chat_quota_event WHERE actor_id=? AND bucket_id=?",
                Long.class, actor.id(), turn));
        finish(actor, turn, StaffToolCatalog.UNPAID);
        var preflight = postTurn(actor, UUID.randomUUID(),
                ask(Map.of("conversationId", turn, "question", "查2026-03未缴")), 429);
        assertEquals("RATE_LIMITED", preflight.path("code").asString());
        verify(runtime).start(any());
    }

    @Test
    void latestThreeAuthorizedProjectionsAreBoundAndEverySourceIsRechecked() throws Exception {
        var actor = login("ROLE-003");
        var turns = new ArrayList<UUID>();
        UUID conversation = null;
        for (String period : List.of("2026-01", "2026-02", "2026-03", "2026-04")) {
            Map<String, Object> command = conversation == null
                    ? Map.of("startConversation", true, "question", "查" + period + "未缴")
                    : Map.of("conversationId", conversation, "question", "查" + period + "未缴");
            UUID turn = UUID.fromString(postTurn(actor, UUID.randomUUID(), ask(command), 202)
                    .path("turnId").asString());
            if (conversation == null) conversation = turn;
            turns.add(turn);
            tools.read(StaffToolCatalog.UNPAID, "agent-runtime", json.writeValueAsString(Map.of(
                    "turnId", turn, "tenantId", TENANT, "communityId", COMMUNITY,
                    "actorId", actor.id(), "stepNo", 1, "arguments", Map.of("period", period))));
            finish(actor, turn, StaffToolCatalog.UNPAID);
        }
        UUID followup = follow(actor, conversation, turns.get(3), "刚才还欠多少");
        verify(runtime).start(argThat(launch -> followup.equals(launch.turnId())
                && launch.conversationContext() != null
                && Integer.valueOf(2).equals(launch.conversationContext().sourceIndex())
                && List.of("2026-02", "2026-03", "2026-04").equals(launch.conversationContext().recentTurns()
                    .stream().map(Projection::period).toList())));
        var bound = root.queryForObject(
                "SELECT array_to_string(context_source_ids, ',') FROM assistant_finance_chat_turn WHERE turn_id=?",
                String.class, followup);
        assertEquals(String.join(",", turns.subList(1, 4).stream().map(UUID::toString).toList()), bound);
        String check = json.writeValueAsString(Map.of(
                "turnId", followup, "tenantId", TENANT, "communityId", COMMUNITY, "actorId", actor.id()));
        assertEquals(200, tools.maySend("agent-runtime", check).getStatusCode().value());
        root.update("UPDATE assistant_finance_chat_turn SET loop_role='ROLE-001',loop_roles=ARRAY['ROLE-001'] WHERE turn_id=?", turns.get(1));
        var rejected = assertThrows(BusinessException.class, () -> tools.maySend("agent-runtime", check));
        assertEquals(403, rejected.getStatus().value());
    }

    @Test
    void conversationPagesAndOwnerEditsKeepReceiptsAndEraseDeletedHistory() throws Exception {
        var actor = login("ROLE-003");
        var other = login("ROLE-003");
        var key = UUID.randomUUID();
        String question = ask(Map.of("startConversation", true, "question", "查2026-03的未缴物业费"));
        UUID older = UUID.fromString(postTurn(actor, key, question, 202).path("turnId").asString());
        tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                envelope(actor, older, Map.of("period", "2026-03")));
        finish(actor, older, StaffToolCatalog.UNPAID);
        assertEquals("2026-03 未缴物业费",
                history(actor, "/conversations").path("items").get(0).path("title").asString());

        var recent = start(actor, "另一轮独立对话");
        finish(actor, recent, null);
        assertTrue(history(actor, "/conversations").path("items").get(0).path("title").asString()
                .startsWith("工作对话"));
        var eligibleTitle = follow(actor, recent, recent, "查2026-04未缴");
        tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                envelope(actor, eligibleTitle, Map.of("period", "2026-04")));
        finish(actor, eligibleTitle, StaffToolCatalog.UNPAID);
        assertEquals("2026-04 未缴物业费",
                history(actor, "/conversations").path("items").get(0).path("title").asString());
        var firstPage = history(actor, "/conversations?limit=1");
        assertEquals(recent.toString(), firstPage.path("items").get(0).path("conversationId").asString());
        var secondPage = history(actor, "/conversations?limit=1&cursor=" + firstPage.path("nextCursor").asString());
        assertEquals(older.toString(), secondPage.path("items").get(0).path("conversationId").asString());
        assertFalse(secondPage.has("nextCursor"));

        var next = follow(actor, older, older, "刚才还欠多少");
        String conversation = BASE + "/conversations/" + older;
        web.perform(delete(conversation).with(other.auth())
                        .header("X-Expected-Staff-Session", other.token()))
                .andExpect(status().isNotFound());
        web.perform(delete(conversation).with(actor.auth())
                        .header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isConflict());
        finish(actor, next, null);
        var turnFirst = history(actor, "/conversations/" + older + "/turns?limit=1");
        assertEquals(next.toString(), turnFirst.path("items").get(0).path("turnId").asString());
        var turnSecond = history(actor,
                "/conversations/" + older + "/turns?limit=1&cursor=" + turnFirst.path("nextCursor").asString());
        assertEquals(older.toString(), turnSecond.path("items").get(0).path("turnId").asString());
        assertFalse(turnSecond.has("nextCursor"));

        web.perform(patch(conversation).with(other.auth())
                        .header("X-Expected-Staff-Session", other.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"其他员工\"}"))
                .andExpect(status().isNotFound());
        web.perform(patch(conversation).with(actor.auth())
                        .header("X-Expected-Staff-Session", actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"  \"}"))
                .andExpect(status().isUnprocessableEntity());
        web.perform(patch(conversation).with(actor.auth())
                        .header("X-Expected-Staff-Session", actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"三月物业费核对\"}"))
                .andExpect(status().isNoContent());
        assertEquals("三月物业费核对", history(actor, "/conversations").path("items").get(0).path("title").asString());
        assertNotNull(root.queryForObject(
                "SELECT context_digest FROM assistant_finance_chat_turn WHERE turn_id=?", String.class, next));
        root.update("UPDATE assistant_finance_chat_turn SET display_question='旧版展示正文' WHERE turn_id=?", older);
        int audited = auditCount(actor.id());

        web.perform(delete(conversation).with(actor.auth())
                        .header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isNoContent());
        read(actor, older, 404);
        read(actor, next, 404);
        postTurn(actor, key, question, 404);
        assertEquals(audited, auditCount(actor.id()));
        assertEquals(0L, root.queryForObject(
                "SELECT count(*) FROM assistant_chat_message WHERE conversation_id=?", Long.class, older));
        assertEquals(2L, root.queryForObject("""
                SELECT count(*) FROM assistant_finance_chat_turn
                WHERE conversation_id=? AND display_question IS NULL AND display_content IS NULL
                  AND model_projection IS NULL AND context_digest IS NULL AND cardinality(context_source_ids)=0
                  AND loop_retry_cipher IS NULL AND bill_month IS NULL
                """, Long.class, older));
        assertTrue(root.queryForObject("""
                SELECT deleted_at IS NOT NULL AND title IS NULL
                FROM assistant_chat_conversation WHERE conversation_id=?
                """, Boolean.class, older));
        assertEquals(recent.toString(),
                history(actor, "/conversations").path("items").get(0).path("conversationId").asString());
    }

    @Test
    void automaticTitlesCannotExposeATurnWithADifferentAdmittedRole() throws Exception {
        var actor = login("ROLE-003");
        var scope = new TenantContext(TENANT, COMMUNITY, actor.id());
        var baseRoles = chat.context(scope, actor.token()).roleScopeRevision();
        UUID anchor = start(actor, "工作问题");
        finish(actor, anchor, null);
        var elevation = UUID.randomUUID();
        root.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,'ROLE-001')",
                elevation, actor.id(), TENANT);
        assertNotEquals(baseRoles, chat.context(scope, actor.token()).roleScopeRevision());
        UUID child = follow(actor, anchor, anchor, "查2026-04的未缴物业费");
        assertEquals("ROLE-001", root.queryForObject(
                "SELECT loop_role FROM assistant_finance_chat_turn WHERE turn_id=?", String.class, child));
        tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                envelope(actor, child, Map.of("period", "2026-04")));
        finish(actor, child, StaffToolCatalog.UNPAID);
        root.update("UPDATE role_assignment SET effective_to=now() WHERE id=?", elevation);
        assertEquals(baseRoles, chat.context(scope, actor.token()).roleScopeRevision());
        assertTrue(history(actor, "/conversations").path("items").get(0).path("title").asString()
                .startsWith("工作对话"));
        assertEquals(1, history(actor, "/conversations/" + anchor + "/turns").path("items").size());
    }

    @Test
    void contextReportsOnlyTheEffectiveRolesChatTools() throws Exception {
        var manager = login("ROLE-001");
        var finance = login("ROLE-003");
        var service = login("ROLE-002");
        var managerContext = chat.context(new TenantContext(TENANT, COMMUNITY, manager.id()), "manager");
        assertEquals(
                List.of(
                        StaffToolCatalog.UNPAID,
                        StaffToolCatalog.RECEIPTS,
                        StaffToolCatalog.BILLS,
                        StaffToolCatalog.ARREARS,
                        StaffToolCatalog.CHARGE_STANDARD,
                        StaffToolCatalog.TASKS,
                        StaffToolCatalog.AUDIT,
                        StaffToolCatalog.APPROVAL,
                        StaffToolCatalog.AUDIT_EXCEPTION,
                        StaffToolCatalog.DASHBOARD,
                        StaffToolCatalog.KNOWLEDGE,
                        StaffToolCatalog.WORK_ORDER,
                        StaffToolCatalog.CONVERSATION),
                managerContext.availableTools());
        assertTrue(managerContext.canStartLoop());
        var financeContext = chat.context(new TenantContext(TENANT, COMMUNITY, finance.id()), "finance");
        assertEquals(
                List.of(
                        StaffToolCatalog.UNPAID,
                        StaffToolCatalog.RECEIPTS,
                        StaffToolCatalog.BILLS,
                        StaffToolCatalog.ARREARS,
                        StaffToolCatalog.CHARGE_STANDARD,
                        StaffToolCatalog.TASKS,
                        StaffToolCatalog.APPROVAL,
                        StaffToolCatalog.KNOWLEDGE),
                financeContext.availableTools());
        assertTrue(financeContext.canStartLoop());
        var serviceContext = chat.context(new TenantContext(TENANT, COMMUNITY, service.id()), "service");
        assertEquals(
                List.of(
                        StaffToolCatalog.KNOWLEDGE,
                        StaffToolCatalog.WORK_ORDER,
                        StaffToolCatalog.CONVERSATION),
                serviceContext.availableTools());
        assertTrue(serviceContext.canStartLoop());
    }

    @Test
    void multiRoleAccountUsesTheToolUnionAndFailsClosedWhenARoleIsRevoked() throws Exception {
        var actor = login("ROLE-003");
        root.update(
                "INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,'ROLE-002')",
                UUID.randomUUID(), actor.id(), TENANT);
        var scope = new TenantContext(TENANT, COMMUNITY, actor.id());
        var context = chat.context(scope, "union");
        assertEquals(
                List.of(
                        StaffToolCatalog.UNPAID,
                        StaffToolCatalog.RECEIPTS,
                        StaffToolCatalog.BILLS,
                        StaffToolCatalog.ARREARS,
                        StaffToolCatalog.CHARGE_STANDARD,
                        StaffToolCatalog.TASKS,
                        StaffToolCatalog.APPROVAL,
                        StaffToolCatalog.KNOWLEDGE,
                        StaffToolCatalog.WORK_ORDER,
                        StaffToolCatalog.CONVERSATION),
                context.availableTools());
        var turn = start(actor, "查今天逾期的工单");
        assertEquals(
                "ROLE-003,ROLE-002",
                root.queryForObject(
                        "SELECT array_to_string(loop_roles,',') FROM assistant_finance_chat_turn"
                                + " WHERE turn_id=?",
                        String.class,
                        turn));
        tools.read(
                StaffToolCatalog.UNPAID,
                "agent-runtime",
                envelope(actor, turn, 1, Map.of("period", "2026-03")));
        tools.read(
                StaffToolCatalog.WORK_ORDER,
                "agent-runtime",
                envelope(actor, turn, 2, Map.of()));
        var finished = start(actor, "查今天逾期工单");
        finish(actor, finished, StaffToolCatalog.WORK_ORDER);
        assertTrue(
                chat.recentConversations(scope).items().stream()
                        .anyMatch(item -> item.conversationId().equals(finished)));
        clearInvocations(runtime);
        follow(actor, finished, finished, "今天有多少逾期的");
        verify(runtime)
                .start(
                        argThat(
                                launch ->
                                        StaffToolCatalog.WORK_ORDER.equals(
                                                launch.lastToolId())));
        root.update(
                "UPDATE role_assignment SET effective_to=now()"
                        + " WHERE account_id=? AND role='ROLE-002'",
                actor.id());
        assertTrue(chat.recentConversations(scope).items().isEmpty());
        assertThrows(BusinessException.class, () -> chat.recentTurns(scope, finished));
        var revoked =
                assertThrows(
                        BusinessException.class, () -> chat.readSource(scope, turn));
        assertEquals(403, revoked.getStatus().value());
    }

    @Test
    void legacyTurnWithoutLoopRolesFallsBackToPrimaryRole() throws Exception {
        var actor = login("ROLE-003");
        var turn = start(actor, "查2026-03收款");
        root.update(
                "UPDATE assistant_finance_chat_turn SET loop_roles=NULL WHERE turn_id=?", turn);
        var scope = new TenantContext(TENANT, COMMUNITY, actor.id());
        assertEquals("RUNNING", chat.readSource(scope, turn).status());
        finish(actor, turn, StaffToolCatalog.RECEIPTS);
        assertTrue(
                chat.recentConversations(scope).items().stream()
                        .anyMatch(item -> item.conversationId().equals(turn)));
    }

    @Test
    void roleTwoReadsWhitelistedWorkOrderAndConversationSummaries() throws Exception {
        var service = login("ROLE-002");
        var workTurn = start(service, "查今天逾期工单");
        @SuppressWarnings("unchecked")
        var work =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.WORK_ORDER,
                                        "agent-runtime",
                                        envelope(service, workTurn, Map.of()))
                                .getBody()
                                .data();
        assertEquals(
                Set.of("filters", "total", "overdueCount", "incompleteTimeFactCount",
                        "dailyCreatedTrend", "items", "truncated"),
                work.keySet());
        var conversationTurn = start(service, "查今天会话统计");
        @SuppressWarnings("unchecked")
        var conversation =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.CONVERSATION,
                                        "agent-runtime",
                                        envelope(service, conversationTurn, Map.of()))
                                .getBody()
                                .data();
        assertEquals(
                Set.of("statDate", "timeZone", "totalCount", "openCount",
                        "humanTakeoverCount", "resolvedCount", "unansweredCount",
                        "firstResponseMedianSeconds", "firstResponseSampleCount", "sourceCounts"),
                conversation.keySet());
        String serialized = json.writeValueAsString(work) + json.writeValueAsString(conversation);
        for (String forbidden :
                new String[] {"ownerName", "unitName", "description", "assignedRepairerName",
                        "lastMessagePreview", "keyword"}) {
            assertFalse(serialized.contains(forbidden));
        }
        var workPage =
                json.readTree(
                        web.perform(get("/api/v1/work-orders").with(service.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertEquals(
                workPage.get("total").asLong(), ((Number) work.get("total")).longValue());
        var statsPage =
                json.readTree(
                        web.perform(get("/api/v1/conversations/statistics").with(service.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertEquals(
                statsPage.get("totalCount").asLong(),
                ((Number) conversation.get("totalCount")).longValue());
        var finance = login("ROLE-003");
        var financeTurn = start(finance, "查今天逾期工单");
        var denied =
                assertThrows(
                        BusinessException.class,
                        () ->
                                tools.read(
                                        StaffToolCatalog.WORK_ORDER,
                                        "agent-runtime",
                                        envelope(finance, financeTurn, Map.of())));
        assertEquals(403, denied.getStatus().value());
        var deniedConversation =
                assertThrows(
                        BusinessException.class,
                        () ->
                                tools.read(
                                        StaffToolCatalog.CONVERSATION,
                                        "agent-runtime",
                                        envelope(finance, financeTurn, Map.of())));
        assertEquals(403, deniedConversation.getStatus().value());
    }

    @Test
    void financeDetailDashboardAndKnowledgeToolsMatchPagesWithoutSensitiveFields()
            throws Exception {
        var finance = login("ROLE-003");
        UUID p3p4Building = UUID.randomUUID();
        UUID p3p4Unit = UUID.randomUUID();
        String p3p4Suffix = UUID.randomUUID().toString().substring(0, 8);
        root.update(
                "INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                p3p4Building, TENANT, COMMUNITY, "T09楼" + p3p4Suffix, "T09" + p3p4Suffix);
        root.update(
                "INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area)"
                        + " VALUES(?,?,?,?,?,80)",
                p3p4Unit, TENANT, COMMUNITY, p3p4Building, "T09-" + p3p4Suffix);
        root.update(
                """
                INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,
                    paid_amount,unpaid_amount,period_start,period_end,due_date,status,
                    confirmed_at,version)
                VALUES(?,?,?,?,?,'PROPERTY_FEE',300,0,300,'2026-11-01','2026-11-30',
                    DATE '2020-01-01','CONFIRMED_UNPAID',NOW(),0)
                """,
                UUID.randomUUID(), TENANT, COMMUNITY, p3p4Unit, "T09B001");
        root.update(
                """
                INSERT INTO charge_standard(id,tenant_id,community_id,name,fee_type,
                    unit_price,billing_period,effective_from,status,version)
                VALUES(?,?,?,?, 'PROPERTY_FEE',2.50,'MONTH',CURRENT_DATE,'ACTIVE',0)
                """,
                UUID.randomUUID(), TENANT, COMMUNITY, "T09物业费" + p3p4Suffix);
        UUID publishedArticle = UUID.randomUUID();
        UUID draftArticle = UUID.randomUUID();
        UUID publishedVersion = UUID.randomUUID();
        // P018 V49：PUBLISHED 页必须持有已发布修订版与受众；草稿页需唯一 DRAFT 修订版与受众。
        root.update(
                """
                INSERT INTO knowledge_article(id,tenant_id,community_id,slug,title,content,
                    category,status,version,published_at)
                VALUES(?,?,?,?,?,?,?,'DRAFT',1,NOW())
                """,
                publishedArticle, TENANT, COMMUNITY, "page-finance-published",
                "T09装修押金制度", "装修押金按每户定额收取，退还需验收。", "装修");
        root.update(
                """
                INSERT INTO knowledge_article_version(id,tenant_id,community_id,article_id,version_no,
                    title,content_md,content_hash,status,source_kind,published_at,created_at,updated_at)
                VALUES(?,?,?,?,1,?,?,?,'PUBLISHED','MANUAL',NOW(),NOW(),NOW())
                """,
                publishedVersion, TENANT, COMMUNITY, publishedArticle, "T09装修押金制度",
                "装修押金按每户定额收取，退还需验收。", "0".repeat(64));
        root.update("UPDATE knowledge_article SET status='PUBLISHED', published_version_id=? WHERE id=?",
                publishedVersion, publishedArticle);
        root.update(
                """
                INSERT INTO knowledge_article_audience(tenant_id,community_id,article_id,audience,allowed_roles)
                VALUES(?,?,?,'OWNER',NULL)
                """, TENANT, COMMUNITY, publishedArticle);
        root.update(
                """
                INSERT INTO knowledge_article(id,tenant_id,community_id,slug,title,content,
                    category,status,version)
                VALUES(?,?,?,?,?,?,?,'DRAFT',0)
                """,
                draftArticle, TENANT, COMMUNITY, "page-finance-draft", "T09草稿制度",
                "草稿内容不得被检索。", "装修");
        root.update(
                """
                INSERT INTO knowledge_article_version(id,tenant_id,community_id,article_id,version_no,
                    title,content_md,content_hash,status,source_kind,created_at,updated_at)
                VALUES(?,?,?,?,1,?,?,?,'DRAFT','MANUAL',NOW(),NOW())
                """,
                UUID.randomUUID(), TENANT, COMMUNITY, draftArticle, "T09草稿制度",
                "草稿内容不得被检索。", "0".repeat(64));
        root.update(
                """
                INSERT INTO knowledge_article_audience(tenant_id,community_id,article_id,audience,allowed_roles)
                VALUES(?,?,?,'STAFF',NULL)
                """, TENANT, COMMUNITY, draftArticle);
        var billTurn = start(finance, "查当前账单明细");
        @SuppressWarnings("unchecked")
        var bills =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.BILLS,
                                        "agent-runtime",
                                        envelope(finance, billTurn, 1, Map.of("feeType", "PROPERTY_FEE")))
                                .getBody()
                                .data();
        var billPage =
                json.readTree(
                        web.perform(get("/api/v1/bills?feeType=PROPERTY_FEE&limit=20")
                                        .with(finance.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertEquals(billPage.get("total").asLong(), ((Number) bills.get("total")).longValue());
        String billJson = json.writeValueAsString(bills);
        for (String forbidden :
                new String[] {"ownerName", "unitName", "unitId", "reference", "note",
                        "operatorName", "billId"}) {
            assertFalse(billJson.contains(forbidden));
        }
        @SuppressWarnings("unchecked")
        var billItems = (List<Map<String, Object>>) bills.get("items");
        assertFalse(billItems.isEmpty());
        assertEquals(
                Set.of("billNo", "feeType", "periodStart", "periodEnd", "amount", "paidAmount",
                        "unpaidAmount", "dueDate", "status"),
                billItems.get(0).keySet());

        @SuppressWarnings("unchecked")
        var arrears =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.ARREARS,
                                        "agent-runtime",
                                        envelope(finance, billTurn, 2, Map.of("feeType", "PROPERTY_FEE")))
                                .getBody()
                                .data();
        var arrearsPage =
                json.readTree(
                        web.perform(get("/api/v1/billing/arrears?feeType=PROPERTY_FEE&limit=20")
                                        .with(finance.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertEquals(
                arrearsPage.get("total").asLong(), ((Number) arrears.get("total")).longValue());
        assertFalse(json.writeValueAsString(arrears).contains("collectionStatus"));
        @SuppressWarnings("unchecked")
        var arrearsItems = (List<Map<String, Object>>) arrears.get("items");
        assertFalse(arrearsItems.isEmpty());
        assertEquals(
                Set.of("billNo", "feeType", "dueDate", "unpaidAmount", "arrearsDays"),
                arrearsItems.get(0).keySet());

        @SuppressWarnings("unchecked")
        var standards =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.CHARGE_STANDARD,
                                        "agent-runtime",
                                        envelope(
                                                finance,
                                                billTurn,
                                                3,
                                                Map.of(
                                                        "feeType",
                                                        "PROPERTY_FEE",
                                                        "includeHistory",
                                                        true)))
                                .getBody()
                                .data();
        var standardPage =
                json.readTree(
                        web.perform(get("/api/v1/charge-standards?feeType=PROPERTY_FEE&limit=20")
                                .with(finance.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertEquals(
                standardPage.get("total").asLong(),
                ((Number) standards.get("total")).longValue());
        assertFalse(json.writeValueAsString(standards).contains("approvalId"));
        @SuppressWarnings("unchecked")
        var standardItems = (List<Map<String, Object>>) standards.get("items");
        assertFalse(standardItems.isEmpty());
        assertEquals(
                Set.of("standardName", "feeType", "unitPrice", "billingPeriod", "status",
                        "effectiveFrom", "effectiveTo"),
                standardItems.get(0).keySet());

        var manager = login("ROLE-001");
        root.update(
                """
                INSERT INTO audit_event (
                    tenant_id, community_id, business_domain, occurred_at, actor_type, actor_id,
                    action, object_type, object_id, result, event_hash
                ) VALUES (?, ?, 'CUSTOMER_SERVICE', NOW(), 'STAFF', ?,
                    'STAFF_CONVERSATION_CREATED', 'conversation', ?, 'SUCCESS', ?)
                """,
                TENANT,
                COMMUNITY,
                manager.id(),
                UUID.randomUUID(),
                UUID.randomUUID().toString().replace("-", "") + "a".repeat(32));
        root.update(
                """
                INSERT INTO approval_request (
                    id, tenant_id, community_id, action_type, target_type, target_id,
                    target_summary, target_version, risk_level, requires_role003,
                    requester_id, requester_name, reason, created_at, updated_at, expires_at
                ) VALUES (?, ?, ?, 'WORK_ORDER_ASSIGNMENT', 'workOrder', ?, 'snapshot', 0,
                    'L2', false, ?, '发起人', '测试审批', NOW(), NOW(), NOW() + interval '1 day')
                """,
                UUID.randomUUID(),
                TENANT,
                COMMUNITY,
                UUID.randomUUID(),
                manager.id());
        var dashboardTurn = start(manager, "今天运营看板");
        @SuppressWarnings("unchecked")
        var dashboard =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.DASHBOARD,
                                        "agent-runtime",
                                        envelope(
                                                manager,
                                                dashboardTurn,
                                                Map.of("includeActivity", true)))
                                .getBody()
                                .data();
        var summary =
                json.readTree(
                        web.perform(get("/api/v1/dashboard/summary").with(manager.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        @SuppressWarnings("unchecked")
        var metrics = (Map<String, Object>) dashboard.get("metrics");
        assertEquals(
                summary.path("pendingWorkItems").isNull() ? null : summary.path("pendingWorkItems").asLong(),
                nullableLong(metrics.get("pendingWorkItems")));
        assertEquals(
                summary.path("overdueWorkOrders").isNull() ? null : summary.path("overdueWorkOrders").asLong(),
                nullableLong(metrics.get("overdueWorkOrders")));
        assertEquals(
                summary.path("pendingApprovals").isNull() ? null : summary.path("pendingApprovals").asLong(),
                nullableLong(metrics.get("pendingApprovals")));
        assertTrue(((Number) metrics.get("pendingApprovals")).longValue() > 0);
        assertEquals(
                summary.path("activeDisputes").isNull() ? null : summary.path("activeDisputes").asLong(),
                nullableLong(metrics.get("activeDisputes")));
        var summaryArrears = summary.path("arrearsSummary");
        assertEquals(
                summaryArrears.isMissingNode() || summaryArrears.isNull()
                        ? null : summaryArrears.path("count").asLong(),
                nullableLong(metrics.get("arrearsBillCount")));
        assertEquals(
                summaryArrears.isMissingNode() || summaryArrears.isNull()
                        ? null : summaryArrears.path("amount").asText(),
                metrics.get("arrearsAmount"));
        assertFalse(json.writeValueAsString(dashboard).contains("pausedAgents"));
        assertFalse(json.writeValueAsString(dashboard).contains("unavailableMetrics"));
        var operations =
                json.readTree(
                        web.perform(get("/api/v1/dashboard/operations").with(manager.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertEquals(operations.path("health").asString(), dashboard.get("health"));
        assertEquals(
                operations.path("activity").path("status").asString().equals("AVAILABLE"),
                dashboard.get("activityAvailable"));
        var pageActivityTypes =
                java.util.stream.StreamSupport.stream(
                                operations.path("activity").path("items").spliterator(), false)
                        .map(item -> item.path("type").asString())
                        .limit(10)
                        .toList();
        @SuppressWarnings("unchecked")
        var toolActivityTypes =
                ((List<Map<String, Object>>) dashboard.get("activity"))
                        .stream().map(item -> (String) item.get("type")).toList();
        assertEquals(pageActivityTypes, toolActivityTypes);
        assertTrue(pageActivityTypes.contains("STAFF_CONVERSATION_CREATED"));

        @SuppressWarnings("unchecked")
        var knowledge =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.KNOWLEDGE,
                                        "agent-runtime",
                                        envelope(manager, dashboardTurn, 2, Map.of("keyword", "装修")))
                                .getBody()
                                .data();
        assertEquals(
                ((List<?>) knowledge.get("items")).size(),
                ((Number) knowledge.get("total")).intValue());
        String knowledgeJson = json.writeValueAsString(knowledge);
        for (String forbidden : new String[] {"content", "publishedBy", "version"}) {
            assertFalse(knowledgeJson.contains(forbidden));
        }
        @SuppressWarnings("unchecked")
        var knowledgeItems = (List<Map<String, Object>>) knowledge.get("items");
        assertFalse(knowledgeItems.isEmpty());
        assertEquals(
                Set.of(
                        "articleId", "title", "category", "pageType", "revisionNo",
                        "audiences", "sectionHeading", "sectionAnchor", "snippet"),
                knowledgeItems.get(0).keySet());
        assertEquals(Boolean.TRUE, knowledge.get("internalWikiExcluded"));
        assertTrue(knowledgeItems.stream()
                .anyMatch(item -> publishedArticle.toString().equals(String.valueOf(item.get("articleId")))));
        assertFalse(knowledgeItems.stream()
                .anyMatch(item -> draftArticle.toString().equals(String.valueOf(item.get("articleId")))));

        // P018 Phase 3：ROLE-003 可调用 kb.article.search，但默认关闭内部外发时仅见 OWNER 公开页且标 internalWikiExcluded=true
        @SuppressWarnings("unchecked")
        var financeKnowledge =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.KNOWLEDGE,
                                        "agent-runtime",
                                        envelope(finance, billTurn, 4, Map.of("keyword", "装修")))
                                .getBody()
                                .data();
        assertEquals(Boolean.TRUE, financeKnowledge.get("internalWikiExcluded"));
        @SuppressWarnings("unchecked")
        var financeItems = (List<Map<String, Object>>) financeKnowledge.get("items");
        assertTrue(financeItems.stream()
                .anyMatch(item -> publishedArticle.toString().equals(String.valueOf(item.get("articleId")))));
        assertFalse(financeItems.stream()
                .anyMatch(item -> draftArticle.toString().equals(String.valueOf(item.get("articleId")))));

        // P018 Phase 3：开启内部外发后，验证 ROLE-002 按库内活角色隔离（仅见 OWNER + STAFF[ROLE-002]，绝不泄露 STAFF[ROLE-003]/MANAGER/REPAIR/COLLECTION）
        var service = login("ROLE-002");
        var serviceTurn = start(service, "制度里车位怎么规定");
        UUID staffCs = seedWikiArticle("车位客服内部口径", "SOP", "STAFF", new String[] {"ROLE-002"}, "## 车位接待\n客服需核对业主车牌");
        UUID staffFin = seedWikiArticle("车位财务对账规则", "SOP", "STAFF", new String[] {"ROLE-003"}, "## 车位对账\n财务月底对账");
        UUID staffMgr = seedWikiArticle("车位经理内部政策", "POLICY", "STAFF", null, "## 车位审批\n经理审批特例");
        UUID repairOnly = seedWikiArticle("车位道闸维修指南", "SOP", "REPAIR", null, "## 车位道闸\n断电后手动抬杆");
        root.update(
                "INSERT INTO knowledge_outbound_setting "
                        + "(tenant_id, community_id, curation_outbound_enabled, internal_wiki_outbound_enabled, version) "
                        + "VALUES (?, ?, FALSE, TRUE, 1) "
                        + "ON CONFLICT (tenant_id, community_id) DO UPDATE SET internal_wiki_outbound_enabled = TRUE",
                TENANT, COMMUNITY);
        @SuppressWarnings("unchecked")
        var serviceKb =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.KNOWLEDGE,
                                        "agent-runtime",
                                        envelope(service, serviceTurn, 1, Map.of("keyword", "车位", "pageType", "SOP")))
                                .getBody()
                                .data();
        assertEquals(Boolean.FALSE, serviceKb.get("internalWikiExcluded"));
        @SuppressWarnings("unchecked")
        var serviceItems = (List<Map<String, Object>>) serviceKb.get("items");
        assertTrue(serviceItems.stream().anyMatch(i -> staffCs.toString().equals(String.valueOf(i.get("articleId")))),
                "ROLE-002 应命中授权给 ROLE-002 的 STAFF SOP 页");
        assertFalse(serviceItems.stream().anyMatch(i -> staffFin.toString().equals(String.valueOf(i.get("articleId")))),
                "ROLE-002 不得命中仅授权 ROLE-003 的 STAFF 页");
        assertFalse(serviceItems.stream().anyMatch(i -> staffMgr.toString().equals(String.valueOf(i.get("articleId")))),
                "ROLE-002 不得命中仅经理可见的 STAFF 页");
        assertFalse(serviceItems.stream().anyMatch(i -> repairOnly.toString().equals(String.valueOf(i.get("articleId")))),
                "ROLE-002 不得命中 REPAIR 专属页");
        var matchedCs = serviceItems.stream()
                .filter(i -> staffCs.toString().equals(String.valueOf(i.get("articleId"))))
                .findFirst().orElseThrow();
        assertEquals(1, ((Number) matchedCs.get("revisionNo")).intValue());
        assertEquals("车位接待", matchedCs.get("sectionHeading"));
        assertEquals("sec-1", matchedCs.get("sectionAnchor"));
    }

    private UUID seedWikiArticle(
            String title, String pageType, String audience, String[] allowedRoles, String contentMd) {
        UUID articleId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        String slug = "p3-" + articleId.toString().substring(0, 12);
        root.update(
                "INSERT INTO knowledge_article (id, tenant_id, community_id, slug, title, content, category, "
                        + "page_type, status, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, '制度', ?, 'DRAFT', 0, NOW(), NOW())",
                articleId, TENANT, COMMUNITY, slug, title, contentMd, pageType);
        root.update(
                "INSERT INTO knowledge_article_version (id, tenant_id, community_id, article_id, version_no, "
                        + "title, summary, aliases, category, content_md, headings_json, content_hash, status, source_kind) "
                        + "VALUES (?, ?, ?, ?, 1, ?, '摘要', ARRAY[]::text[], '制度', ?, '[]'::jsonb, 'hash', 'PUBLISHED', 'MANUAL')",
                versionId, TENANT, COMMUNITY, articleId, title, contentMd);
        String heading = contentMd.startsWith("## ") ? contentMd.substring(3).split("\n", 2)[0] : title;
        String body = contentMd.contains("\n") ? contentMd.split("\n", 2)[1] : contentMd;
        root.update(
                "INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal, heading, "
                        + "heading_path, anchor, content, char_count, content_hash) "
                        + "VALUES (?, ?, ?, ?, 1, ?, ARRAY[?]::text[], 'sec-1', ?, ?, 'shash')",
                sectionId, TENANT, COMMUNITY, versionId, heading, heading, body, body.length());
        root.update(
                "UPDATE knowledge_article SET status = 'PUBLISHED', published_version_id = ?, "
                        + "published_at = NOW() WHERE id = ?",
                versionId, articleId);
        root.update(
                "INSERT INTO knowledge_article_audience (tenant_id, community_id, article_id, audience, allowed_roles) "
                        + "VALUES (?, ?, ?, ?, ?)",
                TENANT, COMMUNITY, articleId, audience, allowedRoles);
        return articleId;
    }

    @Test
    void multiRoleManagerDashboardCountsApprovalUnionLikeThePage() throws Exception {
        var manager = loginRoles("ROLE-001", "ROLE-003");
        for (boolean finance : new boolean[] {false, true}) {
            root.update(
                    """
                    INSERT INTO approval_request (
                        id, tenant_id, community_id, action_type, target_type, target_id,
                        target_summary, target_version, risk_level, requires_role003,
                        requester_id, requester_name, reason, created_at, updated_at, expires_at
                    ) VALUES (?, ?, ?, ?, ?, ?, 'snapshot', 0,
                        'L2', ?, ?, '发起人', '多角色测试审批', NOW(), NOW(),
                        NOW() + interval '1 day')
                    """,
                    UUID.randomUUID(),
                    TENANT,
                    COMMUNITY,
                    finance ? "CHARGE_STANDARD_ADJUSTMENT" : "WORK_ORDER_ASSIGNMENT",
                    finance ? "chargeStandard" : "workOrder",
                    UUID.randomUUID(),
                    finance,
                    manager.id());
        }
        var turn = start(manager, "今天运营看板");
        @SuppressWarnings("unchecked")
        var dashboard =
                (Map<String, Object>)
                        tools.read(
                                        StaffToolCatalog.DASHBOARD,
                                        "agent-runtime",
                                        envelope(manager, turn, 1, Map.of()))
                                .getBody()
                                .data();
        @SuppressWarnings("unchecked")
        var metrics = (Map<String, Object>) dashboard.get("metrics");
        var summary =
                json.readTree(
                        web.perform(get("/api/v1/dashboard/summary").with(manager.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertEquals(
                summary.path("pendingApprovals").asLong(),
                ((Number) metrics.get("pendingApprovals")).longValue());
        assertTrue(((Number) metrics.get("pendingApprovals")).longValue() >= 2);
    }

    private static Long nullableLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    @Test
    void stopCommitsBeforeNotificationAndResumableStreamsSeeOneTerminalState() throws Exception {
        var actor = login("ROLE-003");
        var other = login("ROLE-003");
        var turn = start(actor, "查2026-03收款");
        var progress = new AtomicReference<>(new Progress(turn, "RUNNING", List.of(), 0, null, null, null));
        var pollArrived = new CountDownLatch(1);
        var releasePoll = new CountDownLatch(1);
        when(runtime.poll(turn)).thenAnswer(call -> {
            if (!"phase2-late-terminal".equals(Thread.currentThread().getName())) return progress.get();
            pollArrived.countDown();
            assertTrue(releasePoll.await(8, TimeUnit.SECONDS));
            return new Progress(turn, "SUCCEEDED", List.of(), 2, "迟到的答复", null, null);
        });
        String streamPath = BASE + "/turns/" + turn + "/stream";
        web.perform(get(streamPath)).andExpect(status().isUnauthorized());
        web.perform(get(streamPath).with(actor.auth()).header("X-Expected-Staff-Session", other.token()))
                .andExpect(status().isForbidden());
        web.perform(get(streamPath).with(other.auth()).header("X-Expected-Staff-Session", other.token()))
                .andExpect(status().isNotFound());
        var first = openStream(actor, turn, null);
        String snapshot = awaitEvent(first, "event:snapshot");
        String snapshotId = eventId(snapshot);
        var second = openStream(actor, turn, snapshotId);
        awaitEvent(second, "event:snapshot");

        progress.set(new Progress(turn, "RUNNING", List.of(), 1, null, null, null, null,
                List.of(), new ActiveTool(1, StaffToolCatalog.RECEIPTS)));
        String active = awaitEvent(first, "event:step");
        assertTrue(active.contains("\"activeTool\""));
        assertTrue(Long.parseLong(eventId(active)) > Long.parseLong(snapshotId));

        doAnswer(call -> {
            assertEquals("CANCELLED", root.queryForObject(
                    "SELECT status FROM assistant_finance_chat_turn WHERE turn_id=?", String.class, turn));
            return null;
        }).when(runtime).stop(turn);
        var late = Executors.newSingleThreadExecutor(r -> new Thread(r, "phase2-late-terminal"));
        try {
            Future<JsonNode> responseInFlight = late.submit(() -> read(actor, turn, 200));
            assertTrue(pollArrived.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 2; i++) {
                var response = web.perform(post(BASE + "/turns/" + turn + "/stop").with(actor.auth())
                                .header("X-Expected-Staff-Session", actor.token()))
                        .andExpect(status().isOk()).andReturn().getResponse();
                assertEquals("CANCELLED", json.readTree(response.getContentAsByteArray()).path("status").asString());
            }
            releasePoll.countDown();
            assertEquals("CANCELLED", responseInFlight.get(5, TimeUnit.SECONDS).path("status").asString());
        } finally {
            releasePoll.countDown();
            late.shutdownNow();
        }
        progress.set(new Progress(turn, "SUCCEEDED", List.of(), 2, "迟到的答复", null, null));
        assertTrue(awaitEvent(first, "event:done").contains("CANCELLED"));
        assertTrue(awaitEvent(second, "event:done").contains("CANCELLED"));
        var resumed = openStream(actor, turn, snapshotId);
        String done = awaitEvent(resumed, "event:done");
        assertTrue(done.contains("CANCELLED"));
        assertFalse(done.contains("迟到的答复"));
        assertTrue(Long.parseLong(eventId(done)) > Long.parseLong(snapshotId));
        assertEquals(1, auditCount(actor.id()));
        verify(runtime).stop(turn);
        verify(runtime).start(any());
    }

    @Test
    void nativeOptInIsBoundForTheAdmittedTurnAndReplayCannotSelectAgain() throws Exception {
        var actor = login("ROLE-003");
        var key = UUID.randomUUID();
        String ask = ask(Map.of("question", "查2026-03未缴"));
        UUID nativeTurn;
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "nativeTools", true);
            when(runtime.profile("deepseek-flash", true)).thenReturn(FP);
            nativeTurn = UUID.fromString(postTurn(actor, key, ask, 202).path("turnId").asString());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "nativeTools", false);
        }
        assertEquals(nativeTurn.toString(), postTurn(actor, key, ask, 202).path("turnId").asString());
        UUID jsonTurn = UUID.fromString(postTurn(actor, UUID.randomUUID(), ask, 202).path("turnId").asString());
        assertTrue(root.queryForObject(
                "SELECT loop_native_tools FROM assistant_finance_chat_turn WHERE turn_id=?", Boolean.class, nativeTurn));
        assertFalse(root.queryForObject(
                "SELECT loop_native_tools FROM assistant_finance_chat_turn WHERE turn_id=?", Boolean.class, jsonTurn));
        verify(runtime).profile("deepseek-flash", true);
        verify(runtime).profile("deepseek-flash");
        verify(runtime).start(argThat(launch -> nativeTurn.equals(launch.turnId()) && launch.nativeTools()));
        verify(runtime).start(argThat(launch -> jsonTurn.equals(launch.turnId()) && !launch.nativeTools()));
    }

    @Test
    void stoppingKeepsSignedCompletedStepsAndModelCallsButDropsTheActivePreview() throws Exception {
        var actor = login("ROLE-003");
        var turn = start(actor, "查2026-03收款");
        var complete = new Step(1, StaffToolCatalog.RECEIPTS, FP, "OK", 15, "staff-query-loop-reason-v2");
        var modelCall = new ModelCall(1, 1, "deepseek-flash", "staff-query-loop-reason-v2",
                6, 7, 120, "stop", "TOOL", false);
        when(runtime.poll(turn)).thenReturn(new Progress(turn, "RUNNING", List.of(complete),
                1, null, null, null, null, List.of(modelCall),
                new ActiveTool(2, StaffToolCatalog.RECEIPTS), true));
        String endpoint = BASE + "/turns/" + turn + "/stop";
        for (int i = 0; i < 2; i++) {
            var response = web.perform(post(endpoint).with(actor.auth())
                            .header("X-Expected-Staff-Session", actor.token()))
                    .andExpect(status().isOk()).andReturn().getResponse();
            var view = json.readTree(response.getContentAsByteArray());
            assertEquals("CANCELLED", view.path("status").asString());
            assertEquals(1, view.path("steps").size());
            assertEquals(1, view.path("steps").get(0).path("stepNo").asInt());
            assertEquals(1, view.path("modelCalls").asInt());
            assertFalse(view.hasNonNull("activeTool"));
            assertFalse(view.hasNonNull("answer"));
        }
        verify(runtime).poll(turn);
        verify(runtime).stop(turn);
        assertEquals(1, auditCount(actor.id()));
        awaitModelCalls(turn, 1);
    }

    @Test
    void feedbackUpsertsOneVerdictAndScopedTraceShowsOnlyBoundedTelemetry() throws Exception {
        var actor = login("ROLE-003");
        var other = login("ROLE-003");
        var turn = start(actor, "查2026-03收款");
        String feedback = BASE + "/turns/" + turn + "/feedback";
        String trace = BASE + "/turns/" + turn + "/trace";
        web.perform(get(trace).with(actor.auth()).header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isNotFound());
        web.perform(post(feedback).with(actor.auth()).header("X-Expected-Staff-Session", actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"helpful\":true}"))
                .andExpect(status().isConflict());
        var step = new Step(1, StaffToolCatalog.RECEIPTS, FP, "OK", 15, "staff-query-loop-reason-v2", 150);
        var model = new ModelCall(1, 1, "deepseek-flash", "staff-query-loop-reason-v2", 9, 5,
                120, "stop", "TOOL", false, 20, null, 42L);
        when(runtime.poll(turn)).thenReturn(new Progress(turn, "SUCCEEDED", List.of(step), 1,
                "展示回答", null, null, null, List.of(model)));
        read(actor, turn, 200);
        awaitModelCalls(turn, 1);
        web.perform(post(feedback).with(other.auth()).header("X-Expected-Staff-Session", other.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"helpful\":true}"))
                .andExpect(status().isNotFound());
        web.perform(get(trace).with(other.auth()).header("X-Expected-Staff-Session", other.token()))
                .andExpect(status().isNotFound());
        web.perform(get(trace).with(actor.auth()).header("X-Expected-Staff-Session", other.token()))
                .andExpect(status().isForbidden());
        web.perform(post(feedback).with(actor.auth()).header("X-Expected-Staff-Session", actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"helpful\":\"true\"}"))
                .andExpect(status().isUnprocessableEntity());
        web.perform(post(feedback).with(actor.auth()).header("X-Expected-Staff-Session", actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"helpful\":true,\"reason\":\"覆盖条件\"}"))
                .andExpect(status().isNoContent());
        var created = root.queryForObject("SELECT created_at FROM assistant_chat_feedback WHERE turn_id=?",
                java.time.OffsetDateTime.class, turn);
        web.perform(post(feedback).with(actor.auth()).header("X-Expected-Staff-Session", actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"helpful\":false,\"reason\":\"少了查询条件\"}"))
                .andExpect(status().isNoContent());
        assertEquals(created, root.queryForObject("SELECT created_at FROM assistant_chat_feedback WHERE turn_id=?",
                java.time.OffsetDateTime.class, turn));
        var output = json.readTree(web.perform(get(trace).with(actor.auth())
                        .header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertEquals("deepseek-flash", output.path("modelId").asString());
        assertEquals(1, output.path("modelCalls").asInt());
        assertEquals(20, output.path("calls").get(0).path("startedOffsetMs").asInt());
        assertEquals(42, output.path("calls").get(0).path("estimatedCostMicrosCny").asLong());
        assertEquals(150, output.path("steps").get(0).path("startedOffsetMs").asInt());
        assertFalse(output.path("feedback").path("helpful").asBoolean());
        assertEquals("少了查询条件", output.path("feedback").path("reason").asString());
        assertFalse(output.toString().contains("展示回答"));
        assertFalse(output.toString().contains("查2026-03收款"));
        assertEquals(0L, app.queryForObject("SELECT count(*) FROM assistant_chat_feedback WHERE turn_id=?",
                Long.class, turn));
        var scope = new TenantContext(TENANT, COMMUNITY, actor.id());
        doReturn(false).when(authority).historyEnabled(scope);
        web.perform(post(feedback).with(actor.auth()).header("X-Expected-Staff-Session", actor.token())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"helpful\":true}"))
                .andExpect(status().isForbidden());
        web.perform(get(trace).with(actor.auth()).header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isForbidden());
        doReturn(true).when(authority).historyEnabled(scope);
        web.perform(delete(BASE + "/conversations/" + turn).with(actor.auth())
                        .header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isNoContent());
        assertEquals(0L, root.queryForObject("SELECT count(*) FROM assistant_chat_feedback WHERE turn_id=?",
                Long.class, turn));
        awaitModelCalls(turn, 1);
        verify(runtime).start(any());
    }

    @Test
    void ambiguityOnlyBindsAnActiveProForAnOptedInNewTurn() throws Exception {
        var actor = login("ROLE-003");
        var scope = new TenantContext(TENANT, COMMUNITY, actor.id());
        var key = UUID.randomUUID();
        String difficult = ask(Map.of("startConversation", true,
                "question", "查2026-03的未缴还是2026-04的未缴物业费"));
        String routine = ask(Map.of("startConversation", true, "question", "查未缴物业费"));
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "ambiguityProEnabled", true);
            UUID simple = UUID.fromString(postTurn(actor, UUID.randomUUID(), routine, 202).path("turnId").asString());
            UUID pro = UUID.fromString(postTurn(actor, key, difficult, 202).path("turnId").asString());
            assertEquals("deepseek-v4-pro", root.queryForObject(
                    "SELECT loop_model_id FROM assistant_finance_chat_turn WHERE turn_id=?", String.class, pro));
            assertEquals("deepseek-flash", root.queryForObject(
                    "SELECT loop_model_id FROM assistant_finance_chat_turn WHERE turn_id=?", String.class, simple));
            doReturn(false).when(authority).historyEgressEnabled(scope);
            UUID reverted = UUID.fromString(
                    postTurn(actor, UUID.randomUUID(), difficult, 202).path("turnId").asString());
            assertEquals("deepseek-flash", root.queryForObject(
                    "SELECT loop_model_id FROM assistant_finance_chat_turn WHERE turn_id=?", String.class, reverted));
            assertEquals(pro.toString(), postTurn(actor, key, difficult, 202).path("turnId").asString());
            verify(runtime).profile("deepseek-v4-pro");
            verify(runtime, times(2)).profile("deepseek-flash");
            verify(runtime).start(argThat(launch -> pro.equals(launch.turnId())
                    && "deepseek-v4-pro".equals(launch.modelId()) && FP.equals(launch.deploymentFingerprint())));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "ambiguityProEnabled", false);
        }
    }

    @Test
    void longSummaryUsesExactTrustedSourcesAndTraceHintChangesCloseEgress() throws Exception {
        var actor = login("ROLE-003");
        var scope = new TenantContext(TENANT, COMMUNITY, actor.id());
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "summaryEnabled", true);
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "toolTracePromptEnabled", true);
            var anchor = start(actor, "准备查物业费");
            finish(actor, anchor, null);
            var earlier = follow(actor, anchor, anchor, "查2026-03未缴");
            tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                    envelope(actor, earlier, Map.of("period", "2026-03")));
            var steps = List.of(new Step(1, StaffToolCatalog.UNPAID, FP, "OK", 1, "staff-query-loop-reason-v2"),
                    new Step(2, StaffToolCatalog.RECEIPTS, FP, "OK", 2, "staff-query-loop-reason-v2"));
            when(runtime.poll(earlier)).thenReturn(new Progress(earlier, "SUCCEEDED", steps, 2,
                    "仅供展示的历史文字", null, null));
            read(actor, earlier, 200);
            for (String period : List.of("2026-04", "2026-05")) {
                var recent = follow(actor, anchor, anchor, "查" + period + "未缴");
                tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                        envelope(actor, recent, Map.of("period", period)));
                finish(actor, recent, StaffToolCatalog.UNPAID);
            }
            Instant time = Instant.now().minusSeconds(3).truncatedTo(ChronoUnit.MICROS);
            for (int i = 0; i < 3; i++) {
                seedHistory(actor, UUID.randomUUID(), anchor, time.plusMillis(i), "SUCCEEDED",
                        "合成历史问题", "合成历史回答", "ROLE-003", catalog.digest());
            }
            UUID generated = follow(actor, anchor, anchor, "查2026-06未缴");
            verify(runtime).start(argThat(launch -> generated.equals(launch.turnId())
                    && launch.historyOptions().generatesSummary()
                    && launch.historyOptions().toolTraceHints().equals(List.of(
                            new TraceHint(StaffToolCatalog.UNPAID, "OK"),
                            new TraceHint(StaffToolCatalog.RECEIPTS, "OK"),
                            new TraceHint(StaffToolCatalog.UNPAID, "OK"),
                            new TraceHint(StaffToolCatalog.UNPAID, "OK")))));
            String request = json.writeValueAsString(Map.of("turnId", generated, "tenantId", TENANT,
                    "communityId", COMMUNITY, "actorId", actor.id()));
            assertEquals(200, tools.maySend("agent-runtime", request).getStatusCode().value());
            root.update("UPDATE assistant_chat_step SET status='TOOL_ERROR' WHERE turn_id=? AND step_no=2", earlier);
            assertEquals(403, assertThrows(BusinessException.class,
                    () -> tools.maySend("agent-runtime", request)).getStatus().value());
            root.update("UPDATE assistant_chat_step SET status='OK' WHERE turn_id=? AND step_no=2", earlier);

            var summaryCall = new ModelCall(1, null, "deepseek-flash", "staff-query-loop-summary-v1",
                    9, 2, 10, "stop", null, false, 0, "SUMMARY");
            tools.read(StaffToolCatalog.UNPAID, "agent-runtime",
                    envelope(actor, generated, Map.of("period", "2026-06")));
            when(runtime.poll(generated)).thenReturn(new Progress(generated, "SUCCEEDED",
                    List.of(new Step(1, StaffToolCatalog.UNPAID, FP, "OK", 2, "staff-query-loop-reason-v2")),
                    2, "正常答复", null, null, null, List.of(summaryCall), null, true, List.of(0, 2)));
            assertEquals("SUCCEEDED", read(actor, generated, 200).path("status").asString());
            awaitModelCalls(generated, 1);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            String projection;
            do {
                projection = root.query("SELECT projection::text FROM assistant_chat_summary WHERE conversation_id=?",
                        (rs, n) -> rs.getString(1), anchor).stream().findFirst().orElse(null);
                if (projection == null) Thread.sleep(20);
            } while (projection == null && System.nanoTime() < deadline);
            assertNotNull(projection);
            assertTrue(projection.contains("2026-03"));
            assertEquals(1, json.readTree(projection).size());
            assertFalse(projection.contains("billNos"));
            assertFalse(projection.contains("仅供展示"));
            assertTrue(root.queryForObject("""
                    SELECT s.expires_at=c.created_at+interval '30 days'
                     FROM assistant_chat_summary s JOIN assistant_chat_conversation c
                       USING (tenant_id,community_id,actor_id,conversation_id)
                    WHERE s.conversation_id=?
                    """, Boolean.class, anchor));
            UUID reused = follow(actor, anchor, anchor, "查2026-07未缴");
            verify(runtime).start(argThat(launch -> reused.equals(launch.turnId())
                    && launch.historyOptions().summarySourceIndexes().equals(List.of(0))
                    && List.of("2026-03", "2026-05", "2026-06").equals(launch.conversationContext().recentTurns()
                        .stream().map(Projection::period).toList())));
            assertNull(root.queryForObject("SELECT loop_summary_deployment FROM assistant_finance_chat_turn WHERE turn_id=?",
                    String.class, reused));
            finish(actor, reused, null);

            root.update("UPDATE assistant_finance_chat_turn SET created_at=now()-interval '31 days' WHERE turn_id=?",
                    earlier);
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "ambiguityProEnabled", true);
            when(runtime.profile("deepseek-v4-pro")).thenReturn("b".repeat(64));
            UUID renewed = follow(actor, anchor, anchor, "查2026-05未缴还是2026-06未缴");
            verify(runtime).start(argThat(launch -> renewed.equals(launch.turnId())
                    && "deepseek-v4-pro".equals(launch.modelId()) && launch.historyOptions().generatesSummary()
                    && FP.equals(launch.historyOptions().summaryDeploymentFingerprint())
                    && launch.historyOptions().summaryModelConfigRevision().equals(launch.modelConfigRevision())
                    && List.of("2026-04", "2026-05", "2026-06").equals(launch.conversationContext().recentTurns()
                        .stream().map(Projection::period).toList())));
            doReturn(false).when(authority).historyEgressEnabled(scope);
            String revoked = json.writeValueAsString(Map.of("turnId", renewed, "tenantId", TENANT,
                    "communityId", COMMUNITY, "actorId", actor.id()));
            assertEquals(403, assertThrows(BusinessException.class,
                    () -> tools.maySend("agent-runtime", revoked)).getStatus().value());
            doReturn(true).when(authority).historyEgressEnabled(scope);
            finish(actor, renewed, null);
            when(runtime.profile("deepseek-flash")).thenThrow(new RemoteFailure("MODEL_UNAVAILABLE", true));
            UUID fallback = follow(actor, anchor, anchor, "查2026-07未缴还是2026-08未缴");
            verify(runtime).start(argThat(launch -> fallback.equals(launch.turnId())
                    && "deepseek-v4-pro".equals(launch.modelId())
                    && launch.historyOptions().summaryEnabled()
                    && launch.historyOptions().summarySourceIndexes().isEmpty()
                    && launch.historyOptions().summaryModelConfigRevision() == null
                    && launch.historyOptions().summaryDeploymentFingerprint() == null
                    && launch.conversationContext().recentTurns().size() == 3
                    && !launch.historyOptions().toolTraceHints().isEmpty()));
            assertNull(root.queryForObject("SELECT loop_summary_deployment FROM assistant_finance_chat_turn WHERE turn_id=?",
                    String.class, fallback));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "summaryEnabled", false);
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "toolTracePromptEnabled", false);
            org.springframework.test.util.ReflectionTestUtils.setField(chat, "ambiguityProEnabled", false);
        }
    }

    @Test
    void attachedStreamStopsPublishingWhenItsLoginIsRevoked() throws Exception {
        var actor = login("ROLE-003");
        var turn = start(actor, "查2026-03收款");
        var result = openStream(actor, turn, null);
        awaitEvent(result, "event:snapshot");
        web.perform(post("/api/v1/auth/internal/logout").with(actor.auth()))
                .andExpect(status().isNoContent());
        when(runtime.poll(turn)).thenReturn(new Progress(turn, "SUCCEEDED", List.of(), 2,
                "退出后不可见的答复", null, null));
        result.getAsyncResult(5_000);
        assertFalse(result.getResponse().getContentAsString().contains("退出后不可见的答复"));
        assertFalse(result.getResponse().getContentAsString().contains("event:done"));
    }

    private MvcResult openStream(Actor actor, UUID turn, String last) throws Exception {
        var req = get(BASE + "/turns/" + turn + "/stream").with(actor.auth())
                .accept(MediaType.TEXT_EVENT_STREAM)
                .header("X-Expected-Staff-Session", actor.token());
        if (last != null) req.header("Last-Event-ID", last);
        return web.perform(req).andExpect(status().isOk()).andExpect(request().asyncStarted())
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
    }

    private static String awaitEvent(MvcResult stream, String event) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        while (System.nanoTime() < deadline) {
            var body = stream.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            if (body.contains(event) && body.endsWith("\n\n")) return body;
            Thread.sleep(20);
        }
        throw new AssertionError("Missing SSE event " + event);
    }

    private static String eventId(String event) {
        return java.util.regex.Pattern.compile("(?m)^id:([0-9]+)$").matcher(event)
                .results().map(match -> match.group(1)).reduce((first, last) -> last).orElseThrow();
    }

    private void awaitModelCalls(UUID turn, long expected) throws InterruptedException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        long count;
        do {
            count = root.queryForObject(
                    "SELECT count(*) FROM assistant_chat_model_call WHERE turn_id=?", Long.class, turn);
            if (count != expected) Thread.sleep(20);
        } while (count != expected && System.nanoTime() < deadline);
        assertEquals(expected, count);
    }

    @Test
    void demoScopesAndStrictOptInAreIndependent() {
        var s = new TenantContext(TENANT, COMMUNITY, UUID.randomUUID());
        String scope = TENANT + "/" + COMMUNITY;
        for (boolean h : List.of(false, true))
            for (boolean c : List.of(false, true)) {
                var auth =
                        new LoopToolAuthority(
                                null, null, null, scope, scope, h ? scope : "", c ? scope : "");
                assertEquals(h || c, auth.conversationEnabled(s));
                assertEquals(h, auth.historyEnabled(s));
                assertEquals(h && c, auth.historyEgressEnabled(s));
            }
        for (Object start : List.of(false, "true", 1, Map.of())) {
            assertThrows(
                    BusinessException.class,
                    () ->
                            FinanceChatCommand.parse(
                                    ask(Map.of("question", "查3月未缴", "startConversation", start))));
        }
        assertThrows(
                BusinessException.class,
                () ->
                        FinanceChatCommand.parse(
                                ask(
                                        Map.of(
                                                "question",
                                                "查3月未缴",
                                                "startConversation",
                                                true,
                                                "sourceTurnId",
                                                UUID.randomUUID()))));
    }

    @Test
    void conversationFirstQuestionIsIdempotentAndOwned() throws Exception {
        var actor = login("ROLE-003");
        var other = login("ROLE-003");
        var key = UUID.randomUUID();
        String body =
                json.writeValueAsString(
                        Map.of("mode", "ASK", "question", "查3月未缴", "startConversation", true));
        var first = postTurn(actor, key, body, 202);
        var conversation = first.get("conversationId").asString();
        assertEquals(first.get("turnId").asString(), conversation);
        assertEquals(
                conversation, postTurn(actor, key, body, 202).get("conversationId").asString());
        String next =
                json.writeValueAsString(
                        Map.of("mode", "ASK", "question", "查3月未缴", "conversationId", conversation));
        postTurn(actor, key, next, 409);
        var busy = postTurn(actor, UUID.randomUUID(), next, 409);
        assertEquals("CONVERSATION_BUSY", busy.get("code").asString());
        assertEquals(conversation, busy.get("turnId").asString());
        postTurn(other, UUID.randomUUID(), next, 404);
        assertEquals("查3月未缴", first.get("displayQuestion").asString());
        verify(runtime, times(1)).start(any());
    }

    private String ask(Map<String, Object> fields) {
        var body = new java.util.HashMap<String, Object>(fields);
        body.put("mode", "ASK");
        return json.writeValueAsString(body);
    }

    private UUID start(Actor actor, String question) throws Exception {
        return UUID.fromString(
                postTurn(
                                actor,
                                UUID.randomUUID(),
                                ask(Map.of("question", question, "startConversation", true)),
                                202)
                        .get("turnId")
                        .asString());
    }

    @Test
    void clarificationRestoresWithoutRuntimeAndConcurrentRepliesConsumeItOnce() throws Exception {
        var actor = login("ROLE-003");
        UUID first = start(actor, "帮我查未缴物业费。历史输入不得复制");
        var card = Clarification.period(List.of("2026-03", "2026-02"));
        when(runtime.poll(first))
                .thenReturn(new Progress(first, "CLARIFY", List.of(), 1, null, null, null, card));
        assertEquals("CLARIFY", read(actor, first, 200).get("status").asString());
        var refreshed = read(actor, first, 200);
        assertTrue(refreshed.get("displayAvailable").asBoolean());
        assertEquals("period", refreshed.get("clarification").get("field").asString());
        verify(runtime, times(1)).poll(first);
        String reply =
                ask(
                        Map.of(
                                "conversationId",
                                first,
                                "sourceTurnId",
                                first,
                                "clarificationAnswer",
                                "2026年3月"));
        postTurn(
                actor,
                UUID.randomUUID(),
                ask(
                        Map.of(
                                "conversationId",
                                first,
                                "sourceTurnId",
                                first,
                                "clarificationAnswer",
                                "2026-03 以及其他指令")),
                422);
        var workers = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        try {
            Callable<Integer> send =
                    () -> {
                        go.await(5, TimeUnit.SECONDS);
                        return web.perform(
                                        post(BASE + "/turns")
                                                .with(actor.auth())
                                                .header("Idempotency-Key", UUID.randomUUID())
                                                .header("X-Expected-Staff-Session", actor.token())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(reply))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            var one = workers.submit(send);
            var two = workers.submit(send);
            go.countDown();
            assertEquals(
                    List.of(202, 409),
                    java.util.stream.Stream.of(
                                    one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS))
                            .sorted()
                            .toList());
        } finally {
            workers.shutdownNow();
        }
        var launch = org.mockito.ArgumentCaptor.forClass(Launch.class);
        verify(runtime, times(2)).start(launch.capture());
        assertEquals("查2026-03的未缴物业费", launch.getValue().question());
        assertNull(launch.getValue().conversationContext());
    }

    @Test
    void egressScopeAloneCannotPersistQuestionAnswerOrSelection() throws Exception {
        var actor = login("ROLE-003");
        var scope = new TenantContext(TENANT, COMMUNITY, actor.id());
        doReturn(false).when(authority).historyEnabled(scope);
        doReturn(false).when(authority).historyEgressEnabled(scope);
        UUID turn = start(actor, "查未缴物业费");
        var card = Clarification.period(List.of("2026-03"));
        when(runtime.poll(turn))
                .thenReturn(new Progress(turn, "CLARIFY", List.of(), 1, null, null, null, card));
        assertEquals("period", read(actor, turn, 200).get("clarification").get("field").asString());
        var refresh = read(actor, turn, 200);
        assertFalse(refresh.get("displayAvailable").asBoolean());
        assertFalse(refresh.has("clarification"));
        assertFalse(refresh.has("displayQuestion"));
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_finance_chat_turn WHERE turn_id=? "
                                + "AND display_question IS NULL AND display_content IS NULL AND clarify_options IS NULL "
                                + "AND model_projection IS NULL AND history_source_id IS NULL AND loop_retry_cipher IS NULL",
                        Integer.class,
                        turn));
        UUID independent = start(actor, "查2026-03的未缴物业费");
        tools.read(
                StaffToolCatalog.UNPAID,
                "agent-runtime",
                envelope(actor, independent, Map.of("period", "2026-03")));
        finish(actor, independent, StaffToolCatalog.UNPAID);
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_finance_chat_turn WHERE turn_id=? "
                                + "AND model_projection IS NULL AND bill_month=DATE '2026-03-01'",
                        Integer.class,
                        independent));
        doReturn(true).when(authority).historyEnabled(scope);
        doReturn(true).when(authority).historyEgressEnabled(scope);
        postTurn(
                actor,
                UUID.randomUUID(),
                ask(
                        Map.of(
                                "conversationId",
                                independent,
                                "sourceTurnId",
                                independent,
                                "question",
                                "现在还欠的有哪些")),
                422);
    }

    @Test
    void recentHistoryIsReadOnlyAndRequiresOwnCurrentLoginAndHistoryPermission() throws Exception {
        var owner = login("ROLE-003");
        var other = login("ROLE-003");
        var manager = login("ROLE-001");
        var support = login("ROLE-002");
        var renewed = authenticate(owner.id(), "t03-" + owner.id().toString().substring(0, 8), "ROLE-003");
        assertNotEquals(owner.token(), renewed.token());
        var scope = new TenantContext(TENANT, COMMUNITY, owner.id());
        UUID first = start(owner, "你能查什么");
        finish(owner, first, null);
        clearInvocations(runtime, billing, drill);

        String detail = "/conversations/" + first + "/turns";
        var items = history(owner, "/conversations").get("items");
        assertEquals(1, items.size());
        assertEquals(first.toString(), items.get(0).get("conversationId").asString());
        var turn = history(owner, detail).get("items").get(0);
        assertEquals(first.toString(), turn.get("turnId").asString());
        assertEquals(items.get(0).get("lastAt"), turn.get("createdAt"));
        assertEquals("SUCCEEDED", turn.get("status").asString());
        assertEquals("你能查什么", turn.get("question").asString());
        assertEquals("本次查询已完成", turn.get("answer").asString());
        assertEquals(5, turn.size());

        for (var actor : List.of(other, manager)) {
            assertTrue(history(actor, "/conversations").get("items").isEmpty());
            web.perform(get(BASE + detail).with(actor.auth())
                            .header("X-Expected-Staff-Session", actor.token()))
                    .andExpect(status().isNotFound());
        }
        assertHistoryHiddenAcrossDomains(first);
        for (String path : List.of("/conversations", detail)) {
            web.perform(get(BASE + path).with(owner.auth())).andExpect(status().isBadRequest());
            web.perform(get(BASE + path).with(renewed.auth())
                            .header("X-Expected-Staff-Session", owner.token()))
                    .andExpect(status().isForbidden());
            web.perform(get(BASE + path).with(owner.auth())
                            .header("X-Expected-Staff-Session", owner.token())
                            .header("X-Expected-Overview-Scope", "stale-scope"))
                    .andExpect(status().isForbidden());
        }
        web.perform(get(BASE + "/conversations").with(support.auth())
                        .header("X-Expected-Staff-Session", support.token()))
                .andExpect(status().isOk());
        web.perform(get(BASE + detail).with(support.auth())
                        .header("X-Expected-Staff-Session", support.token()))
                .andExpect(status().isNotFound());

        doReturn(false).when(authority).historyEgressEnabled(scope);
        assertEquals(items, history(owner, "/conversations").get("items"));
        assertEquals(turn, history(owner, detail).get("items").get(0));
        doReturn(false).when(authority).historyEnabled(scope);
        for (String path : List.of("/conversations", detail, "/conversations/" + UUID.randomUUID() + "/turns")) {
            web.perform(get(BASE + path).with(owner.auth())
                            .header("X-Expected-Staff-Session", owner.token()))
                    .andExpect(status().isForbidden());
        }
        doReturn(true).when(authority).historyEnabled(scope);
        root.update("UPDATE role_assignment SET effective_to=now() WHERE account_id=?", owner.id());
        for (String path : List.of("/conversations", detail)) {
            web.perform(get(BASE + path).with(owner.auth())
                            .header("X-Expected-Staff-Session", owner.token()))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(runtime, billing, drill);
    }

    private void assertHistoryHiddenAcrossDomains(UUID conversationId) {
        root.update("INSERT INTO tenant(id,name) VALUES (?,?)", OTHER_TENANT, "历史隔离测试租户");
        // V1 permits one active community per tenant, even in a multi-scope fixture.
        root.update("INSERT INTO community(id,tenant_id,name,status) VALUES (?,?,?,'DISABLED')",
                OTHER_COMMUNITY, TENANT, "同租户其他小区");
        root.update("INSERT INTO community(id,tenant_id,name) VALUES (?,?,?)",
                OTHER_TENANT_COMMUNITY, OTHER_TENANT, "其他租户小区");
        for (var other : List.of(
                new TenantContext(TENANT, OTHER_COMMUNITY, UUID.randomUUID()),
                new TenantContext(OTHER_TENANT, OTHER_TENANT_COMMUNITY, UUID.randomUUID()))) {
            seedAccount(other, "ROLE-003");
            // The web login issues sessions only for the single configured V1 community.
            try (var ignored = TenantContext.bind(other)) {
                assertTrue(chat.context(other, "fixture").historyEnabled());
                assertTrue(chat.recentConversations(other).items().isEmpty());
                var hidden = assertThrows(BusinessException.class,
                        () -> chat.recentTurns(other, conversationId));
                assertEquals(404, hidden.getStatus().value());
                assertEquals("NOT_FOUND", hidden.getCode());
            }
        }
    }

    @Test
    void recentHistoryCapsAndOrdersOnlyVisibleSavedTurnsAndOwnedLiveAnchors() throws Exception {
        var owner = login("ROLE-003");
        var other = login("ROLE-003");
        var base = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(600);
        String digest = catalog.digest();
        List<UUID> older = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            var conversation = new UUID(1, i);
            older.add(conversation);
            // The last two have the same timestamp, so the larger conversation ID sorts first.
            seedHistory(owner, conversation, conversation, base.plusSeconds(Math.min(i, 8)),
                    "SUCCEEDED", i == 9 ? null : "问".repeat(300), "答".repeat(2000), "ROLE-003", digest);
        }
        var live = UUID.randomUUID();
        seedHistory(owner, live, live, base, "SUCCEEDED", "首问", "首答", "ROLE-003", digest);
        List<String> expectedTurns = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            var turn = new UUID(2, i);
            var at = base.plusSeconds(20 + Math.min(i, 10));
            var state = i == 10 ? "CLARIFY" : i == 11 ? "FAILED" : "SUCCEEDED";
            seedHistory(owner, turn, live, at, state,
                    i == 1 ? "第一个后续问题" : "追问" + i,
                    i >= 10 ? null : "回答" + i, "ROLE-003", digest);
            if (i > 1) expectedTurns.add(turn.toString());
        }
        seedHistory(owner, UUID.randomUUID(), live, base.plusSeconds(40), "RUNNING", "进行中", null,
                "ROLE-003", digest);
        seedHistory(owner, UUID.randomUUID(), live, base.plusSeconds(41), "SUCCEEDED", null,
                null, "ROLE-003", digest);
        seedHistory(owner, UUID.randomUUID(), live, base.plusSeconds(42), "SUCCEEDED", "旧权限", null,
                "ROLE-001", digest);
        seedHistory(owner, UUID.randomUUID(), live, base.plusSeconds(43), "SUCCEEDED", "旧目录", null,
                "ROLE-003", "0".repeat(64));

        var expired = UUID.randomUUID();
        seedHistory(owner, expired, expired, base.minus(31, ChronoUnit.DAYS), "SUCCEEDED", "过期", null,
                "ROLE-003", digest);
        seedHistory(owner, UUID.randomUUID(), expired, base.plusSeconds(100), "SUCCEEDED", "近期", null,
                "ROLE-003", digest);
        var missingAnchor = UUID.randomUUID();
        seedHistory(owner, UUID.randomUUID(), missingAnchor, base.plusSeconds(100), "SUCCEEDED", "缺首轮", null,
                "ROLE-003", digest);
        var foreignAnchor = UUID.randomUUID();
        seedHistory(other, foreignAnchor, foreignAnchor, base, "SUCCEEDED", "他人首轮", null,
                "ROLE-003", digest);
        seedHistory(owner, UUID.randomUUID(), foreignAnchor, base.plusSeconds(100), "SUCCEEDED", "员工追问", null,
                "ROLE-003", digest);
        var unsaved = UUID.randomUUID();
        seedHistory(owner, unsaved, unsaved, base.plusSeconds(100), "SUCCEEDED", null, null,
                "ROLE-003", digest);
        var wrongRole = UUID.randomUUID();
        seedHistory(owner, wrongRole, wrongRole, base.plusSeconds(100), "SUCCEEDED", "旧权限", null,
                "ROLE-001", digest);
        seedHistory(owner, UUID.randomUUID(), wrongRole, base.plusSeconds(101), "SUCCEEDED", "当前角色", null,
                "ROLE-003", digest);
        var wrongCatalog = UUID.randomUUID();
        seedHistory(owner, wrongCatalog, wrongCatalog, base.plusSeconds(100), "SUCCEEDED", "旧目录", null,
                "ROLE-003", "0".repeat(64));
        seedHistory(owner, UUID.randomUUID(), wrongCatalog, base.plusSeconds(101), "SUCCEEDED", "当前目录", null,
                "ROLE-003", digest);
        UUID legacy = UUID.fromString(legacy(owner, true, null));

        var summaries = history(owner, "/conversations").get("items");
        assertEquals(10, summaries.size());
        assertEquals(live.toString(), summaries.get(0).get("conversationId").asString());
        assertEquals(base.plusSeconds(30), Instant.parse(summaries.get(0).get("lastAt").asString()));
        for (int i = 1; i < summaries.size(); i++) {
            assertEquals(older.get(10 - i).toString(), summaries.get(i).get("conversationId").asString());
            assertEquals(3, summaries.get(i).size());
            assertTrue(summaries.get(i).path("title").asString().startsWith("工作对话"));
        }
        var answerOnly = history(owner, "/conversations/" + older.get(9) + "/turns").get("items").get(0);
        assertFalse(answerOnly.has("question"));
        assertEquals("答".repeat(2000), answerOnly.get("answer").asString());
        var fullQuestion = history(owner, "/conversations/" + older.get(8) + "/turns").get("items").get(0);
        assertEquals("问".repeat(300), fullQuestion.get("question").asString());
        var turns = history(owner, "/conversations/" + live + "/turns").get("items");
        List<String> observed = new ArrayList<>();
        turns.forEach(turn -> observed.add(turn.get("turnId").asString()));
        assertEquals(expectedTurns, observed);
        assertEquals("SUCCEEDED", turns.get(0).get("status").asString());
        assertEquals("回答2", turns.get(0).get("answer").asString());
        assertEquals("CLARIFY", turns.get(8).get("status").asString());
        assertEquals("FAILED", turns.get(9).get("status").asString());
        assertEquals("追问11", turns.get(9).get("question").asString());
        assertFalse(turns.get(9).has("answer"));
        for (UUID hidden : List.of(expired, missingAnchor, foreignAnchor, unsaved, wrongRole, wrongCatalog, legacy)) {
            web.perform(get(BASE + "/conversations/" + hidden + "/turns").with(owner.auth())
                            .header("X-Expected-Staff-Session", owner.token()))
                    .andExpect(status().isNotFound());
        }
    }

    private JsonNode history(Actor actor, String path) throws Exception {
        return json.readTree(web.perform(get(BASE + path).with(actor.auth())
                        .header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray());
    }

    private void seedHistory(Actor actor, UUID turn, UUID conversation, Instant at, String status,
            String question, String answer, String role, String digest) {
        root.update("""
                INSERT INTO assistant_finance_chat_turn
                    (turn_id,tenant_id,community_id,actor_id,request_key,request_digest,mode,status,created_at,
                     engine,loop_role,loop_roles,loop_model_id,loop_model_revision,loop_catalog_digest,loop_as_of_date,
                     conversation_id,display_question,display_content)
                VALUES (?,?,?,?,?,?,'ASK',?,?,'LOOP',?,ARRAY[?],'deepseek-flash',1,?,current_date,?,?,?)
                """, turn, TENANT, COMMUNITY, actor.id(), UUID.randomUUID(), digest,
                status, at.atOffset(ZoneOffset.UTC), role, role, digest, conversation, question, answer);
        if (turn.equals(conversation))
            root.update("""
                    INSERT INTO assistant_chat_conversation(tenant_id,community_id,actor_id,conversation_id,created_at)
                    VALUES (?,?,?,?,?)
                    """, TENANT, COMMUNITY, actor.id(), turn, at.atOffset(ZoneOffset.UTC));
    }

    private UUID follow(Actor actor, UUID conversation, UUID source, String question)
            throws Exception {
        return UUID.fromString(
                postTurn(
                                actor,
                                UUID.randomUUID(),
                                ask(
                                        Map.of(
                                                "conversationId",
                                                conversation,
                                                "sourceTurnId",
                                                source,
                                                "question",
                                                question)),
                                202)
                        .get("turnId")
                        .asString());
    }

    private void finish(Actor actor, UUID id, String tool) throws Exception {
        var steps =
                tool == null
                        ? List.<Step>of()
                        : List.of(
                                new Step(
                                        1,
                                        tool,
                                        "a".repeat(64),
                                        "OK",
                                        1,
                                        "staff-query-loop-reason-v2"));
        when(runtime.poll(id))
                .thenReturn(new Progress(id, "SUCCEEDED", steps, 2, "本次查询已完成", null, null));
        assertEquals("SUCCEEDED", read(actor, id, 200).get("status").asString());
    }

    @Test
    void newQuestionIgnoresAutomaticSourceWithoutHistoryEgressOrSourceFilters() throws Exception {
        var actor = login("ROLE-003");
        var first = start(actor, "你能查什么");
        finish(actor, first, null);
        var ctx = new TenantContext(TENANT, COMMUNITY, actor.id());
        doReturn(false).when(authority).historyEgressEnabled(ctx);
        var receipts = follow(actor, first, first, "查2026-03收款");
        tools.read(
                StaffToolCatalog.RECEIPTS,
                "agent-runtime",
                envelope(actor, receipts, Map.of("period", "2026-03")));
        finish(actor, receipts, StaffToolCatalog.RECEIPTS);
        doReturn(true).when(authority).historyEgressEnabled(ctx);
        var april = follow(actor, first, receipts, "查2026-04的未缴物业费");
        tools.read(
                StaffToolCatalog.UNPAID,
                "agent-runtime",
                envelope(actor, april, Map.of("period", "2026-04")));
        var starts = org.mockito.ArgumentCaptor.forClass(Launch.class);
        verify(runtime, times(3)).start(starts.capture());
        assertTrue(
                starts.getAllValues().stream()
                        .allMatch(
                                l -> l.conversationContext() == null && l.sourceFilters() == null));
    }

    @Test
    void freshUnpaidAfterFixedCollectionUsesAuthorizedOriginalUnpaidFilters() throws Exception {
        var actor = login("ROLE-003");
        var ctx = new TenantContext(TENANT, COMMUNITY, actor.id());
        var source = start(actor, "查2026-03未缴");
        try (var ignored = TenantContext.bind(ctx)) {
            new TransactionTemplate(transactions)
                    .executeWithoutResult(
                            tx -> {
                                authority.authorize(source, TENANT, COMMUNITY, actor.id());
                                authority.rememberUnpaid(
                                        source,
                                        1,
                                        new FinanceChatService.Filters(
                                                "2026-03",
                                                "PROPERTY_FEE",
                                                LocalDate.of(2026, 4, 20),
                                                null),
                                        List.of("M01", "M02"));
                            });
        }
        finish(actor, source, StaffToolCatalog.UNPAID);
        var tasks = follow(actor, source, source, "这些账单的催缴任务呢");
        finish(actor, tasks, StaffToolCatalog.TASKS);
        var fresh = follow(actor, source, tasks, "现在还欠的有哪些");
        var grant =
                new TransactionTemplate(transactions)
                        .execute(tx -> authority.recheck(fresh, TENANT, COMMUNITY, actor.id()));
        assertEquals("2026-03", grant.sourceFilters().period());
        assertNull(grant.fixedBillNos());
        var capture = org.mockito.ArgumentCaptor.forClass(Launch.class);
        verify(runtime, times(3)).start(capture.capture());
        var projection = capture.getValue().conversationContext().recentTurns().get(0);
        assertEquals("2026-03", projection.period());
        assertNull(projection.billNos());
    }

    private UUID demoBill(String no, UUID building, UUID owner) {
        UUID unit = UUID.randomUUID(), bill = UUID.randomUUID();
        root.update(
                "INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area) VALUES(?,?,?,?,?,80)",
                unit,
                TENANT,
                COMMUNITY,
                building,
                "演示房屋" + no);
        root.update(
                """
                INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,
                    period_start,period_end,due_date,status,confirmed_at,version)
                VALUES(?,?,?,?,?,'PROPERTY_FEE',30,0,30,'2026-03-01','2026-03-31','2026-04-05','CONFIRMED_UNPAID',NOW(),0)
                """,
                bill,
                TENANT,
                COMMUNITY,
                unit,
                no);
        root.update(
                "INSERT INTO collection_task(tenant_id,community_id,bill_id,unit_id,owner_account_id,status)"
                        + " VALUES(?,?,?,?,?,'ACTIVE')",
                TENANT,
                COMMUNITY,
                bill,
                unit,
                owner);
        return bill;
    }

    private String envelope(Actor actor, UUID turn, Map<String, Object> arguments) {
        return envelope(actor, turn, 1, arguments);
    }

    private String envelope(
            Actor actor, UUID turn, int stepNo, Map<String, Object> arguments) {
        return json.writeValueAsString(
                Map.of(
                        "tenantId",
                        TENANT,
                        "communityId",
                        COMMUNITY,
                        "actorId",
                        actor.id(),
                        "turnId",
                        turn,
                        "stepNo",
                        stepNo,
                        "arguments",
                        arguments));
    }

    @Test
    void selectedBillsKeepOriginalMembershipAndEverySendRechecksHistoryPermissionAndLifetime()
            throws Exception {
        var actor = login("ROLE-003");
        var ctx = new TenantContext(TENANT, COMMUNITY, actor.id());
        UUID building = UUID.randomUUID(), contact = UUID.randomUUID(), owner = UUID.randomUUID();
        root.update(
                "INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                building,
                TENANT,
                COMMUNITY,
                "演示楼",
                "T041");
        root.update(
                "INSERT INTO owner_contact(id,tenant_id,community_id,name,phone) VALUES(?,?,?,?,?)",
                contact,
                TENANT,
                COMMUNITY,
                "演示业主",
                "13800004101");
        root.update(
                "INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE')",
                owner,
                TENANT,
                COMMUNITY,
                contact,
                "13800004101",
                encoder.encode(PASSWORD));
        demoBill("M01", building, owner);
        UUID paid = demoBill("M02", building, owner);
        demoBill("M03", building, owner);
        // Storage and display are already allowed while historical model egress is still disabled.
        doReturn(false).when(authority).historyEgressEnabled(ctx);
        var first = start(actor, "查3月未缴。历史输入不得复制");
        var result =
                tools.read(
                        StaffToolCatalog.UNPAID,
                        "agent-runtime",
                        envelope(actor, first, Map.of("period", "2026-03")));
        assertEquals(3, result.getBody().rows());
        var step =
                new Step(
                        1,
                        StaffToolCatalog.UNPAID,
                        "a".repeat(64),
                        "OK",
                        2,
                        "staff-query-loop-reason-v2");
        when(runtime.poll(first))
                .thenReturn(
                        new Progress(
                                first, "SUCCEEDED", List.of(step), 2, "演示业主欠费90元", null, null));
        assertEquals("演示业主欠费90元", read(actor, first, 200).get("displayContent").asString());
        assertEquals("演示业主欠费90元", read(actor, first, 200).get("displayContent").asString());
        var storedHistory =
                root.queryForMap(
                        """
                        SELECT t.display_content AS legacy_content,m.content AS display_content,
                               t.model_projection::text AS projection,t.as_of_date
                        FROM assistant_finance_chat_turn t
                        JOIN assistant_chat_message m USING (tenant_id,community_id,actor_id,conversation_id,turn_id)
                        WHERE t.turn_id=? AND m.role='ASSISTANT'
                        """,
                        first);
        assertEquals("演示业主欠费90元", storedHistory.get("display_content"));
        assertNull(storedHistory.get("legacy_content"));
        var expectedProjection =
                Map.of(
                        "period",
                        "2026-03",
                        "feeType",
                        "PROPERTY_FEE",
                        "asOfDate",
                        storedHistory.get("as_of_date").toString(),
                        "billNos",
                        List.of("M01", "M02", "M03"));
        assertEquals(
                json.valueToTree(expectedProjection),
                json.readTree((String) storedHistory.get("projection")));
        for (var invalid :
                List.of(
                        Map.of("displayContent", "演示业主欠费90元"),
                        Map.of("period", "2026-04"),
                        Map.of("billNos", List.of("M01", "M01")),
                        Map.of("billNos", List.of("M01", "非演示单号")))) {
            String patch = json.writeValueAsString(invalid);
            assertThrows(
                    org.springframework.dao.DataIntegrityViolationException.class,
                    () ->
                            root.update(
                                    "UPDATE assistant_finance_chat_turn SET model_projection=model_projection || ?::jsonb"
                                            + " WHERE turn_id=?",
                                    patch,
                                    first));
        }
        root.update(
                "UPDATE bill SET status='PAID',paid_amount=amount,unpaid_amount=0 WHERE id=?",
                paid);
        demoBill("M04", building, owner);
        root.update(
                "INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,'ROLE-001')",
                UUID.randomUUID(),
                actor.id(),
                TENANT);
        String follow =
                ask(Map.of("conversationId", first, "sourceTurnId", first, "question", "这些账单的催缴呢"));
        doReturn(false).when(authority).historyEgressEnabled(ctx);
        postTurn(actor, UUID.randomUUID(), follow, 403);
        assertTrue(read(actor, first, 200).get("displayAvailable").asBoolean());
        doReturn(true).when(authority).historyEgressEnabled(ctx);
        var fresh =
                UUID.fromString(
                        postTurn(
                                        actor,
                                        UUID.randomUUID(),
                                        ask(
                                                Map.of(
                                                        "conversationId",
                                                        first,
                                                        "sourceTurnId",
                                                        first,
                                                        "question",
                                                        "现在还欠的有哪些")),
                                        202)
                                .get("turnId")
                                .asString());
        var latest =
                tools.read(
                        StaffToolCatalog.UNPAID, "agent-runtime", envelope(actor, fresh, Map.of()));
        var latestBillNos =
                json.readTree(json.writeValueAsString(latest.getBody().data())).get("billNos");
        assertEquals(json.readTree("[\"M01\",\"M03\",\"M04\"]"), latestBillNos);
        when(runtime.poll(fresh))
                .thenReturn(
                        new Progress(fresh, "SUCCEEDED", List.of(step), 2, "按本次查询显示", null, null));
        read(actor, fresh, 200);
        var next =
                UUID.fromString(
                        postTurn(actor, UUID.randomUUID(), follow, 202).get("turnId").asString());
        var capture = org.mockito.ArgumentCaptor.forClass(Launch.class);
        verify(runtime, times(3)).start(capture.capture());
        assertNull(
                capture.getAllValues().get(1).conversationContext().recentTurns().get(0).billNos());
        var launch = capture.getValue();
        assertNull(launch.sourceFilters());
        var projected = launch.conversationContext().recentTurns();
        int selectedIndex = launch.conversationContext().sourceIndex();
        for (int index = 0; index < projected.size(); index++) {
            if (index != selectedIndex) assertNull(projected.get(index).billNos());
        }
        assertEquals(
                List.of("M01", "M02", "M03"),
                projected.get(selectedIndex).billNos());
        var tasks =
                tools.read(
                        StaffToolCatalog.TASKS, "agent-runtime", envelope(actor, next, Map.of()));
        assertEquals(3, tasks.getBody().rows());
        var data = json.writeValueAsString(tasks.getBody().data());
        assertTrue(data.contains("M02"));
        assertFalse(data.contains("M04"));
        assertThrows(
                BusinessException.class,
                () ->
                        tools.read(
                                StaffToolCatalog.TASKS,
                                "agent-runtime",
                                envelope(
                                        actor,
                                        next,
                                        Map.of("billNos", List.of("M01", "M02", "M04")))));
        assertThrows(
                BusinessException.class,
                () ->
                        tools.read(
                                StaffToolCatalog.UNPAID,
                                "agent-runtime",
                                envelope(actor, next, Map.of("period", "2026-03"))));
        var permission =
                json.writeValueAsString(
                        Map.of(
                                "tenantId",
                                TENANT,
                                "communityId",
                                COMMUNITY,
                                "actorId",
                                actor.id(),
                                "turnId",
                                next));
        assertTrue(tools.maySend("agent-runtime", permission).getBody().get("allowed"));
        assertEquals("ROLE-001", launch.role());
        root.update(
                "DELETE FROM role_assignment WHERE account_id=? AND role='ROLE-003'", actor.id());
        assertThrows(BusinessException.class, () -> tools.maySend("agent-runtime", permission));
        root.update(
                "INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,'ROLE-003')",
                UUID.randomUUID(),
                actor.id(),
                TENANT);
        doReturn(false).when(authority).historyEgressEnabled(ctx);
        assertThrows(BusinessException.class, () -> tools.maySend("agent-runtime", permission));
        doReturn(false).when(authority).historyEnabled(ctx);
        var hidden = read(actor, first, 200);
        assertFalse(hidden.get("displayAvailable").asBoolean());
        assertFalse(hidden.has("displayContent"));
        assertFalse(hidden.has("displayQuestion"));
        assertFalse(hidden.has("answer"));
        assertFalse(hidden.has("result"));
        assertFalse(hidden.has("clarification"));
        verify(runtime, times(1)).poll(first);
        doReturn(true).when(authority).historyEnabled(ctx);
        doReturn(true).when(authority).historyEgressEnabled(ctx);
        root.update(
                "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '31 days' WHERE turn_id=?",
                first);
        assertThrows(BusinessException.class, () -> tools.maySend("agent-runtime", permission));
        read(actor, first, 404);
        chat.removeExpiredReceipts();
        assertEquals(
                0,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_finance_chat_turn WHERE turn_id=?",
                        Integer.class,
                        first));
    }

    static final String MARCH = "{\"mode\":\"ASK\",\"question\":\"3月还有几个人没交？\"}";

    String legacy(Actor owner, boolean success, Integer days) {
        var id = UUID.randomUUID();
        root.update(
                "INSERT INTO"
                    + " assistant_finance_chat_turn(turn_id,tenant_id,community_id,actor_id,request_key,request_digest,mode,status,bill_month,as_of_date,min_arrears_days)"
                    + " VALUES(?,?,?,?,?,?,'ASK',?,?,?,?)",
                id,
                TENANT,
                COMMUNITY,
                owner.id(),
                UUID.randomUUID(),
                "0".repeat(64),
                success ? "SUCCEEDED" : "CLARIFY",
                success ? LocalDate.of(2026, 3, 1) : null,
                success ? LocalDate.of(2026, 4, 20) : null,
                days);
        return id.toString();
    }

    JsonNode read(Actor a, UUID id, int status) throws Exception {
        return json.readTree(
                web.perform(get(BASE + "/turns/" + id).with(a.auth()))
                        .andExpect(status().is(status))
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray());
    }

    static Step step(int num, String tool, String status) {
        return new Step(num, tool, "c".repeat(64), status, 7, "staff-query-loop-reason-v1");
    }

    static Progress progress(
            UUID id, String status, List<Step> steps, int calls, StaffUnpaidQuery.Result unpaid) {
        return new Progress(
                id,
                status,
                steps,
                calls,
                status.equals("RUNNING") ? null : "受控工具结果",
                status.equals("FAILED") ? "TOOL_FAILURE" : null,
                unpaid);
    }

    private LoopToolAuthority.Grant tool(
            Actor a, UUID id, int step, FinanceChatService.Filters filters, boolean failure) {
        var ctx = new TenantContext(TENANT, COMMUNITY, a.id());
        try (var ignored = TenantContext.bind(ctx)) {
            return new TransactionTemplate(transactions)
                    .execute(
                            tx -> {
                                var grant = authority.authorize(id, TENANT, COMMUNITY, a.id());
                                if (failure) authority.rememberFailedUnpaid(id, step, filters);
                                else authority.rememberUnpaid(id, step, filters);
                                return grant;
                            });
        }
    }

    private int auditCount(UUID actor) {
        return root.queryForObject(
                "SELECT count(*) FROM audit_event WHERE actor_id=? AND action LIKE"
                        + " 'FINANCE_CHAT_%'",
                Integer.class, actor);
    }

    private static StaffUnpaidQuery.Result sample(int bills) {
        return new StaffUnpaidQuery.Result(
                2,
                bills,
                bills == 2 ? "180.00" : "240.00",
                0,
                "0.00",
                bills == 2 ? List.of("M01", "M03") : List.of("M01", "M02", "M03"),
                Instant.now());
    }

    private JsonNode drill(
            Actor actor, String role, String turn, String action, String payload, int http)
            throws Exception {
        var response =
                web.perform(
                                post(BASE + "/turns/" + turn + "/" + action)
                                        .with(actor.auth())
                                        .header("X-Expected-Staff-Session", actor.token())
                                        .header(
                                                "X-Expected-Overview-Scope",
                                                actor.id()
                                                        + "/"
                                                        + TENANT
                                                        + "/"
                                                        + COMMUNITY
                                                        + "/"
                                                        + role)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(payload))
                        .andExpect(status().is(http))
                        .andReturn()
                        .getResponse();
        if (http == 200) assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        return json.readTree(response.getContentAsByteArray());
    }

    @Test
    void drilldownUsesTheChosenTurnAndRechecksTheExactBillAndPrimaryBinding() throws Exception {
        var finance = login("ROLE-003");
        UUID payer = UUID.randomUUID(), bill = UUID.randomUUID(), binding = UUID.randomUUID();
        String initial = legacy(finance, true, null), follow = legacy(finance, true, 15);
        var month = java.time.YearMonth.of(2026, 3);
        when(drill.payers(eq(month), any(), isNull(), eq(0), eq(20)))
                .thenReturn(
                        new StaffBillDrilldownQuery.Page<>(
                                List.of(
                                        new StaffBillDrilldownQuery.Payer(
                                                payer, "张三", "U01", 2, "160.00")),
                                1));
        when(drill.payers(eq(month), any(), eq(15), eq(0), eq(20)))
                .thenReturn(
                        new StaffBillDrilldownQuery.Page<>(
                                List.of(
                                        new StaffBillDrilldownQuery.Payer(
                                                payer, "张三", "U01", 1, "100.00")),
                                1));
        String page = "{\"offset\":0,\"limit\":20}";
        var first = drill(finance, "ROLE-003", initial, "payers", page, 200).get("items").get(0);
        var second = drill(finance, "ROLE-003", follow, "payers", page, 200).get("items").get(0);
        assertEquals("160.00", first.get("amount").asString());
        assertEquals("100.00", second.get("amount").asString());
        assertEquals("U01", first.get("unitHint").asString());
        assertFalse(first.toString().contains(payer.toString()));
        String group =
                json.writeValueAsString(
                        Map.of(
                                "offset",
                                0,
                                "limit",
                                20,
                                "payerGroupRef",
                                first.get("payerGroupRef").asString()));
        drill(finance, "ROLE-003", follow, "payer-bills", group, 409);
        var csr = login("ROLE-002");
        var other = login("ROLE-003");
        drill(csr, "ROLE-002", initial, "payers", page, 404);
        drill(other, "ROLE-003", initial, "payer-bills", group, 404);

        when(drill.choices(eq(month), any(), isNull(), eq(payer), eq(0), eq(20)))
                .thenReturn(
                        new StaffBillDrilldownQuery.Page<>(
                                List.of(
                                        new StaffBillDrilldownQuery.Choice(
                                                bill,
                                                7,
                                                binding,
                                                "M02",
                                                "U02",
                                                month.atDay(1),
                                                month.atEndOfMonth(),
                                                month.plusMonths(1).atDay(15),
                                                "CONFIRMED_UNPAID",
                                                "60.00",
                                                "0.00",
                                                "60.00")),
                                1));
        var chosen =
                drill(finance, "ROLE-003", initial, "payer-bills", group, 200).get("items").get(0);
        assertEquals("M02", chosen.get("no").asString());
        assertEquals("60.00", chosen.get("unpaidAmount").asString());
        assertFalse(chosen.toString().contains(bill.toString()));
        String selection =
                json.writeValueAsString(
                        Map.of("billChoiceRef", chosen.get("billChoiceRef").asString()));
        when(drill.matches(eq(month), any(), isNull(), eq(payer), eq(bill), eq(7L), eq(binding)))
                .thenReturn(true, false);
        var resolved = drill(finance, "ROLE-003", initial, "bill-selection", selection, 200);
        assertEquals(bill.toString(), resolved.get("billId").asString());
        assertEquals("7", resolved.get("version").asString());
        assertFalse(
                drill(finance, "ROLE-003", initial, "bill-selection", selection, 409)
                        .has("billId"));
        drill(finance, "ROLE-003", follow, "bill-selection", selection, 409);
        drill(csr, "ROLE-002", initial, "bill-selection", selection, 404);
        verify(drill, times(2))
                .matches(eq(month), any(), isNull(), eq(payer), eq(bill), eq(7L), eq(binding));
    }

    @Test
    void hiddenOrInvalidDrilldownNeverReadsOrReleasesMoney() throws Exception {
        var finance = login("ROLE-003");
        String clarification = legacy(finance, false, null);
        String page = "{\"offset\":0,\"limit\":20}";
        drill(finance, "ROLE-003", clarification, "payers", page, 409);
        for (String invalid :
                List.of(
                        "{\"offset\":0,\"limit\":101}",
                        "{\"limit\":1}",
                        "{\"offset\":-1,\"limit\":1}",
                        "{\"offset\":0,\"limit\":1,\"asOfDate\":\"2026-01-01\"}",
                        "{\"offset\":0,\"offset\":1,\"limit\":1}"))
            drill(finance, "ROLE-003", clarification, "payers", invalid, 422);
        web.perform(
                        post(BASE + "/turns/" + clarification + "/payers")
                                .with(finance.auth())
                                .header("X-Expected-Staff-Session", "old-session")
                                .header(
                                        "X-Expected-Overview-Scope",
                                        finance.id() + "/" + TENANT + "/" + COMMUNITY + "/ROLE-003")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(page))
                .andExpect(status().isForbidden());
        verifyNoInteractions(drill);
        var turn = legacy(finance, true, null);
        doThrow(new org.springframework.dao.QueryTimeoutException("private synthetic detail"))
                .when(drill)
                .payers(any(), any(), isNull(), eq(0), eq(20));
        var outage = drill(finance, "ROLE-003", turn, "payers", page, 503);
        assertFalse(outage.has("items"));
        assertFalse(outage.toString().contains("private synthetic detail"));
        doAnswer(
                        call -> {
                            root.update(
                                    "UPDATE role_assignment SET effective_to=now() WHERE"
                                            + " account_id=?",
                                    finance.id());
                            return new StaffBillDrilldownQuery.Page<>(
                                    List.of(
                                            new StaffBillDrilldownQuery.Payer(
                                                    UUID.randomUUID(), "张三", "U01", 1, "100.00")),
                                    1);
                        })
                .when(drill)
                .payers(any(), any(), isNull(), eq(0), eq(20));
        var denied = drill(finance, "ROLE-003", turn, "payers", page, 403);
        assertFalse(denied.has("items"));
    }

    @Test
    void retryAfterActualPostgresTimeoutKeepsOriginalFiltersAndHidesAnotherEmployeesTurn()
            throws Exception {
        var finance = login("ROLE-003");
        var csr = login("ROLE-002");
        var launches = new java.util.concurrent.ConcurrentHashMap<UUID, Launch>();
        doAnswer(
                        call -> {
                            Launch launch = call.getArgument(0);
                            // The worker callback uses another connection; admission must already
                            // have committed.
                            assertEquals(
                                    1,
                                    root.queryForObject(
                                            "SELECT count(*) FROM assistant_finance_chat_turn WHERE"
                                                    + " turn_id=?",
                                            Integer.class,
                                            launch.turnId()));
                            launches.put(launch.turnId(), launch);
                            return null;
                        })
                .when(runtime)
                .start(any());
        var first =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), MARCH, 202).get("turnId").asString());
        var initial =
                new FinanceChatService.Filters(
                        "2026-03", "PROPERTY_FEE", LocalDate.of(2026, 4, 20), null);
        tool(finance, first, 1, initial, false);
        when(runtime.poll(first))
                .thenReturn(
                        progress(
                                first,
                                "SUCCEEDED",
                                List.of(step(1, StaffToolCatalog.UNPAID, "OK")),
                                2,
                                sample(3)));
        var firstResult = read(finance, first, 200);
        assertEquals(3, firstResult.path("result").path("bills").asInt());
        assertEquals("2026-03", firstResult.path("filters").path("period").asString());
        String ask =
                json.writeValueAsString(
                        Map.of("mode", "ASK", "sourceTurnId", first, "question", "只看逾期满十五天"));
        var failed =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), ask, 202).get("turnId").asString());
        var selected =
                new FinanceChatService.Filters(
                        initial.period(), initial.feeType(), initial.asOfDate(), 15);
        try (Connection lock = root.getDataSource().getConnection()) {
            lock.setAutoCommit(false);
            try (var st = lock.createStatement()) {
                st.execute("LOCK TABLE bill IN ACCESS EXCLUSIVE MODE");
            }
            assertThrows(
                    org.springframework.dao.DataAccessException.class,
                    () ->
                            new TransactionTemplate(transactions)
                                    .executeWithoutResult(
                                            tx -> {
                                                authority.authorize(
                                                        failed, TENANT, COMMUNITY, finance.id());
                                                app.execute("SET LOCAL lock_timeout='100ms'");
                                                app.queryForObject(
                                                        "SELECT count(*) FROM bill", Long.class);
                                            }));
            tool(finance, failed, 1, selected, true);
            lock.rollback();
        }
        when(runtime.poll(failed))
                .thenReturn(
                        progress(
                                failed,
                                "FAILED",
                                List.of(step(1, StaffToolCatalog.UNPAID, "TOOL_ERROR")),
                                2,
                                null));
        var failure = read(finance, failed, 200);
        assertTrue(failure.path("canRetry").asBoolean());
        assertFalse(failure.hasNonNull("result"));
        String retryBody =
                json.writeValueAsString(Map.of("mode", "RETRY", "retryOfTurnId", failed));
        postTurn(csr, UUID.randomUUID(), retryBody, 404);
        read(csr, first, 404);
        // Another same-user question cannot replace the failed turn's input.
        postTurn(finance, UUID.randomUUID(), MARCH.replace("3月", "4月"), 202);
        var retryId =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), retryBody, 202)
                                .path("turnId")
                                .asString());
        assertNotEquals(failed, retryId);
        var redelivery = launches.get(retryId);
        assertEquals("只看逾期满十五天", redelivery.question());
        assertEquals(selected, redelivery.sourceFilters());
        assertEquals(launches.get(failed).asOfDate(), redelivery.asOfDate());
        var pinned = tool(finance, retryId, 1, selected, false);
        assertEquals(selected, pinned.retryUnpaidFilters());
        when(runtime.poll(retryId))
                .thenReturn(
                        progress(
                                retryId,
                                "SUCCEEDED",
                                List.of(step(1, StaffToolCatalog.UNPAID, "OK")),
                                2,
                                sample(2)));
        var refreshed = read(finance, retryId, 200);
        assertEquals(2, refreshed.path("result").path("bills").asInt());
        assertEquals(15, refreshed.path("filters").get("minArrearsDays").asInt());
        postTurn(
                finance,
                UUID.randomUUID(),
                json.writeValueAsString(Map.of("mode", "RETRY", "retryOfTurnId", retryId)),
                409);
        verify(runtime, times(4)).start(any());
        assertEquals(3, auditCount(finance.id()));
        assertEquals(0, auditCount(csr.id()));
    }

    @Test
    void concurrentAdmissionAndRepeatedPollAreIdempotentAndStepsAreIncremental() throws Exception {
        var finance = login("ROLE-003");
        var key = UUID.randomUUID();
        var start = new CountDownLatch(1);
        var threads = Executors.newFixedThreadPool(2);
        UUID id;
        try {
            Callable<JsonNode> request =
                    () -> {
                        start.await(3, TimeUnit.SECONDS);
                        return postTurn(finance, key, MARCH, 202);
                    };
            var left = threads.submit(request);
            var right = threads.submit(request);
            start.countDown();
            var one = left.get(12, TimeUnit.SECONDS);
            var two = right.get(12, TimeUnit.SECONDS);
            assertEquals(one.get("turnId"), two.get("turnId"));
            id = UUID.fromString(one.get("turnId").asString());
        } finally {
            threads.shutdownNow();
        }
        postTurn(finance, key, MARCH.replace("3月", "4月"), 409);
        verify(runtime, times(1)).start(any());
        verify(runtime, times(1)).profile(anyString());
        var s1 = step(1, StaffToolCatalog.RECEIPTS, "OK");
        var s2 = step(2, StaffToolCatalog.TASKS, "OK");
        var partial = progress(id, "RUNNING", List.of(s1), 1, null);
        when(runtime.poll(id))
                .thenReturn(partial, partial, progress(id, "SUCCEEDED", List.of(s1, s2), 3, null));
        assertEquals(1, read(finance, id, 200).path("steps").size());
        assertEquals(1, read(finance, id, 200).path("steps").size());
        assertEquals(2, read(finance, id, 200).path("steps").size());
        assertEquals(2, read(finance, id, 200).path("steps").size());
        assertEquals(1, auditCount(finance.id()));
        assertEquals(
                2,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_chat_step WHERE turn_id=?",
                        Integer.class,
                        id));
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_finance_chat_turn WHERE actor_id=?",
                        Integer.class,
                        finance.id()));
        assertFalse(
                postTurn(finance, key, MARCH, 200)
                        .hasNonNull("answer")); // only the same turn's receipt
    }

    @Test
    void pollWithoutNewProgressDoesNotInvalidateAnInFlightToolSnapshot() throws Exception {
        var finance = login("ROLE-003");
        var id =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), MARCH, 202).get("turnId").asString());
        when(runtime.poll(id)).thenReturn(progress(id, "RUNNING", List.of(), 0, null));
        var scoped = new TenantContext(TENANT, COMMUNITY, finance.id());
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(
                org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var poller = Executors.newSingleThreadExecutor();
        try (var ignored = TenantContext.bind(scoped)) {
            tx.executeWithoutResult(
                    transaction -> {
                        // Acquire the tool's RR snapshot before an independent, real HTTP poll
                        // commits.
                        authority.roles(scoped);
                        String before = rowVersion(id);
                        try {
                            assertEquals(
                                    "RUNNING",
                                    poller.submit(() -> read(finance, id, 200))
                                            .get(10, TimeUnit.SECONDS)
                                            .path("status")
                                            .asString());
                        } catch (Exception failure) {
                            throw new AssertionError(failure);
                        }
                        var grant = authority.authorize(id, TENANT, COMMUNITY, finance.id());
                        assertEquals("ROLE-003", grant.role());
                        assertEquals(
                                before,
                                rowVersion(id),
                                "unchanged progress must not make a new tuple version");
                    });
        } finally {
            poller.shutdownNow();
        }
    }

    private String rowVersion(UUID id) {
        return root.queryForObject(
                "SELECT xmin::text FROM assistant_finance_chat_turn WHERE turn_id=?",
                String.class,
                id);
    }

    @Test
    void realProgressMayInvalidateToolSnapshotButAConfirmedSerializationRollbackRetriesOnce()
            throws Exception {
        var finance = login("ROLE-003");
        var id =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), MARCH, 202).get("turnId").asString());
        when(runtime.poll(id)).thenReturn(progress(id, "RUNNING", List.of(), 1, null));
        var scope = new TenantContext(TENANT, COMMUNITY, finance.id());
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(
                org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var firstState = new AtomicReference<String>();
        var poller = Executors.newSingleThreadExecutor();
        try (var ignored = TenantContext.bind(scope)) {
            var count =
                    LoopToolAuthority.readWithSerializationRetry(
                            tx,
                            () -> {
                                int attempt = attempts.incrementAndGet();
                                authority.roles(scope);
                                if (attempt == 1) {
                                    try {
                                        assertEquals(
                                                1,
                                                poller.submit(() -> read(finance, id, 200))
                                                        .get(10, TimeUnit.SECONDS)
                                                        .get("modelCalls")
                                                        .asInt());
                                    } catch (Exception failure) {
                                        throw new AssertionError(failure);
                                    }
                                }
                                try {
                                    authority.authorize(id, TENANT, COMMUNITY, finance.id());
                                } catch (org.springframework.dao.DataAccessException failure) {
                                    if (failure.getMostSpecificCause()
                                            instanceof java.sql.SQLException sql)
                                        firstState.set(sql.getSQLState());
                                    throw failure;
                                }
                                return app.queryForObject(
                                        "SELECT count(*) FROM assistant_chat_step WHERE turn_id=?",
                                        Integer.class,
                                        id);
                            });
            assertEquals("40001", firstState.get());
            assertEquals(2, attempts.get());
            assertEquals(0, count);
            var fresh = new TransactionTemplate(transactions);
            fresh.setReadOnly(true);
            fresh.setIsolationLevel(
                    org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
            assertEquals(
                    "ROLE-003",
                    LoopToolAuthority.readWithSerializationRetry(
                                    fresh,
                                    () -> authority.recheck(id, TENANT, COMMUNITY, finance.id()))
                            .role());
            root.update(
                    "UPDATE role_assignment SET effective_to=now() WHERE account_id=?",
                    finance.id());
            assertThrows(
                    com.propertyagent.server.shared.BusinessException.class,
                    () ->
                            LoopToolAuthority.readWithSerializationRetry(
                                    fresh,
                                    () -> authority.recheck(id, TENANT, COMMUNITY, finance.id())));
        } finally {
            poller.shutdownNow();
        }
        verify(runtime).start(any());
        verify(runtime).poll(id);
    }

    @Test
    void databaseRetryIsBoundedAndNeverRepeatsLockTimeoutOrAnUnknownConnectionOutcome() {
        var tx = new TransactionTemplate(transactions);
        for (String state : List.of("40001", "55P03", "57014", "08006")) {
            var attempts = new java.util.concurrent.atomic.AtomicInteger();
            var failure =
                    assertThrows(
                            RuntimeException.class,
                            () ->
                                    LoopToolAuthority.readWithSerializationRetry(
                                            tx,
                                            () -> {
                                                attempts.incrementAndGet();
                                                app.execute(
                                                        "DO $$ BEGIN RAISE EXCEPTION 'controlled"
                                                            + " database error' USING ERRCODE='"
                                                                + state
                                                                + "'; END $$");
                                                return 0;
                                            }));
            // Hikari can already have invalidated the 08xxx connection when Spring rolls it back.
            assertTrue(
                    failure instanceof org.springframework.dao.DataAccessException
                            || ("08006".equals(state)
                                    && failure
                                            instanceof
                                            org.springframework.transaction
                                                    .TransactionSystemException));
            assertEquals(state.equals("40001") ? 2 : 1, attempts.get(), state);
        }
    }

    @Test
    void retryOfAHistoricalRegexFailureKeepsTheCanonicalSelectionInANewLoop() throws Exception {
        var finance = login("ROLE-003");
        var old = UUID.fromString(legacy(finance, true, 15));
        root.update("UPDATE assistant_finance_chat_turn SET status='FAILED' WHERE turn_id=?", old);
        var launch = new AtomicReference<Launch>();
        doAnswer(
                        i -> {
                            launch.set(i.getArgument(0));
                            return null;
                        })
                .when(runtime)
                .start(any());
        var retry =
                postTurn(
                        finance,
                        UUID.randomUUID(),
                        json.writeValueAsString(Map.of("mode", "RETRY", "retryOfTurnId", old)),
                        202);
        assertEquals("LOOP", retry.path("engine").asString());
        assertNotEquals(old.toString(), retry.path("turnId").asString());
        var expected =
                new FinanceChatService.Filters(
                        "2026-03", "PROPERTY_FEE", LocalDate.of(2026, 4, 20), 15);
        assertEquals(expected, launch.get().sourceFilters());
        assertEquals(expected.asOfDate(), launch.get().asOfDate());
        var grant =
                new TransactionTemplate(transactions)
                        .execute(
                                st ->
                                        authority.authorize(
                                                launch.get().turnId(),
                                                TENANT,
                                                COMMUNITY,
                                                finance.id()));
        assertNotNull(grant);
        assertEquals(expected, grant.retryUnpaidFilters());
        assertEquals(
                "FAILED",
                root.queryForObject(
                        "SELECT status FROM assistant_finance_chat_turn WHERE turn_id=?",
                        String.class,
                        old));
    }

    @Test
    void aSuccessPollAlreadyInFlightCannotOverturnTheSweepersCommittedTimeout() throws Exception {
        var finance = login("ROLE-003");
        var id =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), MARCH, 202).get("turnId").asString());
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var slow = Executors.newSingleThreadExecutor(r -> new Thread(r, "delayed-success-poll"));
        when(runtime.poll(id))
                .thenAnswer(
                        call -> {
                            if ("delayed-success-poll".equals(Thread.currentThread().getName())) {
                                started.countDown();
                                assertTrue(release.await(10, TimeUnit.SECONDS));
                                return progress(
                                        id,
                                        "SUCCEEDED",
                                        List.of(step(1, StaffToolCatalog.RECEIPTS, "OK")),
                                        2,
                                        null);
                            }
                            return progress(id, "RUNNING", List.of(), 0, null);
                        });
        try {
            var oldPoll = slow.submit(() -> read(finance, id, 200));
            assertTrue(started.await(10, TimeUnit.SECONDS));
            root.update(
                    "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '121 seconds'"
                        + " WHERE turn_id=?",
                    id);
            chat.sweep();
            release.countDown();
            var view = oldPoll.get(10, TimeUnit.SECONDS);
            assertEquals("FAILED", view.get("status").asString());
            assertEquals("RUNTIME_TIMEOUT", view.get("failureCode").asString());
            assertFalse(view.hasNonNull("answer"));
            assertFalse(view.hasNonNull("result"));
            assertEquals(
                    0,
                    root.queryForObject(
                            "SELECT count(*) FROM assistant_chat_step WHERE turn_id=?",
                            Integer.class,
                            id));
            assertEquals(1, auditCount(finance.id()));
        } finally {
            release.countDown();
            slow.shutdownNow();
        }
    }

    @Test
    void sweepTerminatesAnOverdueFollowupAfterItsConversationAnchorExpires() throws Exception {
        var actor = login("ROLE-003");
        var anchor = start(actor, "查2026-03收款");
        finish(actor, anchor, null);
        var followup = follow(actor, anchor, anchor, "查2026-04收款");
        root.update(
                "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '31 days' WHERE turn_id=?",
                anchor);
        read(actor, followup, 404);
        root.update(
                "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '121 seconds' WHERE turn_id=?",
                followup);

        chat.sweep();
        chat.sweep();

        var closed = root.queryForMap(
                "SELECT status,loop_failure FROM assistant_finance_chat_turn WHERE turn_id=?", followup);
        assertEquals("FAILED", closed.get("status"));
        assertEquals("ACCESS_CHANGED", closed.get("loop_failure"));
        assertEquals(2, auditCount(actor.id()));
        verify(runtime, never()).poll(followup);
    }

    @Test
    void changedSessionAndInvalidRetryAreRejectedBeforeTheToolOrInterpreter() throws Exception {
        var a = login("ROLE-003");
        var b = login("ROLE-003");
        web.perform(
                        post(BASE + "/turns")
                                .with(b.auth())
                                .header("X-Expected-Staff-Session", a.token())
                                .header("Idempotency-Key", UUID.randomUUID())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(MARCH))
                .andExpect(status().isForbidden());
        postTurn(
                a,
                UUID.randomUUID(),
                "{\"mode\":\"RETRY\",\"retryOfTurnId\":\""
                        + UUID.randomUUID()
                        + "\",\"asOfDate\":\"2026-01-01\"}",
                422);
        postTurn(
                a,
                UUID.randomUUID(),
                "{\"mode\":\"ASK\",\"mode\":\"ASK\",\"question\":\"3月\"}",
                422);
        root.update("UPDATE role_assignment SET effective_to=now() WHERE account_id=?", a.id());
        postTurn(a, UUID.randomUUID(), MARCH, 403);
        verifyNoInteractions(runtime, billing);
    }

    @Test
    void deferredAuditFailureRollsBackReceiptAndDoesNotReturnARead() throws Exception {
        var finance = login("ROLE-003");
        var scope =
                new com.propertyagent.server.shared.TenantContext(TENANT, COMMUNITY, finance.id());
        UUID key = UUID.randomUUID();
        UUID id = UUID.fromString(postTurn(finance, key, MARCH, 202).path("turnId").asString());
        when(runtime.poll(id))
                .thenReturn(
                        progress(
                                id,
                                "SUCCEEDED",
                                List.of(step(1, StaffToolCatalog.RECEIPTS, "OK")),
                                2,
                                null));
        root.execute(
                """
CREATE FUNCTION test_fail_finance_chat_audit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'synthetic deferred audit failure'; END $$;
CREATE CONSTRAINT TRIGGER test_fail_finance_chat_audit
AFTER INSERT ON audit_event DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW WHEN (NEW.action = 'FINANCE_CHAT_SUCCEEDED')
EXECUTE FUNCTION test_fail_finance_chat_audit()
""");
        try {
            try (var ignored = com.propertyagent.server.shared.TenantContext.bind(scope)) {
                assertThrows(
                        org.springframework.transaction.TransactionException.class,
                        () -> chat.read(scope, id));
            }
            assertEquals(
                    "RUNNING",
                    root.queryForObject(
                            "SELECT status FROM assistant_finance_chat_turn WHERE turn_id=?",
                            String.class,
                            id));
            assertEquals(
                    0,
                    root.queryForObject(
                            "SELECT count(*) FROM assistant_chat_step WHERE turn_id=?",
                            Integer.class,
                            id));
            assertEquals(
                    0,
                    root.queryForObject(
                            "SELECT count(*) FROM audit_event WHERE actor_id=? AND action LIKE"
                                    + " 'FINANCE_CHAT_%'",
                            Integer.class, finance.id()));
        } finally {
            root.execute(
                    "DROP TRIGGER test_fail_finance_chat_audit ON audit_event; DROP FUNCTION"
                            + " test_fail_finance_chat_audit()");
        }
    }

    @Test
    void roleRevocationDuringReadSuppressesItsResultInFreshAuthorizationSnapshot()
            throws Exception {
        var finance = login("ROLE-003");
        var id =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), MARCH, 202).path("turnId").asString());
        when(runtime.poll(id))
                .thenAnswer(
                        call -> {
                            root.update(
                                    "UPDATE role_assignment SET effective_to=now() WHERE"
                                            + " account_id=?",
                                    finance.id());
                            return progress(
                                    id,
                                    "SUCCEEDED",
                                    List.of(step(1, StaffToolCatalog.RECEIPTS, "OK")),
                                    2,
                                    null);
                        });
        var denied = read(finance, id, 403);
        assertFalse(denied.hasNonNull("result"));
        assertFalse(denied.hasNonNull("answer"));
    }

    @Test
    void unknownDispatchNeverResendsAndTimeoutRejectsLateSuccess() throws Exception {
        var finance = login("ROLE-003");
        var key = UUID.randomUUID();
        doThrow(new RemoteFailure("RUNTIME_UNAVAILABLE", false)).when(runtime).start(any());
        var id = UUID.fromString(postTurn(finance, key, MARCH, 202).path("turnId").asString());
        assertEquals("SUBMITTED", read(finance, id, 200).path("status").asString());
        postTurn(finance, key, MARCH, 202);
        verify(runtime).start(any());
        root.update(
                "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '121 seconds'"
                        + " WHERE turn_id=?",
                id);
        chat.sweep();
        chat.sweep();
        when(runtime.poll(id)).thenReturn(progress(id, "SUCCEEDED", List.of(), 1, null));
        var failed = read(finance, id, 200);
        assertEquals("FAILED", failed.path("status").asString());
        assertTrue(failed.path("canRetry").asBoolean());
        assertEquals("RUNTIME_TIMEOUT", failed.path("failureCode").asString());
        assertFalse(failed.has("answer"));
        assertEquals(1, auditCount(finance.id()));
        root.update(
                "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '25 hours' WHERE"
                        + " turn_id=?",
                id);
        chat.removeExpiredReceipts();
        assertFalse(read(finance, id, 200).path("canRetry").asBoolean());
        postTurn(
                finance,
                UUID.randomUUID(),
                json.writeValueAsString(Map.of("mode", "RETRY", "retryOfTurnId", id)),
                409);
    }

    @Test
    void disconnectedBrowserStillGetsAnAlreadyCompletedRunAndRecordedSteps() throws Exception {
        var finance = login("ROLE-003");
        var id =
                UUID.fromString(
                        postTurn(finance, UUID.randomUUID(), MARCH, 202).path("turnId").asString());
        when(runtime.poll(id))
                .thenReturn(
                        progress(
                                id,
                                "SUCCEEDED",
                                List.of(step(1, StaffToolCatalog.RECEIPTS, "OK")),
                                2,
                                null));
        root.update(
                "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '121 seconds'"
                        + " WHERE turn_id=?",
                id);
        chat.sweep();
        chat.sweep();
        assertEquals(
                "SUCCEEDED",
                root.queryForObject(
                        "SELECT status FROM assistant_finance_chat_turn WHERE turn_id=?",
                        String.class,
                        id));
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_chat_step WHERE turn_id=?",
                        Integer.class,
                        id));
        assertEquals(1, auditCount(finance.id()));
        assertNull(
                root.queryForObject(
                        "SELECT loop_retry_cipher FROM assistant_finance_chat_turn WHERE turn_id=?",
                        byte[].class,
                        id));
    }

    @Test
    void admissionPinsAnUnboundDeploymentAndCannotSendWhenAProvedDeploymentDiffers()
            throws Exception {
        var finance = login("ROLE-003");
        var launch = new AtomicReference<Launch>();
        doAnswer(
                        i -> {
                            launch.set(i.getArgument(0));
                            return null;
                        })
                .when(runtime)
                .start(any());
        var lookup = postTurn(finance, UUID.randomUUID(), MARCH, 202);
        assertEquals(FP, launch.get().deploymentFingerprint());
        assertEquals("deepseek-flash", launch.get().modelId());
        assertEquals("LOOP", lookup.path("engine").asString());
        assertFalse(lookup.toString().contains(FP));
        assertEquals(
                FP,
                root.queryForObject(
                        "SELECT loop_deployment FROM assistant_finance_chat_turn WHERE turn_id=?",
                        String.class,
                        launch.get().turnId()));
        root.update(
                "UPDATE assistant_model_setting SET"
                        + " verified_turn_id=gen_random_uuid(),deployment_fingerprint=?,"
                        + " capability_fingerprint=? WHERE tenant_id=? AND community_id=?",
                "b".repeat(64),
                root.queryForObject(
                        "SELECT"
                            + " encode(sha256(convert_to('p017-capabilities-v1'||chr(10)||'deepseek-flash'||chr(10)||'true'||chr(10)||'1024','UTF8')),'hex')",
                        String.class),
                TENANT,
                COMMUNITY);
        try {
            var denied = postTurn(finance, UUID.randomUUID(), MARCH, 409);
            assertEquals("DEPLOYMENT_CHANGED", denied.path("code").asString());
            verify(runtime, times(1)).start(any());
        } finally {
            root.update(
                    "UPDATE assistant_model_setting SET"
                        + " verified_turn_id=NULL,deployment_fingerprint=NULL,capability_fingerprint=NULL"
                        + " WHERE tenant_id=? AND community_id=?",
                    TENANT,
                    COMMUNITY);
        }
    }

    @Test
    void expiredMetadataCannotBeFollowedAndIsEventuallyPruned() throws Exception {
        var finance = login("ROLE-003");
        var expired = legacy(finance, true, null);
        var live = legacy(finance, true, null);
        root.update(
                "UPDATE assistant_finance_chat_turn SET created_at=now()-interval '31 days' WHERE"
                        + " turn_id=?",
                UUID.fromString(expired));
        web.perform(get(BASE + "/turns/" + expired).with(finance.auth()))
                .andExpect(status().isNotFound());
        postTurn(
                finance,
                UUID.randomUUID(),
                json.writeValueAsString(
                        Map.of("mode", "ASK", "sourceTurnId", expired, "question", "逾期满15天")),
                404);
        chat.removeExpiredReceipts();
        assertEquals(
                0,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_finance_chat_turn WHERE turn_id=?",
                        Integer.class,
                        UUID.fromString(expired)));
        web.perform(get(BASE + "/turns/" + live).with(finance.auth())).andExpect(status().isOk());
    }

    @Test
    void unlistedCommunityCannotReadEvenItsOwnPreviousReceiptsOrCreateNewOnes() {
        UUID tenant = UUID.randomUUID(), community = UUID.randomUUID(), actor = UUID.randomUUID();
        root.update("INSERT INTO tenant(id,name) VALUES (?,?)", tenant, "unlisted");
        root.update(
                "INSERT INTO community(id,tenant_id,name) VALUES (?,?,?)",
                community,
                tenant,
                "unlisted");
        root.update(
                "INSERT INTO"
                    + " internal_account(id,tenant_id,community_id,username,display_name,password_hash,status)"
                    + " VALUES(?,?,?,'finance','finance','disabled-login','ACTIVE')",
                actor,
                tenant,
                community);
        root.update(
                "INSERT INTO role_assignment(id,account_id,tenant_id,role)"
                        + " VALUES(?,?,?,'ROLE-003')",
                UUID.randomUUID(),
                actor,
                tenant);
        UUID old = UUID.randomUUID(), key = UUID.randomUUID();
        root.update(
                "INSERT INTO"
                    + " assistant_finance_chat_turn(turn_id,tenant_id,community_id,actor_id,request_key,request_digest,mode,status)"
                    + " VALUES(?,?,?,?,?,?,'ASK','CLARIFY')",
                old,
                tenant,
                community,
                actor,
                key,
                "0".repeat(64));
        var scope = new com.propertyagent.server.shared.TenantContext(tenant, community, actor);
        try (var ignored = com.propertyagent.server.shared.TenantContext.bind(scope)) {
            var context = chat.context(scope, "current-session");
            assertFalse(context.enabled());
            assertFalse(context.canQuery());
            for (org.junit.jupiter.api.function.Executable operation :
                    java.util.List.<org.junit.jupiter.api.function.Executable>of(
                            () ->
                                    chat.submit(
                                            scope,
                                            UUID.randomUUID(),
                                            FinanceChatCommand.parse(MARCH)),
                            () ->
                                    chat.submit(
                                            scope,
                                            UUID.randomUUID(),
                                            new FinanceChatCommand("RETRY", null, old)),
                            () -> chat.read(scope, old),
                            () -> chat.receipt(scope, key))) {
                var denied =
                        assertThrows(
                                com.propertyagent.server.shared.BusinessException.class, operation);
                assertEquals(403, denied.getStatus().value());
                assertEquals("FINANCE_CHAT_DISABLED", denied.getCode());
            }
        }
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_finance_chat_turn WHERE actor_id=?",
                        Integer.class,
                        actor));
        assertEquals(
                0,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE actor_id=? AND action LIKE"
                                + " 'FINANCE_CHAT_%'",
                        Integer.class, actor));
        verifyNoInteractions(runtime, billing);
    }

    @Test
    void originalFinanceOptInKeepsOldHistoryButDoesNotAuthorizeModelEgress() {
        UUID actor = UUID.randomUUID(), turn = UUID.randomUUID();
        root.update("INSERT INTO tenant(id,name) VALUES(?,?)", ORIGINAL_TENANT, "原财务范围");
        root.update(
                "INSERT INTO community(id,tenant_id,name) VALUES(?,?,?)",
                ORIGINAL_COMMUNITY,
                ORIGINAL_TENANT,
                "未开新环");
        root.update(
                "INSERT INTO"
                    + " internal_account(id,tenant_id,community_id,username,display_name,password_hash)"
                    + " VALUES(?,?,?,'staff','staff','x')",
                actor,
                ORIGINAL_TENANT,
                ORIGINAL_COMMUNITY);
        root.update(
                "INSERT INTO role_assignment(id,tenant_id,account_id,role)"
                        + " VALUES(?,?,?,'ROLE-003')",
                UUID.randomUUID(),
                ORIGINAL_TENANT,
                actor);
        root.update(
                "INSERT INTO"
                    + " assistant_finance_chat_turn(turn_id,tenant_id,community_id,actor_id,request_key,request_digest,mode,status)"
                    + " VALUES(?,?,?,?,?,?,'ASK','CLARIFY')",
                turn,
                ORIGINAL_TENANT,
                ORIGINAL_COMMUNITY,
                actor,
                UUID.randomUUID(),
                "0".repeat(64));
        var scope = new TenantContext(ORIGINAL_TENANT, ORIGINAL_COMMUNITY, actor);
        try (var ignored = TenantContext.bind(scope)) {
            var ctx = chat.context(scope, "fixture");
            assertTrue(ctx.enabled());
            assertTrue(ctx.canQuery());
            assertFalse(ctx.loopEnabled());
            assertFalse(ctx.canStartLoop());
            assertEquals(List.of(), ctx.availableTools());
            assertEquals("REGEX", chat.readSource(scope, turn).engine());
            var rejected =
                    assertThrows(
                            com.propertyagent.server.shared.BusinessException.class,
                            () ->
                                    chat.submit(
                                            scope,
                                            UUID.randomUUID(),
                                            FinanceChatCommand.parse(MARCH)));
            assertEquals("QUERY_LOOP_DISABLED", rejected.getCode());
            verifyNoInteractions(runtime);
        }
    }

    // ==================== P017-T05 §9.11 真实隔离库等价性与 F-01 兼容历史回归 ====================

    @Test
    void v1ConversationReadableInHistoryDrawerButRejectedForFollowUp() throws Exception {
        var actor = login("ROLE-003");
        var v1Conv = UUID.randomUUID();
        var now = Instant.now().minus(2, ChronoUnit.DAYS);
        var legitimateV1Digest = StaffToolCatalog.V1_DIGEST;

        // 写入具备真实 0c3600c/e58eb98 v1 目录指纹的历史会话记录（turnId == conversationId 作为会话锚点）
        seedHistory(actor, v1Conv, v1Conv, now, "SUCCEEDED", "旧会话问题", "旧会话回答", "ROLE-003", legitimateV1Digest);

        // 1. 人类历史抽屉：受支持的 v1 历史对话正常列出并读取详情（anchorReadable 通过，HTTP 200）
        var convs = history(actor, "/conversations");
        boolean found = false;
        for (var item : convs.path("items")) {
            if (v1Conv.toString().equals(item.path("conversationId").asString())) {
                found = true;
                break;
            }
        }
        assertTrue(found, "历史会话列表中应包含合法 v1 兼容会话");

        var turns = history(actor, "/conversations/" + v1Conv + "/turns");
        assertEquals(1, turns.path("items").size());
        assertEquals("旧会话问题", turns.path("items").get(0).path("question").asString());

        // 2. 模型上下文 / 继续会话：旧会话 digest 与当前 v2 目录不匹配，严禁作为上下文受理（拒绝接入当前模型上下文，HTTP 403 fail-closed）
        postTurn(actor, UUID.randomUUID(), ask(Map.of("conversationId", v1Conv, "sourceTurnId", v1Conv, "question", "追问旧会话")), 403);
    }

    @Test
    void unknownCatalogDigestExcludedFromHistoryDrawerAndReturnsNotFound() throws Exception {
        var actor = login("ROLE-003");
        var unknownConv = UUID.randomUUID();
        var now = Instant.now().minus(2, ChronoUnit.DAYS);
        var unknownDigest = "0".repeat(64);

        // 写入未知目录摘要记录
        seedHistory(actor, unknownConv, unknownConv, now, "SUCCEEDED", "未知目录问题", "未知目录回答", "ROLE-003", unknownDigest);

        // 1. 人类历史抽屉：未知/不支持的目录不放行，不出现在会话列表
        var convs = history(actor, "/conversations");
        for (var item : convs.path("items")) {
            assertNotEquals(unknownConv.toString(), item.path("conversationId").asString(),
                    "未知目录会话严禁出现在历史会话列表中");
        }

        // 2. 详情端点：直接返回 404 NOT FOUND
        web.perform(get(BASE + "/conversations/" + unknownConv + "/turns").with(actor.auth())
                .header("X-Expected-Staff-Session", actor.token()))
                .andExpect(status().isNotFound());
    }

    @Test
    void auditToolMatchesAdminPageTotalAndEnforcesFieldWhitelistInRealPostgres() throws Exception {
        var admin = login("ROLE-001");
        var eventId = UUID.randomUUID();
        var targetId = UUID.randomUUID();

        // 插入真实审计事件到 PostgreSQL
        root.update("""
                INSERT INTO audit_event (
                    id, tenant_id, community_id, business_domain, occurred_at, actor_type,
                    actor_id, actor_name, action, risk_level, object_type, object_id,
                    result, event_hash, created_at
                ) VALUES (
                    ?, ?, ?, 'CUSTOMER_SERVICE', now(), 'STAFF',
                    ?, '测试员工姓名', 'CREATE_TICKET', 'L1', 'TICKET', ?,
                    'SUCCESS', '0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef', now()
                )
                """, eventId, TENANT, COMMUNITY, admin.id(), targetId);

        // 1. 管理页查询 (/api/v1/audit-events)
        var pageJson = json.readTree(web.perform(
                get("/api/v1/audit-events")
                        .with(admin.auth())
                        .param("businessDomain", "CUSTOMER_SERVICE")
                        .param("result", "SUCCESS"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        long pageTotal = pageJson.path("total").asLong();
        assertTrue(pageTotal >= 1);

        // 2. 模型只读工具查询 (ops.audit.query)
        var turn = start(admin, "查客服审计日志");
        var reply = tools.read(
                StaffToolCatalog.AUDIT,
                "agent-runtime",
                envelope(admin, turn, Map.of(
                        "businessDomain", "CUSTOMER_SERVICE",
                        "result", "SUCCESS",
                        "to", Instant.now().plusSeconds(60).toString())));
        assertNotNull(reply.getBody());

        @SuppressWarnings("unchecked")
        var toolData = (Map<String, Object>) reply.getBody().data();
        long toolTotal = ((Number) toolData.get("total")).longValue();

        // §9.11 核心等价断言：同账号同筛选条件下，工具 total 与管理页计数完全一致
        assertEquals(pageTotal, toolTotal, "工具 total 必须与管理端页面 API 计数严格一致");

        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) toolData.get("items");
        assertFalse(items.isEmpty());
        var first = items.get(0);

        // §9.11 白名单断言：仅外发 occurredAt, businessDomain, action, result
        assertEquals(Set.of("occurredAt", "businessDomain", "action", "result"), first.keySet());
        assertEquals("CUSTOMER_SERVICE", first.get("businessDomain"));
        assertEquals("CREATE_TICKET", first.get("action"));
        assertEquals("SUCCESS", first.get("result"));

        // 严格排除身份与对象敏感标识
        assertFalse(first.containsKey("actorName"));
        assertFalse(first.containsKey("actorId"));
        assertFalse(first.containsKey("subjectActorId"));
        assertFalse(first.containsKey("objectId"));
        assertFalse(first.containsKey("objectType"));
        assertFalse(first.containsKey("id"));
        assertFalse(first.containsKey("payload"));
    }

    @Test
    void approvalToolMatchesAdminPageTotalAndEnforcesFieldWhitelistInRealPostgres() throws Exception {
        var finance = login("ROLE-003");
        var reqId = UUID.randomUUID();
        var targetId = UUID.randomUUID();

        // 插入真实审批单到 PostgreSQL
        root.update("""
                INSERT INTO approval_request (
                    id, tenant_id, community_id, action_type, target_type, target_id, target_summary,
                    target_version, risk_level, requires_role003, requester_id, requester_name,
                    reason, created_at, updated_at, expires_at
                ) VALUES (
                    ?, ?, ?, 'COLLECTION_RESUME', 'collectionTask', ?, '催缴解冻申请详情',
                    0, 'L2', true, ?, '申请人员工名',
                    '业主已补缴申请恢复服务', now(), now(), now() + interval '1 day'
                )
                """, reqId, TENANT, COMMUNITY, targetId, finance.id());

        // 1. 管理页查询 (/api/v1/approval-requests?scope=pending)
        var pageJson = json.readTree(web.perform(
                get("/api/v1/approval-requests")
                        .with(finance.auth())
                        .param("scope", "pending"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        long pageTotal = pageJson.path("total").asLong();
        assertTrue(pageTotal >= 1);

        // 2. 模型只读工具查询 (ops.approval.query?view=pending)
        var turn = start(finance, "查待审批催缴事项");
        var reply = tools.read(
                StaffToolCatalog.APPROVAL,
                "agent-runtime",
                envelope(finance, turn, Map.of("view", "pending")));
        assertNotNull(reply.getBody());

        @SuppressWarnings("unchecked")
        var toolData = (Map<String, Object>) reply.getBody().data();
        long toolTotal = ((Number) toolData.get("total")).longValue();

        // §9.11 核心等价断言：同账号同筛选条件下，工具 total 与管理页计数完全一致
        assertEquals(pageTotal, toolTotal, "审批工具 total 必须与审批管理页计数严格一致");

        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) toolData.get("items");
        assertFalse(items.isEmpty());
        var first = items.get(0);

        // §9.11 白名单断言：仅外发 approvalRequestId, actionType, status, riskLevel, createdAt
        assertEquals(Set.of("approvalRequestId", "actionType", "status", "riskLevel", "createdAt"), first.keySet());
        assertEquals("COLLECTION_RESUME", first.get("actionType"));
        assertEquals("PENDING", first.get("status"));
        assertEquals("L2", first.get("riskLevel"));

        // 严格排除敏感详情与申请人
        assertFalse(first.containsKey("targetSummary"));
        assertFalse(first.containsKey("targetId"));
        assertFalse(first.containsKey("requesterId"));
        assertFalse(first.containsKey("requesterName"));
        assertFalse(first.containsKey("reason"));
    }

    @Test
    void nonAdminIsHardRejectedFromAuditToolInRealPostgres() throws Exception {
        var finance = login("ROLE-003");
        var turn = start(finance, "财务人员尝试查审计");
        var ex = assertThrows(com.propertyagent.server.shared.BusinessException.class, () ->
                tools.read(
                        StaffToolCatalog.AUDIT,
                        "agent-runtime",
                        envelope(finance, turn, Map.of("businessDomain", "BILLING"))));
        assertEquals(403, ex.getStatus().value());
        assertEquals("TOOL_DENIED", ex.getCode());
    }

    @Test
    void auditExceptionToolExcludesSecuritySourceAndKeepsWhitelistInRealPostgres() throws Exception {
        var admin = login("ROLE-001");
        var billingEvent = seedAuditEvent(admin, "BILLING", "BILL_CREATED", "FAILURE");
        var securityEvent = seedAuditEvent(admin, "SECURITY", "LOGIN_FAILED", "FAILURE");
        var billingCase = UUID.randomUUID();
        var securityCase = UUID.randomUUID();
        seedExceptionCase(admin, billingCase, billingEvent);
        seedExceptionCase(admin, securityCase, securityEvent);

        var pageJson = json.readTree(web.perform(
                get("/api/v1/audit-exception-cases")
                        .with(admin.auth()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        long pageTotal = pageJson.path("total").asLong();
        Long allCases = root.queryForObject("SELECT count(*) FROM audit_exception_case", Long.class);
        Long securityCases = root.queryForObject("""
                SELECT count(*) FROM audit_exception_case c JOIN audit_event e
                  ON e.tenant_id = c.tenant_id AND e.community_id = c.community_id
                  AND e.id = c.source_audit_event_id
                WHERE e.business_domain = 'SECURITY'
                """, Long.class);
        assertNotNull(allCases);
        assertNotNull(securityCases);
        assertEquals(allCases, pageTotal);
        assertTrue(securityCases >= 1);

        var turn = start(admin, "当前有哪些未处理的审计异常");
        var reply = tools.read(
                StaffToolCatalog.AUDIT_EXCEPTION, "agent-runtime",
                envelope(admin, turn, Map.of()));
        @SuppressWarnings("unchecked")
        var data = (Map<String, Object>) reply.getBody().data();
        long toolTotal = ((Number) data.get("total")).longValue();
        assertEquals(pageTotal - securityCases, toolTotal,
                "工具 total 必须等于页面计数扣除非 SECURITY 源事件后的数量");

        @SuppressWarnings("unchecked")
        var items = (List<Map<String, Object>>) data.get("items");
        assertFalse(items.isEmpty());
        var caseIds = items.stream().map(m -> (UUID) m.get("caseId")).toList();
        assertTrue(caseIds.contains(billingCase));
        assertFalse(caseIds.contains(securityCase), "SECURITY 源事件的异常件不得进入模型观察");
        var first = items.get(0);
        assertEquals(
                Set.of("caseId", "status", "assigneeState", "sourceOccurredAt",
                        "sourceBusinessDomain", "sourceAction", "sourceResult", "resolution",
                        "createdAt", "updatedAt"),
                first.keySet());
        assertFalse(first.containsKey("assigneeActorId"));
        assertFalse(first.containsKey("createdByActorId"));
        assertFalse(first.containsKey("reason"));
        assertFalse(first.containsKey("version"));
        assertNotEquals("SECURITY", first.get("sourceBusinessDomain"));

        var otherStaff = login("ROLE-003");
        var mineEvent = seedAuditEvent(admin, "BILLING", "BILL_CREATED", "SUCCESS");
        var otherEvent = seedAuditEvent(admin, "BILLING", "BILL_CREATED", "SUCCESS");
        var mineCase = UUID.randomUUID();
        var otherCase = UUID.randomUUID();
        seedExceptionCase(admin, mineCase, mineEvent, admin.id());
        seedExceptionCase(admin, otherCase, otherEvent, otherStaff.id());

        Long mineExpected = root.queryForObject("""
                SELECT count(*) FROM audit_exception_case c JOIN audit_event e
                  ON e.tenant_id = c.tenant_id AND e.community_id = c.community_id
                  AND e.id = c.source_audit_event_id
                WHERE c.tenant_id = ? AND c.community_id = ?
                  AND c.assignee_actor_id = ? AND c.status IN ('OPEN','IN_PROGRESS')
                  AND e.business_domain <> 'SECURITY'
                """, Long.class, TENANT, COMMUNITY, admin.id());
        Long unassignedExpected = root.queryForObject("""
                SELECT count(*) FROM audit_exception_case c JOIN audit_event e
                  ON e.tenant_id = c.tenant_id AND e.community_id = c.community_id
                  AND e.id = c.source_audit_event_id
                WHERE c.tenant_id = ? AND c.community_id = ?
                  AND c.assignee_actor_id IS NULL AND c.status IN ('OPEN','IN_PROGRESS')
                  AND e.business_domain <> 'SECURITY'
                """, Long.class, TENANT, COMMUNITY);
        assertNotNull(mineExpected);
        assertNotNull(unassignedExpected);

        var mineReply = tools.read(
                StaffToolCatalog.AUDIT_EXCEPTION, "agent-runtime",
                envelope(admin, start(admin, "我负责的审计异常处置"),
                        Map.of("assignment", "mine")));
        @SuppressWarnings("unchecked")
        var mineData = (Map<String, Object>) mineReply.getBody().data();
        assertEquals(mineExpected.longValue(),
                ((Number) mineData.get("total")).longValue());
        @SuppressWarnings("unchecked")
        var mineItems = (List<Map<String, Object>>) mineData.get("items");
        var mineIds = mineItems.stream().map(m -> (UUID) m.get("caseId")).toList();
        assertTrue(mineIds.contains(mineCase));
        assertFalse(mineIds.contains(otherCase));
        assertFalse(mineIds.contains(billingCase));
        assertTrue(mineItems.stream().allMatch(m -> "MINE".equals(m.get("assigneeState"))));

        var unassignedReply = tools.read(
                StaffToolCatalog.AUDIT_EXCEPTION, "agent-runtime",
                envelope(admin, start(admin, "未认领的审计异常处置"),
                        Map.of("assignment", "unassigned")));
        @SuppressWarnings("unchecked")
        var unassignedData = (Map<String, Object>) unassignedReply.getBody().data();
        assertEquals(unassignedExpected.longValue(),
                ((Number) unassignedData.get("total")).longValue());
        @SuppressWarnings("unchecked")
        var unassignedItems = (List<Map<String, Object>>) unassignedData.get("items");
        var unassignedIds = unassignedItems.stream().map(m -> (UUID) m.get("caseId")).toList();
        assertTrue(unassignedIds.contains(billingCase));
        assertFalse(unassignedIds.contains(mineCase));
        assertFalse(unassignedIds.contains(otherCase));
        assertFalse(unassignedIds.contains(securityCase));
        assertTrue(unassignedItems.stream()
                .allMatch(m -> "UNASSIGNED".equals(m.get("assigneeState"))));
    }

    private UUID seedAuditEvent(Actor actor, String domain, String action, String result) {
        UUID id = UUID.randomUUID();
        root.update("""
                INSERT INTO audit_event (
                    id, tenant_id, community_id, business_domain, occurred_at, actor_type,
                    actor_id, actor_name, action, risk_level, object_type, object_id,
                    result, event_hash, created_at
                ) VALUES (?, ?, ?, ?, now(), 'STAFF', ?, '测试员工', ?, 'L1', 'CASE_TEST', ?,
                    ?, ?, now())
                """, id, TENANT, COMMUNITY, domain, actor.id(), action, UUID.randomUUID(),
                result, "b".repeat(64));
        return id;
    }

    private void seedExceptionCase(Actor actor, UUID caseId, UUID sourceEventId) {
        seedExceptionCase(actor, caseId, sourceEventId, null);
    }

    private void seedExceptionCase(
            Actor actor, UUID caseId, UUID sourceEventId, UUID assigneeActorId) {
        root.update("""
                INSERT INTO audit_exception_case (
                    id, tenant_id, community_id, source_audit_event_id, status,
                    assignee_actor_id, created_by_actor_id, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, 'OPEN', ?, ?, now(), now(), 0)
                """, caseId, TENANT, COMMUNITY, sourceEventId, assigneeActorId, actor.id());
    }
}
