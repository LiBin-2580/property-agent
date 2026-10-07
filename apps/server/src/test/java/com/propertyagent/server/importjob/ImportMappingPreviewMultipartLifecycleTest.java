package com.propertyagent.server.importjob;

import io.minio.MinioClient;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.Cookie;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 映射预检的真实 multipart 请求期临时文件生命周期（ADR-020，TEST-IMP-003）。
 *
 * <p>MockMvc 的 multipart 不经过 Servlet 容器解析，无法验证临时文件行为；本类使用
 * 随机端口 + 真实 HTTP multipart，在成功（200）与失败（400）响应结束后断言容器临时
 * 目录无残留，并确认预检全程未接触对象存储。默认 {@code file-size-threshold=0}，
 * 容器会把每个 multipart 文件写入 ServletContext 临时目录，故残留扫描非空检查。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class ImportMappingPreviewMultipartLifecycleTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String ADMIN_USERNAME = "seed-admin";
    private static final String ADMIN_PASSWORD = "Admin@2026";
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String[] V1_HEADERS = {
            "楼栋名称*", "楼栋编码", "房屋编号*", "面积*", "备注", "联系人姓名*", "手机号*", "主要缴费责任人(Y/N)"
    };

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app").withUsername("postgres").withPassword("test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("app.seed.tenant-id", TENANT::toString);
        registry.add("app.seed.community-id", COMMUNITY::toString);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Value("${local.server.port}")
    int httpPort;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    ServletContext servletContext;

    @Autowired
    MultipartProperties multipartProperties;

    @MockitoBean
    MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seedJdbc.execute("TRUNCATE TABLE import_error, import_batch, workflow_task, "
                + "role_assignment, internal_account, spring_session_attributes, spring_session CASCADE");
        seedJdbc.update(
                "INSERT INTO internal_account (id, tenant_id, community_id, username, display_name,"
                        + " password_hash, status, version) VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', 0)",
                UUID.randomUUID(), TENANT, COMMUNITY, ADMIN_USERNAME, "种子管理员",
                passwordEncoder.encode(ADMIN_PASSWORD));
        seedJdbc.update(
                "INSERT INTO role_assignment (id, account_id, tenant_id, role)"
                        + " VALUES (?, (SELECT id FROM internal_account WHERE username = ?), ?, 'ROLE-001')",
                UUID.randomUUID(), ADMIN_USERNAME, TENANT);
    }

    @Test
    void previewRequestsLeaveNoTempFilesAfterSuccessAndFailure() throws Exception {
        // 前提：threshold 保持默认 0 且未指定 location → 容器将 multipart 缓冲到 Servlet 临时目录
        assertTrue(multipartProperties.getFileSizeThreshold().toBytes() == 0L,
                "multipart threshold 必须保持默认 0（ADR-020 不得全局调高）");
        assertTrue(multipartProperties.getLocation() == null || multipartProperties.getLocation().isBlank(),
                "不得为预检指定持久化 multipart location");

        File tempDir = (File) servletContext.getAttribute(ServletContext.TEMPDIR);
        assertNotNull(tempDir, "ServletContext 临时目录必须存在");
        int baseline = listTempFiles(tempDir).size();

        Auth admin = login();

        // 成功：精确模板 → 200 supported=true
        HttpResult accepted = postTemplate(admin, "template.xlsx", validTemplate());
        assertEquals(200, accepted.statusCode(), accepted.body());
        assertTrue(accepted.body().contains("\"supported\":true"), accepted.body());
        assertTempFilesAtBaseline(baseline, tempDir, "成功响应");

        // 结构不支持：200 supported=false
        HttpResult unsupported = postTemplate(admin, "renamed.xlsx", renamedTemplate());
        assertEquals(200, unsupported.statusCode(), unsupported.body());
        assertTrue(unsupported.body().contains("\"supported\":false"), unsupported.body());
        assertTempFilesAtBaseline(baseline, tempDir, "不支持模板响应");

        // 非法文件：400 INVALID_FILE（容器已缓冲请求，仍须清理）
        HttpResult invalid = postTemplate(admin, "bad.csv", "not-an-xlsx".getBytes(StandardCharsets.UTF_8));
        assertEquals(400, invalid.statusCode(), invalid.body());
        assertTempFilesAtBaseline(baseline, tempDir, "非法文件响应");

        // 预检全程不得触碰对象存储
        verifyNoInteractions(minioClient);
    }

    // ---------- 真实 HTTP multipart ----------

    private HttpResult postTemplate(Auth auth, String fileName, byte[] content) throws Exception {
        String boundary = "p016-b03-10c-boundary";
        byte[] prefix = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + fileName + "\"\r\nContent-Type: " + XLSX_MIME + "\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);

        HttpURLConnection connection = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + httpPort + "/api/v1/imports/mapping-preview").openConnection();
        connection.setConnectTimeout(30_000);
        connection.setReadTimeout(30_000);
        connection.setDoOutput(true);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Cookie",
                "SESSION=" + auth.sessionId() + "; XSRF-TOKEN=" + auth.xsrfToken());
        connection.setRequestProperty("X-XSRF-TOKEN", auth.xsrfToken());
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        connection.setFixedLengthStreamingMode(prefix.length + content.length + suffix.length);
        try (var output = connection.getOutputStream()) {
            output.write(prefix);
            output.write(content);
            output.write(suffix);
        }
        int status = connection.getResponseCode();
        var stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String body = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        connection.disconnect();
        return new HttpResult(status, body);
    }

    /** 断言临时文件数回落到请求前基线（容器回收为同步行为，给少量重试窗口）。 */
    private void assertTempFilesAtBaseline(int baseline, File dir, String label) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3_000;
        int count = listTempFiles(dir).size();
        while (count > baseline && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
            count = listTempFiles(dir).size();
        }
        assertEquals(baseline, count, label + "结束后容器临时目录不得残留文件：" + listTempFiles(dir));
    }

    private static List<File> listTempFiles(File dir) {
        File[] listed = dir.listFiles((d, name) -> name.endsWith(".tmp"));
        return listed == null ? List.of() : Arrays.asList(listed);
    }

    // ---------- 夹具与登录 ----------

    private byte[] validTemplate() throws Exception {
        return buildTemplate(V1_HEADERS, "v1");
    }

    private byte[] renamedTemplate() throws Exception {
        String[] renamed = Arrays.copyOf(V1_HEADERS, V1_HEADERS.length);
        renamed[0] = "楼栋名";
        return buildTemplate(renamed, "v1");
    }

    private byte[] buildTemplate(String[] headers, String version) throws Exception {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("台账导入");
            Row row = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                row.createCell(i).setCellValue(headers[i]);
            }
            row.createCell(8).setCellValue(version);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private Auth login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType("application/json")
                        .content("{\"username\":\"" + ADMIN_USERNAME + "\",\"password\":\"" + ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        MockHttpServletResponse response = result.getResponse();
        Cookie session = response.getCookie("SESSION");
        Cookie xsrf = response.getCookie("XSRF-TOKEN");
        assertNotNull(session, "登录必须返回 SESSION cookie");
        assertNotNull(xsrf, "登录必须返回 XSRF-TOKEN cookie");
        return new Auth(session.getValue(), xsrf.getValue());
    }

    private record Auth(String sessionId, String xsrfToken) {
    }

    private record HttpResult(int statusCode, String body) {
    }
}
