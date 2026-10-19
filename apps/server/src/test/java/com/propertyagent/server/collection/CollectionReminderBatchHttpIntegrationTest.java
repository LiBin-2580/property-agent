package com.propertyagent.server.collection;

import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 27.d-S1 Major-01：真实 HTTP 黑盒验收（真实 Session、XSRF、异步 Worker）。
 *
 * <p>覆盖首次自动创建专用会话（0 → 1）、复用、业主端可读、业主回复后保守跳过、
 * 以及不产生 AgentRun。数据准备通过管理员 JDBC 完成，断言分层为 HTTP 黑盒与
 * 数据库内部一致性两类。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CollectionReminderBatchHttpIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID BUILDING = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID OWNER = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID CONTACT = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID FINANCE = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID CS = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
    private static final UUID BILL_1 = UUID.fromString("99999999-9999-9999-9999-999999999991");
    private static final UUID TASK_1 = UUID.fromString("cccccccc-0001-0000-0000-000000000011");
    private static final UUID BILL_2 = UUID.fromString("99999999-9999-9999-9999-999999999992");
    private static final UUID TASK_2 = UUID.fromString("cccccccc-0002-0000-0000-000000000012");
    private static final UUID BILL_3 = UUID.fromString("99999999-9999-9999-9999-999999999993");
    private static final UUID TASK_3 = UUID.fromString("cccccccc-0003-0000-0000-000000000013");
    // scripts/seed-demo.sql 中 Demo@2026 / Owner@2026 的 Argon2id 摘要。
    private static final String PASSWORD_HASH =
            "$argon2id$v=19$m=16384,t=2,p=1$xv64xROhqL/ZhsVY1KxqsA$omuQGdYcP66lwRWz4cclbCbsGpoRIa+VpAfdr9xU2Gc";
    private static final String OWNER_PASSWORD_HASH =
            "$argon2id$v=19$m=16384,t=2,p=1$xAYhitpKl3709d+lnBbfRA$UogkjNFodalHcXCAhXHl2NGQjmPgFAK6mb2jgsbwPPg";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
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
        registry.add("app.seed.tenant-id", TENANT::toString);
        registry.add("app.seed.community-id", COMMUNITY::toString);
        // 真实 HTTP 验收必须由后台 Worker 消费 workflow_task；测试默认配置关闭了调度。
        registry.add("app.background-dispatchers.scheduling-enabled", () -> "true");
    }

    @LocalServerPort int port;
    @MockitoBean MinioClient minioClient;

    private final ObjectMapper mapper = new ObjectMapper();
    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    private CookieManager financeCookies;
    private CookieManager ownerCookies;
    private CookieManager csCookies;
    private HttpClient financeClient;
    private HttpClient ownerClient;
    private HttpClient csClient;

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE collection_reminder_batch_item,collection_reminder_batch,audit_event,service_dispute,"
                + "collection_reminder,payment_promise,collection_task,bill,approval_request,message,conversation,"
                + "idempotency_record,property_owner_binding,owner_contact_unit,property_unit,building,owner_account,owner_contact,"
                + "role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        seed.update("DELETE FROM workflow_task");
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)", FINANCE, TENANT, COMMUNITY, "s1-http-finance", "财务", PASSWORD_HASH, "ACTIVE");
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,'ROLE-003')",
                UUID.randomUUID(), FINANCE, TENANT);
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)", CS, TENANT, COMMUNITY, "s1-http-cs", "客服", PASSWORD_HASH, "ACTIVE");
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,'ROLE-002')",
                UUID.randomUUID(), CS, TENANT);
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                BUILDING, TENANT, COMMUNITY, "A栋", "A01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, BUILDING, "A-101", 100.0);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                CONTACT, TENANT, COMMUNITY, "张三", "13800000001");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)", OWNER, TENANT, COMMUNITY, CONTACT, "13800000001",
                OWNER_PASSWORD_HASH, "ACTIVE");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version)"
                + " VALUES(?,?,?,?,?,true,?,0)", UUID.randomUUID(), TENANT, COMMUNITY, UNIT, OWNER, LocalDate.of(2026, 1, 1));
        seedBill(BILL_1, TASK_1, "HTTP-BILL-1", "2026-01-01", "2026-01-31");
        seedBill(BILL_2, TASK_2, "HTTP-BILL-2", "2026-02-01", "2026-02-28");
        seedBill(BILL_3, TASK_3, "HTTP-BILL-3", "2026-03-01", "2026-03-31");

        financeCookies = new CookieManager();
        financeClient = HttpClient.newBuilder().cookieHandler(financeCookies).build();
        ownerCookies = new CookieManager();
        ownerClient = HttpClient.newBuilder().cookieHandler(ownerCookies).build();
        csCookies = new CookieManager();
        csClient = HttpClient.newBuilder().cookieHandler(csCookies).build();
    }

    private void seedBill(UUID billId, UUID taskId, String no, String periodStart, String periodEnd) {
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000,0,1000,?::date,?::date,?::date,'CONFIRMED_UNPAID',now(),0)",
                billId, TENANT, COMMUNITY, UNIT, no, periodStart, periodEnd, LocalDate.now().minusDays(2));
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0,0)", taskId, TENANT, COMMUNITY, billId, UNIT, OWNER);
    }

    @Test
    void firstNotificationConversationIsCreatedThroughRealHttp() throws Exception {
        loginInternal();
        loginCs();
        loginOwner();

        String batchId = submitBatch(TASK_1, "http-first-" + UUID.randomUUID());
        JsonNode batch = waitBatch(batchId);
        assertEquals("COMPLETED", batch.get("status").asText());
        JsonNode item = batch.get("items").get(0);
        assertEquals("SENT", item.get("status").asText());
        assertTrue(item.get("messageId").isTextual(), "messageId 必须是非空字符串");
        UUID.fromString(item.get("messageId").asText());

        String conversationId = seed.queryForObject(
                "SELECT id::text FROM conversation WHERE source='COLLECTION_REMINDER' "
                        + "AND owner_account_id=? AND unit_id=?", String.class, OWNER, UNIT);
        assertNotNull(conversationId, "首次批量后必须创建专用会话");
        assertEquals("COLLECTION_REMINDER", seed.queryForObject(
                "SELECT source FROM conversation WHERE id=?::uuid", String.class, conversationId));
        assertEquals("WAITING_OWNER", seed.queryForObject(
                "SELECT status FROM conversation WHERE id=?::uuid", String.class, conversationId));
        assertEquals("RESULT", seed.queryForObject(
                "SELECT processing_state FROM conversation WHERE id=?::uuid", String.class, conversationId));
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM conversation WHERE id=?::uuid AND source_batch_id IS NOT NULL "
                        + "AND source_item_id IS NOT NULL AND source_approval_id IS NULL",
                Integer.class, conversationId));

        JsonNode detail = getJson(csClient, csCookies, "/api/v1/conversations/" + conversationId);
        assertEquals("COLLECTION_REMINDER", detail.get("source").asText());
        assertEquals("WAITING_OWNER", detail.get("status").asText());
        assertEquals("RESULT", detail.get("processingState").asText());
        JsonNode system = lastSystemMessage(detail);
        assertEquals("OWNER_WEB", system.get("channel").asText());

        JsonNode ownerList = getJson(ownerClient, ownerCookies, "/api/v1/owner/conversations?limit=50");
        JsonNode ownerConversation = null;
        for (JsonNode candidate : ownerList.get("items")) {
            if (conversationId.equals(candidate.get("id").asText())) {
                ownerConversation = candidate;
            }
        }
        assertNotNull(ownerConversation, "业主端必须能读取系统催缴会话");
        assertEquals("SYSTEM", ownerConversation.get("messages").get(
                ownerConversation.get("messages").size() - 1).get("senderType").asText());
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM agent_run WHERE registration_key LIKE ?", Integer.class,
                "conversation:" + conversationId + ":%"));

        // 复用：第二个任务仍写同一专用会话。
        String secondBatch = waitBatch(submitBatch(TASK_2, "http-reuse-" + UUID.randomUUID())).get("id").asText();
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM conversation WHERE source='COLLECTION_REMINDER' AND owner_account_id=? AND unit_id=?",
                Integer.class, OWNER, UNIT));
        JsonNode afterReuse = getJson(csClient, csCookies, "/api/v1/conversations/" + conversationId);
        assertEquals(2, countSystemMessages(afterReuse));
        assertEquals("WAITING_OWNER", afterReuse.get("status").asText());

        // 业主回复 → 待人工；后续批量保守跳过且不翻转状态。
        HttpResponse<String> reply = send(ownerClient, ownerCookies, "POST",
                "/api/v1/owner/conversations/" + conversationId + "/messages",
                "{\"content\":\"我这两天去交\"}", true, "http-owner-reply-" + UUID.randomUUID());
        assertTrue(reply.statusCode() == 200 || reply.statusCode() == 201, reply.body());
        JsonNode ownerDetail = getJson(ownerClient, ownerCookies,
                "/api/v1/owner/conversations/" + conversationId);
        assertEquals("OPEN", ownerDetail.get("status").asText());
        assertEquals("WAITING_HUMAN", ownerDetail.get("processingState").asText());

        JsonNode skipped = waitBatch(submitBatch(TASK_3, "http-skip-" + UUID.randomUUID()));
        JsonNode skippedItem = skipped.get("items").get(0);
        assertEquals("SKIPPED", skippedItem.get("status").asText());
        assertEquals("HUMAN_FOLLOWUP_PENDING", skippedItem.get("reasonCode").asText());
        JsonNode finalDetail = getJson(csClient, csCookies,
                "/api/v1/conversations/" + conversationId);
        assertEquals("OPEN", finalDetail.get("status").asText());
        assertEquals(2, countSystemMessages(finalDetail));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM agent_run", Integer.class));
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM conversation WHERE source='COLLECTION_REMINDER'", Integer.class));
    }

    private void loginInternal() throws Exception {
        HttpResponse<String> response = send(financeClient, financeCookies, "POST",
                "/api/v1/auth/internal/login",
                "{\"username\":\"s1-http-finance\",\"password\":\"Demo@2026\"}", false, null);
        assertEquals(200, response.statusCode(), response.body());
        ensureXsrf(financeClient, financeCookies, "/api/v1/auth/internal/me");
    }

    private void loginCs() throws Exception {
        HttpResponse<String> response = send(csClient, csCookies, "POST",
                "/api/v1/auth/internal/login",
                "{\"username\":\"s1-http-cs\",\"password\":\"Demo@2026\"}", false, null);
        assertEquals(200, response.statusCode(), response.body());
        ensureXsrf(csClient, csCookies, "/api/v1/auth/internal/me");
    }

    private void loginOwner() throws Exception {
        HttpResponse<String> response = send(ownerClient, ownerCookies, "POST",
                "/api/v1/auth/owner/login",
                "{\"phone\":\"13800000001\",\"password\":\"Owner@2026\"}", false, null);
        assertEquals(200, response.statusCode(), response.body());
        ensureXsrf(ownerClient, ownerCookies, "/api/v1/auth/owner/me");
    }

    private void ensureXsrf(HttpClient client, CookieManager cookies, String probePath) throws Exception {
        if (xsrfToken(cookies) != null) return;
        send(client, cookies, "GET", probePath, null, false, null);
    }

    private String xsrfToken(CookieManager cookies) {
        return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> "XSRF-TOKEN".equals(cookie.getName()))
                .map(java.net.HttpCookie::getValue)
                .findFirst().orElse(null);
    }

    private String submitBatch(UUID taskId, String key) throws Exception {
        HttpResponse<String> response = send(financeClient, financeCookies, "POST",
                "/api/v1/collection-reminder-batches",
                "{\"taskIds\":[\"" + taskId + "\"]}", true, key);
        assertEquals(202, response.statusCode(), response.body());
        return mapper.readTree(response.body()).get("id").asText();
    }

    private JsonNode waitBatch(String batchId) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            JsonNode batch = getJson(financeClient, financeCookies,
                    "/api/v1/collection-reminder-batches/" + batchId);
            if (!"RUNNING".equals(batch.get("status").asText())) {
                return batch;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("batch " + batchId + " still RUNNING");
    }

    private JsonNode getJson(HttpClient client, CookieManager cookies, String path) throws Exception {
        HttpResponse<String> response = send(client, cookies, "GET", path, null, true, null);
        assertEquals(200, response.statusCode(), response.body());
        return mapper.readTree(response.body());
    }

    private HttpResponse<String> send(HttpClient client, CookieManager cookies, String method, String path,
            String body, boolean withXsrf, String idempotencyKey) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (withXsrf) {
            String token = xsrfToken(cookies);
            if (token != null) {
                builder.header("X-XSRF-TOKEN", token);
            }
        }
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        builder.method(method, body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode lastSystemMessage(JsonNode detail) {
        JsonNode result = null;
        for (JsonNode message : detail.get("messages")) {
            if ("SYSTEM".equals(message.get("senderType").asText())) {
                result = message;
            }
        }
        assertNotNull(result, "必须存在 SYSTEM 消息");
        return result;
    }

    private static int countSystemMessages(JsonNode detail) {
        int count = 0;
        for (JsonNode message : detail.get("messages")) {
            if ("SYSTEM".equals(message.get("senderType").asText())) {
                count++;
            }
        }
        return count;
    }
}
