package com.propertyagent.server.knowledge.repository;

import com.propertyagent.server.knowledge.application.KnowledgeArticleApplicationService;
import com.propertyagent.server.knowledge.domain.KnowledgeArticle;
import com.propertyagent.server.shared.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 管理列表查询数据库集成（P016-B04 11.b，TEST-KB-002）：
 * LIKE 字面转义、共同谓词、稳定排序、application_role 双域 RLS、
 * REPEATABLE_READ 同快照并发屏障（M0 取证 evidence §2 的实现落地验证）。
 *
 * <p>业务表 FORCE RLS：夹具由超级用户写入、查询经 application_role 连接并
 * 在事务内注入 TenantContext GUC（TenantSqlInterceptor）；不使用 BYPASSRLS。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class KnowledgeArticleRepositoryIntegrationTest {

    private static final UUID T1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID C1 = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID C2 = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID T2 = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID C3 = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID OPERATOR = UUID.fromString("66666666-6666-6666-6666-666666666666");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.4")
            .withDatabaseName("property_app")
            .withUsername("postgres")
            .withPassword("test");

    @org.springframework.test.context.DynamicPropertySource
    static void databaseProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "application_role");
        registry.add("spring.datasource.password", () -> "app_placeholder_2026");
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("service-auth.active-secret", () -> "test-service-auth-secret");
        registry.add("app.seed.tenant-id", () -> T1.toString());
        registry.add("app.seed.community-id", () -> C1.toString());
    }

    /** MinIO mock：importjob 依赖 bean（本测试不涉及导入，仅需存在，与 KnowledgeArticleIntegrationTest 同）。 */
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private io.minio.MinioClient minioClient;

    @Autowired
    private KnowledgeArticleRepository repository;

    @Autowired
    private KnowledgeArticleApplicationService applicationService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    private final JdbcTemplate seedJdbc = new JdbcTemplate(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @BeforeEach
    void seedFixture() {
        seedJdbc.update("DELETE FROM knowledge_article_event");
        seedJdbc.update("DELETE FROM knowledge_article");
        // tenant/community 不删（可能被其他种子表引用），仅确保存在
        ensureTenant(T1);
        ensureCommunity(C1);
        ensureCommunity(C2);
        ensureTenant(T2);
        ensureCommunity(C3);
    }

    private void ensureTenant(UUID id) {
        seedJdbc.update("INSERT INTO tenant (id, name) VALUES (?, ?) ON CONFLICT (id) DO NOTHING",
                id, "取证租户-" + id.toString().substring(0, 8));
    }

    private void ensureCommunity(UUID id) {
        // uq_community_one_active_per_tenant：每租户仅一个 ACTIVE 社区；
        // C1 沿用种子 ACTIVE，C2 为 T1 第二社区（INACTIVE），C3 为 T2 首个社区（ACTIVE）
        String status = C2.equals(id) ? "INACTIVE" : "ACTIVE";
        seedJdbc.update(
                "INSERT INTO community (id, tenant_id, name, status) VALUES (?, ?, ?, ?)"
                        + " ON CONFLICT (id) DO NOTHING",
                id, C3.equals(id) ? T2 : T1, "取证社区-" + id.toString().substring(0, 8), status);
    }

    private void insertArticle(UUID tenant, UUID community, String title, String content,
                               String category, String status, Instant updatedAt) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(updatedAt);
        seedJdbc.update("""
                        INSERT INTO knowledge_article
                            (id, tenant_id, community_id, title, content, category, status, version,
                             created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                        """,
                UUID.randomUUID(), tenant, community, title, content, category, status,
                ts, ts);
    }

    /** 在应用角色事务内执行（GUC 注入生效），默认 TenantContext = T1/C1。 */
    private <T> T inTenant1(java.util.function.Supplier<T> action) {
        return inTenant(T1, C1, action);
    }

    private <T> T inTenant(UUID tenant, UUID community, java.util.function.Supplier<T> action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        return template.execute(status -> {
            TenantContext.set(new TenantContext(tenant, community, OPERATOR));
            try {
                return action.get();
            } finally {
                TenantContext.clear();
            }
        });
    }

    // ---------- 字面转义（%、_、反斜杠；M0 evidence §2.2） ----------

    @Test
    void keywordIsLiteralSubstringWithPercentUnderscoreBackslash() {
        Instant now = Instant.parse("2026-10-08T00:00:00Z");
        insertArticle(T1, C1, "折扣 100% 说明", "普通正文", "财务", "PUBLISHED", now);
        insertArticle(T1, C1, "下划线 a_b 测试", "内容 a_b 字面", "测试", "PUBLISHED", now);
        insertArticle(T1, C1, "aXb 干扰行", "通用说明文字", "测试", "PUBLISHED", now);
        insertArticle(T1, C1, "反斜杠 back\\slash", "内容 back\\slash 字面", "测试", "PUBLISHED", now);
        insertArticle(T1, C1, "尾部反斜杠 tail\\", "内容尾部 tail\\", "测试", "PUBLISHED", now);
        insertArticle(T1, C1, "混合 50%_off\\promo 行", "正文混合 50%_off\\promo", "促销", "PUBLISHED", now);

        inTenant1(() -> {
            assertEquals(1, repository.countArticles(T1, C1, null, "100%", null), "% 字面");
            assertEquals(1, repository.countArticles(T1, C1, null, "a_b", null), "_ 字面不命中 aXb");
            assertEquals(1, repository.countArticles(T1, C1, null, "back\\slash", null), "反斜杠字面");
            assertEquals(1, repository.countArticles(T1, C1, null, "tail\\", null), "尾部反斜杠字面");
            assertEquals(1, repository.countArticles(T1, C1, null, "50%_off\\promo", null), "混合特殊字符字面");
            // 大小写不敏感
            insertViaSql("大小写探针", "内容含 ABC 字样");
            assertEquals(1, repository.countArticles(T1, C1, null, "abc", null), "ILIKE 大小写不敏感");
            return null;
        });
    }

    private void insertViaSql(String title, String content) {
        seedJdbc.update("""
                        INSERT INTO knowledge_article
                            (id, tenant_id, community_id, title, content, category, status, version, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, '测试', 'PUBLISHED', 0, now(), now())
                        """,
                UUID.randomUUID(), T1, C1, title, content);
    }

    // ---------- 共同谓词：keyword(标题 OR 正文) AND category AND status ----------

    @Test
    void combinedPredicateTitleOrContentAndCategoryStatus() {
        Instant now = Instant.parse("2026-10-08T00:00:00Z");
        insertArticle(T1, C1, "电梯困人处理", "无关正文", "应急", "PUBLISHED", now);
        insertArticle(T1, C1, "无关标题", "正文讲电梯困人应对", "应急", "DRAFT", now);
        insertArticle(T1, C1, "电梯相关", "无关内容", "其他分类", "PUBLISHED", now);
        insertArticle(T1, C1, "无关文章", "无关内容", "应急", "DISABLED", now);

        inTenant1(() -> {
            // keyword 括号 OR：标题命中（文章1）+ 正文命中（文章2）= 2；“电梯相关”不含子串“电梯困人”
            assertEquals(2, repository.countArticles(T1, C1, null, "电梯困人", null), "标题/正文 OR");
            // AND category（两篇都是应急）
            assertEquals(2, repository.countArticles(T1, C1, null, "电梯困人", "应急"), "AND category");
            // AND status（仅文章1 PUBLISHED）
            assertEquals(1, repository.countArticles(T1, C1, "PUBLISHED", "电梯困人", "应急"), "AND status");
            // 默认不含 DISABLED（应急的 1+2+4，DISABLED 的 4 不含）
            assertEquals(2, repository.countArticles(T1, C1, null, null, "应急"), "默认 DRAFT/PUBLISHED");
            // 显式 DISABLED
            assertEquals(1, repository.countArticles(T1, C1, "DISABLED", null, "应急"), "显式 DISABLED");
            // count 与 page 共谓词：total 与 items 数一致（limit 足够时）
            List<KnowledgeArticle> items = repository.listArticles(T1, C1, null, "电梯困人", "应急", 0, 100);
            assertEquals(items.size(), repository.countArticles(T1, C1, null, "电梯困人", "应急"));
            return null;
        });
    }

    // ---------- 稳定排序 updated_at DESC, id ASC ----------

    @Test
    void stableOrderUpdatedAtDescIdAsc() {
        Instant same = Instant.parse("2026-10-08T00:00:00Z");
        insertArticle(T1, C1, "文章A", "内容", "分类", "PUBLISHED", same);
        insertArticle(T1, C1, "文章B", "内容", "分类", "PUBLISHED", same);
        insertArticle(T1, C1, "文章C", "内容", "分类", "PUBLISHED", same);
        insertArticle(T1, C1, "较早文章", "内容", "分类", "PUBLISHED", same.minusSeconds(3600));

        inTenant1(() -> {
            List<KnowledgeArticle> items = repository.listArticles(T1, C1, null, null, null, 0, 100);
            assertEquals(4, items.size());
            // 最后一条应是较早文章（updated_at DESC 首要排序）
            assertEquals("较早文章", items.get(3).getTitle());
            // 其余三条同 updated_at：id ASC
            for (int i = 1; i <= 2; i++) {
                assertTrue(items.get(i - 1).getId().toString().compareTo(items.get(i).getId().toString()) < 0,
                        "同 updated_at 必须按 id ASC");
            }
            return null;
        });
    }

    // ---------- 双域隔离（显式条件 + FORCE RLS；application_role） ----------

    @Test
    void dualDomainIsolationAcrossCommunityAndTenant() {
        Instant now = Instant.parse("2026-10-08T00:00:00Z");
        insertArticle(T1, C1, "C1 缴费说明", "T1C1 内容", "财务", "PUBLISHED", now);
        insertArticle(T1, C2, "C2 缴费说明", "T1C2 内容", "财务", "PUBLISHED", now);
        insertArticle(T2, C3, "T2 缴费说明", "T2C3 内容", "财务", "PUBLISHED", now);

        assertEquals(1L, inTenant(T1, C1, () -> repository.countArticles(T1, C1, null, "缴费", null)),
                "T1C1 只见自己的 1 行");
        assertEquals(1L, inTenant(T1, C2, () -> repository.countArticles(T1, C2, null, "缴费", null)),
                "T1C2 只见自己的 1 行（跨社区隔离）");
        assertEquals(1L, inTenant(T2, C3, () -> repository.countArticles(T2, C3, null, "缴费", null)),
                "T2C3 只见自己的 1 行（跨租户隔离）");

        // RLS 之外的显式条件防御：GUC=T1/C1 却显式查 T2/C3 → 0
        assertEquals(0L, inTenant(T1, C1, () -> repository.countArticles(T2, C3, null, null, null)),
                "显式双域与 GUC 不一致必须 0 行");
    }

    // ---------- REPEATABLE_READ 同快照并发屏障（M0 evidence §2.5） ----------

    @Test
    void repeatableReadCountAndPageShareSnapshotUnderConcurrentWrite() throws Exception {
        Instant now = Instant.parse("2026-10-08T00:00:00Z");
        for (int i = 0; i < 5; i++) {
            insertArticle(T1, C1, "基线文章" + i, "内容", "分类", "PUBLISHED", now);
        }

        CountDownLatch counted = new CountDownLatch(1);
        CountDownLatch writerDone = new CountDownLatch(1);
        AtomicReference<Long> totalRef = new AtomicReference<>();
        AtomicReference<Integer> pageSizeRef = new AtomicReference<>();

        TransactionTemplate rr = new TransactionTemplate(transactionManager);
        rr.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        rr.setReadOnly(true);

        Thread reader = new Thread(() -> rr.execute(status -> {
            TenantContext.set(new TenantContext(T1, C1, OPERATOR));
            try {
                totalRef.set(repository.countArticles(T1, C1, null, null, null));
                counted.countDown();
                try {
                    assertTrue(writerDone.await(10, TimeUnit.SECONDS), "写事务应完成");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                pageSizeRef.set(repository.listArticles(T1, C1, null, null, null, 0, 100).size());
                return null;
            } finally {
                TenantContext.clear();
            }
        }));
        reader.start();

        assertTrue(counted.await(10, TimeUnit.SECONDS), "count 应先完成");
        // 屏障：另一事务提交 1 行新文章
        insertViaSql("屏障新增行", "屏障期间提交");
        writerDone.countDown();
        reader.join(15_000);

        assertEquals(5L, totalRef.get(), "REPEATABLE_READ 下 count 保持旧快照");
        assertEquals(5, pageSizeRef.get(), "page 与 count 同快照（不含屏障新行）");
    }

    @Test
    void listServiceDeclaresRepeatableReadReadOnlyTransaction() throws Exception {
        Method method = KnowledgeArticleApplicationService.class.getMethod(
                "listKnowledgeArticles", String.class, String.class, String.class, String.class, String.class);
        org.springframework.transaction.annotation.Transactional tx =
                method.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertTrue(tx != null, "listKnowledgeArticles 必须有 @Transactional");
        assertEquals(org.springframework.transaction.annotation.Isolation.REPEATABLE_READ,
                tx.isolation(), "必须显式 REPEATABLE_READ");
        assertTrue(tx.readOnly(), "必须 readOnly");
    }

    @Test
    void noContextYieldsNoRowsUnderForcedRls() {
        // 不设置 TenantContext（无事务上下文/无 GUC）：FORCE RLS 下 0 行
        seedJdbc.update("""
                        INSERT INTO knowledge_article
                            (id, tenant_id, community_id, title, content, category, status, version, created_at, updated_at)
                        VALUES (?, ?, ?, '裸查探针', '内容', '分类', 'PUBLISHED', 0, now(), now())
                        """,
                UUID.randomUUID(), T1, C1);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        Long rows = template.execute(status -> repository.countArticles(T1, C1, null, null, null));
        assertEquals(0L, rows == null ? -1 : rows, "无 GUC 时 FORCE RLS 必须 0 行");
    }
}
