package com.propertyagent.server.agentbridge.financechat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.propertyagent.server.agentbridge.queryloop.LoopToolAuthority;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient;
import com.propertyagent.server.agentbridge.queryloop.StaffQueryLoopClient.*;
import com.propertyagent.server.agentbridge.queryloop.StaffToolCatalog;
import com.propertyagent.server.billing.api.StaffBillDrilldownQuery;
import com.propertyagent.server.billing.api.StaffUnpaidQuery;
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
import org.springframework.test.web.servlet.MockMvc;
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
import java.util.List;
import java.util.Map;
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
        p.add("P017_QUERY_LOOP_SCOPES", () -> TENANT + "/" + COMMUNITY);
        p.add(
                "P017_FINANCE_CHAT_SCOPES",
                () -> TENANT + "/" + COMMUNITY + "," + ORIGINAL_TENANT + "/" + ORIGINAL_COMMUNITY);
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
    @MockitoBean StaffQueryLoopClient runtime;
    @Autowired LoopToolAuthority authority;
    @Autowired PlatformTransactionManager transactions;
    static final String FP = "a".repeat(64);
    @MockitoBean StaffUnpaidQuery billing;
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
}
