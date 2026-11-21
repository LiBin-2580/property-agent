package com.propertyagent.server.agentbridge.financechat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.propertyagent.server.billing.api.StaffBillDrilldownQuery;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "app.background-dispatchers.scheduling-enabled=false")
@AutoConfigureMockMvc
class FinanceChatIntegrationTest {
    static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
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
        p.add("P017_FINANCE_CHAT_SCOPES", () -> TENANT + "/" + COMMUNITY);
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
                        Path.of("src/test/resources/model-catalog-p017-test.json")
                                .toAbsolutePath()
                                .toString());
    }

    @Autowired MockMvc web;
    @Autowired JdbcTemplate app;
    @Autowired FinanceChatService chat;
    @MockitoBean FinanceChatInterpreter interpreter;
    @MockitoBean StaffUnpaidQuery billing;
    @MockitoBean StaffBillDrilldownQuery drill;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    JdbcTemplate root;

    @BeforeEach
    void rootConnection() {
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
        UUID id = UUID.randomUUID();
        String name = "t03-" + id.toString().substring(0, 8);
        root.update(
                "INSERT INTO"
                    + " internal_account(id,tenant_id,community_id,username,display_name,password_hash,status)"
                    + " VALUES(?,?,?,?,?,?,'ACTIVE')",
                id,
                TENANT,
                COMMUNITY,
                name,
                name,
                encoder.encode(PASSWORD));
        root.update(
                "INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(),
                id,
                TENANT,
                role);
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
    void customerCanOpenTheConversationButCannotReadFinancialDetails() throws Exception {
        var staff = login("ROLE-002");
        web.perform(
                        post(BASE + "/turns")
                                .with(staff.auth())
                                .header("Idempotency-Key", UUID.randomUUID())
                                .header("X-Expected-Staff-Session", staff.token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"mode\":\"ASK\",\"question\":\"查3月未缴人数\"}"))
                .andExpect(status().isForbidden());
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

    static final String MARCH = "{\"mode\":\"ASK\",\"question\":\"3月还有几个人没交？\"}";

    void interpretMarch() {
        when(interpreter.interpret("3月还有几个人没交？"))
                .thenReturn(new FinanceChatInterpreter.Intent("UNPAID", 2026, 3, null));
        when(interpreter.interpret("逾期满15天"))
                .thenReturn(new FinanceChatInterpreter.Intent("OVERDUE", null, null, 15));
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
        interpretMarch();
        when(billing.read(any(), any(), isNull())).thenReturn(sample(3));
        when(billing.read(any(), any(), eq(15))).thenReturn(sample(2));
        UUID payer = UUID.randomUUID(), bill = UUID.randomUUID(), binding = UUID.randomUUID();
        String initial = postTurn(finance, UUID.randomUUID(), MARCH, 200).get("turnId").asString();
        String follow =
                postTurn(
                                finance,
                                UUID.randomUUID(),
                                json.writeValueAsString(
                                        Map.of(
                                                "mode",
                                                "ASK",
                                                "sourceTurnId",
                                                initial,
                                                "question",
                                                "逾期满15天")),
                                200)
                        .get("turnId")
                        .asString();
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
        when(interpreter.interpret(anyString()))
                .thenReturn(new FinanceChatInterpreter.Intent("CLARIFY", null, null, null));
        var clarification =
                postTurn(finance, UUID.randomUUID(), MARCH, 200).get("turnId").asString();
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
        interpretMarch();
        when(billing.read(any(), any(), isNull())).thenReturn(sample(3));
        var turn = postTurn(finance, UUID.randomUUID(), MARCH, 200).get("turnId").asString();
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
    void retryAfterActualPostgresTimeoutKeepsFiltersAndHidesAnotherEmployeesTurn()
            throws Exception {
        var finance = login("ROLE-003");
        var csr = login("ROLE-002");
        interpretMarch();
        when(billing.read(any(), any(), isNull())).thenReturn(sample(3));
        when(billing.read(any(), any(), eq(15)))
                .thenAnswer(
                        invocation -> {
                            app.queryForObject("SELECT count(*) FROM bill", Long.class);
                            return sample(2);
                        });
        UUID key = UUID.randomUUID();
        var first = postTurn(finance, key, MARCH, 200);
        assertEquals(3, first.path("result").path("bills").asInt());
        assertEquals("2026-03", first.path("filters").path("period").asString());
        String ask =
                json.writeValueAsString(
                        Map.of(
                                "mode",
                                "ASK",
                                "sourceTurnId",
                                first.get("turnId").asString(),
                                "question",
                                "逾期满15天"));
        JsonNode failed;
        try (Connection blocked = root.getDataSource().getConnection()) {
            blocked.setAutoCommit(false);
            try (var statement = blocked.createStatement()) {
                statement.execute("LOCK TABLE bill IN ACCESS EXCLUSIVE MODE");
            }
            failed = postTurn(finance, UUID.randomUUID(), ask, 200);
            assertEquals("FAILED", failed.path("status").asString());
            assertTrue(failed.path("canRetry").asBoolean());
            assertFalse(failed.hasNonNull("result"));
            blocked.rollback();
        }
        var retry =
                json.writeValueAsString(
                        Map.of("mode", "RETRY", "retryOfTurnId", failed.path("turnId").asString()));
        postTurn(csr, UUID.randomUUID(), retry, 404);
        web.perform(get(BASE + "/turns/" + first.path("turnId").asString()).with(csr.auth()))
                .andExpect(status().isNotFound());
        web.perform(get(BASE + "/turn-receipts/" + key).with(csr.auth()))
                .andExpect(status().isNotFound());
        var eligible = postTurn(finance, UUID.randomUUID(), retry, 200);
        assertEquals("SUCCEEDED", eligible.path("status").asString());
        assertEquals(failed.get("filters"), eligible.get("filters"));
        assertEquals(2, eligible.path("result").path("bills").asInt());
        assertNotEquals(failed.get("turnId"), eligible.get("turnId"));
        var read =
                json.readTree(
                        web.perform(
                                        get(BASE + "/turns/" + first.path("turnId").asString())
                                                .with(finance.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray());
        assertFalse(read.hasNonNull("result"));
        postTurn(
                finance,
                UUID.randomUUID(),
                json.writeValueAsString(
                        Map.of(
                                "mode",
                                "RETRY",
                                "retryOfTurnId",
                                eligible.path("turnId").asString())),
                409);
        verify(interpreter, times(2)).interpret(anyString());
        verify(billing, times(3)).read(any(), any(), org.mockito.ArgumentMatchers.<Integer>any());
        assertEquals(
                3,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE actor_id=? AND action LIKE"
                                + " 'FINANCE_CHAT_%'",
                        Integer.class, finance.id()));
    }

    @Test
    void oneKeySkipsDuplicateParserQueryAndAuditAndRejectsChangedInput() throws Exception {
        var finance = login("ROLE-003");
        interpretMarch();
        when(billing.read(any(), any(), isNull())).thenReturn(sample(3));
        UUID key = UUID.randomUUID();
        var start = new CountDownLatch(1);
        var threads = Executors.newFixedThreadPool(2);
        try {
            Callable<JsonNode> task =
                    () -> {
                        start.await(3, TimeUnit.SECONDS);
                        return postTurn(finance, key, MARCH, 200);
                    };
            var one = threads.submit(task);
            var two = threads.submit(task);
            start.countDown();
            var a = one.get(12, TimeUnit.SECONDS);
            var b = two.get(12, TimeUnit.SECONDS);
            assertEquals(a.get("turnId"), b.get("turnId"));
            assertNotEquals(a.hasNonNull("result"), b.hasNonNull("result"));
        } finally {
            threads.shutdownNow();
        }
        postTurn(finance, key, MARCH.replace("3月", "4月"), 409);
        verify(interpreter).interpret(anyString());
        verify(billing).read(any(), any(), isNull());
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM audit_event WHERE actor_id=? AND"
                                + " action='FINANCE_CHAT_SUCCEEDED'",
                        Integer.class,
                        finance.id()));
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT count(*) FROM assistant_finance_chat_turn WHERE actor_id=?",
                        Integer.class,
                        finance.id()));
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
        verifyNoInteractions(interpreter, billing);
    }

    @Test
    void deferredAuditFailureRollsBackReceiptAndDoesNotReturnARead() throws Exception {
        var finance = login("ROLE-003");
        var scope =
                new com.propertyagent.server.shared.TenantContext(TENANT, COMMUNITY, finance.id());
        UUID key = UUID.randomUUID();
        interpretMarch();
        when(billing.read(any(), any(), isNull())).thenReturn(sample(3));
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
                        () -> chat.submit(scope, key, FinanceChatCommand.parse(MARCH)));
            }
            assertEquals(
                    0,
                    root.queryForObject(
                            "SELECT count(*) FROM assistant_finance_chat_turn WHERE actor_id=?",
                            Integer.class,
                            finance.id()));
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
        interpretMarch();
        when(billing.read(any(), any(), isNull()))
                .thenAnswer(
                        call -> {
                            root.update(
                                    "UPDATE role_assignment SET effective_to=now() WHERE"
                                            + " account_id=?",
                                    finance.id());
                            return sample(3);
                        });
        var denied = postTurn(finance, UUID.randomUUID(), MARCH, 403);
        assertFalse(denied.hasNonNull("result"));
    }

    @Test
    void expiredMetadataCannotBeFollowedAndIsEventuallyPruned() throws Exception {
        var finance = login("ROLE-003");
        interpretMarch();
        when(billing.read(any(), any(), isNull())).thenReturn(sample(3));
        var expired = postTurn(finance, UUID.randomUUID(), MARCH, 200).get("turnId").asString();
        var live = postTurn(finance, UUID.randomUUID(), MARCH, 200).get("turnId").asString();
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
        verifyNoInteractions(interpreter, billing);
    }
}
