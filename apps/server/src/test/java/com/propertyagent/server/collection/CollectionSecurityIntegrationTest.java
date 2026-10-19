package com.propertyagent.server.collection;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.shared.ServiceAuthSigner;
import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M7 collection 模块跨 Tenant 安全矩阵。
 *
 * <p>Tenant A 以 finance/manager/owner 身份访问 Tenant B 的 collection 对象，
 * 验证全部端点 404/403 不泄露存在性，与随机不存在 ID 响应逐字段一致；
 * 越权拒绝路径输出结构化安全日志。</p>
 *
 * <p>覆盖：collection_task、payment_promise、service_dispute、collection_reminder、
 * agent tool write endpoints（record-payment-promise、pause-collection-dispute）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class CollectionSecurityIntegrationTest {

    // ── Tenant A ──
    private static final String TENANT_A = "11111111-1111-1111-1111-111111111111";
    private static final String COMMUNITY_A = "22222222-2222-2222-2222-222222222222";
    private static final String BUILDING_A = "33333333-3333-3333-3333-333333333333";
    private static final String UNIT_A = "44444444-4444-4444-4444-444444444444";
    private static final String OWNER_A = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
    private static final String CONTACT_A = "77777777-7777-7777-7777-777777777777";
    private static final String FINANCE_A = "aaaaaaaa-0000-0000-0000-000000000001";
    private static final String MANAGER_A = "aaaaaaaa-0000-0000-0000-000000000002";
    private static final String STAFF_A = "aaaaaaaa-0000-0000-0000-000000000003";
    private static final String REPAIRER_A = "aaaaaaaa-0000-0000-0000-000000000004";

    private static final String BILL_A = "99999999-9999-9999-9999-999999999999";
    private static final String TASK_A = "cccccccc-0001-0000-0000-000000000001";
    private static final String PROMISE_A = "dddddddd-0001-0000-0000-000000000001";
    private static final String DISPUTE_A = "eeeeeeee-0001-0000-0000-000000000001";
    private static final String REMINDER_A = "ffffffff-0001-0000-0000-000000000001";
    private static final String MSG_A = "22222222-0001-0000-0000-000000000001";
    private static final String CONV_A = "11111111-0001-0000-0000-000000000001";
    private static final String WO_A = "33333333-0001-0000-0000-000000000001";

    // ── Tenant B ──
    private static final String TENANT_B = "dddddddd-dddd-dddd-dddd-dddddddddddd";
    private static final String COMMUNITY_B = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
    private static final String BUILDING_B = "ffffffff-ffff-ffff-ffff-ffffffffffff";
    private static final String UNIT_B = "11111111-2222-3333-4444-555555555555";
    private static final String OWNER_B = "11111111-4444-5555-6666-777777777777";
    private static final String CONTACT_B = "11111111-3333-4444-5555-666666666666";
    private static final String FINANCE_B = "bbbbbbbb-0000-0000-0000-000000000001";
    private static final String MANAGER_B = "bbbbbbbb-0000-0000-0000-000000000002";

    private static final String BILL_B = "11111111-9999-aaaa-bbbb-cccccccccccc";
    private static final String TASK_B = "cccccccc-1001-0000-0000-000000000001";
    private static final String PROMISE_B = "dddddddd-1001-0000-0000-000000000001";
    private static final String DISPUTE_B = "eeeeeeee-1001-0000-0000-000000000001";
    private static final String REMINDER_B = "ffffffff-1001-0000-0000-000000000001";
    private static final String MSG_B = "22222222-1001-0000-0000-000000000001";
    private static final String CONV_B = "11111111-1001-0000-0000-000000000001";
    private static final String WO_B = "33333333-1001-0000-0000-000000000001";

    private static final String FINANCE_PWD = "Finance@2026";
    private static final String OWNER_PWD = "Owner@2026";
    private static final Map<String, String> HASH_CACHE = new ConcurrentHashMap<>();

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
        registry.add("app.seed.tenant-id", () -> TENANT_A);
        registry.add("app.seed.community-id", () -> COMMUNITY_A);
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired ServiceAuthSigner serviceAuthSigner;
    @Autowired AgentRunRegistrationService agentRunRegistrationService;
    @Autowired com.propertyagent.server.collection.application.CollectionReminderBatchService reminderBatches;
    @MockitoBean MinioClient minioClient;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seed.execute("TRUNCATE TABLE collection_reminder_batch_item, collection_reminder_batch,"
                + " service_dispute, payment_promise, collection_reminder, collection_task,"
                + " payment_adjustment, payment_allocation, payment, bill_preview, bill, charge_standard,"
                + " approval_request,"
                + " agent_run, conversation_control_event, intent, message, conversation, idempotency_record,"
                + " property_owner_binding, owner_contact_unit, property_unit, building,"
                + " owner_account, owner_contact, role_assignment, internal_account,"
                + " spring_session_attributes, spring_session CASCADE");

        // ── Tenant B 基础设施 ──
        seed.update("DELETE FROM community WHERE tenant_id=?", uuid(TENANT_B));
        seed.update("DELETE FROM tenant WHERE id=?", uuid(TENANT_B));
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?)", uuid(TENANT_B), "租户B");
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                uuid(COMMUNITY_B), uuid(TENANT_B), "B小区", "ACTIVE");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                uuid(BUILDING_B), uuid(TENANT_B), uuid(COMMUNITY_B), "B栋", "BB01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                uuid(UNIT_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(BUILDING_B), "B-101", 80.00);
        insertOwner(OWNER_B, CONTACT_B, uuid(TENANT_B), uuid(COMMUNITY_B), "赵六", "13800000020");
        insertInternal(FINANCE_B, uuid(TENANT_B), uuid(COMMUNITY_B), "b-finance", "ROLE-003");
        insertInternal(MANAGER_B, uuid(TENANT_B), uuid(COMMUNITY_B), "b-manager", "ROLE-001");

        // Tenant B bill
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                + "period_start,period_end,due_date,status,confirmed_at,version)"
                + " VALUES(?,?,?,?,?,'PROPERTY_FEE',800.00,0.00,800.00,'2026-01-01'::date,'2026-01-31'::date,'2026-02-15'::date,'CONFIRMED_UNPAID',NOW(),0)",
                uuid(BILL_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(UNIT_B), "BILL-B-001");

        // Tenant B conversation + message
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,status,control_state,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,0,NOW(),NOW())",
                uuid(CONV_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(OWNER_B), "OPEN", "AGENT_ACTIVE");
        seed.update("INSERT INTO message(id,tenant_id,community_id,conversation_id,sender_type,sender_id,sender_name,channel,content,created_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,NOW())",
                uuid(MSG_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(CONV_B), "OWNER", uuid(OWNER_B), "赵六", "OWNER_WEB", "B消息");

        // Tenant B work order
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,category,description,"
                + "contact_phone,status,risk_level,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT(id) DO NOTHING",
                uuid(WO_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(UNIT_B), "WO-B-001", "维修", "B工单", "13800000020", "CLOSED", "NORMAL");

        // Tenant B collection_task
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                + "status,current_stage,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                uuid(TASK_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(BILL_B), uuid(UNIT_B), uuid(OWNER_B), "ACTIVE", 1);

        // Tenant B collection_reminder
        seed.update("INSERT INTO collection_reminder(id,tenant_id,community_id,collection_task_id,stage,template_id,content,status,channel,business_key,sent_at,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,NOW(),NOW(),NOW())",
                uuid(REMINDER_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(TASK_B), 1,
                "COL-DAY1-V1", "B提醒", "SENT", "OWNER_WEB", "col-reminder-b-001");

        // Tenant B payment_promise
        seed.update("INSERT INTO payment_promise(id,tenant_id,community_id,collection_task_id,bill_id,unit_id,owner_account_id,source_message_id,promised_date,amount,status,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                uuid(PROMISE_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(TASK_B), uuid(BILL_B), uuid(UNIT_B),
                uuid(OWNER_B), uuid(MSG_B), LocalDate.now().plusDays(7), 500.00, "RECORDED");

        // Tenant B service_dispute
        seed.update("INSERT INTO service_dispute(id,tenant_id,community_id,unit_id,owner_account_id,source_message_id,related_work_order_id,reason,status,paused_at,paused_by,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                uuid(DISPUTE_B), uuid(TENANT_B), uuid(COMMUNITY_B), uuid(UNIT_B), uuid(OWNER_B), uuid(MSG_B),
                uuid(WO_B), "B物业服务问题", "OPEN", java.sql.Timestamp.from(java.time.Instant.now()), "AGENT");

        // ── Tenant A 基础设施 ──
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)"
                + " ON CONFLICT(id) DO UPDATE SET name=?,status=?",
                uuid(COMMUNITY_A), uuid(TENANT_A), "A小区", "ACTIVE", "A小区", "ACTIVE");
        insertInternal(FINANCE_A, uuid(TENANT_A), uuid(COMMUNITY_A), "a-finance", "ROLE-003");
        insertInternal(MANAGER_A, uuid(TENANT_A), uuid(COMMUNITY_A), "a-manager", "ROLE-001");
        insertInternal(STAFF_A, uuid(TENANT_A), uuid(COMMUNITY_A), "a-staff", "ROLE-002");
        insertInternal(REPAIRER_A, uuid(TENANT_A), uuid(COMMUNITY_A), "a-repairer", "ROLE-004");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                uuid(BUILDING_A), uuid(TENANT_A), uuid(COMMUNITY_A), "A栋", "A01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                uuid(UNIT_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(BUILDING_A), "A-101", 100.00);
        insertOwner(OWNER_A, CONTACT_A, uuid(TENANT_A), uuid(COMMUNITY_A), "张三", "13800000001");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                UUID.randomUUID(), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A), uuid(OWNER_A), true, LocalDate.of(2026, 1, 1));

        // Tenant A bill
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                + "period_start,period_end,due_date,status,confirmed_at,version)"
                + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1000.00,0.00,1000.00,'2026-01-01'::date,'2026-01-31'::date,'2026-02-15'::date,'CONFIRMED_UNPAID',NOW(),0)",
                uuid(BILL_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A), "BILL-A-001");

        // Tenant A conversation + message
        seed.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,status,control_state,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,0,NOW(),NOW())",
                uuid(CONV_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(OWNER_A), uuid(UNIT_A),
                "OPEN", "AGENT_ACTIVE");
        seed.update("INSERT INTO message(id,tenant_id,community_id,conversation_id,sender_type,sender_id,sender_name,channel,content,created_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,NOW())",
                uuid(MSG_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(CONV_A), "OWNER", uuid(OWNER_A), "张三", "OWNER_WEB", "A消息");

        // Tenant A work order
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,category,description,"
                + "contact_phone,status,risk_level,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT(id) DO NOTHING",
                uuid(WO_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A), "WO-A-001", "维修", "A工单", "13800000001", "CLOSED", "NORMAL");

        // Tenant A collection_task
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                + "status,current_stage,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                uuid(TASK_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(BILL_A), uuid(UNIT_A), uuid(OWNER_A), "ACTIVE", 1);

        // Tenant A collection_reminder
        seed.update("INSERT INTO collection_reminder(id,tenant_id,community_id,collection_task_id,stage,template_id,content,status,channel,business_key,sent_at,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,NOW(),NOW(),NOW())",
                uuid(REMINDER_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(TASK_A), 1,
                "COL-DAY1-V1", "A提醒", "SENT", "OWNER_WEB", "col-reminder-a-001");

        // Tenant A payment_promise
        seed.update("INSERT INTO payment_promise(id,tenant_id,community_id,collection_task_id,bill_id,unit_id,owner_account_id,source_message_id,promised_date,amount,status,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,NOW(),NOW())",
                uuid(PROMISE_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(TASK_A), uuid(BILL_A), uuid(UNIT_A),
                uuid(OWNER_A), uuid(MSG_A), LocalDate.now().plusDays(7), 500.00, "RECORDED");

        // Tenant A service_dispute
        seed.update("INSERT INTO service_dispute(id,tenant_id,community_id,unit_id,owner_account_id,source_message_id,related_work_order_id,reason,status,paused_at,paused_by,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                uuid(DISPUTE_A), uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A), uuid(OWNER_A), uuid(MSG_A),
                uuid(WO_A), "A物业服务问题", "OPEN", java.sql.Timestamp.from(java.time.Instant.now()), "AGENT");
    }

    // =====================================================================
    //  1. 催缴任务跨 Tenant
    // =====================================================================

    @Test
    void collectionTask_crossTenant_returns404() throws Exception {
        Auth finance = loginInternal("a-finance");

        // GET Tenant B task → 404
        assertNotFound(authGet(finance, "/api/v1/collection-tasks/" + TASK_B), "getTask(B)");
        // GET 随机 ID → 404
        assertNotFound(authGet(finance, "/api/v1/collection-tasks/" + UUID.randomUUID()), "getTask(random)");

        // 响应逐字段一致
        assertBIdMatchesRandom(finance, "/api/v1/collection-tasks/" + TASK_B, "GET");

        // 列表不出现 Tenant B 任务
        JsonNode list = json(mockMvc.perform(get("/api/v1/collection-tasks")
                        .with(auth(finance))).andExpect(status().isOk()).andReturn());
        for (JsonNode item : list.get("items")) {
            assertFalse(TASK_B.equals(item.get("id").asText()),
                    "listTasks 不得返回 Tenant B 任务");
        }
    }

    @Test
    void collectionTask_newFiltersKeepTenantScopeAndRoles() throws Exception {
        UUID otherCommunity = UUID.randomUUID();
        UUID otherBuilding = UUID.randomUUID();
        UUID otherUnit = UUID.randomUUID();
        UUID otherContact = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        UUID otherBill = UUID.randomUUID();
        UUID otherTask = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                otherCommunity, uuid(TENANT_A), "同租户其他小区", "INACTIVE");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                otherBuilding, uuid(TENANT_A), otherCommunity, "隔离楼", "ISO");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                otherUnit, uuid(TENANT_A), otherCommunity, otherBuilding, "ISO-101", 60.00);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                otherContact, uuid(TENANT_A), otherCommunity, "隔离业主", "13800009998");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                        + " SELECT ?,?,?,?,'13800009998',password_hash,'ACTIVE',0 FROM owner_account WHERE id=?",
                otherOwner, uuid(TENANT_A), otherCommunity, otherContact, uuid(OWNER_A));
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100,0,100,'2026-01-01'::date,'2026-01-31'::date,"
                        + "'2026-02-15'::date,'CONFIRMED_UNPAID',NOW(),0)",
                otherBill, uuid(TENANT_A), otherCommunity, otherUnit, "BILL-OTHER-COMMUNITY");
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,"
                        + "status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',1,0,NOW(),NOW())",
                otherTask, uuid(TENANT_A), otherCommunity, otherBill, otherUnit, otherOwner);
        for (String role : List.of("a-manager", "a-finance")) {
            Auth actor = loginInternal(role);
            JsonNode own = json(mockMvc.perform(get("/api/v1/collection-tasks")
                            .param("unitId", UNIT_A).param("keyword", "BILL-A")
                            .with(auth(actor)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(1, own.get("total").asLong());
            assertEquals(TASK_A, own.get("items").get(0).get("id").asText());
            JsonNode foreign = json(mockMvc.perform(get("/api/v1/collection-tasks")
                            .param("unitId", UNIT_B).param("keyword", "BILL-B")
                            .with(auth(actor)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(0, foreign.get("total").asLong());
            assertEquals(0, foreign.get("items").size());
            JsonNode other = json(mockMvc.perform(get("/api/v1/collection-tasks")
                            .param("unitId", otherUnit.toString()).param("keyword", "BILL-OTHER-COMMUNITY")
                            .with(auth(actor)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals(0, other.get("total").asLong());
            assertEquals(0, other.get("items").size());
        }
        mockMvc.perform(get("/api/v1/collection-tasks").param("keyword", "BILL-A"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/collection-tasks").param("keyword", "BILL-A")
                        .with(auth(loginOwner("13800000001"))))
                .andExpect(status().isForbidden());
    }

    // =====================================================================
    //  2. 提醒记录跨 Tenant
    // =====================================================================

    @Test
    void collectionReminder_crossTenant_returns404() throws Exception {
        Auth finance = loginInternal("a-finance");

        // GET Tenant B task reminders → 404（task 不存在 → 404）
        assertNotFound(authGet(finance, "/api/v1/collection-tasks/" + TASK_B + "/reminders"), "getReminders(B)");
    }

    @Test
    void collectionReminderRecords_enforceDualDomainAndRoleGate() throws Exception {
        Auth finance = loginInternal("a-finance");
        String path = "/api/v1/collection-tasks/" + TASK_B + "/reminder-records";
        MockHttpServletResponse foreign = authGet(finance, path);
        MockHttpServletResponse random = authGet(finance,
                "/api/v1/collection-tasks/" + UUID.randomUUID() + "/reminder-records");
        assertEquals(404, foreign.getStatus());
        assertEquals(404, random.getStatus());
        JsonNode foreignBody = readJson(foreign);
        JsonNode randomBody = readJson(random);
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(foreignBody.get(field).asText(), randomBody.get(field).asText(),
                    "跨 Tenant 任务与随机不存在任务应返回一致 404");
        }

        Auth manager = loginInternal("a-manager");
        assertEquals(200, authGet(manager, "/api/v1/collection-tasks/" + TASK_A + "/reminder-records").getStatus());
        UUID otherCommunity = UUID.randomUUID();
        UUID otherBuilding = UUID.randomUUID();
        UUID otherUnit = UUID.randomUUID();
        UUID otherContact = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        UUID otherBill = UUID.randomUUID();
        UUID otherTask = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)", otherCommunity,
                uuid(TENANT_A), "同租户隔离社区", "INACTIVE");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                otherBuilding, uuid(TENANT_A), otherCommunity, "隔离楼", "ISO-R");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                otherUnit, uuid(TENANT_A), otherCommunity, otherBuilding, "ISO-R-101", 60.00);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                otherContact, uuid(TENANT_A), otherCommunity, "隔离业主", "13800009998");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                        + " SELECT ?,?,?,?,'13800009998',password_hash,'ACTIVE',0 FROM owner_account WHERE id=?",
                otherOwner, uuid(TENANT_A), otherCommunity, otherContact, uuid(OWNER_A));
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100,0,100,'2026-01-01','2026-01-31','2026-02-15','CONFIRMED_UNPAID',NOW(),0)",
                otherBill, uuid(TENANT_A), otherCommunity, otherUnit, "BILL-OTHER-REMINDER");
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',1,0,NOW(),NOW())",
                otherTask, uuid(TENANT_A), otherCommunity, otherBill, otherUnit, otherOwner);
        assertEquals(404, authGet(manager, "/api/v1/collection-tasks/" + otherTask + "/reminder-records").getStatus());

        for (String username : List.of("a-staff", "a-repairer")) {
            assertEquals(403, authGet(loginInternal(username), "/api/v1/collection-tasks/" + TASK_A + "/reminder-records").getStatus());
        }
        assertEquals(403, authGet(loginOwner("13800000001"), "/api/v1/collection-tasks/" + TASK_A + "/reminder-records").getStatus());
    }

    @Test
    void skipReminder_requiresFinanceRoleAndAuthenticatedCsrfSession() throws Exception {
        seed.update("UPDATE collection_reminder SET status='PENDING', sent_at=NULL WHERE id=?", uuid(REMINDER_A));
        String path = skipPath(TASK_A, REMINDER_A);
        MockHttpServletResponse success = skipPost(loginInternal("a-finance"), path, "安全测试");
        assertEquals(200, success.getStatus(), success.getContentAsString());
        assertEquals("SKIPPED", readJson(success).get("status").asText());

        for (String username : List.of("a-manager", "a-staff", "a-repairer")) {
            seed.update("UPDATE collection_reminder SET status='PENDING', skip_reason=NULL WHERE id=?", uuid(REMINDER_A));
            assertEquals(403, skipPost(loginInternal(username), path, "安全测试").getStatus(), username);
            assertEquals("PENDING", seed.queryForObject("SELECT status FROM collection_reminder WHERE id=?",
                    String.class, uuid(REMINDER_A)));
        }
        seed.update("UPDATE collection_reminder SET status='PENDING', skip_reason=NULL WHERE id=?", uuid(REMINDER_A));
        assertEquals(403, skipPost(loginOwner("13800000001"), path, "安全测试").getStatus());

        assertEquals(401, mockMvc.perform(post(path).cookie(new Cookie("XSRF-TOKEN", "anonymous-xsrf"))
                        .header("X-XSRF-TOKEN", "anonymous-xsrf").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"安全测试\"}"))
                .andReturn().getResponse().getStatus(), "匿名但带合法 CSRF 的请求必须 401");
        assertEquals(403, mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"安全测试\"}"))
                .andReturn().getResponse().getStatus(), "缺少 CSRF token 的 POST 必须 403");
        assertEquals("PENDING", seed.queryForObject("SELECT status FROM collection_reminder WHERE id=?",
                String.class, uuid(REMINDER_A)));
    }

    @Test
    void skipReminder_rejectsForeignTenantCommunityAndTaskWithoutMutation() throws Exception {
        Auth finance = loginInternal("a-finance");
        String ownPath = skipPath(TASK_A, REMINDER_A);
        UUID otherCommunity = UUID.randomUUID();
        UUID otherBuilding = UUID.randomUUID();
        UUID otherUnit = UUID.randomUUID();
        UUID otherContact = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();
        UUID otherBill = UUID.randomUUID();
        UUID otherTask = UUID.randomUUID();
        UUID otherReminder = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                otherCommunity, uuid(TENANT_A), "跳过隔离社区", "INACTIVE");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                otherBuilding, uuid(TENANT_A), otherCommunity, "隔离楼", "SKIP-ISO");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                otherUnit, uuid(TENANT_A), otherCommunity, otherBuilding, "SKIP-ISO-101", 60.00);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                otherContact, uuid(TENANT_A), otherCommunity, "隔离业主", "13800009997");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                        + " SELECT ?,?,?,?,'13800009997',password_hash,'ACTIVE',0 FROM owner_account WHERE id=?",
                otherOwner, uuid(TENANT_A), otherCommunity, otherContact, uuid(OWNER_A));
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100,0,100,'2026-01-01','2026-01-31','2026-02-15','CONFIRMED_UNPAID',NOW(),0)",
                otherBill, uuid(TENANT_A), otherCommunity, otherUnit, "BILL-SKIP-ISO");
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,owner_account_id,status,current_stage,version,created_at,updated_at)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',1,0,NOW(),NOW())",
                otherTask, uuid(TENANT_A), otherCommunity, otherBill, otherUnit, otherOwner);
        seed.update("INSERT INTO collection_reminder(id,tenant_id,community_id,collection_task_id,stage,template_id,content,status,channel,business_key,created_at,updated_at)"
                        + " VALUES(?,?,?,?,1,'COL-DAY1-V1','隔离提醒','PENDING','OWNER_WEB',?,NOW(),NOW())",
                otherReminder, uuid(TENANT_A), otherCommunity, otherTask, "skip-isolated-" + otherReminder);

        seed.update("UPDATE collection_reminder SET status='PENDING', sent_at=NULL WHERE id=?", uuid(REMINDER_A));
        long auditBefore = skippedAuditCount();
        MockHttpServletResponse tenantB = skipPost(finance, skipPath(TASK_B, REMINDER_B), "越租户");
        MockHttpServletResponse otherCommunityResponse = skipPost(finance,
                skipPath(otherTask.toString(), otherReminder.toString()), "跨社区");
        MockHttpServletResponse crossTask = skipPost(finance, skipPath(TASK_A, otherReminder.toString()), "跨任务");
        MockHttpServletResponse missing = skipPost(finance,
                skipPath(TASK_A, UUID.randomUUID().toString()), "不存在");
        for (MockHttpServletResponse response : List.of(tenantB, otherCommunityResponse, crossTask, missing)) {
            assertEquals(404, response.getStatus(), response.getContentAsString());
            JsonNode body = readJson(response);
            assertEquals("NOT_FOUND", body.get("code").asText());
            assertEquals("催缴提醒不存在", body.get("detail").asText());
        }
        assertEquals("SENT", seed.queryForObject("SELECT status FROM collection_reminder WHERE id=?",
                String.class, uuid(REMINDER_B)));
        assertEquals("PENDING", seed.queryForObject("SELECT status FROM collection_reminder WHERE id=?",
                String.class, otherReminder));
        assertEquals("PENDING", seed.queryForObject("SELECT status FROM collection_reminder WHERE id=?",
                String.class, uuid(REMINDER_A)));
        assertEquals(auditBefore, skippedAuditCount(), "拒绝的越权请求不得产生成功跳过审计");
    }

    @Test
    void skipReminder_applicationRoleRlsBlocksForeignReminderReadAndWrite() throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),
                "application_role", "app_placeholder_2026")) {
            connection.setAutoCommit(false);
            try (var context = connection.createStatement()) {
                context.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
                context.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");
            }
            try (var query = connection.prepareStatement("SELECT count(*) FROM collection_reminder WHERE id=?")) {
                query.setObject(1, uuid(REMINDER_B));
                try (var rs = query.executeQuery()) { assertTrue(rs.next()); assertEquals(0, rs.getInt(1)); }
            }
            try (var update = connection.prepareStatement("UPDATE collection_reminder SET status='SKIPPED', skip_reason='RLS test' WHERE id=?")) {
                update.setObject(1, uuid(REMINDER_B));
                assertEquals(0, update.executeUpdate());
            }
            connection.rollback();
        }
        assertEquals("SENT", seed.queryForObject("SELECT status FROM collection_reminder WHERE id=?",
                String.class, uuid(REMINDER_B)));
    }

    // =====================================================================
    //  27.c 人工新建催缴任务：角色与双域安全
    // =====================================================================

    @Test
    void createCollectionTask_requiresFinanceRoleAndCsrf() throws Exception {
        UUID bill = UUID.randomUUID();
        insertTenantABill(bill, "BILL-CREATE-A", "2026-04-01", "2026-04-30");
        String path = "/api/v1/collection-tasks";

        MockHttpServletResponse success = createPost(loginInternal("a-finance"), path,
                "{\"billId\":\"" + bill + "\"}", "sec-create-1");
        assertEquals(201, success.getStatus(), success.getContentAsString());
        JsonNode created = readJson(success);
        assertEquals("MANUAL", created.get("source").asText());
        // UNIT_A 种子存在未关闭争议 → 初始 PAUSED(DISPUTE)
        assertEquals("PAUSED", created.get("status").asText());
        assertEquals("DISPUTE", created.get("pausedReason").asText());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_task WHERE bill_id=?",
                Integer.class, bill));

        UUID rejectedBill = UUID.randomUUID();
        insertTenantABill(rejectedBill, "BILL-CREATE-REJ", "2026-05-01", "2026-05-31");
        String rejectedBody = "{\"billId\":\"" + rejectedBill + "\"}";
        for (String username : List.of("a-manager", "a-staff", "a-repairer")) {
            assertEquals(403, createPost(loginInternal(username), path, rejectedBody, "sec-reject-" + username).getStatus(), username);
        }
        assertEquals(403, createPost(loginOwner("13800000001"), path, rejectedBody, "sec-reject-owner").getStatus());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_task WHERE bill_id=?",
                Integer.class, rejectedBill));

        assertEquals(401, mockMvc.perform(post(path).cookie(new Cookie("XSRF-TOKEN", "anonymous-xsrf"))
                        .header("X-XSRF-TOKEN", "anonymous-xsrf").header("Idempotency-Key", "sec-anon")
                        .contentType(MediaType.APPLICATION_JSON).content(rejectedBody))
                .andReturn().getResponse().getStatus(), "匿名但带合法 CSRF 的请求必须 401");
        assertEquals(403, mockMvc.perform(post(path).header("Idempotency-Key", "sec-no-csrf")
                        .contentType(MediaType.APPLICATION_JSON).content(rejectedBody))
                .andReturn().getResponse().getStatus(), "缺少 CSRF token 的 POST 必须 403");
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_task WHERE bill_id=?",
                Integer.class, rejectedBill));
    }

    @Test
    void createCollectionTask_rejectsForeignTenantAndCommunityBill() throws Exception {
        Auth finance = loginInternal("a-finance");
        String path = "/api/v1/collection-tasks";
        long tasksBefore = seed.queryForObject("SELECT count(*) FROM collection_task", Long.class);

        MockHttpServletResponse foreignTenant = createPost(finance, path,
                "{\"billId\":\"" + BILL_B + "\"}", "sec-foreign-tenant");
        assertEquals(404, foreignTenant.getStatus(), foreignTenant.getContentAsString());
        assertEquals("NOT_FOUND", readJson(foreignTenant).get("code").asText());

        UUID otherCommunity = UUID.randomUUID();
        UUID otherBuilding = UUID.randomUUID();
        UUID otherUnit = UUID.randomUUID();
        UUID otherBill = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,?)",
                otherCommunity, uuid(TENANT_A), "创建隔离社区", "INACTIVE");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                otherBuilding, uuid(TENANT_A), otherCommunity, "创建隔离楼", "CREATE-ISO");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                otherUnit, uuid(TENANT_A), otherCommunity, otherBuilding, "CREATE-ISO-101", 55.00);
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',100,0,100,'2026-01-01','2026-01-31','2026-02-15','CONFIRMED_UNPAID',NOW(),0)",
                otherBill, uuid(TENANT_A), otherCommunity, otherUnit, "BILL-CREATE-ISO");
        MockHttpServletResponse otherCommunityResponse = createPost(finance, path,
                "{\"billId\":\"" + otherBill + "\"}", "sec-other-community");
        assertEquals(404, otherCommunityResponse.getStatus(), otherCommunityResponse.getContentAsString());
        assertEquals("NOT_FOUND", readJson(otherCommunityResponse).get("code").asText());

        assertEquals(tasksBefore, seed.queryForObject("SELECT count(*) FROM collection_task", Long.class),
                "越域创建不得产生催缴任务");
    }

    @Test
    void createCollectionTask_applicationRoleRlsBlocksForeignTaskReadAndInsert() throws Exception {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),
                "application_role", "app_placeholder_2026")) {
            connection.setAutoCommit(false);
            try (var context = connection.createStatement()) {
                context.execute("SELECT set_config('app.tenant_id', '" + TENANT_A + "', true)");
                context.execute("SELECT set_config('app.community_id', '" + COMMUNITY_A + "', true)");
            }
            try (var query = connection.prepareStatement("SELECT count(*) FROM collection_task WHERE id=?")) {
                query.setObject(1, uuid(TASK_B));
                try (var rs = query.executeQuery()) { assertTrue(rs.next()); assertEquals(0, rs.getInt(1)); }
            }
            try (var insert = connection.prepareStatement("INSERT INTO collection_task(id,tenant_id,community_id,"
                    + "bill_id,unit_id,owner_account_id,status,current_stage,source,version,created_at,updated_at)"
                    + " VALUES(?,?,?,?,?,?,'ACTIVE',0,'MANUAL',0,NOW(),NOW())")) {
                insert.setObject(1, UUID.randomUUID());
                insert.setObject(2, uuid(TENANT_B));
                insert.setObject(3, uuid(COMMUNITY_B));
                insert.setObject(4, uuid(BILL_B));
                insert.setObject(5, uuid(UNIT_B));
                insert.setObject(6, uuid(OWNER_B));
                assertThrows(java.sql.SQLException.class, insert::executeUpdate,
                        "RLS 必须阻止为他域写入催缴任务");
            }
            connection.rollback();
        }
    }

    private MockHttpServletResponse createPost(Auth auth, String path, String body, String idempotencyKey) throws Exception {
        return mockMvc.perform(post(path).with(auth(auth)).header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private void insertTenantABill(UUID billId, String no, String periodStart, String periodEnd) {
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,paid_amount,unpaid_amount,"
                        + "period_start,period_end,due_date,status,confirmed_at,version)"
                        + " VALUES(?,?,?,?,?,'PROPERTY_FEE',600.00,0.00,600.00,?::date,?::date,'2026-02-15'::date,'CONFIRMED_UNPAID',NOW(),0)",
                billId, uuid(TENANT_A), uuid(COMMUNITY_A), uuid(UNIT_A), no, periodStart, periodEnd);
    }

    private String skipPath(String taskId, String reminderId) {
        return "/api/v1/collection-tasks/" + taskId + "/reminders/" + reminderId + "/skip";
    }

    private MockHttpServletResponse skipPost(Auth auth, String path, String reason) throws Exception {
        return mockMvc.perform(post(path).with(auth(auth)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("reason", reason))))
                .andReturn().getResponse();
    }

    private long skippedAuditCount() {
        return seed.queryForObject("SELECT count(*) FROM audit_event WHERE action='COLLECTION_REMINDER_SKIPPED'",
                Long.class);
    }

    // =====================================================================
    //  3. 缴费承诺跨 Tenant
    // =====================================================================

    @Test
    void paymentPromise_crossTenant_returnsEmptyOr404() throws Exception {
        Auth finance = loginInternal("a-finance");

        // 管理端列表不出现 Tenant B 承诺
        JsonNode list = json(mockMvc.perform(get("/api/v1/payment-promises")
                        .with(auth(finance))).andExpect(status().isOk()).andReturn());
        for (JsonNode item : list.get("items")) {
            assertFalse(PROMISE_B.equals(item.get("id").asText()),
                    "listPromises 不得返回 Tenant B 承诺");
        }

        // 业主端：Tenant A owner 不含 Tenant B 承诺
        Auth ownerA = loginOwner("13800000001");
        JsonNode ownerList = json(mockMvc.perform(get("/api/v1/owner/payment-promises")
                        .with(auth(ownerA))).andExpect(status().isOk()).andReturn());
        for (JsonNode item : ownerList.get("items")) {
            assertFalse(PROMISE_B.equals(item.get("id").asText()),
                    "listOwnerPromises 不得返回 Tenant B 承诺");
        }
    }

    // =====================================================================
    //  4. 服务争议跨 Tenant
    // =====================================================================

    @Test
    void serviceDispute_crossTenant_returns404() throws Exception {
        Auth finance = loginInternal("a-finance");

        // GET Tenant B dispute → 404
        assertNotFound(authGet(finance, "/api/v1/service-disputes/" + DISPUTE_B), "getDispute(B)");
        assertBIdMatchesRandom(finance, "/api/v1/service-disputes/" + DISPUTE_B, "GET");

        // 列表不出现 Tenant B 争议
        JsonNode list = json(mockMvc.perform(get("/api/v1/service-disputes")
                        .with(auth(finance))).andExpect(status().isOk()).andReturn());
        for (JsonNode item : list.get("items")) {
            assertFalse(DISPUTE_B.equals(item.get("id").asText()),
                    "listDisputes 不得返回 Tenant B 争议");
        }
    }

    // =====================================================================
    //  5. 业主端跨 Tenant
    // =====================================================================

    @Test
    void ownerEndpoints_crossTenant_returnsEmpty() throws Exception {
        Auth ownerA = loginOwner("13800000001");

        // 业主承诺列表不含 Tenant B
        JsonNode ownerPromises = json(mockMvc.perform(get("/api/v1/owner/payment-promises")
                        .with(auth(ownerA))).andExpect(status().isOk()).andReturn());
        for (JsonNode item : ownerPromises.get("items")) {
            assertFalse(PROMISE_B.equals(item.get("id").asText()),
                    "业主承诺不得含 Tenant B");
        }
    }

    // =====================================================================
    //  6. 对象型 404 响应一致性
    // =====================================================================

    @Test
    void objectResponses_tenantBIdMatchesRandomId() throws Exception {
        Auth finance = loginInternal("a-finance");

        // collection_task GET
        assertBIdMatchesRandom(finance, "/api/v1/collection-tasks/" + TASK_B, "GET");
        // service_dispute GET
        assertBIdMatchesRandom(finance, "/api/v1/service-disputes/" + DISPUTE_B, "GET");
    }

    // =====================================================================
    //  7. 安全日志连续请求不串线
    // =====================================================================

    @Test
    void crossTenant_consecutiveRequests_doNotLeakData() throws Exception {
        Auth finance = loginInternal("a-finance");

        // 请求 1: GET Tenant B task → 404
        assertNotFound(authGet(finance, "/api/v1/collection-tasks/" + TASK_B), "getTask(B)");
        // 请求 2: GET Tenant B dispute → 404
        assertNotFound(authGet(finance, "/api/v1/service-disputes/" + DISPUTE_B), "getDispute(B)");

        // 再次请求确认一致性
        assertNotFound(authGet(finance, "/api/v1/collection-tasks/" + TASK_B), "getTask(B) repeat");
        assertNotFound(authGet(finance, "/api/v1/service-disputes/" + DISPUTE_B), "getDispute(B) repeat");
    }

    // =====================================================================
    //  8. Agent Tool 跨 Tenant（新增：record-payment-promise）
    // =====================================================================

    /**
     * Tenant A 的 COLLECTION Agent Run 调用 record-payment-promise 操作 Tenant B 的账单 → 404。
     */
    @Test
    void agentTool_recordPromise_crossTenant_returns404() throws Exception {
        // 注册 Tenant A 的 COLLECTION Agent Run
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                uuid(TENANT_A), uuid(COMMUNITY_A), AgentRun.TYPE_COLLECTION,
                "agent-run-v1", Map.of(
                        "conversationId", CONV_A,
                        "messageId", MSG_A),
                "security-test-promise-" + UUID.randomUUID(), "sec-corr-" + UUID.randomUUID());

        // 用 Tenant B 的账单 ID
        String body = String.format(
                "{\"conversationId\":\"%s\",\"messageId\":\"%s\",\"unitId\":\"%s\","
                        + "\"billId\":\"%s\",\"promisedDate\":\"%s\",\"amount\":100.00}",
                CONV_A, MSG_A, UNIT_B, BILL_B, LocalDate.now().plusDays(10));

        MvcResult result = signedPost("/internal/agent-tools/record-payment-promise", body,
                run.getAgentRunId(), "sec-promise-" + UUID.randomUUID());

        // Tenant A 的 Agent 尝试操作 Tenant B 的账单 → 404（账单不属于 Tenant A）
        assertEquals(404, result.getResponse().getStatus(),
                "跨 Tenant record-payment-promise 应返回 404: " + result.getResponse().getContentAsString());
    }

    /**
     * Tenant A 的 COLLECTION Agent Run 调用 pause-collection-dispute 操作 Tenant B 的 UNIT → 404。
     */
    @Test
    void agentTool_pauseDispute_crossTenant_returns404() throws Exception {
        // 注册 Tenant A 的 COLLECTION Agent Run
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                uuid(TENANT_A), uuid(COMMUNITY_A), AgentRun.TYPE_COLLECTION,
                "agent-run-v1", Map.of("test", true),
                "security-test-dispute-" + UUID.randomUUID(), "sec-corr-" + UUID.randomUUID());

        // 用 Tenant B 的 UNIT ID
        String body = String.format(
                "{\"unitId\":\"%s\",\"reason\":\"跨 Tenant 测试\",\"sourceMessageId\":\"%s\"}",
                UNIT_B, MSG_A);

        MvcResult result = signedPost("/internal/agent-tools/pause-collection-dispute", body,
                run.getAgentRunId(), "sec-dispute-" + UUID.randomUUID());

        // UNIT_B 不属于 Tenant A → 404
        assertEquals(404, result.getResponse().getStatus(),
                "跨 Tenant pause-collection-dispute 应返回 404: " + result.getResponse().getContentAsString());
    }

    /**
     * Tenant A 的 COLLECTION Agent Run 调用 suggest-collection-recovery 操作 Tenant B 的争议 → 404。
     */
    @Test
    void agentTool_suggestRecovery_crossTenant_returns404() throws Exception {
        AgentRun run = agentRunRegistrationService.registerAgentRun(
                uuid(TENANT_A), uuid(COMMUNITY_A), AgentRun.TYPE_COLLECTION,
                "agent-run-v1", Map.of("test", true),
                "security-test-recovery-" + UUID.randomUUID(), "sec-corr-" + UUID.randomUUID());

        String body = String.format(
                "{\"disputeId\":\"%s\",\"comment\":\"跨 Tenant 恢复建议\"}",
                DISPUTE_B);

        MvcResult result = signedPost("/internal/agent-tools/suggest-collection-recovery", body,
                run.getAgentRunId(), "sec-recovery-" + UUID.randomUUID());

        assertEquals(404, result.getResponse().getStatus(),
                "跨 Tenant suggest-collection-recovery 应返回 404: " + result.getResponse().getContentAsString());
    }

    @Test
    void batchReminderRequiresFinanceForAllHttpEntrypoints() throws Exception {
        String path = "/api/v1/collection-reminder-batches";
        assertEquals(401, mockMvc.perform(get(path)).andReturn().getResponse().getStatus());
        for (String username : List.of("a-manager", "a-staff", "a-repairer")) {
            Auth account = loginInternal(username);
            assertEquals(403, authGet(account, path).getStatus(), username);
            assertEquals(403, authGet(account, path + "/" + UUID.randomUUID()).getStatus(), username);
            assertEquals(403, mockMvc.perform(post(path).with(auth(account))
                    .header("Idempotency-Key", "role-" + UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON).content("{\"taskIds\":[\"" + TASK_A + "\"]}"))
                    .andReturn().getResponse().getStatus(), username);
            assertEquals(403, mockMvc.perform(post(path + "/" + UUID.randomUUID() + "/retry")
                    .with(auth(account)).header("Idempotency-Key", "retry-role-" + UUID.randomUUID()))
                    .andReturn().getResponse().getStatus(), username);
        }
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder_batch", Integer.class));
    }

    @Test
    void batchReminderUnknownOrCrossDomainSelectionIsAtomicAndReplayIsCanonical() throws Exception {
        Auth finance = loginInternal("a-finance");
        String path = "/api/v1/collection-reminder-batches";
        for (String invalid : List.of(TASK_B, UUID.randomUUID().toString())) {
            assertEquals(404, mockMvc.perform(post(path).with(auth(finance))
                    .header("Idempotency-Key", "missing-" + UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"taskIds\":[\"" + TASK_A + "\",\"" + invalid + "\"]}"))
                    .andReturn().getResponse().getStatus());
        }
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder_batch", Integer.class));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder_batch_item", Integer.class));
        String key = "canonical-" + UUID.randomUUID();
        MvcResult first = mockMvc.perform(post(path).with(auth(finance)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"taskIds\":[\"" + TASK_A + "\",\"" + TASK_A + "\"]}"))
                .andReturn();
        assertEquals(202, first.getResponse().getStatus(), first.getResponse().getContentAsString());
        assertEquals(1, json(first).path("counts").path("total").asInt());
        MvcResult replay = mockMvc.perform(post(path).with(auth(finance)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"taskIds\":[\"" + TASK_A + "\"]}"))
                .andReturn();
        assertEquals(202, replay.getResponse().getStatus());
        assertEquals(json(first).path("id").asText(), json(replay).path("id").asText());
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder_batch", Integer.class));
        assertEquals(409, mockMvc.perform(post(path).with(auth(finance)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"taskIds\":[\"" + TASK_B + "\"]}"))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void batchReminderBatchReadAndRetryHideOtherTenantAndCommunity() throws Exception {
        Auth financeA = loginInternal("a-finance");
        String path = "/api/v1/collection-reminder-batches";
        MvcResult created = mockMvc.perform(post(path).with(auth(financeA))
                .header("Idempotency-Key", "scope-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON).content("{\"taskIds\":[\"" + TASK_A + "\"]}"))
                .andReturn();
        assertEquals(202, created.getResponse().getStatus());
        String batchId = json(created).path("id").asText();
        UUID communityC = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'DISABLED')",
                communityC, uuid(TENANT_A), "27d同租户隔离社区");
        UUID actorC = UUID.randomUUID();
        insertInternal(actorC.toString(), uuid(TENANT_A), communityC, "c-finance", "ROLE-003");
        // V1登录固定种子双域；用测试认证注入其他可信上下文，验证HTTP后的真实RLS与业务隔离。
        for (var context : List.of(new com.propertyagent.server.shared.TenantContext(
                uuid(TENANT_B), uuid(COMMUNITY_B), uuid(FINANCE_B)),
                new com.propertyagent.server.shared.TenantContext(uuid(TENANT_A), communityC, actorC))) {
            RequestPostProcessor other = scopedFinance(context);
            assertNotFound(mockMvc.perform(get(path + "/" + batchId).with(other)).andReturn().getResponse(), "跨域批次");
            assertEquals(0, readJson(mockMvc.perform(get(path).with(other)).andReturn().getResponse()).size(),
                    "跨域最近列表不暴露批次");
            assertEquals(404, mockMvc.perform(post(path + "/" + batchId + "/retry").with(other)
                    .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                    .header("Idempotency-Key", "scope-retry-" + UUID.randomUUID()))
                    .andReturn().getResponse().getStatus());
            assertEquals(404, mockMvc.perform(post(path).with(other)
                    .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                    .header("Idempotency-Key", "scope-submit-" + UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON).content("{\"taskIds\":[\"" + TASK_A + "\"]}"))
                    .andReturn().getResponse().getStatus());
        }
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM collection_reminder_batch", Integer.class));
    }

    @Test
    void batchReminderServiceRejectsManagerEvenWithoutHttpSecurity() {
        var authentication = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "manager", null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE-001")));
        authentication.setDetails(new com.propertyagent.server.shared.TenantContext(
                uuid(TENANT_A), uuid(COMMUNITY_A), uuid(MANAGER_A)));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            var request = new com.propertyagent.server.collection.dto.CollectionReminderBatchDtos.SubmitRequest(List.of(uuid(TASK_A)));
            var failure = org.junit.jupiter.api.Assertions.assertThrows(com.propertyagent.server.shared.BusinessException.class,
                    () -> reminderBatches.submit(request, "service-role-" + UUID.randomUUID()));
            assertEquals("FORBIDDEN", failure.getCode());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void batchReminderValidatesInputBoundsAndKeysBeforeAnyAcceptance() throws Exception {
        Auth finance = loginInternal("a-finance");
        String path = "/api/v1/collection-reminder-batches";
        String hundredOne = java.util.Collections.nCopies(101, "\"" + TASK_A + "\"").stream()
                .collect(java.util.stream.Collectors.joining(","));
        for (String body : List.of("{\"taskIds\":[]}", "{\"taskIds\":[null]}",
                "{\"taskIds\":[\"invalid-uuid\"]}", "{\"taskIds\":[" + hundredOne + "]}")) {
            assertEquals(400, mockMvc.perform(post(path).with(auth(finance))
                    .header("Idempotency-Key", "input-" + UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus());
        }
        String valid = "{\"taskIds\":[\"" + TASK_A + "\"]}";
        for (String key : List.of(" ", "x".repeat(65))) {
            assertEquals(400, mockMvc.perform(post(path).with(auth(finance)).header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON).content(valid)).andReturn().getResponse().getStatus());
        }
        assertEquals(400, mockMvc.perform(post(path).with(auth(finance))
                .contentType(MediaType.APPLICATION_JSON).content(valid)).andReturn().getResponse().getStatus());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM collection_reminder_batch", Integer.class));
        String hundred = java.util.Collections.nCopies(100, "\"" + TASK_A + "\"").stream()
                .collect(java.util.stream.Collectors.joining(","));
        MvcResult accepted = mockMvc.perform(post(path).with(auth(finance))
                .header("Idempotency-Key", "boundary-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON).content("{\"taskIds\":[" + hundred + "]}"))
                .andReturn();
        assertEquals(202, accepted.getResponse().getStatus());
        assertEquals(1, json(accepted).path("counts").path("total").asInt(), "100个重复ID仍只登记一个对象");
    }

    // =====================================================================
    //  辅助方法
    // =====================================================================

    private RequestPostProcessor scopedFinance(com.propertyagent.server.shared.TenantContext context) {
        var authentication = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "scoped-test-finance", null,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE-003")));
        authentication.setDetails(context);
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication(authentication);
    }

    private void assertNotFound(MockHttpServletResponse response, String label) throws Exception {
        assertEquals(404, response.getStatus(), label + " 必须 404 NOT_FOUND");
        JsonNode body = readJson(response);
        assertEquals("NOT_FOUND", body.get("code").asText());
        assertEquals("urn:problem:not_found", body.get("type").asText());
    }

    private void assertBIdMatchesRandom(Auth auth, String path, String method) throws Exception {
        MockHttpServletResponse bResp = doRequest(auth, path, method);
        MockHttpServletResponse randomResp = doRequest(auth,
                path.replace(path.substring(path.lastIndexOf('/') + 1), UUID.randomUUID().toString()), method);
        JsonNode bBody = readJson(bResp);
        JsonNode randomBody = readJson(randomResp);
        for (String field : List.of("status", "code", "type", "detail")) {
            assertEquals(bBody.get(field).asText(), randomBody.get(field).asText(),
                    "Tenant B ID 与随机不存在 ID 响应必须逐字段一致：" + field);
        }
    }

    private MockHttpServletResponse doRequest(Auth auth, String path, String method) throws Exception {
        return switch (method) {
            case "GET" -> mockMvc.perform(get(path).with(auth(auth))).andReturn().getResponse();
            case "POST" -> mockMvc.perform(post(path).with(auth(auth))
                    .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
            default -> mockMvc.perform(get(path).with(auth(auth))).andReturn().getResponse();
        };
    }

    private void insertInternal(String id, UUID tenantId, UUID communityId, String username, String role) {
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                uuid(id), tenantId, communityId, username, username, hash(FINANCE_PWD), "ACTIVE");
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)",
                UUID.randomUUID(), uuid(id), tenantId, role);
    }

    private void insertOwner(String ownerId, String contactId, UUID tenantId, UUID communityId, String name, String phone) {
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                uuid(contactId), tenantId, communityId, name, phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                uuid(ownerId), tenantId, communityId, uuid(contactId), phone, hash(OWNER_PWD), "ACTIVE");
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    private record Auth(String session, String xsrf) {}

    private Auth loginInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + FINANCE_PWD + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "登录必须成功: " + username);
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session); assertNotNull(xsrf);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private Auth loginOwner(String phone) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\",\"password\":\"" + OWNER_PWD + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(), "业主登录必须成功: " + phone);
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session); assertNotNull(xsrf);
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private RequestPostProcessor auth(Auth auth) {
        return request -> {
            request.setCookies(new Cookie("SESSION", auth.session()), new Cookie("XSRF-TOKEN", auth.xsrf()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrf());
            return request;
        };
    }

    private MockHttpServletResponse authGet(Auth auth, String path) throws Exception {
        return mockMvc.perform(get(path).with(auth(auth))).andReturn().getResponse();
    }

    private MvcResult signedPost(String path, String body, UUID runId, String idempotencyKey) throws Exception {
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = serviceAuthSigner.sign("POST", path, bodyBytes);
        var builder = post(path)
                .header("X-Agent-Run-Id", runId.toString())
                .header("X-Service-Id", headers.get("X-Service-Id"))
                .header("X-Timestamp", headers.get("X-Timestamp"))
                .header("X-Nonce", headers.get("X-Nonce"))
                .header("X-Body-Hash", headers.get("X-Body-Hash"))
                .header("Authorization", headers.get("Authorization"))
                .contentType("application/json")
                .content(bodyBytes);
        if (idempotencyKey != null) {
            builder = builder.header("Idempotency-Key", idempotencyKey);
        }
        return mockMvc.perform(builder).andReturn();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode readJson(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private static UUID uuid(String s) {
        return UUID.fromString(s);
    }
}
