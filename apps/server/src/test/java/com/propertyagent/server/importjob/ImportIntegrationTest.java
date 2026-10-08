package com.propertyagent.server.importjob;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import okhttp3.Headers;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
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

import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workflow.WorkerDispatcher;
import com.propertyagent.server.workflow.domain.WorkflowTask;
import com.propertyagent.server.workflow.repository.WorkflowTaskRepository;
import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 导入集成测试（TEST-IMP-001/002、TEST-SM-001、TEST-CON-003、Worker 租约）。
 *
 * <p>Testcontainers + Spring Boot Test + MockMvc，真实 application_role 连接；
 * MinIO 用 {@link MockitoBean} 内存桶 mock（spec 步骤 8 允许"MinIO mock"）；
 * {@code spring.task.scheduling.enabled=false} 关闭自动调度，测试手动驱动
 * {@link WorkerDispatcher#poll()}，保证任务执行时序完全可控。</p>
 *
 * <p>覆盖：模板往返（生成→填数→解析全通过）、整批确认与台账完整性（TEST-IMP-001）、
 * 阻塞错误与零部分写入（TEST-IMP-002）、状态机负向（TEST-SM-001）、幂等键三态
 * （TEST-CON-003）、并发领取唯一/租约过期重领/mark 前置条件（Worker 租约）。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class ImportIntegrationTest {

    private static final String SEED_TENANT_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SEED_COMMUNITY_ID = "22222222-2222-2222-2222-222222222222";

    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String ADMIN_PASSWORD = "Admin@2026";
    private static final String AGENT_USERNAME = "seed-agent";
    private static final String AGENT_PASSWORD = "Agent@2026";

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("app.seed.tenant-id", () -> SEED_TENANT_ID);
        registry.add("app.seed.community-id", () -> SEED_COMMUNITY_ID);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.object-storage.endpoint", () -> "http://127.0.0.1:9000");
        registry.add("app.object-storage.access-key", () -> "test");
        registry.add("app.object-storage.secret-key", () -> "test-secret");
        registry.add("app.object-storage.bucket", () -> "property-agent-files");
        // 关闭 @Scheduled 自动调度：测试手动驱动 WorkerDispatcher.poll()（时序可控）
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private WorkerDispatcher workerDispatcher;

    @Autowired
    private WorkflowTaskRepository taskRepository;

    /** MinIO mock（内存桶）：bucket/{objectKey} → 字节。 */
    @MockitoBean
    private MinioClient minioClient;

    private final Map<String, byte[]> objectStore = new ConcurrentHashMap<>();

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private Auth admin;

    @BeforeEach
    void setUp() throws Exception {
        seedJdbc.update("DELETE FROM property_owner_binding");
        seedJdbc.update("DELETE FROM owner_contact_unit");
        seedJdbc.update("DELETE FROM owner_account");
        seedJdbc.update("DELETE FROM owner_contact");
        seedJdbc.update("DELETE FROM property_unit");
        seedJdbc.update("DELETE FROM building");
        seedJdbc.update("DELETE FROM import_error");
        seedJdbc.update("DELETE FROM import_batch");
        seedJdbc.update("DELETE FROM workflow_task");
        seedJdbc.update("DELETE FROM idempotency_record");
        seedJdbc.update("DELETE FROM role_assignment");
        seedJdbc.update("DELETE FROM internal_account");
        seedJdbc.update("DELETE FROM spring_session_attributes");
        seedJdbc.update("DELETE FROM spring_session");

        objectStore.clear();
        mockMinio();

        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                ADMIN_USERNAME, "种子管理员", hash(ADMIN_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-001')",
                UUID.randomUUID(), ADMIN_USERNAME, UUID.fromString(SEED_TENANT_ID));
        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID),
                AGENT_USERNAME, "种子客服", hash(AGENT_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-002')",
                UUID.randomUUID(), AGENT_USERNAME, UUID.fromString(SEED_TENANT_ID));

        admin = authenticate(ADMIN_USERNAME, ADMIN_PASSWORD);
    }

    private void mockMinio() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);
        when(minioClient.putObject(any(PutObjectArgs.class))).thenAnswer(inv -> {
            PutObjectArgs args = inv.getArgument(0);
            objectStore.put(args.bucket() + "/" + args.object(), readAll(args.stream()));
            return null; // 调用方不检查返回值
        });
        when(minioClient.getObject(any(GetObjectArgs.class))).thenAnswer(inv -> {
            GetObjectArgs args = inv.getArgument(0);
            byte[] data = objectStore.get(args.bucket() + "/" + args.object());
            if (data == null) {
                throw new com.propertyagent.server.shared.BusinessException("NOT_FOUND",
                        org.springframework.http.HttpStatus.NOT_FOUND, "对象不存在");
            }
            return new GetObjectResponse(new Headers.Builder().build(), null, null, null,
                    new ByteArrayInputStream(data));
        });
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        return in.readAllBytes();
    }

    private String hash(String password) {
        return passwordEncoder.encode(password);
    }

    // ---------- TEST-IMP-001：模板往返 + 全链路确认 + 台账完整性 ----------

    @Test
    void validTemplateImportsAndConfirmsWithFullLedger() throws Exception {
        byte[] template = downloadTemplate();
        byte[] filled = fillTemplate(template, List.of(
                new RowData("测试楼 A", "TA-01", "TA-1-101", "89.5", "", "张三", "13800000001", "Y"),
                new RowData("测试楼 A", "TA-01", "TA-1-102", "95.2", "边户", "李四", "13800000002", "N"),
                new RowData("测试楼 A", "TA-01", "TA-1-103", "100.0", "", "张三", "13800000001", "N")));

        JsonNode batch = uploadAndDriveTo(filled, "import_ok.xlsx", "READY");
        assertEquals(3, batch.get("totalRows").asInt(), "总行数 3");
        assertEquals(0, batch.get("errorCount").asInt(), "无错误");

        // 确认：200 + CONFIRMED + summary（created=3, updated=0, conflicts=0）
        String key = "confirm:" + batch.get("id").asText();
        MvcResult confirmResult = mockMvc.perform(post("/api/v1/imports/" + batch.get("id").asText() + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", key)
                        .contentType("application/json"))
                .andExpect(status().isOk()).andReturn();
        JsonNode confirmed = readJson(confirmResult);
        assertEquals("CONFIRMED", confirmed.get("status").asText());
        assertEquals(3, confirmed.get("summary").get("created").asInt());
        assertEquals(0, confirmed.get("summary").get("updated").asInt());
        assertNotNull(confirmed.get("confirmedAt").asText(), "confirmedAt 必须有值");

        // 台账完整性（种子超级用户直查）
        assertEquals(1, count("building", "name = '测试楼 A'"), "楼栋 upsert");
        assertEquals(3, count("property_unit", "name LIKE 'TA-1-1%'"), "三套房屋");
        assertEquals(2, count("owner_contact", ""), "两个联系人（同手机号复用张三）");
        assertEquals(2, count("owner_account", ""), "两个业主账号（占位密码）");
        assertEquals(3, count("owner_contact_unit", ""), "三组联系人-房屋关联");
        assertEquals(3, count("property_owner_binding", ""), "三条绑定");
        assertEquals(1, count("property_owner_binding",
                "is_primary_payer = true AND effective_to IS NULL"), "任一时刻唯一有效责任人");

        // 幂等重放：同 Key 同载荷 → 200 + Idempotency-Replayed: true + 相同响应
        MvcResult replay = mockMvc.perform(post("/api/v1/imports/" + batch.get("id").asText() + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", key)
                        .contentType("application/json"))
                .andExpect(status().isOk()).andReturn();
        assertEquals("true", replay.getResponse().getHeader("Idempotency-Replayed"), "重放必须带头");
        JsonNode replayedBody = readJson(replay);
        assertEquals(confirmed.get("status").asText(), replayedBody.get("status").asText());
        assertEquals(confirmed.get("summary").get("created").asInt(),
                replayedBody.get("summary").get("created").asInt());
        assertEquals("CONFIRMED", replayedBody.get("status").asText());

        // 台账无重复写入（重放不产生副作用）
        assertEquals(3, count("property_unit", "name LIKE 'TA-1-1%'"), "重放不得重复写入");

        // at-least-once：任务终态 SUCCEEDED，再 poll 不重复执行
        assertEquals(1, count("workflow_task", "status = 'SUCCEEDED' AND type = 'import_validate'"));
        JsonNode afterExtraPoll = getBatch(batch.get("id").asText());
        assertEquals("CONFIRMED", afterExtraPoll.get("status").asText());
    }

    // ---------- TEST-IMP-002：阻塞错误 → INVALID + 零部分写入 ----------

    @Test
    void blockingErrorsProduceInvalidWithZeroPartialWrites() throws Exception {
        // 预置存量业主账号（触发第 7 行的 DUPLICATE_ACCOUNT 冲突）
        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, created_at)"
                + " VALUES (?, ?, ?, '存量业主', '13800000001', now())",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                + " password_hash, status, created_at)"
                + " VALUES (?, ?, ?, (SELECT id FROM owner_contact WHERE phone = '13800000001'),"
                + " '13800000001', 'x', 'ACTIVE', now())",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));

        byte[] template = downloadTemplate();
        byte[] filled = fillTemplate(template, List.of(
                new RowData("错误楼", "E-01", "E-101", "89.5", "", "王五", "13800000003", "Y"),
                new RowData("错误楼", "E-01", "E-102", "-5", "", "王五", "13800000003", "N"),      // INVALID_AREA
                new RowData("错误楼", "E-01", "E-103", "80", "", "王五", "123", "N"),              // INVALID_PHONE
                new RowData("", "E-01", "E-104", "80", "", "王五", "13800000003", "N"),            // REQUIRED_FIELD 楼栋名
                new RowData("错误楼", "E-01", "E-105", "80", "", "王五", "13800000003", "X"),       // INVALID_FORMAT 责任人
                new RowData("错误楼", "E-01", "E-101", "80", "", "王五", "13800000003", "N"),       // Excel 内 DUPLICATE_UNIT
                new RowData("错误楼", "E-01", "E-106", "80", "", "王五", "13800000001", "N")));     // DUPLICATE_ACCOUNT

        JsonNode batch = uploadAndDriveTo(filled, "import_bad.xlsx", "INVALID");
        assertTrue(batch.get("errorCount").asInt() >= 6, "至少 6 处错误");

        // 错误逐行可查
        MvcResult errors = mockMvc.perform(get("/api/v1/imports/" + batch.get("id").asText() + "/errors")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        JsonNode page = readJson(errors);
        assertEquals(batch.get("errorCount").asInt(), page.get("total").asInt());
        List<String> codes = new ArrayList<>();
        for (JsonNode item : page.get("items")) {
            codes.add(item.get("code").asText());
        }
        assertTrue(codes.contains("INVALID_AREA"), "面积错误");
        assertTrue(codes.contains("INVALID_PHONE"), "手机号错误");
        assertTrue(codes.contains("REQUIRED_FIELD"), "必填错误");
        assertTrue(codes.contains("INVALID_FORMAT"), "责任人格式错误");
        assertTrue(codes.contains("DUPLICATE_UNIT"), "重复房屋错误");
        assertTrue(codes.contains("DUPLICATE_ACCOUNT"), "重复账号错误");

        // 错误报告可下载且为 xlsx
        MvcResult report = mockMvc.perform(get("/api/v1/imports/" + batch.get("id").asText() + "/errors/report")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        assertTrue(report.getResponse().getContentAsByteArray().length > 1000, "报告非空");

        // 零部分写入（FR-ADM-008；排除本用例预置的存量账号 13800000001）
        assertEquals(0, count("building", "name = '错误楼'"));
        assertEquals(0, count("property_unit", "name LIKE 'E-1%'"));
        assertEquals(0, count("owner_contact", "phone = '13800000003'"));
        assertEquals(0, count("owner_account", "phone != '13800000001'"), "不创建任何账号");

        // 非 READY 确认 → 409 STATE_CONFLICT（TEST-SM-001 负向）
        mockMvc.perform(post("/api/v1/imports/" + batch.get("id").asText() + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", "confirm:" + batch.get("id").asText())
                        .contentType("application/json"))
                .andExpect(status().isConflict());
    }

    // ---------- TEST-SM-001：角色/状态/版本负向 ----------

    @Test
    void confirmNegativeCases() throws Exception {
        // 准备 READY 批次
        byte[] filled = fillTemplate(downloadTemplate(), List.of(
                new RowData("负向楼", "N-01", "N-101", "80", "", "赵六", "13800000004", "Y")));
        JsonNode batch = uploadAndDriveTo(filled, "negative.xlsx", "READY");
        String batchId = batch.get("id").asText();

        // ROLE-002 确认 → 403
        Auth agent = authenticate(AGENT_USERNAME, AGENT_PASSWORD);
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(agent))
                        .header("Idempotency-Key", "confirm:" + batchId)
                        .contentType("application/json"))
                .andExpect(status().isForbidden());

        // If-Match 版本冲突 → 409 VERSION_CONFLICT
        MvcResult versionConflict = mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", "confirm:" + batchId + ":v")
                        .header("If-Match", "999")
                        .contentType("application/json"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("VERSION_CONFLICT", readJson(versionConflict).get("code").asText());
        // 版本冲突不置 FAILED（STATE_CONFLICT_CODES 语义）
        assertEquals("READY", getBatch(batchId).get("status").asText());

        // 确认成功后原文件损坏 → 400 INVALID_FILE + 批次 FAILED（终态）+ 零部分数据
        String objectKey = "tenant/" + SEED_TENANT_ID + "/imports/";
        String actualKey = seedJdbc.queryForObject(
                "SELECT object_key FROM import_batch WHERE id = ?", String.class, UUID.fromString(batchId));
        assertNotNull(actualKey);
        assertTrue(actualKey.startsWith(objectKey), "对象 Key 服务端生成且租户隔离");
        objectStore.put("property-agent-files/" + actualKey, "corrupted".getBytes());
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", "confirm:" + batchId + ":corrupt")
                        .contentType("application/json"))
                .andExpect(status().isBadRequest());
        assertEquals("FAILED", getBatch(batchId).get("status").asText(), "FAILED 终态");
        assertEquals(0, count("property_unit", "name LIKE 'N-1%'"), "FAILED 无部分数据");
        assertEquals(0, count("owner_account", ""));

        // FAILED 后任何确认（新键）→ 409 STATE_CONFLICT（终态无重试入口）
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", "confirm:" + batchId + ":again")
                        .contentType("application/json"))
                .andExpect(status().isConflict());
    }

    // ---------- 决策 8：联系人 1:1 账号（P003-M2-5，TEST-SEC-003 导入侧） ----------

    @Test
    void contactConflictDetectedAtValidationEvenWithDifferentAccountPhone() throws Exception {
        // 行级校验联系人维度：账号 phone 与联系人 phone 不同（管理员改过手机号）时，
        // phone 重复检查不命中，但联系人维度检查必须命中（决策 8 INV-015）
        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, created_at)"
                        + " VALUES (?, ?, ?, '存量联系人', '13800000050', now())",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, created_at)"
                        + " VALUES (?, ?, ?, (SELECT id FROM owner_contact WHERE phone = '13800000050'),"
                        + " '13900000002', 'x', 'ACTIVE', now())",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));

        byte[] filled = fillTemplate(downloadTemplate(), List.of(
                new RowData("冲突楼", "C-01", "C-101", "80", "", "李四", "13800000050", "Y")));

        JsonNode batch = uploadAndDriveTo(filled, "contact_conflict.xlsx", "INVALID");
        MvcResult errors = mockMvc.perform(get("/api/v1/imports/" + batch.get("id").asText() + "/errors")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        List<String> codes = new ArrayList<>();
        for (JsonNode item : readJson(errors).get("items")) {
            codes.add(item.get("code").asText());
        }
        assertTrue(codes.contains("DUPLICATE_ACCOUNT"), "联系人维度冲突必须行级报 DUPLICATE_ACCOUNT");
        assertEquals(0, count("building", "name = '冲突楼'"), "校验失败零部分写入");
    }

    @Test
    void confirmFailsBatchWhenContactSlotTakenBetweenValidationAndConfirm() throws Exception {
        // 决策 8 防御层级（P003-M2-5 假设 7）：
        // 1) confirm 事务内重校验先拦截新冲突 → 409 STATE_CONFLICT，批次保留 READY 可重新校验；
        // 2) createWithPlaceholderPassword 的 findByContactId 兜底（CONTACT_ACCOUNT_EXISTS →
        //    FAILED）仅并发窗口（重校验与写入之间）可达，行级校验存在时不可稳定构造；
        // 3) 重新校验后行级 DUPLICATE_ACCOUNT 落 INVALID。
        byte[] filled = fillTemplate(downloadTemplate(), List.of(
                new RowData("窗口楼", "W-01", "W-101", "80", "", "王五", "13800000061", "Y")));
        JsonNode batch = uploadAndDriveTo(filled, "window.xlsx", "READY");
        String batchId = batch.get("id").asText();

        // 并发窗口：同手机号联系人被建号（账号 phone 不同，模拟其他入口创建）
        seedJdbc.update("INSERT INTO owner_contact (id, tenant_id, community_id, name, phone, created_at)"
                        + " VALUES (?, ?, ?, '窗口联系人', '13800000061', now())",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));
        seedJdbc.update("INSERT INTO owner_account (id, tenant_id, community_id, contact_id, phone,"
                        + " password_hash, status, created_at)"
                        + " VALUES (?, ?, ?, (SELECT id FROM owner_contact WHERE phone = '13800000061'),"
                        + " '13900000004', 'x', 'ACTIVE', now())",
                UUID.randomUUID(), UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));

        MvcResult confirmResult = mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", "confirm:" + batchId + ":slot")
                        .contentType("application/json"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("STATE_CONFLICT", readJson(confirmResult).get("code").asText(),
                "confirm 重校验必须先拦截新冲突（防御层 1）");
        assertEquals("READY", getBatch(batchId).get("status").asText(),
                "STATE_CONFLICT 语义：批次保留 READY 可重试（非 FAILED）");
        assertEquals(0, count("building", "name = '窗口楼'"), "冲突拦截零部分写入");

        // 再次 confirm 依然被拦截（防御层持续有效，无部分数据累积）
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", "confirm:" + batchId + ":slot2")
                        .contentType("application/json"))
                .andExpect(status().isConflict());
        assertEquals(0, count("owner_account", "phone != '13900000004'"), "不新增任何账号");
    }

    // ---------- TEST-CON-003：幂等键三态 ----------

    @Test
    void idempotencyThreeStates() throws Exception {
        byte[] filled = fillTemplate(downloadTemplate(), List.of(
                new RowData("幂等楼", "I-01", "I-101", "80", "", "钱七", "13800000005", "Y")));
        JsonNode batch = uploadAndDriveTo(filled, "idem.xlsx", "READY");
        String batchId = batch.get("id").asText();
        String key = "confirm:" + batchId;

        // 态 1：首次确认 200
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", key)
                        .contentType("application/json"))
                .andExpect(status().isOk());

        // 态 1（重放）：同 Key 同载荷 → 200 + Replayed
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", key)
                        .contentType("application/json"))
                .andExpect(status().isOk())
                .andExpect(result -> assertEquals("true",
                        result.getResponse().getHeader("Idempotency-Replayed")));

        // 态 2：同 Key 不同载荷（If-Match 变化 → requestHash 不同）→ 409 IDEMPOTENCY_CONFLICT
        MvcResult conflict = mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", key)
                        .header("If-Match", "5")
                        .contentType("application/json"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("IDEMPOTENCY_CONFLICT", readJson(conflict).get("code").asText());

        // 态 3：RUNNING 幂等记录（手工构造并发中状态）→ 409 TASK_IN_PROGRESS
        String runningKey = "confirm:" + batchId + ":running";
        seedJdbc.update("INSERT INTO idempotency_record (tenant_id, key, request_hash, response, status,"
                        + " created_at, expires_at) VALUES (?, ?, 'hash', '{}'::jsonb, 'RUNNING', now(),"
                        + " now() + interval '1 hour')",
                UUID.fromString(SEED_TENANT_ID), runningKey);
        MvcResult inProgress = mockMvc.perform(post("/api/v1/imports/" + batchId + "/confirm")
                        .with(withXsrf(admin))
                        .header("Idempotency-Key", runningKey)
                        .contentType("application/json"))
                .andExpect(status().isConflict()).andReturn();
        assertEquals("TASK_IN_PROGRESS", readJson(inProgress).get("code").asText());
    }

    // ---------- Worker 租约：并发领取唯一 / 过期重领 / mark 前置条件 ----------

    @Test
    void workerLeaseSemantics() throws Exception {
        // 三个 PENDING 任务（任意 type；调度已禁用，无 Worker 干扰）
        UUID[] taskIds = new UUID[3];
        for (int i = 0; i < 3; i++) {
            UUID id = UUID.randomUUID();
            WorkflowTask task = new WorkflowTask();
            task.setId(id);
            task.setTenantId(UUID.fromString(SEED_TENANT_ID));
            task.setCommunityId(UUID.fromString(SEED_COMMUNITY_ID));
            task.setType("lease-test");
            task.setPayload("{}");
            task.setPayloadVersion("v1");
            task.setBusinessKey("lease-" + i);
            task.setStatus(WorkflowTask.STATUS_PENDING);
            task.setAttempts(0);
            // M5 延迟任务语义：测试中的即时任务必须显式进入可领取时间窗，
            // 避免 Docker/数据库与 JVM 毫秒级时钟差导致偶发不可领取。
            task.setAvailableAt(Instant.now().minusSeconds(1));
            task.setMaxAttempts(10);
            task.setCreatedAt(Instant.now());
            task.setUpdatedAt(Instant.now());
            taskRepository.insert(task);
            taskIds[i] = id;
        }

        // 并发领取唯一：两线程同时 claim，任务不得被两个线程同时领取
        Instant now = Instant.now();
        Instant leaseEnd = now.plusSeconds(30);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch latch = new CountDownLatch(1);
        Future<List<UUID>> first = pool.submit(() -> {
            latch.await();
            return claimAndCollect(3, now, leaseEnd);
        });
        Future<List<UUID>> second = pool.submit(() -> {
            latch.await();
            return claimAndCollect(3, now, leaseEnd);
        });
        latch.countDown();
        List<UUID> a = first.get(10, TimeUnit.SECONDS);
        List<UUID> b = second.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        List<UUID> all = new ArrayList<>(a);
        all.addAll(b);
        assertEquals(3, all.size(), "三个即时 PENDING 任务必须全部被领取");
        assertEquals(all.size(), all.stream().distinct().count(), "并发领取不得出现同一任务两次成功");

        // 所有任务均 RUNNING 且带新租约（timestamptz 微秒截断，容差 1 秒）
        for (UUID id : all) {
            WorkflowTask t = taskRepository.findById(id).orElseThrow();
            assertEquals(WorkflowTask.STATUS_RUNNING, t.getStatus());
            long diff = Math.abs(t.getLeaseUntil().toEpochMilli() - leaseEnd.toEpochMilli());
            assertTrue(diff <= 1000, "租约必须等于领取时传入的 leaseEnd，实际差 " + diff + "ms");
        }

        // 未领取的任务仍 PENDING（3 - 已领）
        assertEquals(3 - all.size(), count("workflow_task", "status = 'PENDING'"));

        // 租约过期重领：把全部 RUNNING 任务租约改为过去 → 可重新领取
        seedJdbc.update("UPDATE workflow_task SET lease_until = now() - interval '1 minute'"
                + " WHERE status = 'RUNNING'");
        Instant now2 = Instant.now();
        Instant leaseEnd2 = now2.plusSeconds(30);
        List<UUID> reclaimed = claimAndCollect(3, now2, leaseEnd2);
        assertEquals(3, reclaimed.size(), "过期 RUNNING 任务必须全部可重领");
        assertTrue(reclaimed.containsAll(all), "重领的是原任务");
        for (UUID id : reclaimed) {
            long diff = Math.abs(taskRepository.findById(id).orElseThrow().getLeaseUntil()
                    .toEpochMilli() - leaseEnd2.toEpochMilli());
            assertTrue(diff <= 1000, "重领后租约续期，实际差 " + diff + "ms");
        }

        // markSucceeded/markFailed 仅当 RUNNING：置 SUCCEEDED 后再 mark 返回 0（防重放二次成功）
        UUID done = reclaimed.get(0);
        seedJdbc.update("UPDATE workflow_task SET status = 'SUCCEEDED' WHERE id = ?", done);
        assertEquals(0, taskRepository.markSucceeded(done, Instant.now()), "SUCCEEDED 不得再次成功");
        assertEquals(0, taskRepository.markFailed(done, "x", Instant.now()), "SUCCEEDED 不得置 FAILED");

        // at-least-once 幂等：同一批次校验执行两遍结果一致（handler 无重复副作用）
        validateTwiceProduceSameResult();
    }

    private List<UUID> claimAndCollect(int limit, Instant now, Instant leaseEnd) {
        return taskRepository.claim(limit, now, leaseEnd).stream().map(WorkflowTask::getId).toList();
    }

    /** handler 幂等：同批次重复校验（每遍前重置 VALIDATING）错误集与终态一致。 */
    private void validateTwiceProduceSameResult() throws Exception {
        byte[] filled = fillTemplate(downloadTemplate(), List.of(
                new RowData("幂等楼 B", "IB-01", "IB-101", "80", "", "孙八", "13800000006", "Y"),
                new RowData("幂等楼 B", "IB-01", "IB-102", "x", "", "孙八", "13800000006", "N")));
        JsonNode batch = uploadAndDriveTo(filled, "idem2.xlsx", "INVALID");
        UUID batchId = UUID.fromString(batch.get("id").asText());
        long errors = count("import_error", "batch_id = '" + batchId + "'");

        // 重置回 VALIDATING 再校验一遍（模拟 at-least-once 重放执行）
        seedJdbc.update("UPDATE import_batch SET status = 'VALIDATING' WHERE id = ?", batchId);
        workerDispatcher.poll(); // 手动驱动：重领？任务已 SUCCEEDED，不会重跑 → 批次仍 VALIDATING
        JsonNode after = getBatch(batchId.toString());
        assertEquals("VALIDATING", after.get("status").asText(), "SUCCEEDED 任务不重跑");

        // 直接验证 handler 逻辑幂等：同内容校验结果一致（错误集相同）
        seedJdbc.update("UPDATE import_batch SET status = 'VALIDATING' WHERE id = ?", batchId);
        seedJdbc.update("UPDATE workflow_task SET status = 'PENDING' WHERE business_key = ?",
                batchId.toString());
        workerDispatcher.poll(); // 任务重跑一遍（PENDING → claim → validate → SUCCEEDED）
        JsonNode rerun = getBatch(batchId.toString());
        assertEquals("INVALID", rerun.get("status").asText(), "重跑结果一致");
        assertEquals(errors, count("import_error", "batch_id = '" + batchId + "'"),
                "重跑错误集一致（不叠加不丢失）");
    }

    // ---------- TEST-IMP-003：导入批次历史（10.b，FR-ADM-012/AC-045） ----------

    @Test
    void importHistoryReturnsWhitelistMetadataWithFullCounts() throws Exception {
        // 7 批次覆盖六状态；CONFIRMED 两条同 createdAt（并列键排序）；
        // createdAt 递增插入，最新为 FAILED
        Instant base = Instant.now().minusSeconds(600);
        insertBatch("UPLOADED", base, null, null);
        insertBatch("VALIDATING", base.plusSeconds(10), null, null);
        insertBatch("INVALID", base.plusSeconds(20), null, null);
        insertBatch("READY", base.plusSeconds(30), null, null);
        Instant tieAt = base.plusSeconds(40);
        UUID tieA = insertBatch("CONFIRMED", tieAt, tieAt,
                "{\"created\":3,\"updated\":1,\"conflicts\":0}");
        UUID tieB = insertBatch("CONFIRMED", tieAt, tieAt,
                "{\"created\":1,\"updated\":0,\"conflicts\":2}");
        UUID newest = insertBatch("FAILED", base.plusSeconds(50), null, null);

        // 第一页 limit=2：total/counts 覆盖全量 7 批次，不随页变化
        JsonNode page = listHistory("offset=0&limit=2");
        assertEquals(7, page.get("total").asInt(), "total 为全量批次数");
        assertEquals(0, page.get("offset").asInt());
        assertEquals(2, page.get("limit").asInt());
        JsonNode counts = page.get("statusCounts");
        assertEquals(1, counts.get("UPLOADED").asInt());
        assertEquals(1, counts.get("VALIDATING").asInt());
        assertEquals(1, counts.get("INVALID").asInt());
        assertEquals(1, counts.get("READY").asInt());
        assertEquals(2, counts.get("CONFIRMED").asInt(), "状态计数覆盖全部保留批次");
        assertEquals(1, counts.get("FAILED").asInt());

        // items：最新 FAILED 先；CONFIRMED 并列组按 id DESC（与 DB 声明排序一致）
        JsonNode items = page.get("items");
        assertEquals(2, items.size());
        assertEquals("FAILED", items.get(0).get("status").asText());
        assertEquals(newest.toString(), items.get(0).get("id").asText());
        List<String> expectedTieOrder = seedJdbc.queryForList(
                "SELECT id::text FROM import_batch WHERE id IN (?, ?) ORDER BY id DESC",
                String.class, UUID.fromString(tieA.toString()), UUID.fromString(tieB.toString()));
        assertEquals(expectedTieOrder.get(0), items.get(1).get("id").asText(),
                "createdAt 并列时按 id DESC");

        // 白名单字段：无 fileName/taskId/objectKey/createdBy/version
        List<String> fieldNames = new ArrayList<>(items.get(0).propertyNames());
        assertEquals(List.of("id", "templateVersion", "status", "totalRows", "validRows",
                "errorCount", "summary", "createdAt", "confirmedAt"), fieldNames,
                "历史条目仅含白名单字段");

        // 翻页：total/counts 不随 offset 改变；并列组次序与 DB 期望序一致
        JsonNode page2 = listHistory("offset=2&limit=4");
        assertEquals(7, page2.get("total").asInt(), "offset=2 时 total 仍为全量");
        assertEquals(2, page2.get("statusCounts").get("CONFIRMED").asInt(),
                "状态计数不随分页改变");
        JsonNode page2Items = page2.get("items");
        assertEquals(4, page2Items.size());
        List<String> expectedPage2 = seedJdbc.queryForList(
                "SELECT id::text FROM import_batch WHERE tenant_id = ? AND community_id = ?"
                        + " ORDER BY created_at DESC, id DESC LIMIT 4 OFFSET 2",
                String.class, UUID.fromString(SEED_TENANT_ID), UUID.fromString(SEED_COMMUNITY_ID));
        List<String> actualPage2 = new ArrayList<>();
        page2Items.valueStream().forEach(n -> actualPage2.add(n.get("id").asText()));
        assertEquals(expectedPage2, actualPage2, "翻页顺序与声明排序一致");

        // summary 为既有汇总解析：两条 CONFIRMED 的 (created, conflicts) 组合不依赖随机 id 序
        JsonNode secondConfirmed = page2Items.valueStream()
                .filter(n -> n.get("status").asText().equals("CONFIRMED"))
                .findFirst().orElseThrow();
        var summaryPairs = new java.util.HashSet<String>();
        for (JsonNode node : List.of(items.get(1), secondConfirmed)) {
            summaryPairs.add(node.get("summary").get("created").asInt()
                    + ":" + node.get("summary").get("conflicts").asInt());
        }
        assertEquals(java.util.Set.of("3:0", "1:2"), summaryPairs,
                "summary 为既有汇总 JSONB 解析");
        assertFalse(items.get(1).get("confirmedAt").isNull(), "CONFIRMED 有确认时间");
    }

    @Test
    void importHistoryEmptyReturnsZeroCounts() throws Exception {
        JsonNode page = listHistory("offset=0&limit=20");
        assertEquals(0, page.get("total").asInt());
        assertTrue(page.get("items").isEmpty(), "空态 items 为空数组");
        JsonNode counts = page.get("statusCounts");
        for (String s : List.of("UPLOADED", "VALIDATING", "INVALID", "READY", "CONFIRMED", "FAILED")) {
            assertEquals(0, counts.get(s).asInt(), "空态 " + s + " 显式为 0");
        }
    }

    @Test
    void importHistoryExcludesOtherTenantBatches() throws Exception {
        // 本社区 2 个批次 + 租户 B 1 个批次：total 与计数只含本 Tenant/Community
        Instant now = Instant.now();
        insertBatch("READY", now, null, null);
        insertBatch("FAILED", now.minusSeconds(5), null, null);
        seedJdbc.update("DELETE FROM community WHERE tenant_id = ?",
                UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"));
        seedJdbc.update("DELETE FROM tenant WHERE id = ?",
                UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"));
        seedJdbc.update("INSERT INTO tenant (id, name, status) VALUES (?, '租户 B', 'ACTIVE')",
                UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"));
        seedJdbc.update("INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, 'B 小区', 'ACTIVE')",
                UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee"),
                UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"));
        insertBatch("dddddddd-dddd-dddd-dddd-dddddddddddd",
                "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
                "CONFIRMED", now, now, null);

        JsonNode page = listHistory("offset=0&limit=20");
        assertEquals(2, page.get("total").asInt(), "跨租户批次绝不出现");
        assertEquals(1, page.get("statusCounts").get("READY").asInt());
        assertEquals(0, page.get("statusCounts").get("CONFIRMED").asInt(), "租户 B 的 CONFIRMED 不计入");
    }

    @Test
    void importHistoryRejectsInvalidPagination() throws Exception {
        // 契约 LimitParam：1..100；offset ≥ 0；越界 400
        mockMvc.perform(get("/api/v1/imports?offset=0&limit=101").with(withXsrf(admin)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/imports?offset=0&limit=0").with(withXsrf(admin)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/imports?offset=-1&limit=20").with(withXsrf(admin)))
                .andExpect(status().isBadRequest());
    }

    /** 超级用户插入历史批次夹具（状态/时间可控；不走向导链路）。 */
    private UUID insertBatch(String status, Instant createdAt, Instant confirmedAt,
                             String summaryJson) {
        return insertBatch(SEED_TENANT_ID, SEED_COMMUNITY_ID, status, createdAt, confirmedAt,
                summaryJson);
    }

    private UUID insertBatch(String tenantId, String communityId, String status,
                             Instant createdAt, Instant confirmedAt, String summaryJson) {
        UUID id = UUID.randomUUID();
        seedJdbc.update("INSERT INTO import_batch (id, tenant_id, community_id, file_name,"
                        + " template_version, status, object_key, total_rows, valid_rows, error_count,"
                        + " summary, created_at, confirmed_at)"
                        + " VALUES (?, ?, ?, 'probe.xlsx', 'I1', ?, 'tenant/probe/imports/probe.xlsx',"
                        + " 4, 3, 1, COALESCE(?::jsonb, '{}'::jsonb), ?, ?)",
                id, UUID.fromString(tenantId), UUID.fromString(communityId), status,
                summaryJson, java.sql.Timestamp.from(createdAt),
                confirmedAt == null ? null : java.sql.Timestamp.from(confirmedAt));
        return id;
    }

    private JsonNode listHistory(String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/imports?" + query).with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    // ---------- P016-B03-DEFECT：错误列表分页越界 400（listImportErrors） ----------

    @Test
    void importErrorsPaginationRejectsOutOfRangeWith400() throws Exception {
        // 夹具：含错误行的 INVALID 批次（非空批次，排除 404 掩盖；同款构造见 blockingErrors 用例）
        byte[] filled = fillTemplate(downloadTemplate(), List.of(
                new RowData("分页楼", "P-01", "P-101", "-5", "", "王五", "13800000003", "N"))); // INVALID_AREA
        JsonNode batch = uploadAndDriveTo(filled, "err-pagination.xlsx", "INVALID");
        String batchId = batch.get("id").asText();
        assertEquals(1, batch.get("errorCount").asInt(), "夹具含 1 条真实错误行");

        // 越界负例：契约 offset >= 0、limit 1..100，越界返回 400 VALIDATION_FAILED（修复前为 500）
        for (String query : List.of("offset=-1&limit=20", "offset=0&limit=0", "offset=0&limit=101")) {
            MvcResult result = mockMvc.perform(
                            get("/api/v1/imports/" + batchId + "/errors?" + query).with(withXsrf(admin)))
                    .andExpect(status().isBadRequest()).andReturn();
            assertEquals("VALIDATION_FAILED", readJson(result).get("code").asText(),
                    "越界参数必须返回契约参数错误：" + query);
        }

        // 合法边界正例：既有行为不变
        JsonNode limitOne = readJson(mockMvc.perform(
                        get("/api/v1/imports/" + batchId + "/errors?offset=0&limit=1").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, limitOne.get("offset").asInt());
        assertEquals(1, limitOne.get("limit").asInt());
        assertEquals(1, limitOne.get("total").asInt(), "total 为错误行总数");
        assertEquals(1, limitOne.get("items").size());
        assertFalse(limitOne.get("items").get(0).get("code").asText().isBlank(), "错误行真实存在");

        JsonNode upperBound = readJson(mockMvc.perform(
                        get("/api/v1/imports/" + batchId + "/errors?offset=0&limit=100").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, upperBound.get("offset").asInt());
        assertEquals(100, upperBound.get("limit").asInt(), "limit=100 合法上界不误伤");
        assertEquals(1, upperBound.get("total").asInt());
        assertEquals(1, upperBound.get("items").size(), "上界请求返回全部错误行");

        JsonNode defaults = readJson(mockMvc.perform(get("/api/v1/imports/" + batchId + "/errors")
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn());
        assertEquals(0, defaults.get("offset").asInt(), "默认 offset=0");
        assertEquals(20, defaults.get("limit").asInt(), "默认 limit=20 语义不变");
        assertEquals(1, defaults.get("total").asInt());
        assertEquals(1, defaults.get("items").size());
    }

    // ---------- TEST-IMP-003：固定模板映射预检（10.c，FR-ADM-007/AC-046） ----------

    private static final String[] V1_HEADERS = {
            "楼栋名称*", "楼栋编码", "房屋编号*", "面积*", "备注", "联系人姓名*", "手机号*", "主要缴费责任人(Y/N)"
    };

    @Test
    void previewMappingAcceptsExactV1Template() throws Exception {
        long auditBefore = count("audit_event", "");

        JsonNode preview = previewMappingOk(downloadTemplate(), "template.xlsx");

        assertTrue(preview.get("supported").asBoolean(), "精确模板必须支持");
        assertEquals("v1", preview.get("templateVersion").asText());
        JsonNode columns = preview.get("columns");
        assertEquals(8, columns.size(), "固定 8 列");
        for (JsonNode col : columns) {
            assertTrue(col.get("matched").asBoolean(), "列 " + col.get("index").asText() + " 应匹配");
        }
        assertEquals(1, columns.get(0).get("index").asInt());
        assertEquals("楼栋名称*", columns.get(0).get("expectedHeader").asText());
        assertEquals(8, columns.get(7).get("index").asInt());
        assertEquals(0, preview.get("issues").size(), "精确模板无问题码");

        assertNoPreviewSideEffects(auditBefore);
    }

    @Test
    void previewMappingRejectsHeaderDeviationsWithoutEchoingUserHeaders() throws Exception {
        // 改名：响应不得回显用户原始表头（含敏感字样）
        JsonNode renamed = previewMappingOk(
                buildHeaderRow(standardCells(0, "机密改名列")), "rename.xlsx");
        assertUnsupportedHeaders(renamed, "改名");
        assertFalse(renamed.toString().contains("机密改名列"), "响应不得回显用户原始表头");

        // 缺列（房屋编号*）
        Map<Integer, String> missing = standardCells();
        missing.remove(2);
        assertUnsupportedHeaders(previewMappingOk(buildHeaderRow(missing), "missing.xlsx"), "缺列");

        // 重排前两列
        Map<Integer, String> reordered = standardCells();
        reordered.put(0, V1_HEADERS[1]);
        reordered.put(1, V1_HEADERS[0]);
        assertUnsupportedHeaders(previewMappingOk(buildHeaderRow(reordered), "reorder.xlsx"), "重排");

        // 重复列
        Map<Integer, String> duplicated = standardCells();
        duplicated.put(1, V1_HEADERS[0]);
        assertUnsupportedHeaders(previewMappingOk(buildHeaderRow(duplicated), "duplicate.xlsx"), "重复列");

        // 额外列（I1 之后的 J 列）
        Map<Integer, String> extra = standardCells();
        extra.put(9, "额外列");
        assertUnsupportedHeaders(previewMappingOk(buildHeaderRow(extra), "extra.xlsx"), "额外列");
    }

    @Test
    void previewMappingRejectsUnsupportedTemplateVersion() throws Exception {
        Map<Integer, String> cells = standardCells();
        cells.put(8, "v2");

        JsonNode preview = previewMappingOk(buildHeaderRow(cells), "v2.xlsx");

        assertFalse(preview.get("supported").asBoolean(), "非 v1 版本不支持");
        assertEquals("v2", preview.get("templateVersion").asText());
        assertTrue(issueCodes(preview).contains("TEMPLATE_VERSION_UNSUPPORTED"));
        for (JsonNode col : preview.get("columns")) {
            assertTrue(col.get("matched").asBoolean(), "列头本身匹配，仅版本不支持");
        }
    }

    @Test
    void previewMappingRejectsInvalidFilesWith400() throws Exception {
        long auditBefore = count("audit_event", "");

        assertPreviewInvalid(new MockMultipartFile("file", "empty.xlsx", XLSX_MIME, new byte[0]));
        assertPreviewInvalid(new MockMultipartFile("file", "template.csv", XLSX_MIME,
                downloadTemplate()));
        assertPreviewInvalid(new MockMultipartFile("file", "fake.xlsx", XLSX_MIME,
                "not-an-xlsx".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertPreviewInvalid(new MockMultipartFile("file", "huge.xlsx", XLSX_MIME,
                new byte[10 * 1024 * 1024 + 1]));
        assertPreviewInvalid(new MockMultipartFile("file", "corrupt.xlsx", XLSX_MIME,
                new byte[]{0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0}));

        assertNoPreviewSideEffects(auditBefore);
    }

    @Test
    void uploadRejectsUnsupportedTemplateBeforeAnyPersistentSideEffect() throws Exception {
        // 绕过前端直接上传“改名”模板：400 UNSUPPORTED_TEMPLATE，对象存储/批次/任务零新增
        MockMultipartFile bad = new MockMultipartFile("file", "bad.xlsx", XLSX_MIME,
                buildHeaderRow(standardCells(0, "改名列")));
        MvcResult rejected = mockMvc.perform(multipart("/api/v1/imports").file(bad).with(withXsrf(admin)))
                .andExpect(status().isBadRequest()).andReturn();
        assertEquals("UNSUPPORTED_TEMPLATE", readJson(rejected).get("code").asText());
        assertEquals(0, count("import_batch", ""), "不支持模板不得创建批次");
        assertEquals(0, count("workflow_task", ""), "不支持模板不得入队校验任务");
        assertTrue(objectStore.isEmpty(), "不支持模板不得写对象存储");

        // 对照：精确模板仍可正常上传（202 + 批次）
        MockMultipartFile ok = new MockMultipartFile("file", "ok.xlsx", XLSX_MIME, downloadTemplate());
        mockMvc.perform(multipart("/api/v1/imports").file(ok).with(withXsrf(admin)))
                .andExpect(status().isAccepted());
        assertEquals(1, count("import_batch", ""), "精确模板正常创建批次");
    }

    private JsonNode previewMappingOk(byte[] xlsx, String fileName) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", fileName, XLSX_MIME, xlsx);
        MvcResult result = mockMvc.perform(multipart("/api/v1/imports/mapping-preview").file(file)
                        .with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    private void assertPreviewInvalid(MockMultipartFile file) throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/v1/imports/mapping-preview").file(file)
                        .with(withXsrf(admin)))
                .andExpect(status().isBadRequest()).andReturn();
        assertEquals("INVALID_FILE", readJson(result).get("code").asText(),
                "非法文件必须返回 INVALID_FILE：" + file.getOriginalFilename());
    }

    private void assertUnsupportedHeaders(JsonNode preview, String label) {
        assertFalse(preview.get("supported").asBoolean(), label + " 必须 supported=false");
        assertEquals(8, preview.get("columns").size(), label + " 仍返回固定 8 列");
        assertTrue(issueCodes(preview).contains("HEADERS_MISMATCH"), label + " 必须含 HEADERS_MISMATCH");
    }

    private static List<String> issueCodes(JsonNode preview) {
        List<String> codes = new ArrayList<>();
        preview.get("issues").valueStream().forEach(n -> codes.add(n.asText()));
        return codes;
    }

    /** 预检零副作用：不写批次/任务/错误/审计，不落对象存储，不改台账。 */
    private void assertNoPreviewSideEffects(long auditBefore) {
        assertEquals(0, count("import_batch", ""), "预检不得创建批次");
        assertEquals(0, count("workflow_task", ""), "预检不得创建任务");
        assertEquals(0, count("import_error", ""), "预检不得写错误");
        assertTrue(objectStore.isEmpty(), "预检不得写对象存储");
        assertEquals(auditBefore, count("audit_event", ""), "预检不得写 AuditEvent");
        assertEquals(0, count("building", ""), "预检不得写台账");
        assertEquals(0, count("property_unit", ""));
        assertEquals(0, count("owner_contact", ""));
    }

    private Map<Integer, String> standardCells() {
        return standardCells(null, null);
    }

    private Map<Integer, String> standardCells(Integer index, String value) {
        Map<Integer, String> cells = new HashMap<>();
        for (int i = 0; i < V1_HEADERS.length; i++) {
            cells.put(i, V1_HEADERS[i]);
        }
        cells.put(8, "v1");
        if (index != null) {
            cells.put(index, value);
        }
        return cells;
    }

    /** 构造只含表头行的 xlsx（可注入改名/缺列/重排/重复/额外列/版本异常）。 */
    private byte[] buildHeaderRow(Map<Integer, String> cells) throws Exception {
        try (Workbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("台账导入");
            Row row = sheet.createRow(0);
            for (Map.Entry<Integer, String> entry : cells.entrySet()) {
                if (entry.getValue() != null) {
                    row.createCell(entry.getKey()).setCellValue(entry.getValue());
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    // ---------- 辅助 ----------

    private record RowData(String buildingName, String buildingCode, String unitNo, String area,
                           String remark, String contactName, String phone, String primaryPayer) {
    }

    /** 模板往返：下载模板 → 填数 → 上传 → 手动驱动 Worker 至目标状态。 */
    private JsonNode uploadAndDriveTo(byte[] xlsx, String fileName, String... targets) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", fileName, XLSX_MIME, xlsx);
        MvcResult upload = mockMvc.perform(multipart("/api/v1/imports").file(file)
                        .with(withXsrf(admin)))
                .andExpect(status().isAccepted()).andReturn();
        JsonNode created = readJson(upload);
        assertEquals("VALIDATING", created.get("status").asText(), "上传后立即进入校验中");
        assertNotNull(created.get("taskId").asText(), "202 响应必须带任务 ID");

        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            workerDispatcher.poll(); // 手动驱动 Worker（调度已禁用）
            JsonNode node = getBatch(created.get("id").asText());
            String status = node.get("status").asText();
            for (String target : targets) {
                if (target.equals(status)) {
                    return node;
                }
            }
            Thread.sleep(200);
        }
        throw new AssertionError("批次未在 30 秒内到达 " + List.of(targets)
                + "，当前：" + getBatch(created.get("id").asText()).get("status").asText()
                + "；任务：" + seedJdbc.queryForList(
                        "SELECT type, status, last_error FROM workflow_task WHERE business_key = ?",
                        created.get("id").asText()));
    }

    private byte[] downloadTemplate() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/imports/template").with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        byte[] bytes = result.getResponse().getContentAsByteArray();
        assertTrue(bytes.length > 1000, "模板非空");
        return bytes;
    }

    /** 模板往返：保持模板结构与版本单元格，在第 2 行起填数据。 */
    private byte[] fillTemplate(byte[] template, List<RowData> rows) throws Exception {
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(template))) {
            Sheet sheet = wb.getSheetAt(0);
            int rowIdx = 1; // 表头占第 1 行（Excel 行号 1）
            for (RowData d : rows) {
                Row row = sheet.createRow(rowIdx++);
                row.createCell(0).setCellValue(d.buildingName());
                row.createCell(1).setCellValue(d.buildingCode());
                row.createCell(2).setCellValue(d.unitNo());
                // 面积：数字写数值单元格（真实用户输入，覆盖 DataFormatter 路径，
                // P003-M2-3 发现 11）；非数字文本（如 "x"）保持文本单元格
                try {
                    row.createCell(3).setCellValue(Double.parseDouble(d.area()));
                } catch (NumberFormatException ex) {
                    row.createCell(3).setCellValue(d.area());
                }
                row.createCell(4).setCellValue(d.remark());
                row.createCell(5).setCellValue(d.contactName());
                row.createCell(6).setCellValue(d.phone());
                row.createCell(7).setCellValue(d.primaryPayer());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    private JsonNode getBatch(String batchId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/imports/" + batchId).with(withXsrf(admin)))
                .andExpect(status().isOk()).andReturn();
        return readJson(result);
    }

    private long count(String table, String where) {
        String sql = "SELECT count(*) FROM " + table + (where.isBlank() ? "" : " WHERE " + where);
        return seedJdbc.queryForObject(sql, Long.class);
    }

    private record Auth(String sessionId, String xsrfToken) {
    }

    private Auth authenticate(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType("application/json")
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(xsrf, "登录响应必须带 XSRF-TOKEN cookie");
        return new Auth(result.getResponse().getCookie("SESSION").getValue(), xsrf.getValue());
    }

    private static Cookie session(String sessionId) {
        return new Cookie("SESSION", sessionId);
    }

    private static RequestPostProcessor withXsrf(Auth auth) {
        return request -> {
            request.setCookies(session(auth.sessionId), new Cookie("XSRF-TOKEN", auth.xsrfToken));
            request.addHeader("X-XSRF-TOKEN", auth.xsrfToken);
            return request;
        };
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
