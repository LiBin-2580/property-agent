package com.propertyagent.server.workorder;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import io.minio.MinioClient;
import com.propertyagent.server.workorder.api.WorkOrderApprovalCoordinationPort;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;
import com.propertyagent.server.workorder.repository.WorkOrderRepository;
import com.propertyagent.server.workflow.WorkerDispatcher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

/** TEST-WO-001、TEST-SM-004 前半及工单业主范围/附件校验集成测试。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.additional-location=file:./src/main/resources/",
                "app.background-dispatchers.scheduling-enabled=false"})
@AutoConfigureMockMvc
@Import(WorkOrderIntegrationTest.Nio2TomcatTestConfig.class)
class WorkOrderIntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Nio2TomcatTestConfig {
        @Bean
        WebServerFactoryCustomizer<TomcatServletWebServerFactory> useNio2Protocol() {
            return factory -> factory.setProtocol("org.apache.coyote.http11.Http11Nio2Protocol");
        }
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TENANT_B = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final UUID COMMUNITY_B = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
    private static final UUID BUILDING = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID UNIT = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID UNIT_2 = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID UNIT_B = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID CONTACT = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID OWNER = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID OWNER_2 = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID CONTACT_2 = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID TENANT_B_ORDER = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID TENANT_B_FILE = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final String PASSWORD = "Owner@2026";
    private static final String MANAGER_PASSWORD = "Manager@2026";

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
        registry.add("app.seed.tenant-id", () -> TENANT.toString());
        registry.add("app.seed.community-id", () -> COMMUNITY.toString());
    }

    @Autowired MockMvc mockMvc;
    @Value("${local.server.port}") int httpPort;
    @Autowired ObjectMapper objectMapper;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired WorkOrderQueryService workOrderQueryService;
    @Autowired WorkerDispatcher workerDispatcher;
    @MockitoBean MinioClient minioClient;
    @MockitoBean Clock clock;
    @MockitoSpyBean WorkOrderApprovalCoordinationPort approvalCoordinationSpy;
    @MockitoSpyBean WorkOrderRepository workOrderRepositorySpy;

    private final JdbcTemplate seed = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        when(clock.instant()).thenAnswer(invocation -> Instant.now());
        seed.execute("TRUNCATE TABLE work_order_assignment_batch CASCADE");
        seed.update("DELETE FROM idempotency_record WHERE tenant_id=?", TENANT);
        seed.execute("TRUNCATE TABLE work_order_attachment,work_order_event,work_order_assignment,"
                + "work_order_timeout_settings,work_order,workflow_task,work_item,"
                + "property_owner_binding,owner_contact_unit,property_unit,building,owner_account,"
                + "owner_contact,role_assignment,internal_account,spring_session_attributes,spring_session CASCADE");
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0)", UUID.randomUUID(), TENANT, COMMUNITY,
                "wo-manager", "工单经理", passwordEncoder.encode(MANAGER_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,(SELECT id FROM internal_account WHERE username=?),?,'ROLE-001')",
                UUID.randomUUID(), "wo-manager", TENANT);
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version)"
                        + " VALUES(?,?,?,?,?,?,'ACTIVE',0)", UUID.randomUUID(), TENANT, COMMUNITY,
                "wo-customer-service", "工单客服", passwordEncoder.encode(MANAGER_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,(SELECT id FROM internal_account WHERE username=?),?,'ROLE-002')",
                UUID.randomUUID(), "wo-customer-service", TENANT);
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?,'ACTIVE',0)",
                UUID.randomUUID(), TENANT, COMMUNITY, "wo-repairer", "维修师傅", passwordEncoder.encode(MANAGER_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,(SELECT id FROM internal_account WHERE username=?),?,'ROLE-004')",
                UUID.randomUUID(), "wo-repairer", TENANT);
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?,'ACTIVE',0)",
                UUID.randomUUID(), TENANT, COMMUNITY, "wo-finance", "工单财务", passwordEncoder.encode(MANAGER_PASSWORD));
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,(SELECT id FROM internal_account WHERE username=?),?,'ROLE-003')",
                UUID.randomUUID(), "wo-finance", TENANT);
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?)",
                BUILDING, TENANT, COMMUNITY, "1号楼", "B01");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT, TENANT, COMMUNITY, BUILDING, "1-101", 89.50);
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT_2, TENANT, COMMUNITY, BUILDING, "1-102", 89.50);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                CONTACT, TENANT, COMMUNITY, "张三", "13800000001");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                OWNER, TENANT, COMMUNITY, CONTACT, "13800000001", passwordEncoder.encode(PASSWORD));
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,TRUE,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT, OWNER);
        seed.update("INSERT INTO owner_contact(id,tenant_id,community_id,name,phone,version) VALUES(?,?,?,?,?,0)",
                CONTACT_2, TENANT, COMMUNITY, "李四", "13800000002");
        seed.update("INSERT INTO owner_account(id,tenant_id,community_id,contact_id,phone,password_hash,status,version) VALUES(?,?,?,?,?,?, 'ACTIVE',0)",
                OWNER_2, TENANT, COMMUNITY, CONTACT_2, "13800000002", passwordEncoder.encode(PASSWORD));
        seed.update("INSERT INTO property_owner_binding(id,tenant_id,community_id,unit_id,owner_account_id,is_primary_payer,effective_from,version) VALUES(?,?,?,?,?,TRUE,CURRENT_DATE,0)",
                UUID.randomUUID(), TENANT, COMMUNITY, UNIT_2, OWNER_2);
        seed.update("INSERT INTO tenant(id,name) VALUES(?,?) ON CONFLICT (id) DO NOTHING", TENANT_B, "Tenant B");
        seed.update("INSERT INTO community(id,tenant_id,name) VALUES(?,?,?) ON CONFLICT (id) DO NOTHING", COMMUNITY_B, TENANT_B, "Tenant B 小区");
        seed.update("INSERT INTO building(id,tenant_id,community_id,name,code) VALUES(?,?,?,?,?) ON CONFLICT (id) DO NOTHING",
                UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff"), TENANT_B, COMMUNITY_B, "B栋", "BB");
        seed.update("INSERT INTO property_unit(id,tenant_id,community_id,building_id,name,area,version) VALUES(?,?,?,?,?,?,0)",
                UNIT_B, TENANT_B, COMMUNITY_B, UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff"), "B-101", 80.00);
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone) VALUES(?,?,?,?,?,?,?)",
                TENANT_B_ORDER, TENANT_B, COMMUNITY_B, UNIT_B, "WO-20260827-999999", "Tenant B 附件工单", "13800000003");
        seed.update("INSERT INTO work_order_attachment(id,tenant_id,community_id,work_order_id,object_key,file_name,mime_type,size_bytes,uploaded_by) VALUES(?,?,?,?,?,?,?,?,?)",
                TENANT_B_FILE, TENANT_B, COMMUNITY_B, TENANT_B_ORDER, "tenant-b/object", "tenant-b.jpg", "image/jpeg", 3, TENANT_B_ORDER);
    }

    @Test
    void ownerCreatesOrderAndManagerCanListDetailWithTimeline() throws Exception {
        Auth owner = loginOwner();
        JsonNode created = json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner)).header("Idempotency-Key", "owner-create-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request(UNIT, "漏水", "厨房水管漏水")))
                .andExpect(status().isCreated()).andReturn());
        assertEquals("PENDING_ASSIGNMENT", created.get("status").asText());
        assertTrue(created.get("no").asText().startsWith("WO"));

        Auth manager = loginManager();
        JsonNode detail = json(mockMvc.perform(get("/api/v1/work-orders/" + created.get("id").asText())
                        .with(xsrf(manager))).andExpect(status().isOk()).andReturn());
        assertEquals(1, detail.get("timeline").size());
        assertEquals("CREATED", detail.get("timeline").get(0).get("action").asText());
        assertEquals("PENDING_ASSIGNMENT", detail.get("timeline").get(0).get("toState").asText());
    }

    @Test
    void ownerSelectionWaitsForUploadAndKeepsFirstTwoVerifiedPhotos() throws Exception {
        Auth owner = loginOwner();
        UUID orderId = createOrderAwaitingAttachments(owner, "owner-photos");
        String path = "/api/v1/owner/work-orders/" + orderId + "/attachments";
        assertEquals(0, repairRunCount(orderId));
        assertEquals(1, seed.queryForObject("""
                SELECT count(*) FROM workflow_task WHERE business_key=? AND type='workorder_attachment_timeout'
                """, Integer.class, "work-order:" + orderId + ":attachment-timeout"));
        assertEquals(1, seed.queryForObject("""
                SELECT count(*) FROM workflow_task WHERE tenant_id=? AND type='workorder_timeout_scan'
                """, Integer.class, TENANT));

        Auth otherOwner = login("/api/v1/auth/owner/login",
                "{\"phone\":\"13800000002\",\"password\":\"" + PASSWORD + "\"}");
        mockMvc.perform(post(path + "/complete").with(xsrf(otherOwner))
                .contentType(MediaType.APPLICATION_JSON).content("{\"attachmentIds\":[]}"))
                .andExpect(status().isNotFound());
        completeAttachments(owner, path, List.of(TENANT_B_FILE)).andExpect(status().isBadRequest());

        var upload = multipart(path);
        for (int index = 0; index < 3; index++) {
            upload.file(new MockMultipartFile("files", "photo-" + index + ".jpg", "image/jpeg",
                    new byte[]{(byte) 0xff, (byte) 0xd8, 0x01}));
        }
        JsonNode result = json(mockMvc.perform(upload.with(xsrf(owner))).andExpect(status().isCreated()).andReturn());
        List<UUID> uploaded = new ArrayList<>();
        for (JsonNode file : result) {
            uploaded.add(UUID.fromString(file.get("fileId").asText()));
        }
        assertEquals(3, uploaded.size());
        assertEquals(0, repairRunCount(orderId));
        completeAttachments(owner, path, List.of(uploaded.get(0), uploaded.get(0)))
                .andExpect(status().isBadRequest());
        completeAttachments(owner, path, uploaded).andExpect(status().isNoContent());
        completeAttachments(owner, path, List.of(uploaded.get(2))).andExpect(status().isNoContent());
        assertEquals(1, repairRunCount(orderId));
        assertEquals(uploaded.subList(0, 2), storedAttachmentSelection(orderId));
    }

    @Test
    void expiredOwnerSelectionRegistersOneTextRunAndIgnoresLateCompletion() throws Exception {
        Auth owner = loginOwner();
        when(clock.instant()).thenReturn(Instant.now().minusSeconds(180));
        UUID orderId = createOrderAwaitingAttachments(owner, "owner-photos-timeout");
        assertEquals(0, repairRunCount(orderId));
        when(clock.instant()).thenAnswer(invocation -> Instant.now());
        workerDispatcher.poll();
        String path = "/api/v1/owner/work-orders/" + orderId + "/attachments";
        assertEquals(1, repairRunCount(orderId));
        assertEquals(List.of(), storedAttachmentSelection(orderId));
        completeAttachments(owner, path, List.of()).andExpect(status().isNoContent());
        workerDispatcher.poll();
        assertEquals(1, repairRunCount(orderId));

        JsonNode oldClientOrder = createOwnerOrder(owner, "owner-no-photos", "检修水表");
        assertEquals(1, repairRunCount(UUID.fromString(oldClientOrder.get("id").asText())));
    }

    private UUID createOrderAwaitingAttachments(Auth owner, String key) throws Exception {
        String body = "{\"unitId\":\"" + UNIT + "\",\"description\":\"厨房水管漏水\","
                + "\"contactPhone\":\"13800000001\",\"attachmentsPending\":true}";
        var response = mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner))
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        var replay = mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner))
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(header().string("Idempotency-Replayed", "true")).andReturn();
        UUID id = UUID.fromString(json(response).get("id").asText());
        assertEquals(id.toString(), json(replay).get("id").asText());
        return id;
    }

    private ResultActions completeAttachments(Auth owner, String path,
            List<UUID> ids) throws Exception {
        return mockMvc.perform(post(path + "/complete").with(xsrf(owner)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("attachmentIds", ids))));
    }

    private int repairRunCount(UUID orderId) {
        return seed.queryForObject("SELECT count(*) FROM agent_run WHERE registration_key=? AND agent_type='WORK_ORDER'",
                Integer.class, "work-order:" + orderId + ":created");
    }

    private List<UUID> storedAttachmentSelection(UUID orderId) {
        assertTrue(seed.queryForObject("""
                SELECT attachment_ids IS NOT NULL FROM work_order_attachment_readiness WHERE work_order_id=?
                """, Boolean.class, orderId));
        return seed.query("SELECT unnest(attachment_ids) FROM work_order_attachment_readiness WHERE work_order_id=?",
                (rs, n) -> rs.getObject(1, UUID.class), orderId);
    }

    @Test
    void staffDetailExposesRepairAgentDecisionWithoutExpandingOwnerDetail() throws Exception {
        Auth owner = loginOwner();
        JsonNode created = json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner))
                        .header("Idempotency-Key", "owner-agent-decision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request(UNIT, "漏水", "厨房水管漏水")))
                .andExpect(status().isCreated()).andReturn());
        UUID workOrderId = UUID.fromString(created.get("id").asText());
        UUID repairerId = seed.queryForObject(
                "SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        Instant classifiedAt = Instant.parse("2026-09-19T08:30:00Z");
        seed.update("UPDATE work_order SET category=?, risk_level='NORMAL', recommended_repairer_id=?,"
                        + " recommendation_reason=?, classification_confidence=?, l3_reason=NULL, classified_at=? WHERE id=?",
                "水管维修", repairerId, "技能匹配且当前可接单", 0.93, Timestamp.from(classifiedAt), workOrderId);
        UUID approvalRequestId = UUID.randomUUID();
        seed.update("INSERT INTO work_order_event(id,tenant_id,community_id,work_order_id,action,from_state,to_state,"
                        + "actor_type,actor_id,actor_name,comment,approval_request_id,occurred_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), TENANT, COMMUNITY, workOrderId, "APPROVAL_REQUESTED",
                "PENDING_ASSIGNMENT", "PENDING_ASSIGNMENT", "AGENT", UUID.randomUUID(),
                "维修 Agent", "内部审批原因", approvalRequestId, Timestamp.from(classifiedAt.plusSeconds(1)));
        seed.update("INSERT INTO work_order_event(id,tenant_id,community_id,work_order_id,action,from_state,to_state,"
                        + "actor_type,actor_id,actor_name,comment,approval_request_id,occurred_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), TENANT, COMMUNITY, workOrderId, "CLASSIFIED",
                "PENDING_ASSIGNMENT", "PENDING_ASSIGNMENT", "AGENT", UUID.randomUUID(),
                "维修 Agent", "内部推荐理由", null, Timestamp.from(classifiedAt));
        seed.update("INSERT INTO work_order_event(id,tenant_id,community_id,work_order_id,action,from_state,to_state,"
                        + "actor_type,actor_id,actor_name,comment,approval_request_id,occurred_at)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), TENANT, COMMUNITY, workOrderId, "ASSIGNED",
                "PENDING_ASSIGNMENT", "PENDING_ACCEPTANCE", "STAFF", UUID.randomUUID(),
                "经理", "审批后的内部派单理由", approvalRequestId, Timestamp.from(classifiedAt.plusSeconds(2)));

        Auth manager = loginManager();
        JsonNode detail = json(mockMvc.perform(get("/api/v1/work-orders/" + workOrderId)
                        .with(xsrf(manager))).andExpect(status().isOk()).andReturn());
        assertEquals("水管维修", detail.get("category").asText());
        assertEquals(repairerId.toString(), detail.get("recommendedRepairerId").asText());
        assertEquals("维修师傅", detail.get("recommendedRepairerName").asText());
        assertEquals("技能匹配且当前可接单", detail.get("recommendationReason").asText());
        assertEquals(0.93, detail.get("classificationConfidence").asDouble(), 0.001);
        assertTrue(detail.get("l3Reason").isNull());
        assertEquals(classifiedAt, Instant.parse(detail.get("classifiedAt").asText()));
        assertTrue(java.util.stream.StreamSupport.stream(detail.get("timeline").spliterator(), false)
                .anyMatch(event -> "APPROVAL_REQUESTED".equals(event.get("action").asText())
                        && approvalRequestId.toString().equals(event.get("approvalRequestId").asText())));

        JsonNode ownerDetail = json(mockMvc.perform(get("/api/v1/owner/work-orders/" + workOrderId)
                        .with(xsrf(owner))).andExpect(status().isOk()).andReturn());
        assertFalse(ownerDetail.has("recommendedRepairerId"));
        assertFalse(ownerDetail.has("recommendationReason"));
        assertFalse(ownerDetail.has("classificationConfidence"));
        assertFalse(ownerDetail.has("l3Reason"));
        assertFalse(java.util.stream.StreamSupport.stream(ownerDetail.get("timeline").spliterator(), false)
                .anyMatch(event -> "APPROVAL_REQUESTED".equals(event.get("action").asText())),
                "业主时间线不得暴露内部 L2 审批请求、原因或审批 ID");
        assertFalse(java.util.stream.StreamSupport.stream(ownerDetail.get("timeline").spliterator(), false)
                .anyMatch(event -> "CLASSIFIED".equals(event.get("action").asText())),
                "业主时间线不得暴露 Agent 分类事件或推荐理由");
        JsonNode ownerAssignment = java.util.stream.StreamSupport.stream(
                        ownerDetail.get("timeline").spliterator(), false)
                .filter(event -> "ASSIGNED".equals(event.get("action").asText()))
                .findFirst().orElseThrow();
        assertTrue(ownerAssignment.get("approvalRequestId").isNull());
        assertTrue(ownerAssignment.get("comment").isNull());
    }

    @Test
    void ownerListIsLimitedToBoundUnitsAndForeignOrderDoesNotLeak() throws Exception {
        Auth owner = loginOwner();
        JsonNode own = json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner)).header("Idempotency-Key", "owner-create-2")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "维修", "门锁损坏")))
                .andExpect(status().isCreated()).andReturn());
        mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner)).header("Idempotency-Key", "owner-create-3")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT_B, "维修", "越权房屋")))
                .andExpect(status().isNotFound());
        JsonNode page = json(mockMvc.perform(get("/api/v1/owner/work-orders").with(xsrf(owner)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, page.get("total").asInt());
        assertEquals(own.get("id").asText(), page.get("items").get(0).get("id").asText());
    }

    @Test
    void ownerCanRequestCancellationWithoutCancellingTheWorkOrder() throws Exception {
        Auth owner = loginOwner();
        JsonNode created = createOwnerOrder(owner, "owner-cancel-request", "厨房漏水后已自行处理");
        assertTrue(created.get("canCancel").asBoolean(), "派单前应允许业主提交取消申请");

        JsonNode requested = json(mockMvc.perform(post("/api/v1/owner/work-orders/" + created.get("id").asText() + "/cancel-request")
                        .with(xsrf(owner))
                        .header("If-Match", created.get("version").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"问题已自行解决\"}"))
                .andExpect(status().isAccepted()).andReturn());

        assertEquals("PENDING_ASSIGNMENT", requested.get("status").asText());
        assertTrue(requested.get("cancelRequested").asBoolean());
        assertFalse(requested.get("canCancel").asBoolean());

        JsonNode detail = json(mockMvc.perform(get("/api/v1/owner/work-orders/" + created.get("id").asText())
                        .with(xsrf(owner)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(detail.get("cancelRequested").asBoolean());
        JsonNode event = detail.get("timeline").get(detail.get("timeline").size() - 1);
        assertEquals("CANCEL_REQUESTED", event.get("action").asText());
        assertEquals("PENDING_ASSIGNMENT", event.get("fromState").asText());
        assertEquals("PENDING_ASSIGNMENT", event.get("toState").asText());
    }

    @Test
    void managerRejectsUnknownUnitAndOwnerCannotReadAnotherTenantOrder() throws Exception {
        Auth manager = loginManager();
        mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager)).header("Idempotency-Key", "manager-create-1").contentType(MediaType.APPLICATION_JSON)
                        .content(request(UNIT_B, "维修", "不存在的归属"))).andExpect(status().isNotFound());
        UUID foreignOrder = UUID.randomUUID();
        seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,description,contact_phone) VALUES(?,?,?,?,?,?,?)",
                foreignOrder, TENANT_B, COMMUNITY_B, UNIT_B, "WOB-0001", "跨租户工单", "13800000001");
        mockMvc.perform(get("/api/v1/owner/work-orders/" + foreignOrder).with(xsrf(loginOwner())))
                .andExpect(status().isNotFound());
    }

    @Test
    void creationIsIdempotentAndConflictingPayloadIsRejected() throws Exception {
        Auth manager = loginManager();
        String body = request(UNIT, "维修", "同一个请求");
        MvcResult first = mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager))
                        .header("Idempotency-Key", "same-create")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        String id = json(first).get("id").asText();
        MvcResult replay = mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager))
                        .header("Idempotency-Key", "same-create")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        assertEquals(id, json(replay).get("id").asText());
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"));
        mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager))
                        .header("Idempotency-Key", "same-create")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "维修", "不同载荷")))
                .andExpect(status().isConflict());
    }

    @Test
    void role002CanCreateWorkOrder() throws Exception {
        Auth customerService = loginCustomerService();
        mockMvc.perform(post("/api/v1/work-orders").with(xsrf(customerService))
                        .header("Idempotency-Key", "role-002-create")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "客服代报修", "客服创建")))
                .andExpect(status().isCreated());
    }

    @Test
    void pngAndWebpAreAcceptedButMinioFailureLeavesNoAttachment() throws Exception {
        Auth owner = loginOwner();
        JsonNode order = json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner))
                        .header("Idempotency-Key", "image-create")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "图片", "图片测试")))
                .andExpect(status().isCreated()).andReturn());
        String path = "/api/v1/owner/work-orders/" + order.get("id").asText() + "/attachments";
        MockMultipartFile png = new MockMultipartFile("files", "a.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        MockMultipartFile webp = new MockMultipartFile("files", "a.webp", "image/webp",
                new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'});
        mockMvc.perform(multipart(path).file(png).file(webp).with(xsrf(owner)))
                .andExpect(status().isCreated());
        doThrow(new RuntimeException("minio unavailable")).when(minioClient).putObject(org.mockito.ArgumentMatchers.any());
        MockMultipartFile failed = new MockMultipartFile("files", "b.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        mockMvc.perform(multipart(path).file(failed).with(xsrf(owner))).andExpect(status().isInternalServerError());
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM work_order_attachment WHERE tenant_id=?", Integer.class, TENANT));
    }

    @Test
    void assignedRepairerCanUploadAttachmentButUnassignedRepairerGetsForbidden() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        Auth repairer = loginRepairer();
        UUID repairerId = seed.queryForObject(
                "SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        JsonNode created = createOwnerOrder(owner, "repair-upload-create", "维修端附件上传");
        String workOrderId = created.get("id").asText();
        mockMvc.perform(post("/api/v1/work-orders/" + workOrderId + "/assignments")
                        .with(xsrf(manager)).header("If-Match", "0")
                        .header("Idempotency-Key", "repair-upload-assign")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repairerId\":\"" + repairerId + "\",\"reason\":\"附件验证\"}"))
                .andExpect(status().isOk());

        String path = "/api/v1/repair/work-orders/" + workOrderId + "/attachments";
        MockMultipartFile first = new MockMultipartFile("files", "repair.jpg", "image/jpeg",
                new byte[]{(byte) 0xff, (byte) 0xd8, 1});
        mockMvc.perform(multipart(path).file(first).with(xsrf(repairer)))
                .andExpect(status().isCreated());
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM work_order_attachment WHERE work_order_id=?",
                Integer.class, UUID.fromString(workOrderId)));

        seed.update("UPDATE work_order SET assigned_repairer_id=NULL WHERE id=?", UUID.fromString(workOrderId));
        MockMultipartFile denied = new MockMultipartFile("files", "denied.jpg", "image/jpeg",
                new byte[]{(byte) 0xff, (byte) 0xd8, 2});
        mockMvc.perform(multipart(path).file(denied).with(xsrf(repairer)))
                .andExpect(status().isForbidden())
                .andExpect(result -> assertEquals("FORBIDDEN", json(result).get("code").asText()));
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM work_order_attachment WHERE work_order_id=?",
                Integer.class, UUID.fromString(workOrderId)));
    }

    @Test
    void repairRejectKeepsReasonRemovesAccessAndRejectsStaleVersionWithoutSideEffects() throws Exception {
        Auth repairer = loginRepairer();
        JsonNode assigned = createAssignedRepairOrder("reject-review");
        UUID id = UUID.fromString(assigned.get("id").asText());
        String base = "/api/v1/repair/work-orders/" + id;
        mockMvc.perform(post(base + "/reject").with(xsrf(repairer)).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"old request\"}"))
                .andExpect(status().isConflict())
                .andExpect(result -> assertEquals("VERSION_CONFLICT", json(result).get("code").asText()));
        assertEquals("PENDING_ACCEPTANCE", seed.queryForObject("SELECT status FROM work_order WHERE id=?", String.class, id));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_event WHERE work_order_id=? AND action='ASSIGNMENT_REJECTED'", Integer.class, id));

        JsonNode rejected = json(mockMvc.perform(post(base + "/reject").with(xsrf(repairer))
                        .header("If-Match", assigned.get("version").asText()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"无法处理该类型\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PENDING_ASSIGNMENT", rejected.get("status").asText());
        assertEquals("无法处理该类型", seed.queryForObject("SELECT reject_reason FROM work_order_assignment WHERE work_order_id=?", String.class, id));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order WHERE id=? AND assigned_repairer_id IS NOT NULL", Integer.class, id));
        JsonNode page = json(mockMvc.perform(get("/api/v1/repair/work-orders").with(xsrf(repairer)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, page.get("total").asInt());
        mockMvc.perform(get(base).with(xsrf(repairer))).andExpect(status().isNotFound());
        mockMvc.perform(post(base + "/accept").with(xsrf(repairer)).header("If-Match", rejected.get("version").asText()))
                .andExpect(status().isNotFound());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_event WHERE work_order_id=? AND action='ASSIGNMENT_REJECTED'", Integer.class, id));
    }

    @Test
    void repairCannotRejectAfterAcceptingEvenWithCurrentVersion() throws Exception {
        JsonNode assigned = createAssignedRepairOrder("reject-state-review");
        Auth repairer = loginRepairer();
        String base = "/api/v1/repair/work-orders/" + assigned.get("id").asText();
        JsonNode accepted = json(mockMvc.perform(post(base + "/accept").with(xsrf(repairer))
                        .header("If-Match", assigned.get("version").asText()))
                .andExpect(status().isOk()).andReturn());
        mockMvc.perform(post(base + "/reject").with(xsrf(repairer)).header("If-Match", accepted.get("version").asText())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"wrong state\"}"))
                .andExpect(status().isConflict())
                .andExpect(result -> assertEquals("STATE_CONFLICT", json(result).get("code").asText()));
        assertEquals("IN_PROGRESS", json(mockMvc.perform(get(base).with(xsrf(repairer)))
                .andExpect(status().isOk()).andReturn()).get("status").asText());
    }

    @Test
    void repairUploadEnforcesRoleCsrfAndCrossTenantIsolation() throws Exception {
        JsonNode assigned = createAssignedRepairOrder("upload-auth-review");
        Auth repairer = loginRepairer();
        String path = "/api/v1/repair/work-orders/" + assigned.get("id").asText() + "/attachments";
        MockMultipartFile image = new MockMultipartFile("files", "safe.jpg", "image/jpeg", new byte[]{(byte) 0xff, (byte) 0xd8, 1});
        clearInvocations(minioClient);
        mockMvc.perform(multipart(path).file(image).with(xsrf(loginOwner()))).andExpect(status().isForbidden());
        mockMvc.perform(multipart(path).file(image).with(xsrf(loginFinance()))).andExpect(status().isForbidden());
        mockMvc.perform(multipart(path).file(image).cookie(new Cookie("SESSION", repairer.sessionId),
                new Cookie("XSRF-TOKEN", repairer.xsrfToken))).andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/repair/work-orders/" + TENANT_B_ORDER + "/attachments").file(image).with(xsrf(repairer)))
                .andExpect(status().isNotFound());
        verify(minioClient, never()).putObject(any());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_attachment WHERE work_order_id=?",
                Integer.class, UUID.fromString(assigned.get("id").asText())));
    }

    @Test
    void simultaneousUploadsCannotExceedNineAttachments() throws Exception {
        JsonNode assigned = createAssignedRepairOrder("upload-race-review");
        UUID id = UUID.fromString(assigned.get("id").asText());
        Auth repairer = loginRepairer();
        for (int i = 0; i < 8; i++) {
            seed.update("INSERT INTO work_order_attachment(id,tenant_id,community_id,work_order_id,object_key,file_name,mime_type,size_bytes,uploaded_by) VALUES(?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(), TENANT, COMMUNITY, id, "review-" + i, "review.jpg", "image/jpeg", 3, OWNER);
        }
        CountDownLatch firstWriting = new CountDownLatch(1);
        CountDownLatch allowWrite = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger writes = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation -> {
            if (writes.incrementAndGet() == 1) {
                firstWriting.countDown();
                assertTrue(allowWrite.await(5, TimeUnit.SECONDS));
            }
            return null;
        }).when(minioClient).putObject(any());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Integer> upload = () -> mockMvc.perform(
                    multipart("/api/v1/repair/work-orders/" + id + "/attachments")
                            .file(new MockMultipartFile("files", "new.jpg", "image/jpeg", new byte[]{(byte) 0xff, (byte) 0xd8, 1}))
                            .with(xsrf(repairer))).andReturn().getResponse().getStatus();
            Future<Integer> first = executor.submit(upload);
            assertTrue(firstWriting.await(5, TimeUnit.SECONDS));
            Future<Integer> second = executor.submit(upload);
            assertThrows(TimeoutException.class, () -> second.get(200, TimeUnit.MILLISECONDS));
            allowWrite.countDown();
            assertEquals(201, first.get(5, TimeUnit.SECONDS));
            assertEquals(400, second.get(5, TimeUnit.SECONDS));
        } finally {
            allowWrite.countDown();
            executor.shutdownNow();
        }
        assertEquals(9, seed.queryForObject("SELECT count(*) FROM work_order_attachment WHERE work_order_id=?", Integer.class, id));
        assertEquals(1, writes.get());
    }

    @Test
    void realHttpMultipartAcceptsTenMiBAndRejectsLargerFileWithoutWriting() throws Exception {
        JsonNode assigned = createAssignedRepairOrder("multipart-http-review");
        UUID id = UUID.fromString(assigned.get("id").asText());
        Auth repairer = loginRepairer();
        HttpResult accepted = uploadOverHttp(id, repairer, 10 * 1024 * 1024);
        assertEquals(201, accepted.statusCode(), accepted.body());
        assertEquals(10L * 1024 * 1024, seed.queryForObject("SELECT size_bytes FROM work_order_attachment WHERE work_order_id=?", Long.class, id));
        clearInvocations(minioClient);
        HttpResult rejected = uploadOverHttp(id, repairer, 10 * 1024 * 1024 + 1);
        assertEquals(400, rejected.statusCode(), rejected.body());
        assertEquals("INVALID_FILE", objectMapper.readTree(rejected.body()).get("code").asText());
        assertFalse(rejected.body().contains("Exception"));
        verify(minioClient, never()).putObject(any());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_attachment WHERE work_order_id=?", Integer.class, id));
    }

    private HttpResult uploadOverHttp(UUID id, Auth auth, int size) throws Exception {
        byte[] image = new byte[size];
        image[0] = (byte) 0xff; image[1] = (byte) 0xd8;
        String boundary = "p012-boundary";
        byte[] prefix = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"boundary.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + httpPort + "/api/v1/repair/work-orders/" + id + "/attachments").openConnection();
        connection.setConnectTimeout(30_000);
        connection.setReadTimeout(30_000);
        connection.setDoOutput(true);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Cookie", "SESSION=" + auth.sessionId + "; XSRF-TOKEN=" + auth.xsrfToken);
        connection.setRequestProperty("X-XSRF-TOKEN", auth.xsrfToken);
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        connection.setFixedLengthStreamingMode(prefix.length + image.length + suffix.length);
        try (var output = connection.getOutputStream()) {
            output.write(prefix);
            output.write(image);
            output.write(suffix);
        }
        int statusCode = connection.getResponseCode();
        var stream = statusCode >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String body = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        connection.disconnect();
        return new HttpResult(statusCode, body);
    }

    private record HttpResult(int statusCode, String body) {
    }

    private JsonNode createAssignedRepairOrder(String key) throws Exception {
        JsonNode created = createOwnerOrder(loginOwner(), key, "P012 隔离回归样本");
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        return json(mockMvc.perform(post("/api/v1/work-orders/" + created.get("id").asText() + "/assignments")
                        .with(xsrf(loginManager())).header("If-Match", created.get("version").asText())
                        .header("Idempotency-Key", key + "-assign").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repairerId\":\"" + repairerId + "\",\"reason\":\"P012 review\"}"))
                .andExpect(status().isOk()).andReturn());
    }

    @Test
    void attachmentBatchAndSizeLimitsUseInvalidFileContractCode() throws Exception {
        Auth owner = loginOwner();
        JsonNode order = json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner))
                        .header("Idempotency-Key", "limit-create")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "图片", "限制测试")))
                .andExpect(status().isCreated()).andReturn());
        String path = "/api/v1/owner/work-orders/" + order.get("id").asText() + "/attachments";
        var request = multipart(path).with(xsrf(owner));
        for (int i = 0; i < 10; i++) {
            request.file(new MockMultipartFile("files", "" + i + ".jpg", "image/jpeg", new byte[]{(byte) 0xff, (byte) 0xd8, 1}));
        }
        mockMvc.perform(request).andExpect(status().isBadRequest());
        byte[] oversized = new byte[10 * 1024 * 1024 + 1];
        oversized[0] = (byte) 0xff; oversized[1] = (byte) 0xd8;
        mockMvc.perform(multipart(path).file(new MockMultipartFile("files", "large.jpg", "image/jpeg", oversized)).with(xsrf(owner)))
                .andExpect(status().isBadRequest());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_attachment WHERE tenant_id=?", Integer.class, TENANT));
    }

    @Test
    void queryServiceRequiresTrustedTenantAndCommunityContext() throws Exception {
        Auth owner = loginOwner();
        JsonNode created = json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner))
                        .header("Idempotency-Key", "query-context-create")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "查询", "上下文测试")))
                .andExpect(status().isCreated()).andReturn());
        UUID id = UUID.fromString(created.get("id").asText());
        assertTrue(workOrderQueryService.findBrief(TENANT, COMMUNITY, id).isPresent());
        assertTrue(workOrderQueryService.findBrief(TENANT, COMMUNITY_B, id).isEmpty());
        assertTrue(workOrderQueryService.findBrief(TENANT_B, COMMUNITY, id).isEmpty());
    }

    @Test
    void managerCanCancelRejectAndSetExpectedCompletionWithVersionRules() throws Exception {
        Auth owner = loginOwner(); Auth manager = loginManager(); Auth customerService = loginCustomerService();
        JsonNode first = createOwnerOrder(owner, "m5-2-cancel", "待取消");
        JsonNode cancelled = json(mockMvc.perform(post("/api/v1/work-orders/" + first.get("id").asText() + "/cancel")
                        .with(xsrf(manager)).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"重复报修\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("CANCELLED", cancelled.get("status").asText());
        JsonNode cancelledDetail = json(mockMvc.perform(get("/api/v1/work-orders/" + first.get("id").asText()).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("CANCELLED", cancelledDetail.get("timeline").get(1).get("toState").asText());
        JsonNode second = createOwnerOrder(owner, "m5-2-reject", "待驳回");
        JsonNode rejected = json(mockMvc.perform(post("/api/v1/work-orders/" + second.get("id").asText() + "/reject")
                        .with(xsrf(manager)).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"不属于物业服务\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("REJECTED", rejected.get("status").asText());
        JsonNode third = createOwnerOrder(owner, "m5-2-expected", "待设置预计完成");
        seed.update("UPDATE work_order SET status='IN_PROGRESS' WHERE id=?", UUID.fromString(third.get("id").asText()));
        Instant beforeExpected = seed.queryForObject("SELECT updated_at FROM work_order WHERE id=?", Instant.class,
                UUID.fromString(third.get("id").asText()));
        mockMvc.perform(put("/api/v1/work-orders/" + third.get("id").asText() + "/expected-completion")
                        .with(xsrf(customerService)).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedCompletionAt\":\"2026-09-01T12:00:00Z\"}"))
                .andExpect(status().isForbidden());
        JsonNode expected = json(mockMvc.perform(put("/api/v1/work-orders/" + third.get("id").asText() + "/expected-completion")
                        .with(xsrf(manager)).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedCompletionAt\":\"2026-09-01T12:00:00Z\",\"reason\":\"排期\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, expected.get("version").asInt());
        Instant afterExpected = seed.queryForObject("SELECT updated_at FROM work_order WHERE id=?", Instant.class,
                UUID.fromString(third.get("id").asText()));
        assertNotNull(afterExpected);
        mockMvc.perform(put("/api/v1/work-orders/" + third.get("id").asText() + "/expected-completion")
                        .with(xsrf(manager)).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedCompletionAt\":\"2026-09-02T12:00:00Z\"}"))
                .andExpect(status().isConflict());
        UUID terminalId = UUID.fromString(createOwnerOrder(owner, "m5-2-terminal", "终止状态").get("id").asText());
        seed.update("UPDATE work_order SET status='CLOSED' WHERE id=?", terminalId);
        mockMvc.perform(put("/api/v1/work-orders/" + terminalId + "/expected-completion")
                        .with(xsrf(manager)).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedCompletionAt\":\"2026-09-02T12:00:00Z\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/work-orders/" + first.get("id").asText() + "/cancel")
                        .with(xsrf(manager)).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"过期版本\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void fileDownloadEnforcesFullAuthorizationMatrix() throws Exception {
        Auth owner = loginOwner(); Auth owner2 = loginOwner2(); Auth manager = loginManager();
        JsonNode order = createOwnerOrder(owner, "m5-2-file", "附件下载");
        mockMvc.perform(multipart("/api/v1/owner/work-orders/" + order.get("id").asText() + "/attachments")
                        .file(new MockMultipartFile("files", "evidence.jpg", "image/jpeg", new byte[]{(byte) 0xff, (byte) 0xd8, 1})).with(xsrf(owner)))
                .andExpect(status().isCreated());
        JsonNode detail = json(mockMvc.perform(get("/api/v1/work-orders/" + order.get("id").asText()).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        String fileId = detail.get("attachments").get(0).get("fileId").asText();
        byte[] bytes = new byte[]{1, 2, 3};
        when(minioClient.getObject(any())).thenAnswer(invocation -> new io.minio.GetObjectResponse(
                new okhttp3.Headers.Builder().build(), "property-agent-files", null, "object",
                new ByteArrayInputStream(bytes)));
        assertDownload(manager, fileId, bytes);
        assertDownload(loginCustomerService(), fileId, bytes);
        assertDownload(owner, fileId, bytes);
        assertDeniedDownload(owner2, fileId);

        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        seed.update("UPDATE work_order SET assigned_repairer_id=? WHERE id=?", repairerId, UUID.fromString(order.get("id").asText()));
        assertDownload(loginRepairer(), fileId, bytes);
        seed.update("UPDATE work_order SET assigned_repairer_id=NULL WHERE id=?", UUID.fromString(order.get("id").asText()));
        assertDeniedDownload(loginRepairer(), fileId);
        assertDeniedDownload(loginFinance(), fileId);
        assertDeniedDownload(manager, TENANT_B_FILE.toString());
        assertDeniedDownload(manager, UUID.randomUUID().toString());

        when(minioClient.getObject(any())).thenThrow(new RuntimeException("storage down"));
        mockMvc.perform(get("/api/v1/files/" + fileId).with(xsrf(manager)))
                .andExpect(status().isInternalServerError())
                .andExpect(result -> assertEquals("INTERNAL_ERROR", json(result).get("code").asText()));
    }

    @Test
    void repairLifecycleAndManagementInspectionFollowStateMachine() throws Exception {
        Auth owner = loginOwner(); Auth manager = loginManager(); Auth repairer = loginRepairer();
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        JsonNode created = createOwnerOrder(owner, "m5-3-lifecycle", "维修闭环");
        JsonNode assigned = json(mockMvc.perform(post("/api/v1/work-orders/" + created.get("id").asText() + "/assignments")
                        .with(xsrf(manager)).header("If-Match", "0").header("Idempotency-Key", "assign-lifecycle")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"repairerId\":\"" + repairerId + "\",\"reason\":\"唯一匹配\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PENDING_ACCEPTANCE", assigned.get("status").asText());
        JsonNode accepted = json(mockMvc.perform(post("/api/v1/repair/work-orders/" + created.get("id").asText() + "/accept")
                        .with(xsrf(repairer)).header("If-Match", "1"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("IN_PROGRESS", accepted.get("status").asText());
        assertEquals("1-101", accepted.get("unitName").asText());
        assertTrue(accepted.get("unitAddress").asText().contains("1号楼"));
        assertEquals("ACCEPTED", seed.queryForObject("SELECT status FROM work_order_assignment WHERE work_order_id=?", String.class, UUID.fromString(created.get("id").asText())));
        assertNotNull(seed.queryForObject("SELECT accepted_at FROM work_order_assignment WHERE work_order_id=?", Object.class, UUID.fromString(created.get("id").asText())));
        mockMvc.perform(post("/api/v1/repair/work-orders/" + created.get("id").asText() + "/progress")
                        .with(xsrf(repairer)).contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"已完成现场检查\"}"))
                .andExpect(status().isCreated());
        JsonNode completed = json(mockMvc.perform(post("/api/v1/repair/work-orders/" + created.get("id").asText() + "/complete")
                        .with(xsrf(repairer)).header("If-Match", "2").contentType(MediaType.APPLICATION_JSON).content("{\"summary\":\"更换阀门\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("PENDING_INSPECTION", completed.get("status").asText());
        JsonNode closed = json(mockMvc.perform(post("/api/v1/work-orders/" + created.get("id").asText() + "/inspection")
                        .with(xsrf(manager)).header("If-Match", "3").contentType(MediaType.APPLICATION_JSON).content("{\"passed\":true,\"comment\":\"验收通过\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("CLOSED", closed.get("status").asText());
        JsonNode feedback = json(mockMvc.perform(post("/api/v1/owner/work-orders/" + created.get("id").asText() + "/feedback")
                        .with(xsrf(owner)).header("If-Match", "4").contentType(MediaType.APPLICATION_JSON).content("{\"satisfied\":false,\"comment\":\"仍然漏水\"}"))
                .andExpect(status().isOk()).andReturn());
        JsonNode feedbackDetail = json(mockMvc.perform(get("/api/v1/owner/work-orders/" + created.get("id").asText()).with(xsrf(owner)))
                .andExpect(status().isOk()).andReturn());
        assertTrue(feedbackDetail.get("reopenRequested").asBoolean());
        JsonNode reopened = json(mockMvc.perform(post("/api/v1/work-orders/" + created.get("id").asText() + "/confirm-reopen")
                        .with(xsrf(manager)).header("If-Match", "5").contentType(MediaType.APPLICATION_JSON).content("{\"approved\":true,\"comment\":\"安排复修\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("IN_PROGRESS", reopened.get("status").asText());
    }

    @Test
    void inspectionFailureRejectsUnauthorizedRoleAndRepeatedTransition() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        Auth repairer = loginRepairer();
        JsonNode completed = completeForInspection(owner, manager, repairer, "inspection-negative");
        String workOrderId = completed.get("id").asText();
        String pendingVersion = completed.get("version").asText();

        mockMvc.perform(post("/api/v1/work-orders/" + workOrderId + "/inspection")
                        .with(xsrf(loginFinance())).header("If-Match", pendingVersion)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passed\":true,\"comment\":\"越权验收\"}"))
                .andExpect(status().isForbidden());
        assertEquals("PENDING_INSPECTION", seed.queryForObject(
                "SELECT status FROM work_order WHERE id=?", String.class, UUID.fromString(workOrderId)));

        JsonNode returned = json(mockMvc.perform(post("/api/v1/work-orders/" + workOrderId + "/inspection")
                        .with(xsrf(loginCustomerService())).header("If-Match", pendingVersion)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passed\":false,\"comment\":\"仍有渗漏，退回维修\"}"))
                .andExpect(status().isOk()).andReturn());
        assertEquals("IN_PROGRESS", returned.get("status").asText());

        JsonNode repeated = json(mockMvc.perform(post("/api/v1/work-orders/" + workOrderId + "/inspection")
                        .with(xsrf(manager)).header("If-Match", returned.get("version").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passed\":true,\"comment\":\"重复验收\"}"))
                .andExpect(status().isConflict()).andReturn());
        assertEquals("STATE_CONFLICT", repeated.get("code").asText());
        assertEquals(1, seed.queryForObject(
                "SELECT count(*) FROM work_order_event WHERE work_order_id=? AND action='INSPECTION_FAILED'",
                Integer.class, UUID.fromString(workOrderId)));
    }

    @Test
    void manualAssignmentCandidatesExposeOnlyEligibleNamesAndIdsWithinTrustedScope() throws Exception {
        UUID otherCommunity = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE')", otherCommunity, TENANT, "其他小区");
        UUID inactive = seedAssignmentCandidate(TENANT, COMMUNITY, "inactive-candidate", "DISABLED", "ROLE-004");
        UUID foreign = seedAssignmentCandidate(TENANT_B, COMMUNITY_B, "foreign-candidate", "ACTIVE", "ROLE-004");
        UUID other = seedAssignmentCandidate(TENANT, otherCommunity, "other-candidate", "ACTIVE", "ROLE-004");
        UUID expired = seedAssignmentCandidate(TENANT, COMMUNITY, "expired-candidate", "ACTIVE", "ROLE-004");
        seed.update("UPDATE role_assignment SET effective_to=CURRENT_DATE WHERE account_id=?", expired);
        UUID repairer = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        for (Auth auth : new Auth[]{loginManager(), loginCustomerService()}) {
            JsonNode candidates = json(mockMvc.perform(get("/api/v1/work-orders/repairer-candidates")
                            .param("tenantId", TENANT_B.toString()).param("communityId", COMMUNITY_B.toString())
                            .with(xsrf(auth))).andExpect(status().isOk()).andReturn());
            assertEquals(1, candidates.size());
            assertEquals(2, candidates.get(0).size());
            assertEquals(repairer.toString(), candidates.get(0).get("id").asText());
            assertEquals("维修师傅", candidates.get(0).get("name").asText());
            assertFalse(candidates.toString().contains(inactive.toString()));
            assertFalse(candidates.toString().contains(foreign.toString()));
            assertFalse(candidates.toString().contains(other.toString()));
        }
        mockMvc.perform(get("/api/v1/admin/accounts").with(xsrf(loginCustomerService())))
                .andExpect(status().isForbidden());
        for (Auth auth : new Auth[]{loginFinance(), loginRepairer(), loginOwner()}) {
            mockMvc.perform(get("/api/v1/work-orders/repairer-candidates").with(xsrf(auth)))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/api/v1/work-orders/repairer-candidates")).andExpect(status().isUnauthorized());
    }

    @Test
    void manualAssignmentWithoutRecommendationValidatesCandidateForEveryRiskBranch() throws Exception {
        Auth owner = loginOwner(), staff = loginCustomerService();
        UUID disabled = seedAssignmentCandidate(TENANT, COMMUNITY, "disabled-selected", "DISABLED", "ROLE-004");
        UUID foreign = seedAssignmentCandidate(TENANT_B, COMMUNITY_B, "foreign-selected", "ACTIVE", "ROLE-004");
        UUID otherCommunity = UUID.randomUUID();
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE')", otherCommunity, TENANT, "其他派单小区");
        UUID other = seedAssignmentCandidate(TENANT, otherCommunity, "other-selected", "ACTIVE", "ROLE-004");
        UUID finance = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-finance'", UUID.class);
        UUID valid = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        for (String risk : new String[]{"NORMAL", "EMERGENCY", "L3_RISK"}) {
            JsonNode order = createOwnerOrder(owner, "manual-select-" + risk, "人工选择人员");
            UUID id = UUID.fromString(order.get("id").asText());
            seed.update("UPDATE work_order SET risk_level=? WHERE id=?", risk, id);
            for (UUID invalid : new UUID[]{disabled, foreign, other, finance}) {
                mockMvc.perform(post("/api/v1/work-orders/" + id + "/assignments").with(xsrf(staff))
                                .header("If-Match", "0").header("Idempotency-Key", "invalid-" + risk + invalid)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"repairerId\":\"" + invalid + "\",\"reason\":\"资格测试\"}"))
                        .andExpect(status().isConflict());
            }
            mockMvc.perform(post("/api/v1/work-orders/" + id + "/assignments").with(xsrf(staff))
                            .header("If-Match", "0").header("Idempotency-Key", "valid-" + risk)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"repairerId\":\"" + valid + "\",\"reason\":\"人工派单\"}"))
                    .andExpect(risk.equals("NORMAL") ? status().isOk() : status().isAccepted());
            assertEquals(risk.equals("NORMAL") ? "PENDING_ACCEPTANCE" : "PENDING_ASSIGNMENT",
                    seed.queryForObject("SELECT status FROM work_order WHERE id=?", String.class, id));
            assertEquals(risk.equals("NORMAL") ? 1 : 0,
                    seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?", Integer.class, id));
            if (risk.equals("NORMAL")) {
                mockMvc.perform(post("/api/v1/work-orders/" + id + "/assignments").with(xsrf(staff))
                                .header("If-Match", "1").header("Idempotency-Key", "new-key-after-assignment")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"repairerId\":\"" + valid + "\",\"reason\":\"重复派单\"}"))
                        .andExpect(status().isConflict());
            }
        }
    }

    private UUID seedAssignmentCandidate(UUID tenant, UUID community, String username, String status, String role) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO internal_account(id,tenant_id,community_id,username,display_name,password_hash,status,version) VALUES(?,?,?,?,?,?,?,0)",
                id, tenant, community, username, "候选维修员", passwordEncoder.encode(MANAGER_PASSWORD), status);
        seed.update("INSERT INTO role_assignment(id,account_id,tenant_id,role) VALUES(?,?,?,?)", UUID.randomUUID(), id, tenant, role);
        return id;
    }

    @Test
    void assignmentL1IdempotencyReplaysTheOriginalSnapshot() throws Exception {
        Auth owner = loginOwner(); Auth manager = loginManager(); Auth repairer = loginRepairer();
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        JsonNode order = createOwnerOrder(owner, "m5-3-l1-idempotency", "L1 幂等");
        String body = "{\"repairerId\":\"" + repairerId + "\",\"reason\":\"唯一匹配\"}";
        MvcResult firstResult = mockMvc.perform(post("/api/v1/work-orders/" + order.get("id").asText() + "/assignments")
                        .with(xsrf(manager)).header("If-Match", "0").header("Idempotency-Key", "l1-snapshot")
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        String firstBody = firstResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        MvcResult replayResult = mockMvc.perform(post("/api/v1/work-orders/" + order.get("id").asText() + "/assignments")
                        .with(xsrf(manager)).header("If-Match", "0").header("Idempotency-Key", "l1-snapshot")
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        assertEquals(firstBody, replayResult.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals("true", replayResult.getResponse().getHeader("Idempotency-Replayed"));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?", Integer.class, UUID.fromString(order.get("id").asText())));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM work_order_event WHERE work_order_id=?", Integer.class, UUID.fromString(order.get("id").asText())));
        mockMvc.perform(post("/api/v1/repair/work-orders/" + order.get("id").asText() + "/accept").with(xsrf(repairer)).header("If-Match", "1"))
                .andExpect(status().isOk());
        MvcResult afterAccept = mockMvc.perform(post("/api/v1/work-orders/" + order.get("id").asText() + "/assignments")
                        .with(xsrf(manager)).header("If-Match", "0").header("Idempotency-Key", "l1-snapshot")
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        assertEquals(firstBody, afterAccept.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode conflict = json(mockMvc.perform(post("/api/v1/work-orders/" + order.get("id").asText() + "/assignments")
                        .with(xsrf(manager)).header("If-Match", "0").header("Idempotency-Key", "l1-snapshot")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"repairerId\":\"" + repairerId + "\",\"reason\":\"不同载荷\"}"))
                .andExpect(status().isConflict()).andReturn());
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.get("code").asText());
    }

    @Test
    void l3AssignmentCreatesAndReplaysOneRealWorkItemWithoutDispatchSideEffects() throws Exception {
        Auth owner = loginOwner(); Auth manager = loginManager();
        JsonNode order = createOwnerOrder(owner, "m5-3-l3-idempotency", "L3 幂等");
        UUID id = UUID.fromString(order.get("id").asText());
        seed.update("UPDATE work_order SET risk_level='L3_RISK', l3_reason='燃气风险' WHERE id=?", id);
        JsonNode first = json(mockMvc.perform(post("/api/v1/work-orders/" + id + "/assignments").with(xsrf(manager))
                        .header("If-Match", "0").header("Idempotency-Key", "l3-one").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"L3 转人工\"}" )).andExpect(status().isAccepted()).andReturn());
        String workItemId = first.get("workItemId").asText();
        assertTrue(!workItemId.isBlank());
        JsonNode replay = json(mockMvc.perform(post("/api/v1/work-orders/" + id + "/assignments").with(xsrf(manager))
                        .header("If-Match", "0").header("Idempotency-Key", "l3-one").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"L3 转人工\"}" )).andExpect(status().isAccepted()).andReturn());
        assertEquals(workItemId, replay.get("workItemId").asText());
        JsonNode secondKey = json(mockMvc.perform(post("/api/v1/work-orders/" + id + "/assignments").with(xsrf(manager))
                        .header("If-Match", "0").header("Idempotency-Key", "l3-two").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"另一网络重试\"}" )).andExpect(status().isAccepted()).andReturn());
        assertEquals(workItemId, secondKey.get("workItemId").asText());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_item WHERE tenant_id=? AND object_id=? AND type='L3_CASE'", Integer.class, TENANT, id));
        assertEquals("PENDING_ASSIGNMENT", seed.queryForObject("SELECT status FROM work_order WHERE id=?", String.class, id));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?", Integer.class, id));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_event WHERE work_order_id=?", Integer.class, id));
    }

    @Test
    void emergencyAssignmentCreatesAndApprovesRealL2Request() throws Exception {
        Auth owner = loginOwner(); Auth manager = loginManager();
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        JsonNode order = createOwnerOrder(owner, "m5-4-l2", "紧急派单"); UUID id = UUID.fromString(order.get("id").asText());
        seed.update("UPDATE work_order SET risk_level='EMERGENCY' WHERE id=?", id);
        JsonNode deferred = json(mockMvc.perform(post("/api/v1/work-orders/" + id + "/assignments").with(xsrf(manager))
                        .header("If-Match", "0").header("Idempotency-Key", "l2-request")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"repairerId\":\"" + repairerId + "\",\"reason\":\"紧急需审批\"}"))
                .andExpect(status().isAccepted()).andReturn());
        UUID approvalId = UUID.fromString(deferred.get("approvalRequestId").asText());
        assertEquals("PENDING_APPROVAL", deferred.get("outcome").asText());
        assertEquals("PENDING", json(mockMvc.perform(get("/api/v1/approval-requests/" + approvalId).with(xsrf(manager))).andExpect(status().isOk()).andReturn()).get("status").asText());
        UUID managerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-manager'", UUID.class);
        String scopeHeader = "X-Expected-Approval-Scope";
        String expectedScope = managerId + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001";
        String approvalPath = "/api/v1/approval-requests/" + approvalId + "/approve";
        String comment = "{\"comment\":\"经理批准\"}";
        mockMvc.perform(post(approvalPath).with(xsrf(manager))
                        .header("If-Match", "9").header("Idempotency-Key", "approve-l2").header(scopeHeader, expectedScope)
                        .contentType(MediaType.APPLICATION_JSON).content(comment))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        JsonNode approved = json(mockMvc.perform(post(approvalPath).with(xsrf(manager))
                        .header("If-Match", "0").header("Idempotency-Key", "approve-l2").header(scopeHeader, expectedScope)
                        .contentType(MediaType.APPLICATION_JSON).content(comment))
                .andExpect(status().isOk()).andReturn());
        assertEquals("APPROVED", approved.get("status").asText());
        mockMvc.perform(post(approvalPath).with(xsrf(manager))
                        .header("If-Match", "0").header("Idempotency-Key", "approve-l2")
                        .header(scopeHeader, UUID.randomUUID() + "/" + TENANT + "/" + COMMUNITY + "/ROLE-001")
                        .contentType(MediaType.APPLICATION_JSON).content(comment))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("APPROVAL_SESSION_CHANGED"))
                .andExpect(header().doesNotExist("Idempotency-Replayed"));
        mockMvc.perform(post(approvalPath).with(xsrf(manager))
                        .header("If-Match", "0").header("Idempotency-Key", "approve-l2")
                        .contentType(MediaType.APPLICATION_JSON).content(comment))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.status").value("APPROVED"));
        assertEquals("PENDING_ACCEPTANCE", seed.queryForObject("SELECT status FROM work_order WHERE id=?", String.class, id));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?", Integer.class, id));
    }

    @Test
    void concurrentWorkOrderApproveAndCancelAvoidCrossModuleDeadlock() throws Exception {
        Auth owner = loginOwner();
        Auth requestManager = loginManager();
        Auth approveManager = loginManager();
        Auth cancelManager = loginManager();
        UUID repairerId = seed.queryForObject(
                "SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        JsonNode order = createOwnerOrder(owner, "m5-lock-order", "锁顺序测试");
        UUID workOrderId = UUID.fromString(order.get("id").asText());
        seed.update("UPDATE work_order SET risk_level='EMERGENCY' WHERE id=?", workOrderId);
        JsonNode deferred = json(mockMvc.perform(post("/api/v1/work-orders/" + workOrderId + "/assignments")
                        .with(xsrf(requestManager)).header("If-Match", "0")
                        .header("Idempotency-Key", "lock-order-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repairerId\":\"" + repairerId + "\",\"reason\":\"并发审批\"}"))
                .andExpect(status().isAccepted()).andReturn());
        UUID approvalId = UUID.fromString(deferred.get("approvalRequestId").asText());

        CountDownLatch cancelBeforeInvalidation = new CountDownLatch(1);
        CountDownLatch allowCancellationToInvalidate = new CountDownLatch(1);
        doAnswer(invocation -> {
            cancelBeforeInvalidation.countDown();
            if (!allowCancellationToInvalidate.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待继续取消失效超时");
            }
            return invocation.callRealMethod();
        }).when(approvalCoordinationSpy).invalidatePending(
                eq(TENANT), eq(COMMUNITY), eq(workOrderId), anyString());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> cancelFuture = executor.submit(() -> mockMvc.perform(
                            post("/api/v1/work-orders/" + workOrderId + "/cancel")
                                    .with(xsrf(cancelManager)).header("If-Match", "0")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"reason\":\"并发取消\"}"))
                    .andReturn().getResponse().getStatus());
            assertTrue(cancelBeforeInvalidation.await(5, TimeUnit.SECONDS),
                    "取消事务应在工单更新后、审批失效前暂停");

            Future<Integer> approveFuture = executor.submit(() -> mockMvc.perform(
                            post("/api/v1/approval-requests/" + approvalId + "/approve")
                                    .with(xsrf(approveManager)).header("If-Match", "0")
                                    .header("Idempotency-Key", "lock-order-approve")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"comment\":\"批准派单\"}"))
                    .andReturn().getResponse().getStatus());
            assertThrows(TimeoutException.class,
                    () -> approveFuture.get(300, TimeUnit.MILLISECONDS),
                    "审批应等待取消事务持有的工单行锁");

            allowCancellationToInvalidate.countDown();
            assertEquals(200, cancelFuture.get(5, TimeUnit.SECONDS));
            assertEquals(409, approveFuture.get(5, TimeUnit.SECONDS));
        } finally {
            allowCancellationToInvalidate.countDown();
            executor.shutdownNow();
        }

        assertEquals("CANCELLED", seed.queryForObject(
                "SELECT status FROM work_order WHERE id=?", String.class, workOrderId));
        assertEquals("INVALIDATED", seed.queryForObject(
                "SELECT status FROM approval_request WHERE id=?", String.class, approvalId));
        assertEquals(0, seed.queryForObject(
                "SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                Integer.class, workOrderId));
    }

    private void assertDownload(Auth auth, String fileId, byte[] expectedBytes) throws Exception {
        var result = mockMvc.perform(get("/api/v1/files/" + fileId).with(xsrf(auth)))
                .andExpect(status().isOk())
                .andExpect(mvc -> assertTrue(mvc.getResponse().getHeader("Content-Disposition").contains("evidence.jpg")))
                .andExpect(mvc -> assertEquals("image/jpeg", mvc.getResponse().getContentType()))
                .andReturn();
        assertTrue(java.util.Arrays.equals(expectedBytes, result.getResponse().getContentAsByteArray()));
    }

    private void assertDeniedDownload(Auth auth, String fileId) throws Exception {
        clearInvocations(minioClient);
        mockMvc.perform(get("/api/v1/files/" + fileId).with(xsrf(auth)))
                .andExpect(status().isNotFound())
                .andExpect(result -> assertEquals("NOT_FOUND", json(result).get("code").asText()));
        verify(minioClient, never()).getObject(any());
    }

    private JsonNode createOwnerOrder(Auth owner, String key, String description) throws Exception {
        return json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner)).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "维修", description)))
                .andExpect(status().isCreated()).andReturn());
    }

    private JsonNode completeForInspection(Auth owner, Auth manager, Auth repairer, String key) throws Exception {
        JsonNode created = createOwnerOrder(owner, key, "待验收工单");
        UUID repairerId = seed.queryForObject(
                "SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        JsonNode assigned = json(mockMvc.perform(post("/api/v1/work-orders/" + created.get("id").asText() + "/assignments")
                        .with(xsrf(manager)).header("If-Match", created.get("version").asText())
                        .header("Idempotency-Key", key + "-assign")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repairerId\":\"" + repairerId + "\",\"reason\":\"唯一匹配\"}"))
                .andExpect(status().isOk()).andReturn());
        JsonNode accepted = json(mockMvc.perform(post("/api/v1/repair/work-orders/" + created.get("id").asText() + "/accept")
                        .with(xsrf(repairer)).header("If-Match", assigned.get("version").asText()))
                .andExpect(status().isOk()).andReturn());
        return json(mockMvc.perform(post("/api/v1/repair/work-orders/" + created.get("id").asText() + "/complete")
                        .with(xsrf(repairer)).header("If-Match", accepted.get("version").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"summary\":\"维修完成，等待验收\"}"))
                .andExpect(status().isOk()).andReturn());
    }

    @Test
    void combinedListFiltersResolveAcrossPublicModuleQueries() throws Exception {
        Auth manager = loginManager();
        mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager)).header("Idempotency-Key", "filter-create")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "filter", "筛选测试")))
                .andExpect(status().isCreated());
        assertListTotal(manager, "WO", 1);
        assertListTotal(manager, "1-101", 1);
        assertListTotal(manager, "张三", 1);
        assertListTotal(manager, "13800000001", 1);
        assertListTotal(manager, "no-such-filter", 0);
        assertListTotal(manager, "1-101", 1, "buildingId", BUILDING.toString());
        assertListTotal(manager, "1-101", 1, "unitId", UNIT.toString());
    }

    @Test
    void workOrderStatisticsReturnsShanghaiTrendAndCurrentSlaSnapshotForAllowedRoles() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        Auth customerService = loginCustomerService();
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        Instant asOf = Instant.parse("2026-09-28T12:00:00Z");
        when(clock.instant()).thenReturn(asOf);
        LocalDate today = asOf.atZone(shanghai).toLocalDate();

        Instant shanghaiStartBoundary = today.minusDays(6).atTime(0, 15).atZone(shanghai).toInstant();
        seedStatisticsOrder(owner, "statistics-trend-start", "PENDING_ASSIGNMENT", shanghaiStartBoundary,
                null, null, null);
        seedStatisticsOrder(owner, "statistics-trend-today", "PENDING_ASSIGNMENT", asOf,
                null, null, null);
        Instant outsideWindow = today.minusDays(7).atStartOfDay(shanghai).toInstant().minusSeconds(1);
        seedStatisticsOrder(owner, "statistics-outside", "PENDING_ASSIGNMENT", outsideWindow,
                null, null, null);

        seedStatisticsOrder(owner, "statistics-acceptance-overdue", "PENDING_ACCEPTANCE", asOf,
                null, null, asOf.minusSeconds(31 * 60L));
        seedStatisticsOrder(owner, "statistics-acceptance-incomplete", "PENDING_ACCEPTANCE", asOf,
                null, null, null);
        seedStatisticsOrder(owner, "statistics-progress-overdue", "IN_PROGRESS", asOf,
                asOf.minusSeconds(1), null, null);
        seedStatisticsOrder(owner, "statistics-progress-incomplete", "IN_PROGRESS", asOf,
                null, null, null);
        seedStatisticsOrder(owner, "statistics-inspection-overdue", "PENDING_INSPECTION", asOf,
                null, asOf.minusSeconds(25 * 60 * 60L), null);
        seedStatisticsOrder(owner, "statistics-inspection-incomplete", "PENDING_INSPECTION", asOf,
                null, null, null);
        seedStatisticsOrder(owner, "statistics-terminal", "CLOSED", asOf,
                asOf.minusSeconds(60), asOf.minusSeconds(60 * 60L), null);
        seedStatisticsOrder(owner, "statistics-acceptance-within-threshold", "PENDING_ACCEPTANCE", asOf,
                null, null, asOf.minusSeconds(29 * 60L));
        seedStatisticsOrder(owner, "statistics-progress-within-threshold", "IN_PROGRESS", asOf,
                asOf.plusSeconds(60), null, null);
        seedStatisticsOrder(owner, "statistics-inspection-within-threshold", "PENDING_INSPECTION", asOf,
                null, asOf.minusSeconds(23 * 60 * 60L), null);

        JsonNode result = json(mockMvc.perform(get("/api/v1/work-orders/statistics").with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("Asia/Shanghai", result.get("timeZone").asText());
        assertEquals(today.minusDays(6).toString(), result.get("trendStartDate").asText());
        assertEquals(today.toString(), result.get("trendEndDate").asText());
        assertEquals(7, result.get("dailyCreatedTrend").size());
        assertEquals(1, result.get("dailyCreatedTrend").get(0).get("count").asInt());
        for (int day = 1; day < 6; day++) {
            JsonNode bucket = result.get("dailyCreatedTrend").get(day);
            assertEquals(today.minusDays(6 - day).toString(), bucket.get("date").asText());
            assertEquals(0, bucket.get("count").asInt());
        }
        assertEquals(11, result.get("dailyCreatedTrend").get(6).get("count").asInt());
        assertEquals(3, result.get("slaSnapshot").get("overdueCount").asInt());
        assertEquals(3, result.get("slaSnapshot").get("incompleteTimeFactCount").asInt());
        assertNotNull(result.get("slaSnapshot").get("asOf").asText());

        mockMvc.perform(get("/api/v1/work-orders/statistics").with(xsrf(customerService)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/work-orders/statistics").with(xsrf(loginFinance())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/work-orders/statistics").with(xsrf(loginRepairer())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/work-orders/statistics").with(xsrf(owner)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/work-orders/statistics"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void workOrderStatisticsReturnsServerErrorWhenAggregateQueryFails() throws Exception {
        doThrow(new DataAccessResourceFailureException("统计查询测试故障"))
                .when(workOrderRepositorySpy).countDailyCreated(any(UUID.class), any(UUID.class), any(Instant.class), any(Instant.class));
        mockMvc.perform(get("/api/v1/work-orders/statistics").with(xsrf(loginManager())))
                .andExpect(status().isInternalServerError());
    }

    private void seedStatisticsOrder(Auth owner, String key, String status, Instant createdAt,
            Instant expectedCompletionAt, Instant completedAt, Instant assignedAt) throws Exception {
        JsonNode created = createOwnerOrder(owner, key, "统计验收样本 " + key);
        UUID id = UUID.fromString(created.get("id").asText());
        UUID repairerId = seed.queryForObject(
                "SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        seed.update("UPDATE work_order SET status=?,created_at=?,expected_completion_at=?,completed_at=?,assigned_repairer_id=? WHERE id=?",
                status, Timestamp.from(createdAt), expectedCompletionAt == null ? null : Timestamp.from(expectedCompletionAt),
                completedAt == null ? null : Timestamp.from(completedAt), assignedAt == null ? null : repairerId, id);
        if (assignedAt != null) {
            UUID managerId = seed.queryForObject(
                    "SELECT id FROM internal_account WHERE username='wo-manager'", UUID.class);
            seed.update("INSERT INTO work_order_assignment(id,tenant_id,community_id,work_order_id,repairer_id,assigned_by_type,assigned_by,reason,assigned_at,status)"
                            + " VALUES(?,?,?,?,?,'STAFF',?,'统计测试派单',?,'ASSIGNED')",
                    UUID.randomUUID(), TENANT, COMMUNITY, id, repairerId, managerId, Timestamp.from(assignedAt));
        }
    }

    @Test
    void idempotencyKeyValidationUsesContractErrorCode() throws Exception {
        Auth manager = loginManager();
        JsonNode blank = json(mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager)).header("Idempotency-Key", "")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "x", "空 key")))
                .andExpect(status().isBadRequest()).andReturn());
        assertEquals("VALIDATION_FAILED", blank.get("code").asText());
        JsonNode tooLong = json(mockMvc.perform(post("/api/v1/work-orders").with(xsrf(manager)).header("Idempotency-Key", "x".repeat(65))
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "x", "超长 key")))
                .andExpect(status().isBadRequest()).andReturn());
        assertEquals("VALIDATION_FAILED", tooLong.get("code").asText());
    }

    @Test
    void batchAssignmentReturnsOrderedPerItemResultsAndReplaysWithoutDuplicateSideEffects() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        UUID orderId = seedBatchAssignableOrder(owner, "batch-assign-success", "批量成功样本");
        UUID foreignOrMissingId = TENANT_B_ORDER;
        String batchKey = "batch-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", foreignOrMissingId, "version", "0",
                        "itemIdempotencyKey", "item-" + UUID.randomUUID(), "reason", "跨租户对象不得泄露"),
                java.util.Map.of("workOrderId", orderId, "version", "0",
                        "itemIdempotencyKey", "item-" + UUID.randomUUID(), "reason", "安排维修人员处理"))));

        String path = "/api/v1/work-orders/batch-assignments";
        JsonNode accepted = json(mockMvc.perform(post(path).with(xsrf(manager)).header("Idempotency-Key", batchKey)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn());
        assertEquals("RUNNING", accepted.get("status").asText());
        assertEquals("PENDING", accepted.get("items").get(1).get("status").asText());
        assertEquals("跨租户对象不得泄露", seed.queryForObject("SELECT payload->'items'->0->>'reason' FROM workflow_task WHERE correlation_id=?",
                String.class, accepted.get("batchId").asText()));
        workerDispatcher.poll();
        String batchId = accepted.get("batchId").asText();
        JsonNode progress = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchId)
                        .with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("COMPLETED", progress.get("status").asText());
        assertEquals(foreignOrMissingId.toString(), progress.get("items").get(0).get("workOrderId").asText());
        assertEquals("FAILED", progress.get("items").get(0).get("status").asText());
        assertEquals("NOT_FOUND", progress.get("items").get(0).get("error").get("code").asText());
        assertEquals("SUCCEEDED", progress.get("items").get(1).get("status").asText());
        assertEquals("PENDING_ACCEPTANCE", progress.get("items").get(1).get("workOrder").get("status").asText());
        assertTrue(seed.queryForObject("SELECT bool_and(payload->>'reasonScrubbed'='true') FROM workflow_task WHERE correlation_id=?",
                Boolean.class, batchId));
        UUID redeliveryId = UUID.randomUUID();
        String tombstone = seed.queryForObject("SELECT payload::text FROM workflow_task WHERE correlation_id=? LIMIT 1",
                String.class, batchId);
        seed.update("INSERT INTO workflow_task(id,tenant_id,community_id,type,payload,payload_version,business_key,status,attempts,"
                        + "correlation_id,created_at,updated_at,available_at,max_attempts) "
                        + "VALUES(?,?,?,'batch_work_order_assignment',?::jsonb,'v1',?,'PENDING',0,?,now(),now(),now(),10)",
                redeliveryId, TENANT, COMMUNITY, tombstone, "redelivery:" + redeliveryId, batchId);
        for (int attempt = 0; attempt < 5; attempt++) workerDispatcher.poll();
        assertEquals("SUCCEEDED", seed.queryForObject("SELECT status FROM workflow_task WHERE id=?", String.class, redeliveryId));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                Integer.class, orderId));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?",
                Integer.class, batchId));

        JsonNode replay = json(mockMvc.perform(post(path).with(xsrf(manager)).header("Idempotency-Key", batchKey)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn());
        assertEquals(accepted.get("batchId").asText(), replay.get("batchId").asText());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                Integer.class, orderId));
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?",
                Integer.class, batchId));

        String changedBody = body.replace("安排维修人员处理", "变更载荷必须冲突");
        JsonNode conflict = json(mockMvc.perform(post(path).with(xsrf(manager)).header("Idempotency-Key", batchKey)
                        .contentType(MediaType.APPLICATION_JSON).content(changedBody))
                .andExpect(status().isConflict()).andReturn());
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.get("code").asText());
    }

    @Test
    void batchAssignmentManualRetryAllowsThreeAttemptsAfterAutomaticCapAndThenStops() throws Exception {
        Auth manager = loginManager();
        String batchKey = "batch-audit-failure-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", TENANT_B_ORDER, "version", "0",
                        "itemIdempotencyKey", "item-audit-failure-" + UUID.randomUUID(), "reason", "失败尝试不泄露对象"))));
        seed.execute("CREATE FUNCTION fail_batch_assignment_audit() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.action LIKE 'BATCH_WORK_ORDER_ASSIGNMENT%' THEN RAISE EXCEPTION 'injected batch audit failure'; END IF; RETURN NEW; END $$");
        seed.execute("CREATE TRIGGER fail_batch_assignment_audit BEFORE INSERT ON audit_event "
                + "FOR EACH ROW EXECUTE FUNCTION fail_batch_assignment_audit()");
        String batchId;
        UUID failedTaskId;
        try {
            JsonNode accepted = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager)).header("Idempotency-Key", batchKey)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isAccepted()).andReturn());
            batchId = accepted.get("batchId").asText();
            seed.update("UPDATE workflow_task SET attempts=0,max_attempts=1,available_at=now()-interval '1 second' WHERE correlation_id=?", batchId);
            workerDispatcher.poll();
            assertEquals("RUNNING", seed.queryForObject("SELECT status FROM work_order_assignment_batch WHERE batch_id=?::uuid",
                    String.class, batchId));
            assertEquals("PENDING", seed.queryForObject("SELECT status FROM work_order_assignment_batch_item WHERE batch_id=?::uuid",
                    String.class, batchId));
            assertEquals(0, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=? AND action LIKE 'BATCH_WORK_ORDER_ASSIGNMENT%'",
                    Integer.class, batchId));

            assertTrue(seed.queryForObject("SELECT payload->>'items' IS NOT NULL FROM workflow_task WHERE correlation_id=?",
                    Boolean.class, batchId));
            assertFalse(seed.queryForObject("SELECT last_error LIKE '%失败尝试不泄露对象%' FROM workflow_task WHERE correlation_id=?",
                    Boolean.class, batchId));
            failedTaskId = seed.queryForObject("SELECT id FROM failed_task WHERE correlation_id=?", UUID.class, batchId);
            assertTrue(seed.queryForObject("SELECT retryable FROM failed_task WHERE id=?", Boolean.class, failedTaskId));
            assertEquals(0, seed.queryForObject("SELECT manual_retry_count FROM failed_task WHERE id=?", Integer.class, failedTaskId));
            assertEquals(3, seed.queryForObject("SELECT manual_retry_limit FROM failed_task WHERE id=?", Integer.class, failedTaskId));
            String firstFailedVersion = seed.queryForObject("SELECT version::text FROM failed_task WHERE id=?", String.class, failedTaskId);
            CountDownLatch retryReady = new CountDownLatch(2);
            CountDownLatch retryStart = new CountDownLatch(1);
            ExecutorService retryPool = Executors.newFixedThreadPool(2);
            try {
                Future<Integer> retryOne = retryPool.submit(() -> {
                    retryReady.countDown();
                    retryStart.await();
                    return mockMvc.perform(post("/api/v1/failed-tasks/" + failedTaskId + "/retry").with(xsrf(manager))
                                    .header("Idempotency-Key", "retry-batch-concurrent-a-" + UUID.randomUUID())
                                    .header("If-Match", firstFailedVersion))
                            .andReturn().getResponse().getStatus();
                });
                Future<Integer> retryTwo = retryPool.submit(() -> {
                    retryReady.countDown();
                    retryStart.await();
                    return mockMvc.perform(post("/api/v1/failed-tasks/" + failedTaskId + "/retry").with(xsrf(manager))
                                    .header("Idempotency-Key", "retry-batch-concurrent-b-" + UUID.randomUUID())
                                    .header("If-Match", firstFailedVersion))
                            .andReturn().getResponse().getStatus();
                });
                assertTrue(retryReady.await(10, TimeUnit.SECONDS));
                retryStart.countDown();
                int firstStatus = retryOne.get(20, TimeUnit.SECONDS);
                int secondStatus = retryTwo.get(20, TimeUnit.SECONDS);
                assertEquals(1, java.util.List.of(firstStatus, secondStatus).stream().filter(code -> code == 202).count());
                assertEquals(1, java.util.List.of(firstStatus, secondStatus).stream().filter(code -> code == 409).count());
                assertEquals(1, seed.queryForObject("SELECT manual_retry_count FROM failed_task WHERE id=?", Integer.class, failedTaskId));
                workerDispatcher.poll();
                assertEquals("FAILED", seed.queryForObject("SELECT status FROM failed_task WHERE id=?", String.class, failedTaskId));
                assertEquals(1, seed.queryForObject("SELECT manual_retry_count FROM failed_task WHERE id=?", Integer.class, failedTaskId));
            } finally {
                retryPool.shutdownNow();
            }
            for (int retry = 2; retry <= 3; retry++) {
                String failedVersion = seed.queryForObject("SELECT version::text FROM failed_task WHERE id=?", String.class, failedTaskId);
                JsonNode submitted = json(mockMvc.perform(post("/api/v1/failed-tasks/" + failedTaskId + "/retry").with(xsrf(manager))
                                .header("Idempotency-Key", "retry-batch-" + retry + "-" + UUID.randomUUID())
                                .header("If-Match", failedVersion))
                        .andExpect(status().isAccepted()).andReturn());
                assertEquals(retry, submitted.get("failedTask").get("manualRetryCount").asInt());
                assertEquals(3, submitted.get("failedTask").get("manualRetryLimit").asInt());
                workerDispatcher.poll();
                assertEquals("FAILED", seed.queryForObject("SELECT status FROM failed_task WHERE id=?", String.class, failedTaskId));
                assertEquals(retry, seed.queryForObject("SELECT manual_retry_count FROM failed_task WHERE id=?", Integer.class, failedTaskId));
                assertEquals(1, seed.queryForObject("SELECT attempts FROM failed_task WHERE id=?", Integer.class, failedTaskId));
                assertEquals(retry < 3, seed.queryForObject("SELECT retryable FROM failed_task WHERE id=?", Boolean.class, failedTaskId));
            }
        } finally {
            seed.execute("DROP TRIGGER IF EXISTS fail_batch_assignment_audit ON audit_event");
            seed.execute("DROP FUNCTION IF EXISTS fail_batch_assignment_audit()");
        }

        String exhaustedVersion = seed.queryForObject("SELECT version::text FROM failed_task WHERE id=?", String.class, failedTaskId);
        JsonNode retryConflict = json(mockMvc.perform(post("/api/v1/failed-tasks/" + failedTaskId + "/retry").with(xsrf(manager))
                        .header("Idempotency-Key", "retry-batch-fourth-" + UUID.randomUUID())
                        .header("If-Match", exhaustedVersion))
                .andExpect(status().isBadRequest()).andReturn());
        assertEquals("VALIDATION_FAILED", retryConflict.get("code").asText());
        assertEquals(4, seed.queryForObject("SELECT count(*) FROM workflow_task WHERE correlation_id=?", Integer.class, batchId));
        assertEquals(3, seed.queryForObject("SELECT manual_retry_count FROM failed_task WHERE id=?", Integer.class, failedTaskId));
        mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        assertEquals(4, seed.queryForObject("SELECT count(*) FROM workflow_task WHERE correlation_id=? AND status='FAILED'",
                Integer.class, batchId));
    }

    @Test
    void batchAssignmentReturnsTaskInProgressWhenBatchHeaderIsLocked() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        UUID orderId = seedBatchAssignableOrder(owner, "batch-lock-order", "批次行锁样本");
        String batchKey = "batch-lock-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", orderId, "version", "0",
                        "itemIdempotencyKey", "item-lock-" + UUID.randomUUID(), "reason", "测试处理中冲突"))));
        JsonNode accepted = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn());
        String batchId = accepted.get("batchId").asText();

        try (Connection lock = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            lock.setAutoCommit(false);
            try (var statement = lock.prepareStatement("SELECT batch_id FROM work_order_assignment_batch WHERE tenant_id=? AND batch_id=?::uuid FOR UPDATE")) {
                statement.setObject(1, TENANT);
                statement.setString(2, batchId);
                try (var rows = statement.executeQuery()) { assertTrue(rows.next()); }
            }
            JsonNode conflict = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                            .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isConflict()).andReturn());
            assertEquals("TASK_IN_PROGRESS", conflict.get("code").asText());
            assertEquals(batchId, conflict.get("batchId").asText());
            lock.rollback();
        }
    }

    @Test
    void batchAssignmentTaskEnqueueFailureRollsBackBatchItemsAndItemKeys() throws Exception {
        Auth manager = loginManager();
        String batchKey = "batch-enqueue-failure-" + UUID.randomUUID();
        String itemKey = "item-enqueue-failure-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", TENANT_B_ORDER, "version", "0",
                        "itemIdempotencyKey", itemKey, "reason", "入队失败不留下孤立批次"))));
        seed.execute("CREATE FUNCTION fail_batch_assignment_enqueue() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.type = 'batch_work_order_assignment' THEN RAISE EXCEPTION 'injected enqueue failure'; END IF; RETURN NEW; END $$");
        seed.execute("CREATE TRIGGER fail_batch_assignment_enqueue BEFORE INSERT ON workflow_task "
                + "FOR EACH ROW EXECUTE FUNCTION fail_batch_assignment_enqueue()");
        try {
            mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                            .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isInternalServerError());
            assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch WHERE idempotency_key=?",
                    Integer.class, batchKey));
            assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch_item WHERE item_idempotency_key=?",
                    Integer.class, itemKey));
            assertEquals(0, seed.queryForObject("SELECT count(*) FROM idempotency_record WHERE tenant_id=? AND key=?",
                    Integer.class, TENANT, itemKey));
        } finally {
            seed.execute("DROP TRIGGER IF EXISTS fail_batch_assignment_enqueue ON workflow_task");
            seed.execute("DROP FUNCTION IF EXISTS fail_batch_assignment_enqueue()");
        }
    }

    @Test
    void batchAssignmentTwentyItemAcceptanceStaysWithinOneSecond() throws Exception {
        Auth manager = loginManager();
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        java.util.List<Long> durationsMillis = new java.util.ArrayList<>();
        for (int batch = 0; batch < 5; batch++) {
            java.util.List<java.util.Map<String, Object>> items = new java.util.ArrayList<>();
            for (int position = 0; position < 20; position++) {
                UUID orderId = UUID.randomUUID();
                seed.update("INSERT INTO work_order(id,tenant_id,community_id,unit_id,no,category,description,contact_phone,status,risk_level,recommended_repairer_id) "
                                + "VALUES(?,?,?,?,?,? ,?,'13800000001','PENDING_ASSIGNMENT','NORMAL',?)",
                        orderId, TENANT, COMMUNITY, UNIT, "WO-BATCH-" + batch + "-" + position,
                        "测试", "二十单吞吐样本", repairerId);
                items.add(java.util.Map.of("workOrderId", orderId, "version", "0",
                        "itemIdempotencyKey", "item-p95-" + batch + "-" + position,
                        "reason", "批量吞吐验收"));
            }
            String body = objectMapper.writeValueAsString(java.util.Map.of("items", items));
            long startedAt = System.nanoTime();
            JsonNode result = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                            .header("Idempotency-Key", "batch-p95-" + batch)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isAccepted()).andReturn());
            durationsMillis.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
            assertEquals("RUNNING", result.get("status").asText());
            assertEquals(20, result.get("items").size());
            assertTrue(java.util.stream.StreamSupport.stream(result.get("items").spliterator(), false)
                    .allMatch(item -> "PENDING".equals(item.get("status").asText())));
        }
        durationsMillis.sort(Long::compareTo);
        long p95Millis = durationsMillis.get((int) Math.ceil(durationsMillis.size() * 0.95) - 1);
        assertTrue(p95Millis <= 1_000, "20 项批量派单 P95 超过 1 秒，观测值：" + durationsMillis + " ms");
    }

    @Test
    void batchAssignmentRejectsStructureBeforeWritesAndIsManagerOnly() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        Auth customerService = loginCustomerService();
        UUID orderId = seedBatchAssignableOrder(owner, "batch-assign-validation", "批量结构校验样本");
        String duplicateBody = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", orderId, "version", "0", "itemIdempotencyKey", "dup-a", "reason", "理由一"),
                java.util.Map.of("workOrderId", orderId, "version", "0", "itemIdempotencyKey", "dup-b", "reason", "理由二"))));
        JsonNode invalid = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", "invalid-batch")
                        .contentType(MediaType.APPLICATION_JSON).content(duplicateBody))
                .andExpect(status().isBadRequest()).andReturn());
        assertEquals("VALIDATION_FAILED", invalid.get("code").asText());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                Integer.class, orderId));
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch",
                Integer.class));

        mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(customerService))
                        .header("Idempotency-Key", "role-denied-batch")
                        .contentType(MediaType.APPLICATION_JSON).content(duplicateBody))
                .andExpect(status().isForbidden());
    }

    private UUID seedBatchAssignableOrder(Auth owner, String key, String description) throws Exception {
        JsonNode order = createOwnerOrder(owner, key, description);
        UUID orderId = UUID.fromString(order.get("id").asText());
        UUID repairerId = seed.queryForObject("SELECT id FROM internal_account WHERE username='wo-repairer'", UUID.class);
        seed.update("UPDATE work_order SET status='PENDING_ASSIGNMENT',risk_level='NORMAL',recommended_repairer_id=? WHERE id=?",
                repairerId, orderId);
        return orderId;
    }

    private void assertListTotal(Auth manager, String keyword, int total, String... extra) throws Exception {
        var builder = get("/api/v1/work-orders").param("keyword", keyword).with(xsrf(manager));
        for (int i = 0; i < extra.length; i += 2) builder.param(extra[i], extra[i + 1]);
        JsonNode page = json(mockMvc.perform(builder).andExpect(status().isOk()).andReturn());
        assertEquals(total, page.get("total").asInt(), keyword);
    }

    @Test
    void attachmentValidatesTypeHeaderSizeAndCount() throws Exception {
        Auth owner = loginOwner();
        JsonNode order = json(mockMvc.perform(post("/api/v1/owner/work-orders").with(xsrf(owner)).header("Idempotency-Key", "owner-create-4")
                        .contentType(MediaType.APPLICATION_JSON).content(request(UNIT, "维修", "窗户损坏")))
                .andExpect(status().isCreated()).andReturn());
        String path = "/api/v1/owner/work-orders/" + order.get("id").asText() + "/attachments";
        MockMultipartFile badHeader = new MockMultipartFile("file", "photo.jpg", "image/jpeg", "not-jpeg".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(path).file(new MockMultipartFile("files", "photo.jpg", "image/jpeg", badHeader.getBytes())).with(xsrf(owner))).andExpect(status().isBadRequest());
        MockMultipartFile text = new MockMultipartFile("file", "note.txt", "text/plain", "text".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart(path).file(new MockMultipartFile("files", "note.txt", "text/plain", text.getBytes())).with(xsrf(owner))).andExpect(status().isBadRequest());
        MockMultipartFile valid = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[]{(byte) 0xff, (byte) 0xd8, 0x01});
        mockMvc.perform(multipart(path).file(new MockMultipartFile("files", "photo.jpg", "image/jpeg", valid.getBytes())).with(xsrf(owner))).andExpect(status().isCreated());
        JsonNode detail = json(mockMvc.perform(get("/api/v1/owner/work-orders/" + order.get("id").asText()).with(xsrf(owner)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(1, detail.get("attachments").size());
        assertEquals("photo.jpg", detail.get("attachments").get(0).get("fileName").asText());
    }

    // ---------- TEST-WO-009：批量派单 RLS、中断恢复、保留清理与风险竞态 ----------

    @Test
    void batchAssignmentRlsIsolatesTenantAndCommunityRecords() throws Exception {
        UUID batchA = UUID.randomUUID();
        UUID batchB = UUID.randomUUID();
        UUID batchA2 = UUID.randomUUID();
        UUID communityA2 = UUID.randomUUID();
        // 同租户第二社区必须为非 ACTIVE（uq_community_one_active_per_tenant），仅用于验证 RLS 社区隔离
        seed.update("INSERT INTO community(id,tenant_id,name,status) VALUES(?,?,?,'INACTIVE')", communityA2, TENANT, "A2 隔离小区");
        seed.update("INSERT INTO work_order_assignment_batch(tenant_id,community_id,batch_id,idempotency_key,request_hash,requested_by,status,expires_at)"
                        + " VALUES(?,?,?,?,?,?,'RUNNING',NULL)",
                TENANT, COMMUNITY, batchA, "rls-batch-a-" + batchA, "a".repeat(64), UUID.randomUUID());
        seed.update("INSERT INTO work_order_assignment_batch_item(tenant_id,community_id,batch_id,position,work_order_id,requested_version,item_idempotency_key,request_hash,status,expires_at)"
                        + " VALUES(?,?,?,0,?,?,?,?,'PENDING',NULL)",
                TENANT, COMMUNITY, batchA, UUID.randomUUID(), "0", "rls-item-" + batchA, "a".repeat(64));
        seed.update("INSERT INTO work_order_assignment_batch(tenant_id,community_id,batch_id,idempotency_key,request_hash,requested_by,status,expires_at)"
                        + " VALUES(?,?,?,?,?,?,'RUNNING',NULL)",
                TENANT_B, COMMUNITY_B, batchB, "rls-batch-b-" + batchB, "b".repeat(64), UUID.randomUUID());
        seed.update("INSERT INTO work_order_assignment_batch(tenant_id,community_id,batch_id,idempotency_key,request_hash,requested_by,status,expires_at)"
                        + " VALUES(?,?,?,?,?,?,'RUNNING',NULL)",
                TENANT, communityA2, batchA2, "rls-batch-a2-" + batchA2, "c".repeat(64), UUID.randomUUID());

        // 数据库层：application_role 必须受两表 FORCE RLS 约束
        try (Connection conn = DriverManager.getConnection(POSTGRES.getJdbcUrl(), "application_role", "app_placeholder_2026")) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                assertEquals(0, queryAsInt(st, "SELECT count(*) FROM work_order_assignment_batch"),
                        "未设置租户上下文时批次表必须 0 行");
                assertEquals(0, queryAsInt(st, "SELECT count(*) FROM work_order_assignment_batch_item"),
                        "未设置租户上下文时批项表必须 0 行");
                st.execute("SELECT set_config('app.tenant_id', '" + TENANT + "', true)");
                st.execute("SELECT set_config('app.community_id', '" + COMMUNITY + "', true)");
                assertEquals(1, queryAsInt(st, "SELECT count(*) FROM work_order_assignment_batch"),
                        "本社区上下文只能看到本批次");
                assertEquals(1, queryAsInt(st, "SELECT count(*) FROM work_order_assignment_batch_item"),
                        "本社区上下文只能看到本批项");
                assertEquals(0, st.executeUpdate("UPDATE work_order_assignment_batch SET request_hash='" + "d".repeat(64)
                        + "' WHERE batch_id='" + batchB + "'"), "跨租户更新必须 0 行");
                assertEquals(0, st.executeUpdate("UPDATE work_order_assignment_batch SET request_hash='" + "d".repeat(64)
                        + "' WHERE batch_id='" + batchA2 + "'"), "跨社区更新必须 0 行");
                assertEquals(0, st.executeUpdate("DELETE FROM work_order_assignment_batch_item WHERE batch_id='" + batchA2 + "'"),
                        "跨社区删除必须 0 行");
                assertEquals(1, st.executeUpdate("UPDATE work_order_assignment_batch SET request_hash='" + "f".repeat(64)
                        + "' WHERE batch_id='" + batchA + "'"), "本租户更新必须命中");
                SQLException denied = assertThrows(SQLException.class, () -> st.executeUpdate(
                        "INSERT INTO work_order_assignment_batch(tenant_id,community_id,batch_id,idempotency_key,request_hash,requested_by,status,expires_at)"
                                + " VALUES('" + TENANT_B + "','" + COMMUNITY_B + "','" + UUID.randomUUID() + "','rls-write','"
                                + "e".repeat(64) + "','" + UUID.randomUUID() + "','RUNNING',NULL)"));
                assertTrue(denied.getMessage().contains("row-level security"), "跨租户写入必须被 WITH CHECK 拒绝");
            } finally {
                conn.rollback();
            }
        }

        // 接口层：跨 Tenant / 跨 Community 与不存在对象响应一致，不泄露存在性
        Auth manager = loginManager();
        JsonNode crossTenant = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchB).with(xsrf(manager)))
                .andExpect(status().isNotFound()).andReturn());
        JsonNode crossCommunity = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchA2).with(xsrf(manager)))
                .andExpect(status().isNotFound()).andReturn());
        JsonNode missing = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + UUID.randomUUID()).with(xsrf(manager)))
                .andExpect(status().isNotFound()).andReturn());
        for (JsonNode hidden : java.util.List.of(crossTenant, crossCommunity)) {
            assertEquals(missing.get("type").asText(), hidden.get("type").asText());
            assertEquals(missing.get("detail").asText(), hidden.get("detail").asText());
            assertEquals(missing.get("code").asText(), hidden.get("code").asText());
            assertEquals(404, hidden.get("status").asInt());
        }
        JsonNode own = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchA).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("RUNNING", own.get("status").asText());
    }

    @Test
    void batchAssignmentRecoversAfterWorkerCrashBeforeItemCommit() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        UUID orderId = seedBatchAssignableOrder(owner, "batch-crash-recovery", "崩溃恢复样本");
        String batchKey = "batch-crash-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", orderId, "version", "0",
                        "itemIdempotencyKey", "item-crash-" + UUID.randomUUID(), "reason", "崩溃恢复续跑"))));
        JsonNode accepted = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn());
        String batchId = accepted.get("batchId").asText();

        // 模拟 Worker 领取后进程崩溃：任务 RUNNING 且租约已过期，没有任何逐项提交
        seed.update("UPDATE workflow_task SET status='RUNNING', attempts=1, lease_until=now()-interval '1 second', updated_at=now()"
                + " WHERE correlation_id=?", batchId);
        JsonNode interrupted = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchId).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("RUNNING", interrupted.get("status").asText(), "中断期间批次保持 RUNNING 可观察");
        assertEquals("PENDING", interrupted.get("items").get(0).get("status").asText(), "中断期间未完成项保持 PENDING");

        // 租约到期后 Dispatcher 重领，从 PENDING 项续跑
        workerDispatcher.poll();
        JsonNode recovered = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchId).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("COMPLETED", recovered.get("status").asText());
        assertEquals("SUCCEEDED", recovered.get("items").get(0).get("status").asText());
        assertEquals("SUCCEEDED", seed.queryForObject("SELECT status FROM workflow_task WHERE correlation_id=?", String.class, batchId));
        assertEquals(2, seed.queryForObject("SELECT attempts FROM workflow_task WHERE correlation_id=?", Integer.class, batchId),
                "崩溃重领必须复用同任务并按次递增 attempts");
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?", Integer.class, orderId));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?", Integer.class, batchId));
        workerDispatcher.poll();
        workerDispatcher.poll();
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?", Integer.class, orderId),
                "恢复完成后重复投递不得产生第二次派单");
    }

    @Test
    void batchAssignmentResumesAfterPartialCommitWithoutDuplicateSideEffects() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        UUID successOrder = seedBatchAssignableOrder(owner, "batch-resume-success", "恢复样本一");
        UUID crashOrder = seedBatchAssignableOrder(owner, "batch-resume-crash", "恢复样本三");
        String batchKey = "batch-resume-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", successOrder, "version", "0",
                        "itemIdempotencyKey", "item-resume-1-" + UUID.randomUUID(), "reason", "恢复样本一理由"),
                java.util.Map.of("workOrderId", TENANT_B_ORDER, "version", "0",
                        "itemIdempotencyKey", "item-resume-2-" + UUID.randomUUID(), "reason", "恢复样本二理由"),
                java.util.Map.of("workOrderId", crashOrder, "version", "0",
                        "itemIdempotencyKey", "item-resume-3-" + UUID.randomUUID(), "reason", "恢复样本三理由"))));
        // 第三项第一次执行时注入崩溃：模拟前两项已独立提交、执行中进程中断
        seed.execute("CREATE FUNCTION crash_batch_resume_item() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.work_order_id = '" + crashOrder + "'::uuid THEN RAISE EXCEPTION 'injected batch resume crash'; END IF; RETURN NEW; END $$");
        seed.execute("CREATE TRIGGER crash_batch_resume_item BEFORE INSERT ON work_order_assignment "
                + "FOR EACH ROW EXECUTE FUNCTION crash_batch_resume_item()");
        String batchId;
        try {
            JsonNode accepted = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                            .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isAccepted()).andReturn());
            batchId = accepted.get("batchId").asText();
            workerDispatcher.poll();

            // 中断现场：成功项与失败结果均已独立提交，第三项保持 PENDING，批次保持 RUNNING
            JsonNode interrupted = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchId).with(xsrf(manager)))
                    .andExpect(status().isOk()).andReturn());
            assertEquals("RUNNING", interrupted.get("status").asText());
            assertEquals("SUCCEEDED", interrupted.get("items").get(0).get("status").asText());
            assertEquals("FAILED", interrupted.get("items").get(1).get("status").asText());
            assertEquals("NOT_FOUND", interrupted.get("items").get(1).get("error").get("code").asText());
            assertEquals("PENDING", interrupted.get("items").get(2).get("status").asText());
            assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                    Integer.class, successOrder));
            assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                    Integer.class, crashOrder));
            assertEquals(2, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?", Integer.class, batchId));
            assertEquals("RETRY_WAIT", seed.queryForObject("SELECT status FROM workflow_task WHERE correlation_id=?", String.class, batchId));
            assertFalse(seed.queryForObject("SELECT last_error LIKE '%恢复样本%' FROM workflow_task WHERE correlation_id=?",
                    Boolean.class, batchId), "任务错误文本不得泄漏 reason");
        } finally {
            seed.execute("DROP TRIGGER IF EXISTS crash_batch_resume_item ON work_order_assignment");
            seed.execute("DROP FUNCTION IF EXISTS crash_batch_resume_item()");
        }

        // 恢复：退避到期重领后跳过终态项，只续跑 PENDING 项且不重复副作用
        seed.update("UPDATE workflow_task SET available_at=now()-interval '1 second' WHERE correlation_id=?", batchId);
        workerDispatcher.poll();
        JsonNode recovered = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchId).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("COMPLETED", recovered.get("status").asText());
        assertEquals("SUCCEEDED", recovered.get("items").get(2).get("status").asText());
        assertEquals("SUCCEEDED", seed.queryForObject("SELECT status FROM workflow_task WHERE correlation_id=?", String.class, batchId));
        assertEquals(2, seed.queryForObject("SELECT attempts FROM workflow_task WHERE correlation_id=?", Integer.class, batchId));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                Integer.class, successOrder), "已成功项不得重复派单");
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id=?",
                Integer.class, crashOrder));
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=? AND action='BATCH_WORK_ORDER_ASSIGNMENT_REJECTED'",
                Integer.class, batchId), "失败结果与失败审计不得重复写入");
        assertEquals(3, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?", Integer.class, batchId));
        assertTrue(seed.queryForObject("SELECT bool_and(payload->>'reasonScrubbed'='true') FROM workflow_task WHERE correlation_id=?",
                Boolean.class, batchId), "批次完成后所有关联任务 payload 必须清理为 tombstone");
        workerDispatcher.poll();
        workerDispatcher.poll();
        assertEquals(3, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?", Integer.class, batchId));
    }

    @Test
    void batchAssignmentRetainsRunningAndFailedTasksAndPurgesOnlyExpiredCompletedBatches() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        // 批次 A：审计故障使 Worker 达到最大尝试并登记 FailedTask，批次保持 RUNNING 待人工恢复
        UUID retainedOrder = seedBatchAssignableOrder(owner, "batch-retain-running", "长期保留样本");
        String retainedKey = "batch-retain-" + UUID.randomUUID();
        String retainedBody = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", retainedOrder, "version", "0",
                        "itemIdempotencyKey", "item-retain-" + UUID.randomUUID(), "reason", "长期保留合理"))));
        JsonNode retained = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", retainedKey).contentType(MediaType.APPLICATION_JSON).content(retainedBody))
                .andExpect(status().isAccepted()).andReturn());
        String retainedBatchId = retained.get("batchId").asText();
        seed.update("UPDATE workflow_task SET attempts=0, max_attempts=1, available_at=now()-interval '1 second'"
                + " WHERE correlation_id=?", retainedBatchId);
        seed.execute("CREATE FUNCTION fail_retained_batch_audit() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN IF NEW.action LIKE 'BATCH_WORK_ORDER_ASSIGN%' THEN RAISE EXCEPTION 'injected retained batch audit failure'; END IF; RETURN NEW; END $$");
        seed.execute("CREATE TRIGGER fail_retained_batch_audit BEFORE INSERT ON audit_event "
                + "FOR EACH ROW EXECUTE FUNCTION fail_retained_batch_audit()");
        try {
            workerDispatcher.poll();
        } finally {
            seed.execute("DROP TRIGGER IF EXISTS fail_retained_batch_audit ON audit_event");
            seed.execute("DROP FUNCTION IF EXISTS fail_retained_batch_audit()");
        }
        assertEquals("RUNNING", seed.queryForObject("SELECT status FROM work_order_assignment_batch WHERE batch_id=?::uuid",
                String.class, retainedBatchId));
        assertEquals("PENDING", seed.queryForObject("SELECT status FROM work_order_assignment_batch_item WHERE batch_id=?::uuid",
                String.class, retainedBatchId));
        assertEquals("FAILED", seed.queryForObject("SELECT status FROM workflow_task WHERE correlation_id=?",
                String.class, retainedBatchId));
        UUID failedTaskId = seed.queryForObject("SELECT id FROM failed_task WHERE correlation_id=?", UUID.class, retainedBatchId);
        assertTrue(seed.queryForObject("SELECT retryable FROM failed_task WHERE id=?", Boolean.class, failedTaskId),
                "批量派单最终失败必须保留人工 Retry 能力");
        assertEquals(3, seed.queryForObject("SELECT manual_retry_limit FROM failed_task WHERE id=?", Integer.class, failedTaskId));

        // 批次 B：正常完成后进入 24 小时保留窗口
        UUID completedOrder = seedBatchAssignableOrder(owner, "batch-purge-completed", "到期清理样本");
        String completedKey = "batch-purge-" + UUID.randomUUID();
        String completedBody = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", completedOrder, "version", "0",
                        "itemIdempotencyKey", "item-purge-" + UUID.randomUUID(), "reason", "到期清理合理"))));
        JsonNode completed = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", completedKey).contentType(MediaType.APPLICATION_JSON).content(completedBody))
                .andExpect(status().isAccepted()).andReturn());
        String completedBatchId = completed.get("batchId").asText();
        workerDispatcher.poll();
        assertEquals("COMPLETED", seed.queryForObject("SELECT status FROM work_order_assignment_batch WHERE batch_id=?::uuid",
                String.class, completedBatchId));
        assertNotNull(seed.queryForObject("SELECT expires_at FROM work_order_assignment_batch WHERE batch_id=?::uuid",
                Timestamp.class, completedBatchId), "COMPLETED 批次必须带 24 小时到期时间");
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch_item"
                        + " WHERE batch_id=?::uuid AND expires_at IS NULL",
                Integer.class, completedBatchId), "完成事务必须为全部项设置到期时间");

        // V26 边界：RUNNING 必须 expires_at IS NULL，COMPLETED 必须非空
        assertThrows(DataIntegrityViolationException.class, () -> seed.update(
                "UPDATE work_order_assignment_batch SET expires_at=now()+interval '1 hour' WHERE batch_id=?::uuid", retainedBatchId));
        assertThrows(DataIntegrityViolationException.class, () -> seed.update(
                "UPDATE work_order_assignment_batch SET expires_at=NULL WHERE batch_id=?::uuid", completedBatchId));

        // 长期化：批次、项、任务与 FailedTask 时间改到 100 天前
        seed.update("UPDATE work_order_assignment_batch SET created_at=now()-interval '100 days' WHERE batch_id=?::uuid", retainedBatchId);
        seed.update("UPDATE work_order_assignment_batch_item SET created_at=now()-interval '100 days' WHERE batch_id=?::uuid", retainedBatchId);
        seed.update("UPDATE workflow_task SET created_at=now()-interval '100 days' WHERE correlation_id=?", retainedBatchId);
        seed.update("UPDATE failed_task SET created_at=now()-interval '100 days', updated_at=now()-interval '100 days' WHERE id=?",
                failedTaskId);

        // 登记探针批次触发清理：未到期 COMPLETED 与长期 RUNNING/FAILED 数据都必须保留
        String probeOneKey = "batch-probe-one-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", probeOneKey).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                                java.util.Map.of("workOrderId", TENANT_B_ORDER, "version", "0",
                                        "itemIdempotencyKey", "item-probe-one-" + UUID.randomUUID(), "reason", "清理探针一"))))))
                .andExpect(status().isAccepted());
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch WHERE batch_id=?::uuid",
                Integer.class, completedBatchId), "未到期 COMPLETED 批次不得清理");
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM failed_task WHERE id=?", Integer.class, failedTaskId),
                "长期待恢复 FailedTask 必须保留并可关联");
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch_item"
                        + " WHERE batch_id=?::uuid AND status='PENDING'",
                Integer.class, retainedBatchId), "未完成项必须保持 PENDING 可续跑");
        JsonNode retainedProgress = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + retainedBatchId).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("RUNNING", retainedProgress.get("status").asText(), "长期 RUNNING 批次不得按年龄清理");
        assertEquals("PENDING", retainedProgress.get("items").get(0).get("status").asText());

        // 到期清理边界：COMPLETED 满 24 小时后由下一次登记物理删除批次头与项
        seed.update("UPDATE work_order_assignment_batch SET completed_at=now()-interval '24 hours' - interval '1 second',"
                + " expires_at=now()-interval '1 second' WHERE batch_id=?::uuid", completedBatchId);
        seed.update("UPDATE work_order_assignment_batch_item SET expires_at=now()-interval '1 second' WHERE batch_id=?::uuid",
                completedBatchId);
        String probeTwoKey = "batch-probe-two-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", probeTwoKey).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                                java.util.Map.of("workOrderId", TENANT_B_ORDER, "version", "0",
                                        "itemIdempotencyKey", "item-probe-two-" + UUID.randomUUID(), "reason", "清理探针二"))))))
                .andExpect(status().isAccepted());
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch WHERE batch_id=?::uuid",
                Integer.class, completedBatchId), "到期 COMPLETED 批次必须被物理清理");
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment_batch_item WHERE batch_id=?::uuid",
                Integer.class, completedBatchId), "到期批次的项必须级联清理");
        mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + completedBatchId).with(xsrf(manager)))
                .andExpect(status().isNotFound());
        assertEquals("RUNNING", seed.queryForObject("SELECT status FROM work_order_assignment_batch WHERE batch_id=?::uuid",
                String.class, retainedBatchId), "清理不得误删 RUNNING 批次");
        assertEquals(1, seed.queryForObject("SELECT count(*) FROM failed_task WHERE id=?", Integer.class, failedTaskId),
                "清理不得误删失败任务");
    }

    @Test
    void batchAssignmentRejectsRiskChangedItemsWithoutApprovalOrWorkItemSideEffects() throws Exception {
        Auth owner = loginOwner();
        Auth manager = loginManager();
        UUID l2Order = seedBatchAssignableOrder(owner, "batch-risk-l2", "竞态 L2 样本");
        UUID l3Order = seedBatchAssignableOrder(owner, "batch-risk-l3", "竞态 L3 样本");
        String batchKey = "batch-risk-" + UUID.randomUUID();
        String body = objectMapper.writeValueAsString(java.util.Map.of("items", java.util.List.of(
                java.util.Map.of("workOrderId", l2Order, "version", "0",
                        "itemIdempotencyKey", "item-risk-l2-" + UUID.randomUUID(), "reason", "风险竞态样本一"),
                java.util.Map.of("workOrderId", l3Order, "version", "0",
                        "itemIdempotencyKey", "item-risk-l3-" + UUID.randomUUID(), "reason", "风险竞态样本二"))));
        JsonNode accepted = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn());
        String batchId = accepted.get("batchId").asText();

        // 登记后、Worker 处理前风险等级被并发改变（版本与状态不变）
        seed.update("UPDATE work_order SET risk_level='EMERGENCY' WHERE id=?", l2Order);
        seed.update("UPDATE work_order SET risk_level='L3_RISK' WHERE id=?", l3Order);
        workerDispatcher.poll();

        JsonNode result = json(mockMvc.perform(get("/api/v1/work-order-assignment-batches/" + batchId).with(xsrf(manager)))
                .andExpect(status().isOk()).andReturn());
        assertEquals("COMPLETED", result.get("status").asText());
        for (int position = 0; position < 2; position++) {
            assertEquals("FAILED", result.get("items").get(position).get("status").asText());
            assertEquals("STATE_CONFLICT", result.get("items").get(position).get("error").get("code").asText());
        }
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM approval_request WHERE target_id IN (?,?)",
                Integer.class, l2Order, l3Order), "风险竞态项不得创建 L2 审批");
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_item", Integer.class),
                "风险竞态项不得创建 L3 人工工作项");
        assertEquals(0, seed.queryForObject("SELECT count(*) FROM work_order_assignment WHERE work_order_id IN (?,?)",
                Integer.class, l2Order, l3Order), "风险竞态项不得产生派单");
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=? AND result='REJECTED'",
                Integer.class, batchId), "已分类失败项必须逐项审计");
        assertEquals("PENDING_ASSIGNMENT", seed.queryForObject("SELECT status FROM work_order WHERE id=?", String.class, l2Order));
        assertEquals("L3_RISK", seed.queryForObject("SELECT risk_level FROM work_order WHERE id=?", String.class, l3Order));

        // 重放返回同一终态结果且无新副作用
        JsonNode replay = json(mockMvc.perform(post("/api/v1/work-orders/batch-assignments").with(xsrf(manager))
                        .header("Idempotency-Key", batchKey).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn());
        assertEquals(batchId, replay.get("batchId").asText());
        assertEquals("FAILED", replay.get("items").get(0).get("status").asText());
        assertEquals(2, seed.queryForObject("SELECT count(*) FROM audit_event WHERE correlation_id=?", Integer.class, batchId));
    }

    private static int queryAsInt(Statement statement, String sql) throws SQLException {
        try (java.sql.ResultSet rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private Auth loginOwner() throws Exception { return login("/api/v1/auth/owner/login", "{\"phone\":\"13800000001\",\"password\":\"" + PASSWORD + "\"}"); }
    private Auth loginOwner2() throws Exception { return login("/api/v1/auth/owner/login", "{\"phone\":\"13800000002\",\"password\":\"" + PASSWORD + "\"}"); }
    private Auth loginManager() throws Exception { return login("/api/v1/auth/internal/login", "{\"username\":\"wo-manager\",\"password\":\"" + MANAGER_PASSWORD + "\"}"); }
    private Auth loginCustomerService() throws Exception { return login("/api/v1/auth/internal/login", "{\"username\":\"wo-customer-service\",\"password\":\"" + MANAGER_PASSWORD + "\"}"); }
    private Auth loginFinance() throws Exception { return login("/api/v1/auth/internal/login", "{\"username\":\"wo-finance\",\"password\":\"" + MANAGER_PASSWORD + "\"}"); }
    private Auth loginRepairer() throws Exception { return login("/api/v1/auth/internal/login", "{\"username\":\"wo-repairer\",\"password\":\"" + MANAGER_PASSWORD + "\"}"); }

    private Auth login(String endpoint, String body) throws Exception {
        MvcResult result = mockMvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        Cookie session = result.getResponse().getCookie("SESSION");
        Cookie token = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(session); assertNotNull(token);
        return new Auth(session.getValue(), token.getValue());
    }

    private static RequestPostProcessor xsrf(Auth auth) {
        return request -> { request.setCookies(new Cookie("SESSION", auth.sessionId), new Cookie("XSRF-TOKEN", auth.xsrfToken)); request.addHeader("X-XSRF-TOKEN", auth.xsrfToken); return request; };
    }

    private JsonNode json(MvcResult result) throws Exception { return objectMapperStatic(result); }
    private JsonNode objectMapperStatic(MvcResult result) throws Exception { return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)); }
    private static String request(UUID unit, String category, String description) {
        return "{\"unitId\":\"" + unit + "\",\"category\":\"" + category + "\",\"description\":\"" + description + "\",\"contactPhone\":\"13800000001\"}";
    }
    private record Auth(String sessionId, String xsrfToken) { }
}
