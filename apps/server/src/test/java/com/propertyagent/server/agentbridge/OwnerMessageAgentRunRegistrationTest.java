package com.propertyagent.server.agentbridge;

import com.propertyagent.server.customerservice.application.MessageSendService;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.shared.TenantContext;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 业主消息 AgentRun 登记回归测试（2026-08-30 三断点修复验证）。
 *
 * <p>验证链路断点修复：
 * <ol>
 *   <li>OWNER 消息通过 OWNER_WEB → AgentRun 创建（修复：移除 "OWNER_WEB" 整通道排除）</li>
 *   <li>STAFF 回复通过 OWNER_WEB → 不创建 AgentRun（防死循环）</li>
 *   <li>AGENT 消息 → 不创建 AgentRun（防死循环）</li>
 *   <li>HUMAN_TAKEOVER → 不创建 AgentRun</li>
 *   <li>PAUSED（CONVERSATION 级）→ 不创建 AgentRun</li>
 * </ol></p>
 *
 * <p>使用 {@code @Transactional} 确保 {@code @TransactionalEventListener(BEFORE_COMMIT)}
 * 在同一事务内触发 AgentRun 登记。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class OwnerMessageAgentRunRegistrationTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COMMUNITY = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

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

    @Autowired
    private MessageSendService messageSendService;

    @MockitoBean
    private MinioClient minioClient;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    private static final UUID CONTACT = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private TenantContext ctx;

    @BeforeEach
    void setUp() {
        seedJdbc.execute("SET app.tenant_id = '" + TENANT + "'");
        seedJdbc.execute("""
                TRUNCATE TABLE agent_run, message, idempotency_record,
                agent_control, conversation, owner_account, owner_contact CASCADE
                """);

        // FK 前置：先插入 owner_contact，再由 insertConversation 按需插入 owner_account
        seedJdbc.update("""
                INSERT INTO owner_contact (id, tenant_id, community_id, name, phone,
                    version, created_at, updated_at)
                VALUES (?, ?, ?, '测试联系人', '13800000000', 0, NOW(), NOW())
                ON CONFLICT (id) DO NOTHING
                """, CONTACT, TENANT, COMMUNITY);

        ctx = new TenantContext(TENANT, COMMUNITY, UUID.randomUUID());

        var auth = new UsernamePasswordAuthenticationToken("seed-admin", null,
                List.of(() -> "ROLE-001"));
        auth.setDetails(ctx);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    // ---------- 断点 1：OWNER 消息通过 OWNER_WEB → AgentRun 创建 ----------

    @Test
    void ownerMessageViaOwnerWebCreatesAgentRun() {
        UUID conversationId = insertConversation("AGENT_ACTIVE");
        Conversation conversation = loadConversation(conversationId);

        messageSendService.send(ctx, conversation, "OWNER",
                UUID.randomUUID(), "测试业主", "OWNER_WEB",
                "我家漏水了", Conversation.STATUS_OPEN, UUID.randomUUID().toString());

        // 验证：processing_state 置为 PROCESSING
        String processingState = seedJdbc.queryForObject(
                "SELECT processing_state FROM conversation WHERE id = ?",
                String.class, conversationId);
        assertEquals("PROCESSING", processingState,
                "OWNER 消息通过 OWNER_WEB 后 processing_state 必须为 PROCESSING");

        // 验证：AgentRun 已登记
        int runCount = countAgentRuns(conversationId);
        assertEquals(1, runCount, "OWNER 消息必须创建 1 个 AgentRun");
    }

    // ---------- 断点 1：STAFF 回复通过 OWNER_WEB → 不创建 AgentRun ----------

    @Test
    void staffReplyViaOwnerWebDoesNotCreateAgentRun() {
        UUID conversationId = insertConversation("AGENT_ACTIVE");
        Conversation conversation = loadConversation(conversationId);

        messageSendService.send(ctx, conversation, "STAFF",
                UUID.randomUUID(), "客服小李", "OWNER_WEB",
                "已收到，正在处理", Conversation.STATUS_WAITING_OWNER, UUID.randomUUID().toString());

        // 验证：无 AgentRun
        int runCount = countAgentRuns(conversationId);
        assertEquals(0, runCount, "STAFF 回复不得创建 AgentRun");

        // 验证：processing_state 未变（仍为数据库默认值 RESULT）
        String processingState = seedJdbc.queryForObject(
                "SELECT processing_state FROM conversation WHERE id = ?",
                String.class, conversationId);
        assertEquals("RESULT", processingState, "STAFF 回复不得修改 processing_state");
    }

    // ---------- AGENT 消息 → 不创建 AgentRun ----------

    @Test
    void agentMessageDoesNotCreateAgentRun() {
        UUID conversationId = insertConversation("AGENT_ACTIVE");
        Conversation conversation = loadConversation(conversationId);

        messageSendService.send(ctx, conversation, "AGENT",
                UUID.randomUUID(), "物业助手", "AGENT",
                "根据知识库...", Conversation.STATUS_WAITING_OWNER, UUID.randomUUID().toString());

        int runCount = countAgentRuns(conversationId);
        assertEquals(0, runCount, "AGENT 消息不得创建 AgentRun");
    }

    // ---------- HUMAN_TAKEOVER → 不创建 AgentRun ----------

    @Test
    void humanTakeoverBlocksAgentRun() {
        UUID conversationId = insertConversation("HUMAN_TAKEOVER");
        Conversation conversation = loadConversation(conversationId);

        messageSendService.send(ctx, conversation, "OWNER",
                UUID.randomUUID(), "测试业主", "OWNER_WEB",
                "人工接管期间的消息", Conversation.STATUS_OPEN, UUID.randomUUID().toString());

        int runCount = countAgentRuns(conversationId);
        assertEquals(0, runCount, "HUMAN_TAKEOVER 状态不得创建 AgentRun");
    }

    // ---------- PAUSED → 不创建 AgentRun ----------

    @Test
    void pausedConversationBlocksAgentRun() {
        UUID conversationId = insertConversation("AGENT_ACTIVE");

        // 直接插入 PAUSED 控制记录（测试 AgentControlQueryService.isPaused 查询逻辑）
        insertPausedControl("CONVERSATION", conversationId);

        Conversation conversation = loadConversation(conversationId);

        messageSendService.send(ctx, conversation, "OWNER",
                UUID.randomUUID(), "测试业主", "OWNER_WEB",
                "暂停期间的消息", Conversation.STATUS_OPEN, UUID.randomUUID().toString());

        int runCount = countAgentRuns(conversationId);
        assertEquals(0, runCount, "PAUSED 状态不得创建 AgentRun");
    }

    // ---------- 辅助方法 ----------

    /** 通过 JDBC 插入对话（含 FK 前置 owner_account）。 */
    private UUID insertConversation(String controlState) {
        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        // FK 前置：先插入 owner_account
        seedJdbc.update("""
                INSERT INTO owner_account (id, tenant_id, community_id, contact_id,
                    phone, password_hash, status, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'hashed', 'ACTIVE', 0, NOW(), NOW())
                ON CONFLICT (id) DO NOTHING
                """, owner, TENANT, COMMUNITY, CONTACT,
                "phone-" + owner.toString().substring(0, 8));
        seedJdbc.update("""
                INSERT INTO conversation (id, tenant_id, community_id, owner_account_id,
                    status, control_state, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'OPEN', ?, 0, NOW(), NOW())
                """, id, TENANT, COMMUNITY, owner, controlState);
        return id;
    }

    /** 从 DB 加载 Conversation DO（满足 MessageSendService 参数签名）。 */
    private Conversation loadConversation(UUID id) {
        Conversation c = new Conversation();
        c.setId(id);
        c.setTenantId(TENANT);
        c.setCommunityId(COMMUNITY);
        c.setOwnerAccountId(seedJdbc.queryForObject(
                "SELECT owner_account_id FROM conversation WHERE id = ?", UUID.class, id));
        c.setStatus(seedJdbc.queryForObject(
                "SELECT status FROM conversation WHERE id = ?", String.class, id));
        c.setControlState(seedJdbc.queryForObject(
                "SELECT control_state FROM conversation WHERE id = ?", String.class, id));
        c.setProcessingState(seedJdbc.queryForObject(
                "SELECT processing_state FROM conversation WHERE id = ?", String.class, id));
        c.setVersion(seedJdbc.queryForObject(
                "SELECT version FROM conversation WHERE id = ?", Long.class, id));
        c.setCreatedAt(Instant.now());
        c.setUpdatedAt(Instant.now());
        return c;
    }

    private int countAgentRuns(UUID conversationId) {
        return seedJdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_run WHERE registration_key LIKE ?",
                Integer.class,
                "conversation:" + conversationId + ":%");
    }

    private void insertPausedControl(String scopeType, UUID scopeId) {
        seedJdbc.update("""
                INSERT INTO agent_control (id, tenant_id, community_id, scope_type, scope_id,
                    state, reason, operated_by, operated_at, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'PAUSED', '测试暂停', ?, NOW(), 0, NOW(), NOW())
                """,
                UUID.randomUUID(), TENANT, COMMUNITY,
                scopeType, scopeId, UUID.randomUUID());
    }
}
