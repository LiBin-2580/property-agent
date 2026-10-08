package com.propertyagent.server.shared;

import io.minio.MinioClient;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 真实 HTTP 验证 Session Filter 无法获取数据库连接时返回 Problem Details 并可重试。 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class InfrastructureUnavailableHttpIntegrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");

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
        registry.add("spring.datasource.hikari.connection-timeout", () -> "1000");
        registry.add("app.seed.tenant-id", TENANT::toString);
        registry.add("app.seed.community-id", COMMUNITY::toString);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("spring.task.scheduling.enabled", () -> "false");
    }

    @Value("${local.server.port}")
    int httpPort;

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    MinioClient minioClient;

    @Test
    void databaseOutageBeforeControllerReturns503ProblemThenRecovers() throws Exception {
        Auth auth = login();
        String sessionCookie = "SESSION=" + auth.sessionId();

        HttpResult baseline = getCommunityLastEdit(sessionCookie);
        assertEquals(200, baseline.statusCode(), baseline.body());

        JdbcTemplate adminJdbc = new JdbcTemplate(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        boolean applicationRoleDisabled = false;
        try {
            // 仅在本测试随机隔离库禁用应用连接账号并断开已有连接，模拟连接池无法获取连接。
            adminJdbc.execute("ALTER ROLE application_role NOLOGIN");
            applicationRoleDisabled = true;
            adminJdbc.queryForList("SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
                    + "WHERE usename = 'application_role' AND pid <> pg_backend_pid()");
            HttpResult unavailable = getCommunityLastEdit(sessionCookie);
            assertEquals(503, unavailable.statusCode(), unavailable.body());
            assertTrue(unavailable.contentType().startsWith("application/problem+json"),
                    unavailable.contentType());
            assertTrue(unavailable.body().contains("\"code\":\"SERVICE_UNAVAILABLE\""),
                    unavailable.body());
            assertTrue(unavailable.body().contains("\"status\":503"), unavailable.body());
            assertTrue(unavailable.body().contains("服务暂时不可用，请稍后重试"), unavailable.body());
            assertTrue(!unavailable.body().contains("PSQLException")
                    && !unavailable.body().contains("jdbc:"), unavailable.body());
        } finally {
            if (applicationRoleDisabled) {
                adminJdbc.execute("ALTER ROLE application_role LOGIN");
            }
        }

        HttpResult recovered = null;
        for (int attempt = 0; attempt < 20; attempt++) {
            recovered = getCommunityLastEdit(sessionCookie);
            if (recovered.statusCode() == 200) {
                break;
            }
            Thread.sleep(250);
        }
        assertNotNull(recovered);
        assertEquals(200, recovered.statusCode(), recovered.body());
    }

    private Auth login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/internal/login")
                        .contentType("application/json")
                        .content("{\"username\":\"seed-admin\",\"password\":\"Admin@2026\"}"))
                .andExpect(status().isOk()).andReturn();
        MockHttpServletResponse response = result.getResponse();
        Cookie session = response.getCookie("SESSION");
        assertNotNull(session, "登录必须返回 SESSION cookie");
        return new Auth(session.getValue());
    }

    private HttpResult getCommunityLastEdit(String sessionCookie) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "http://127.0.0.1:" + httpPort + "/api/v1/community/last-edit").openConnection();
        connection.setConnectTimeout(5_000);
        connection.setReadTimeout(10_000);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Cookie", sessionCookie);
        try {
            int status = connection.getResponseCode();
            var stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return new HttpResult(status, connection.getContentType() == null ? "" : connection.getContentType(), body);
        } finally {
            connection.disconnect();
        }
    }

    private record HttpResult(int statusCode, String contentType, String body) {
    }

    private record Auth(String sessionId) {
    }
}
