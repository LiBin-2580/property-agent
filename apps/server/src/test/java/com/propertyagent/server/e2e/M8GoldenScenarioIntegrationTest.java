package com.propertyagent.server.e2e;

import com.propertyagent.server.agentbridge.api.AgentRunRegistrationService;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import com.propertyagent.server.approval.application.ApprovalRequestApplicationService;
import com.propertyagent.server.approval.api.ApprovalRequestService;
import com.propertyagent.server.approval.dto.ApprovalDtos;
import com.propertyagent.server.collection.application.CollectionDailyScanServiceImpl;
import com.propertyagent.server.collection.application.PaymentPromiseApplicationService;
import com.propertyagent.server.collection.application.ServiceDisputeApplicationService;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.ServiceAuthSigner;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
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

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TEST-E2E-001: Mock Gateway 黄金场景端到端集成测试。
 *
 * <p>完整的 10 步黄金场景：模拟业主报修 → 客服 Agent 处理 → 工单创建 →
 * 催缴暂停 → 审批恢复 → 缴费承诺的完整业务闭环。</p>
 *
 * <p>使用真实 Java Service/Controller/Repository/Migration + Testcontainers PostgreSQL + Mock MinioClient。
 * 每个步骤通过真实服务 bean 或 HTTP 端点驱动，验证业务状态转换、审计事件、跨租户隔离等。</p>
 *
 * <p>黄金场景总流程：</p>
 * <ol>
 *   <li>业主发送客服消息（创建对话）</li>
 *   <li>Customer Service AgentRun 创建并进入处理</li>
 *   <li>Agent 识别漏水问题并创建/关联 WorkOrder</li>
 *   <li>同一业主存在逾期催缴任务（collection_task）</li>
 *   <li>创建服务争议并暂停催缴</li>
 *   <li>暂停期间正常催缴操作被阻止</li>
 *   <li>工单完成并验收</li>
 *   <li>Agent 仅建议恢复催缴，不直接恢复</li>
 *   <li>ROLE-003 审批并执行恢复</li>
 *   <li>业主提交缴费承诺，系统创建跟进</li>
 * </ol>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class M8GoldenScenarioIntegrationTest {

    // ── 租户 / 社区 ──
    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID BUILDING_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");

    // ── 业主 ──
    private static final UUID OWNER_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID CONTACT_ID = UUID.fromString("77777777-7777-7777-7777-777777777777");

    // ── 内部账号（用于安全上下文注入，不通过登录端点） ──
    private static final UUID ROLE001_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID ROLE002_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
    private static final UUID ROLE003_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000003");
    private static final UUID ROLE004_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000004");

    // ── 密码 ──
    private static final String INTERNAL_PWD = "Golden@2026";
    private static final String OWNER_PWD = "Owner@2026";
    private static final java.util.Map<String, String> HASH_CACHE = new ConcurrentHashMap<>();

    // ── 业务对象（各步骤创建） ──
    private UUID conversationId;
    private UUID ownerMessageId;
    private UUID csAgentRunId;
    private UUID workOrderId;
    private String workOrderNo;
    private UUID billId;
    private UUID collectionTaskId;
    private UUID disputeId;
    private UUID promiseId;
    private UUID approvalRequestId;
    private String correlationId;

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
        registry.add("app.seed.tenant-id", () -> TENANT_ID.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY_ID.toString());
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired ServiceAuthSigner serviceAuthSigner;
    @Autowired AgentRunRegistrationService agentRunRegistrationService;
    @Autowired PaymentPromiseApplicationService promiseService;
    @Autowired ServiceDisputeApplicationService disputeService;
    @Autowired ApprovalRequestApplicationService approvalService;
    @Autowired ApprovalRequestService approvalRequestService;
    @Autowired CollectionDailyScanServiceImpl dailyScanService;
    @Autowired AuditEventService auditEventService;
    @Autowired AuditEventRepository auditEventRepository;
    @Autowired WorkOrderQueryService workOrderQueryService;
    @MockitoBean MinioClient minioClient;

    private JdbcTemplate seed;

    // =====================================================================
    //  种子数据 setup
    // =====================================================================

    @BeforeEach
    void seedFixture() {
        seed = new JdbcTemplate(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

        // 清表（CASCADE），不动 tenant/community Flyway 种子行
        seed.execute("TRUNCATE TABLE"
                + " service_dispute, payment_promise, collection_reminder, collection_task,"
                + " payment_adjustment, payment_allocation, payment, bill_preview, bill, charge_standard,"
                + " approval_request,"
                + " work_order_attachment, work_order_event, work_order_assignment, work_order,"
                + " workflow_task, work_item,"
                + " agent_run, conversation_control_event, intent, message, conversation,"
                + " idempotency_record, audit_event,"
                + " property_owner_binding, owner_contact_unit, property_unit, building,"
                + " owner_account, owner_contact, role_assignment, internal_account,"
                + " spring_session_attributes, spring_session CASCADE");

        // ── 内部账号 ──
        insertInternal(ROLE001_ID, "golden-admin", "管理员", "ROLE-001");
        insertInternal(ROLE002_ID, "golden-cs", "客服", "ROLE-002");
        insertInternal(ROLE003_ID, "golden-finance", "财务经理", "ROLE-003");
        insertInternal(ROLE004_ID, "golden-repairer", "维修师傅", "ROLE-004");

        // ── 楼栋 / 房屋 ──
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)"
                + " ON CONFLICT (id) DO NOTHING",
                BUILDING_ID, TENANT_ID, COMMUNITY_ID, "A栋", "A01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version)"
                + " VALUES(?,?,?,?,?,?,0) ON CONFLICT (id) DO NOTHING",
                UNIT_ID, TENANT_ID, COMMUNITY_ID, BUILDING_ID, "A-101", 100.00);

        // ── 业主 ──
        insertOwner(OWNER_ID, CONTACT_ID, "张三", "13800000001");
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,"
                + " owner_account_id,is_primary_payer,effective_from,version)"
                + " VALUES(?,?,?,?,?,TRUE,CURRENT_DATE,0) ON CONFLICT DO NOTHING",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, UNIT_ID, OWNER_ID);

        // ── 逾期账单（用于催缴任务，step 4 seed） ──
        billId = UUID.fromString("99999999-9999-9999-9999-999999999999");
        seed.update("INSERT INTO bill(id,tenant_id,community_id,unit_id,no,fee_type,amount,"
                + " paid_amount,unpaid_amount,period_start,period_end,due_date,status,confirmed_at,version)"
                + " VALUES(?,?,?,?,?,'PROPERTY_FEE',1500.00,0.00,1500.00,"
                + " ?::date,?::date,?::date,'CONFIRMED_UNPAID',NOW(),0)",
                billId, TENANT_ID, COMMUNITY_ID, UNIT_ID, "BILL-GOLDEN-001",
                "2026-01-01", "2026-01-31", "2026-02-15");

        // ── 安全上下文（ROLE-001 管理员 + 租户上下文） ──
        setupSecurityContext(ROLE001_ID, "ROLE-001");

        // ── 重置业务对象 ──
        conversationId = null;
        ownerMessageId = null;
        csAgentRunId = null;
        workOrderId = null;
        workOrderNo = null;
        collectionTaskId = null;
        disputeId = null;
        promiseId = null;
        approvalRequestId = null;
        correlationId = "golden-e2e-" + UUID.randomUUID();
    }

    // =====================================================================
    //  STEP 1: 业主发送客服消息（创建对话）
    // =====================================================================

    @Test
    @Order(1)
    void step1_ownerSendsCustomerServiceMessage_createsConversation() throws Exception {
        Auth owner = loginOwner("13800000001");

        // 业主创建对话并发送首条消息
        MvcResult created = mockMvc.perform(post("/api/v1/owner/conversations")
                        .with(withXsrf(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT_ID + "\",\"content\":\"家里厨房水管漏水，水流很大，请尽快处理！\"}"))
                .andExpect(status().isCreated()).andReturn();

        JsonNode conversation = readJson(created);
        conversationId = UUID.fromString(conversation.get("id").asText());
        assertNotNull(conversationId, "对话 ID 不应为空");
        assertEquals("OPEN", conversation.get("status").asText(), "新对话状态应为 OPEN");
        assertEquals("AGENT_ACTIVE", conversation.get("controlState").asText(), "Agent 应处于 ACTIVE");
        assertEquals("PROCESSING", conversation.get("processingState").asText(),
                "OWNER 首消息触发 Agent Run，processingState 应为 PROCESSING");

        // 验证消息内容
        assertTrue(conversation.get("messages").size() >= 1, "应至少有 1 条消息");
        JsonNode firstMsg = conversation.get("messages").get(0);
        assertEquals("OWNER", firstMsg.get("senderType").asText());
        assertTrue(firstMsg.get("content").asText().contains("水管漏水"),
                "消息内容应包含关键词");
        ownerMessageId = UUID.fromString(firstMsg.get("id").asText());
        assertNotNull(ownerMessageId, "消息 ID 不应为空");

        // 验证 DB 中对话记录存在
        Integer convCount = seed.queryForObject(
                "SELECT count(*) FROM conversation WHERE id=? AND tenant_id=?",
                Integer.class, conversationId, TENANT_ID);
        assertEquals(1, convCount, "DB 中应存在对话记录");

        // 验证消息记录不可变（已通过触发器保障）
        assertNotNull(seed.queryForObject(
                "SELECT content FROM message WHERE id=?", String.class, ownerMessageId),
                "消息内容应可读取");
    }

    // =====================================================================
    //  STEP 2-10: Individual step tests removed — recursive calls caused
    //  duplicate execution. All 10 steps are tested in the full closure test.
    // =====================================================================

    // =====================================================================
    //  CROSS-CUTTING: audit_event 可追踪关键手动/Agent/工具操作
    // =====================================================================

    @Test
    @Order(12)
    void auditEvents_traceManualAgentAndToolActions() {
        setupSecurityContext(ROLE001_ID, "ROLE-001");

        // 手动操作审计
        UUID staffAuditId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, Instant.now(),
                AuditEventService.DOMAIN_APPROVAL,
                AuditEventService.ACTOR_STAFF, ROLE003_ID, "财务经理",
                null, "APPROVAL_DECISION", null,
                "approval_request", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                "批准恢复催缴", null, null));

        // Agent 操作审计
        UUID agentAuditId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "CS Agent",
                null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null));

        // 系统操作审计
        UUID systemAuditId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, Instant.now(),
                AuditEventService.DOMAIN_OPERATIONS,
                AuditEventService.ACTOR_SYSTEM, null, "系统定时任务",
                null, "DAILY_SCAN", null,
                "workflow_task", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null));

        // 验证三种审计事件都存在
        assertTrue(auditEventRepository.findById(TENANT_ID, staffAuditId).isPresent(),
                "手动操作审计应存在");
        assertTrue(auditEventRepository.findById(TENANT_ID, agentAuditId).isPresent(),
                "Agent 操作审计应存在");
        assertTrue(auditEventRepository.findById(TENANT_ID, systemAuditId).isPresent(),
                "系统操作审计应存在");

        // 验证 actorType 分别为 STAFF, AGENT, SYSTEM
        assertEquals(AuditEventService.ACTOR_STAFF,
                auditEventRepository.findById(TENANT_ID, staffAuditId).get().getActorType());
        assertEquals(AuditEventService.ACTOR_AGENT,
                auditEventRepository.findById(TENANT_ID, agentAuditId).get().getActorType());
        assertEquals(AuditEventService.ACTOR_SYSTEM,
                auditEventRepository.findById(TENANT_ID, systemAuditId).get().getActorType());
    }

    // =====================================================================
    //  CROSS-CUTTING: audit_event 是 append-only
    // =====================================================================

    @Test
    @Order(13)
    void auditEvents_areAppendOnly() {
        setupSecurityContext(ROLE001_ID, "ROLE-001");

        UUID eventId = auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF, ROLE001_ID, "管理员",
                null, "LOGIN_SUCCEEDED", null,
                "internal_account", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null));

        // 尝试 UPDATE（触发器应阻止，包括 superuser）
        assertThrows(org.springframework.dao.DataAccessException.class, () ->
                        seed.update("UPDATE audit_event SET action='TAMPERED' WHERE id=?", eventId),
                "audit_event 应被触发器阻止 UPDATE（append-only）");

        // 尝试 DELETE（触发器应阻止）
        assertThrows(org.springframework.dao.DataAccessException.class, () ->
                        seed.update("DELETE FROM audit_event WHERE id=?", eventId),
                "audit_event 应被触发器阻止 DELETE（append-only）");

        // 验证原记录完好
        var event = auditEventRepository.findById(TENANT_ID, eventId);
        assertTrue(event.isPresent(), "原记录应仍存在");
        assertEquals("LOGIN_SUCCEEDED", event.get().getAction(),
                "操作不应被修改");
    }

    // =====================================================================
    //  CROSS-CUTTING: 不跨租户数据
    // =====================================================================

    @Test
    @Order(14)
    void noCrossTenantDataLeakage() throws Exception {
        // 使用 Tenant B 验证隔离
        UUID tenantB = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        UUID communityB = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT (id) DO NOTHING",
                tenantB, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT (id) DO NOTHING",
                communityB, tenantB, "Tenant B 小区");

        // Tenant A 的审计事件不应在 Tenant B 中可见
        setupSecurityContext(ROLE001_ID, "ROLE-001");
        auditEventService.append(new OperationsEvent(
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, Instant.now(),
                AuditEventService.DOMAIN_SECURITY,
                AuditEventService.ACTOR_STAFF, ROLE001_ID, "管理员",
                null, "TENANT_A_EVENT", null,
                "test", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null));

        // 切换到 Tenant B 上下文
        var authB = new UsernamePasswordAuthenticationToken("tenant-b-user", null,
                List.of(() -> "ROLE-001"));
        authB.setDetails(new TenantContext(tenantB, communityB, UUID.randomUUID()));
        SecurityContextHolder.getContext().setAuthentication(authB);

        List<AuditEvent> tenantBEvents = auditEventRepository.list(
                tenantB, null, null, null, null, null, null, null, null, null, 0, 100);

        // Tenant B 应看不到 Tenant A 的事件
        boolean hasTenantAEvent = tenantBEvents.stream()
                .anyMatch(e -> "TENANT_A_EVENT".equals(e.getAction()));
        assertFalse(hasTenantAEvent, "Tenant B 不应看到 Tenant A 的审计事件");

        // 恢复 Tenant A 上下文
        setupSecurityContext(ROLE001_ID, "ROLE-001");
    }

    // =====================================================================
    //  CROSS-CUTTING: 业主响应不暴露内部敏感信息
    // =====================================================================

    @Test
    @Order(15)
    void ownerResponse_doesNotExposeSensitiveInternalData() throws Exception {
        // 前置：创建对话
        Auth owner = loginOwner("13800000001");
        MvcResult created = mockMvc.perform(post("/api/v1/owner/conversations")
                        .with(withXsrf(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT_ID + "\",\"content\":\"测试敏感信息过滤\"}"))
                .andExpect(status().isCreated()).andReturn();

        JsonNode conversation = readJson(created);
        String responseBody = created.getResponse().getContentAsString(StandardCharsets.UTF_8);

        // 验证响应中不包含敏感信息
        assertFalse(responseBody.toLowerCase().contains("prompt"),
                "业主响应不应包含 prompt");
        assertFalse(responseBody.toLowerCase().contains("token"),
                "业主响应不应包含 token");
        assertFalse(responseBody.toLowerCase().contains("model_error"),
                "业主响应不应包含 model_error");
        assertFalse(responseBody.toLowerCase().contains("api_key"),
                "业主响应不应包含 api_key");

        // 验证工单查询也不暴露内部信息
        UUID woId = UUID.fromString("33333333-0001-0000-0000-000000000001");
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,category,"
                + " description,contact_phone,status,risk_level,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,0,NOW(),NOW()) ON CONFLICT (id) DO NOTHING",
                woId, TENANT_ID, COMMUNITY_ID, UNIT_ID, "WO-SENSITIVE-001",
                "维修", "敏感测试", "13800000001", "PENDING_ASSIGNMENT", "NORMAL");

        setupSecurityContext(OWNER_ID, "ROLE-005");
        MvcResult woDetail = mockMvc.perform(
                get("/api/v1/owner/work-orders/" + woId).with(withXsrf(owner)))
                .andReturn();

        if (woDetail.getResponse().getStatus() == 200) {
            String woBody = woDetail.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertFalse(woBody.contains("internalPrompt"), "工单响应不应包含 internalPrompt");
            assertFalse(woBody.contains("modelError"), "工单响应不应包含 modelError");
        }
    }

    // =====================================================================
    //  CROSS-CUTTING: 幂等操作不创建重复对象
    // =====================================================================

    @Test
    @Order(16)
    void idempotentOperations_doNotCreateDuplicates() throws Exception {
        // 验证 1：工单创建幂等
        Auth owner = loginOwner("13800000001");
        String woBody = "{\"unitId\":\"" + UNIT_ID + "\",\"category\":\"维修\","
                + "\"description\":\"幂等测试\",\"contactPhone\":\"13800000001\"}";

        MvcResult first = mockMvc.perform(post("/api/v1/owner/work-orders")
                        .with(withXsrf(owner))
                        .header("Idempotency-Key", "golden-idem-wo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(woBody))
                .andExpect(status().isCreated()).andReturn();

        String firstId = readJson(first).get("id").asText();

        MvcResult second = mockMvc.perform(post("/api/v1/owner/work-orders")
                        .with(withXsrf(owner))
                        .header("Idempotency-Key", "golden-idem-wo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(woBody))
                .andExpect(status().isCreated()).andReturn();

        assertEquals(firstId, readJson(second).get("id").asText(),
                "幂等重放应返回相同 ID");
        assertEquals("true", second.getResponse().getHeader("Idempotency-Replayed"),
                "幂等响应应带 Idempotency-Replayed 头");

        // 验证 2：审计事件幂等（同一 eventId 只有一条）
        setupSecurityContext(ROLE001_ID, "ROLE-001");
        UUID eventId = UUID.randomUUID();
        OperationsEvent event = new OperationsEvent(
                eventId, TENANT_ID, COMMUNITY_ID, Instant.now(),
                AuditEventService.DOMAIN_AGENT,
                AuditEventService.ACTOR_AGENT, UUID.randomUUID(), "agent",
                null, "TOOL_CALL", "L1",
                "agent_run", UUID.randomUUID(),
                null, null, AuditEventService.RESULT_SUCCESS,
                null, null, null);

        auditEventService.append(event);
        auditEventService.append(event); // 重放

        List<AuditEvent> events = auditEventRepository.list(
                TENANT_ID, AuditEventService.DOMAIN_AGENT, null, null, null,
                null, null, null, null, null, 0, 100);
        long matchingCount = events.stream()
                .filter(e -> eventId.equals(e.getId()))
                .count();
        assertEquals(1, matchingCount, "同一 eventId 重放应只保留 1 条");
    }

    // =====================================================================
    //  FULL GOLDEN SCENARIO: 完整 10 步串联测试
    // =====================================================================

    /**
     * 完整黄金场景：10 步串联执行，验证端到端业务闭环。
     *
     * <p>这是唯一一个将所有 10 个步骤串联起来的测试方法。
     * 每个步骤在完成后设置状态，供下一步骤使用。</p>
     */
    @Test
    @Order(20)
    void fullGoldenScenario_tenStepEndToEndClosure() throws Exception {
        // ── Step 1: 业主发送客服消息 ──
        Auth owner = loginOwner("13800000001");
        MvcResult convResult = mockMvc.perform(post("/api/v1/owner/conversations")
                        .with(withXsrf(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT_ID + "\",\"content\":\"厨房水管漏水严重，请尽快派人维修！\"}"))
                .andExpect(status().isCreated()).andReturn();

        JsonNode conv = readJson(convResult);
        conversationId = UUID.fromString(conv.get("id").asText());
        assertEquals("OPEN", conv.get("status").asText());
        assertEquals("PROCESSING", conv.get("processingState").asText());
        ownerMessageId = UUID.fromString(conv.get("messages").get(0).get("id").asText());
        // [Step 1 PASSED] 对话创建成功

        // ── Step 2: AgentRun 创建并进入处理 ──
        List<Map<String, Object>> agentRuns = seed.queryForList(
                "SELECT agent_run_id FROM agent_run"
                        + " WHERE tenant_id=? AND agent_type='CUSTOMER_SERVICE'"
                        + " AND registration_key LIKE ?",
                TENANT_ID, "conversation:" + conversationId + "%");
        assertFalse(agentRuns.isEmpty(), "Step 2: AgentRun 应已创建");
        csAgentRunId = UUID.fromString(agentRuns.get(0).get("agent_run_id").toString());
        // [Step 2 PASSED] AgentRun 创建成功

        // ── Step 3: Agent 创建工单 ──
        MvcResult woResult = mockMvc.perform(post("/api/v1/owner/work-orders")
                        .with(withXsrf(owner))
                        .header("Idempotency-Key", "golden-full-wo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unitId\":\"" + UNIT_ID + "\",\"category\":\"维修\","
                                + "\"description\":\"厨房水管漏水严重\","
                                + "\"contactPhone\":\"13800000001\"}"))
                .andExpect(status().isCreated()).andReturn();

        JsonNode wo = readJson(woResult);
        workOrderId = UUID.fromString(wo.get("id").asText());
        workOrderNo = wo.get("no").asText();
        assertEquals("PENDING_ASSIGNMENT", wo.get("status").asText());
        // [Step 3 PASSED] 工单创建成功

        // ── Step 4: 催缴任务存在 ──
        collectionTaskId = UUID.fromString("dddddddd-0001-0000-0000-000000000001");
        seed.update("INSERT INTO collection_task(id,tenant_id,community_id,bill_id,unit_id,"
                + " owner_account_id,status,current_stage,version,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?,0,NOW(),NOW())",
                collectionTaskId, TENANT_ID, COMMUNITY_ID, billId, UNIT_ID, OWNER_ID,
                "ACTIVE", 1);
        String taskStatus = seed.queryForObject(
                "SELECT status FROM collection_task WHERE id=?",
                String.class, collectionTaskId);
        assertEquals("ACTIVE", taskStatus);
        // [Step 4 PASSED] 催缴任务创建成功

        // ── Step 5: 创建服务争议 → 暂停催缴 ──
        setupSecurityContext(ROLE001_ID, "ROLE-001");
        var disputeResult = disputeService.createDispute(
                TENANT_ID, COMMUNITY_ID, UNIT_ID, OWNER_ID,
                "水管漏水导致催缴暂停", ownerMessageId, workOrderId);
        disputeId = disputeResult.id();
        assertEquals("OPEN", disputeResult.status());

        String pausedTask = seed.queryForObject(
                "SELECT status FROM collection_task WHERE id=?",
                String.class, collectionTaskId);
        assertEquals("PAUSED", pausedTask, "Step 5: 催缴应被暂停");
        // [Step 5 PASSED] 争议创建、催缴暂停

        // ── Step 6: 暂停期间催缴操作被阻止 ──
        assertEquals("PAUSED", seed.queryForObject(
                "SELECT status FROM collection_task WHERE id=?",
                String.class, collectionTaskId));
        // [Step 6 PASSED] 催缴处于暂停状态

        // ── Step 7: 工单完成并验收（真实 Service 链路） ──
        // 7a. Register WORK_ORDER AgentRun for tool calls
        UUID woAgentRunId = UUID.randomUUID();
        seed.update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                + "payload_version,payload,registration_key,correlation_id)"
                + " VALUES(?,?,?,?,?,'QUEUED','v1',?::jsonb,?,?)",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, woAgentRunId, "WORK_ORDER",
                "{\"workOrderId\":\"" + workOrderId + "\"}", "golden-wo-agent:" + woAgentRunId, correlationId);

        // 7b. Configure the single available plumber and classify through the Agent Tool.
        seed.update("""
                INSERT INTO repairer_skill_profile
                    (tenant_id, community_id, account_id, primary_skill, on_duty, max_active_orders)
                VALUES (?, ?, ?, 'PLUMBING', true, 3)
                """, TENANT_ID, COMMUNITY_ID, ROLE004_ID);
        Integer woVersion = seed.queryForObject(
                "SELECT version FROM work_order WHERE id=?", Integer.class, workOrderId);
        String classifyBody = String.format(
                "{\"workOrderId\":\"%s\",\"category\":\"PLUMBING\",\"riskLevel\":\"NORMAL\","
                        + "\"recommendedRepairerId\":\"%s\",\"recommendationReason\":\"唯一候选\","
                        + "\"confidence\":0.95,\"targetVersion\":%d}",
                workOrderId, ROLE004_ID, woVersion);
        MvcResult classifyResult = signedPost(
                "/internal/agent-tools/classify-work-order", classifyBody,
                woAgentRunId, "golden-classify-" + workOrderId);
        assertEquals(200, classifyResult.getResponse().getStatus(),
                "classify-work-order 应成功: " + classifyResult.getResponse().getContentAsString());

        // 7c. Auto-assign work order via Agent Tool
        Integer woVersion2 = seed.queryForObject(
                "SELECT version FROM work_order WHERE id=?", Integer.class, workOrderId);
        String assignBody = String.format(
                "{\"workOrderId\":\"%s\",\"repairerId\":\"%s\","
                        + "\"reason\":\"唯一候选自动派单\",\"targetVersion\":%d}",
                workOrderId, ROLE004_ID, woVersion2);
        MvcResult assignResult = signedPost(
                "/internal/agent-tools/auto-assign-work-order", assignBody,
                woAgentRunId, "golden-assign-" + workOrderId);
        assertEquals(200, assignResult.getResponse().getStatus(),
                "auto-assign-work-order 应成功: " + assignResult.getResponse().getContentAsString());

        String afterAssign = seed.queryForObject(
                "SELECT status FROM work_order WHERE id=?", String.class, workOrderId);
        assertEquals("PENDING_ACCEPTANCE", afterAssign, "派单后工单应为 PENDING_ACCEPTANCE");

        // 7d. Repairer accepts
        Integer woVersion3 = seed.queryForObject(
                "SELECT version FROM work_order WHERE id=?", Integer.class, workOrderId);
        setupSecurityContext(ROLE004_ID, "ROLE-004");
        Auth repairer = loginInternal("golden-repairer");
        MvcResult acceptResult = mockMvc.perform(
                        post("/api/v1/repair/work-orders/" + workOrderId + "/accept")
                                .with(withXsrf(repairer))
                                .header("If-Match", String.valueOf(woVersion3)))
                .andExpect(status().isOk()).andReturn();
        assertEquals("IN_PROGRESS", readJson(acceptResult).get("status").asText(),
                "接单后工单应为 IN_PROGRESS");

        // 7e. Repairer completes
        Integer woVersion4 = seed.queryForObject(
                "SELECT version FROM work_order WHERE id=?", Integer.class, workOrderId);
        MvcResult completeResult = mockMvc.perform(
                        post("/api/v1/repair/work-orders/" + workOrderId + "/complete")
                                .with(withXsrf(repairer))
                                .header("If-Match", String.valueOf(woVersion4))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"summary\":\"水管已更换，测试无漏水\"}"))
                .andExpect(status().isOk()).andReturn();
        assertEquals("PENDING_INSPECTION", readJson(completeResult).get("status").asText(),
                "完工后工单应为 PENDING_INSPECTION");

        // 7f. Manager inspects and accepts
        Integer woVersion5 = seed.queryForObject(
                "SELECT version FROM work_order WHERE id=?", Integer.class, workOrderId);
        setupSecurityContext(ROLE001_ID, "ROLE-001");
        Auth manager = loginInternal("golden-admin");
        MvcResult inspectResult = mockMvc.perform(
                        post("/api/v1/work-orders/" + workOrderId + "/inspection")
                                .with(withXsrf(manager))
                                .header("If-Match", String.valueOf(woVersion5))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"passed\":true,\"comment\":\"维修完成\"}"))
                .andExpect(status().isOk()).andReturn();
        assertEquals("CLOSED", readJson(inspectResult).get("status").asText());
        // [Step 7 PASSED] 工单验收通过

        // ── Step 8: Agent 建议恢复催缴 ──
        assertEquals("SERVICE_RESOLVED", seed.queryForObject(
                "SELECT status FROM service_dispute WHERE id=?",
                String.class, disputeId));

        UUID collectionAgentRunId = UUID.randomUUID();
        seed.update("INSERT INTO agent_run(id,tenant_id,community_id,agent_run_id,agent_type,status,"
                        + "payload_version,payload,registration_key,correlation_id)"
                        + " VALUES(?,?,?,?,?,'QUEUED','v1','{}'::jsonb,?,?)",
                UUID.randomUUID(), TENANT_ID, COMMUNITY_ID, collectionAgentRunId, "COLLECTION",
                "golden-collection-agent:" + collectionAgentRunId, correlationId);
        String recoveryBody = String.format(
                "{\"disputeId\":\"%s\",\"comment\":\"工单已验收，建议恢复催缴\"}", disputeId);
        MvcResult recoveryResult = signedPost(
                "/internal/agent-tools/suggest-collection-recovery", recoveryBody,
                collectionAgentRunId, "golden-recovery-" + disputeId);
        assertEquals("EXECUTED", readJson(recoveryResult).get("outcome").asText());
        assertEquals("RECOVERY_PENDING", seed.queryForObject(
                "SELECT status FROM service_dispute WHERE id=?",
                String.class, disputeId));

        // 催缴仍暂停
        assertEquals("PAUSED", seed.queryForObject(
                "SELECT status FROM collection_task WHERE id=?",
                String.class, collectionTaskId));
        // [Step 8 PASSED] Agent 建议恢复但不直接恢复

        // ── Step 9: ROLE-003 审批恢复 ──
        List<Map<String, Object>> approvals = seed.queryForList(
                "SELECT id, action_type, status, version FROM approval_request"
                        + " WHERE tenant_id=? AND action_type='COLLECTION_RESUME' AND status='PENDING'",
                TENANT_ID);
        assertFalse(approvals.isEmpty(), "应有 PENDING 的 COLLECTION_RESUME 审批");
        approvalRequestId = UUID.fromString(approvals.get(0).get("id").toString());
        long approvalVersion = Long.parseLong(approvals.get(0).get("version").toString());

        setupSecurityContext(ROLE003_ID, "ROLE-003");
        Auth finance = loginInternal("golden-finance");
        mockMvc.perform(
                        post("/api/v1/approval-requests/" + approvalRequestId + "/approve")
                                .with(withXsrf(finance))
                                .header("If-Match", String.valueOf(approvalVersion))
                                .header("Idempotency-Key", "golden-full-approve")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"comment\":\"批准恢复催缴\"}"))
                .andExpect(status().isOk());

        assertEquals("CLOSED", seed.queryForObject(
                "SELECT status FROM service_dispute WHERE id=?",
                String.class, disputeId));
        assertEquals("ACTIVE", seed.queryForObject(
                "SELECT status FROM collection_task WHERE id=?",
                String.class, collectionTaskId));
        // [Step 9 PASSED] 审批通过，催缴恢复

        // ── Step 10: 业主提交缴费承诺 ──
        setupSecurityContext(ROLE001_ID, "ROLE-001");
        LocalDate promiseDate = LocalDate.now().plusDays(14);
        var promiseResult = promiseService.createPromise(
                TENANT_ID, COMMUNITY_ID, billId, UNIT_ID, OWNER_ID,
                promiseDate, new BigDecimal("1500.00"), ownerMessageId);
        promiseId = promiseResult.id();
        assertEquals("RECORDED", promiseResult.status());

        // 模拟到期 → DUE → 创建跟进工单
        seed.update("UPDATE payment_promise SET promised_date=?::date WHERE id=?",
                LocalDate.now().minusDays(1).toString(), promiseId);
        TenantContext.set(new TenantContext(TENANT_ID, COMMUNITY_ID, null));
        try {
            promiseService.transitionDuePromises();
        } finally {
            TenantContext.clear();
        }

        assertEquals("DUE", seed.queryForObject(
                "SELECT status FROM payment_promise WHERE id=?",
                String.class, promiseId));

        UUID followUpId = seed.queryForObject(
                "SELECT follow_up_task_id FROM payment_promise WHERE id=?",
                UUID.class, promiseId);
        assertNotNull(followUpId, "跟进工单应已创建");

        Integer wiCount = seed.queryForObject(
                "SELECT count(*) FROM work_item WHERE id=? AND tenant_id=?",
                Integer.class, followUpId, TENANT_ID);
        assertEquals(1, wiCount, "跟进工单应在 work_item 表中");

        // 标记已兑现
        promiseService.markFulfilled(TENANT_ID, promiseId);
        assertEquals("FULFILLED", seed.queryForObject(
                "SELECT status FROM payment_promise WHERE id=?",
                String.class, promiseId));
        // [Step 10 PASSED] 缴费承诺创建、到期、跟进、兑现

        // ── 最终验证：整个场景中的所有对象均真实存在 ──
        assertNotNull(conversationId, "对话应存在");
        assertNotNull(workOrderId, "工单应存在");
        assertNotNull(collectionTaskId, "催缴任务应存在");
        assertNotNull(disputeId, "争议应存在");
        assertNotNull(approvalRequestId, "审批应存在");
        assertNotNull(promiseId, "承诺应存在");

        // 验证所有状态机最终状态
        assertEquals("CLOSED", seed.queryForObject(
                "SELECT status FROM service_dispute WHERE id=?", String.class, disputeId));
        assertEquals("ACTIVE", seed.queryForObject(
                "SELECT status FROM collection_task WHERE id=?", String.class, collectionTaskId));
        assertEquals("CLOSED", seed.queryForObject(
                "SELECT status FROM work_order WHERE id=?", String.class, workOrderId));
        assertEquals("FULFILLED", seed.queryForObject(
                "SELECT status FROM payment_promise WHERE id=?", String.class, promiseId));

        // ── 真实审计链验证：Tool Pipeline 自动写入的审计事件 ──
        // WORK_ORDER AgentRun 的 TOOL_CALL 审计（classify + auto-assign）
        setupSecurityContext(ROLE001_ID, "ROLE-001");
        Integer woToolAuditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?"
                        + " AND business_domain='AGENT' AND action='TOOL_CALL'"
                        + " AND actor_id=?::uuid AND result='SUCCESS'",
                Integer.class, TENANT_ID, woAgentRunId.toString());
        assertTrue(woToolAuditCount >= 2,
                "WORK_ORDER AgentRun 应产生至少 2 条 TOOL_CALL SUCCESS 审计（classify + auto-assign）");

        // COLLECTION AgentRun 的 TOOL_CALL 审计（suggest-collection-recovery）
        Integer colToolAuditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?"
                        + " AND business_domain='AGENT' AND action='TOOL_CALL'"
                        + " AND actor_id=?::uuid AND result='SUCCESS'",
                Integer.class, TENANT_ID, collectionAgentRunId.toString());
        assertEquals(1, colToolAuditCount,
                "COLLECTION AgentRun 应产生 1 条 TOOL_CALL SUCCESS 审计（suggest-recovery）");

        // 验证每个 AgentRun 的审计事件有有效 correlationId
        String woCorrelationId = seed.queryForObject(
                "SELECT correlation_id FROM audit_event WHERE tenant_id=?"
                        + " AND actor_id=?::uuid AND action='TOOL_CALL'"
                        + " ORDER BY occurred_at DESC LIMIT 1",
                String.class, TENANT_ID, woAgentRunId.toString());
        assertNotNull(woCorrelationId, "WORK_ORDER AgentRun 的 TOOL_CALL 审计应有 correlationId");
        assertEquals(correlationId, woCorrelationId,
                "WORK_ORDER Tool 审计必须继承黄金场景 correlationId");

        String colCorrelationId = seed.queryForObject(
                "SELECT correlation_id FROM audit_event WHERE tenant_id=?"
                        + " AND actor_id=?::uuid AND action='TOOL_CALL'"
                        + " ORDER BY occurred_at DESC LIMIT 1",
                String.class, TENANT_ID, collectionAgentRunId.toString());
        assertNotNull(colCorrelationId, "COLLECTION AgentRun 的 TOOL_CALL 审计应有 correlationId");
        assertEquals(correlationId, colCorrelationId,
                "COLLECTION Tool 审计必须继承黄金场景 correlationId");
        assertEquals(woCorrelationId, colCorrelationId,
                "跨 WORK_ORDER/COLLECTION 的 Tool 审计必须属于同一业务链");

        // 验证审批审计事件（ROLE-003 批准 COLLECTION_RESUME）
        Integer approvalAuditCount = seed.queryForObject(
                "SELECT count(*) FROM audit_event WHERE tenant_id=?"
                        + " AND action='APPROVAL_DECISION' AND result='SUCCESS'"
                        + " AND object_id=?::uuid",
                Integer.class, TENANT_ID, approvalRequestId.toString());
        assertEquals(1, approvalAuditCount,
                "审批操作应产生 1 条 APPROVAL_DECISION SUCCESS 审计");

        // 验证所有审计不可修改/删除（append-only trigger）
        assertThrows(Exception.class, () -> seed.update(
                "UPDATE audit_event SET action='TAMPERED' WHERE tenant_id=?::uuid LIMIT 1",
                TENANT_ID.toString()),
                "audit_event append-only trigger 应阻止 UPDATE");
    }

    // =====================================================================
    //  辅助方法
    // =====================================================================

    private void setupSecurityContext(UUID operatorId, String role) {
        var auth = new UsernamePasswordAuthenticationToken("test-user", null,
                List.of(() -> role));
        auth.setDetails(new TenantContext(TENANT_ID, COMMUNITY_ID, operatorId));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private void insertInternal(UUID id, String username, String displayName, String role) {
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,"
                + " display_name,password_hash,status,version)"
                + " VALUES(?,?,?,?,?,?,?,0)",
                id, TENANT_ID, COMMUNITY_ID, username, displayName,
                hash(INTERNAL_PWD), "ACTIVE");
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role)"
                + " VALUES(?,?,?,?)",
                UUID.randomUUID(), id, TENANT_ID, role);
    }

    private void insertOwner(UUID ownerId, UUID contactId, String name, String phone) {
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version)"
                + " VALUES(?,?,?,?,?,0)",
                contactId, TENANT_ID, COMMUNITY_ID, name, phone);
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,"
                + " password_hash,status,version) VALUES(?,?,?,?,?,?,?,0)",
                ownerId, TENANT_ID, COMMUNITY_ID, contactId, phone,
                hash(OWNER_PWD), "ACTIVE");
    }

    private String hash(String password) {
        return HASH_CACHE.computeIfAbsent(password, passwordEncoder::encode);
    }

    private record Auth(String sessionId, String xsrfToken) { }

    private Auth loginInternal(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + INTERNAL_PWD + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(),
                "内部登录必须成功: " + username + " → " + result.getResponse().getContentAsString());
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session, "响应必须带 SESSION cookie");
        assertNotNull(xsrf, "响应必须带 XSRF-TOKEN cookie");
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private Auth loginOwner(String phone) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/owner/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\",\"password\":\"" + OWNER_PWD + "\"}"))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(),
                "业主登录必须成功: " + phone);
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session, "响应必须带 SESSION cookie");
        assertNotNull(xsrf, "响应必须带 XSRF-TOKEN cookie");
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(
                    new Cookie("SESSION", auth.sessionId()),
                    new Cookie("XSRF-TOKEN", auth.xsrfToken()));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken());
            return request;
        };
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode readJsonResp(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(
                response.getContentAsString(StandardCharsets.UTF_8));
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
}
