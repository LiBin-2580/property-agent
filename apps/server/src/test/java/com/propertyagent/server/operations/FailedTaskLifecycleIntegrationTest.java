package com.propertyagent.server.operations;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FailedTask 生命周期集成测试（真实 PostgreSQL）。
 *
 * <p>覆盖 M8-3b 专项测试：ON CONFLICT 幂等注册、四态合法/非法转换、
 * 版本条件更新、DELETE 拒绝。</p>
 */
@Testcontainers(disabledWithoutDocker = true)
class FailedTaskLifecycleIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("failed_task_test").withUsername("postgres").withPassword("test");

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID COMMUNITY = UUID.randomUUID();

    @BeforeAll
    static void schema() throws Exception {
        try (Connection c = connection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE failed_task ("
                    + "id UUID PRIMARY KEY,"
                    + "tenant_id UUID NOT NULL,"
                    + "community_id UUID NOT NULL,"
                    + "source_id UUID NOT NULL,"
                    + "source_type VARCHAR(32) NOT NULL,"
                    + "task_type VARCHAR(64) NOT NULL,"
                    + "business_domain VARCHAR(32) NOT NULL,"
                    + "status VARCHAR(20) NOT NULL DEFAULT 'FAILED',"
                    + "attempts INT NOT NULL DEFAULT 0,"
                    + "max_attempts INT NOT NULL DEFAULT 10,"
                    + "last_error_code VARCHAR(64),"
                    + "last_error_message VARCHAR(1000),"
                    + "retryable BOOLEAN NOT NULL DEFAULT false,"
                    + "correlation_id VARCHAR(64),"
                    + "takeover_by UUID,"
                    + "takeover_at TIMESTAMPTZ,"
                    + "takeover_work_item_id UUID,"
                    + "retry_task_id UUID,"
                    + "version BIGINT NOT NULL DEFAULT 0,"
                    + "created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),"
                    + "updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),"
                    + "CONSTRAINT uq_failed_task_source UNIQUE (tenant_id, community_id, source_type, source_id),"
                    + "CONSTRAINT chk_ft_source_type CHECK (source_type IN ('AGENT_RUN', 'WORKFLOW_TASK')),"
                    + "CONSTRAINT chk_ft_status CHECK (status IN ('FAILED', 'TAKEN_OVER', 'RETRY_SUBMITTED', 'RECOVERED')),"
                    + "CONSTRAINT chk_ft_business_domain CHECK (business_domain IN ('IDENTITY','PROPERTY','CUSTOMER_SERVICE','WORK_ORDER','BILLING','COLLECTION','APPROVAL','AGENT','OPERATIONS','SECURITY')),"
                    + "CONSTRAINT chk_ft_attempts_nn CHECK (attempts >= 0),"
                    + "CONSTRAINT chk_ft_max_attempts CHECK (max_attempts >= 1),"
                    + "CONSTRAINT chk_ft_attempts_le_max CHECK (attempts <= max_attempts),"
                    + "CONSTRAINT chk_ft_version_nn CHECK (version >= 0),"
                    + "CONSTRAINT chk_ft_status_consistency CHECK ("
                    + "  CASE WHEN status = 'TAKEN_OVER' THEN takeover_by IS NOT NULL AND takeover_at IS NOT NULL AND takeover_work_item_id IS NOT NULL ELSE TRUE END"
                    + "  AND "
                    + "  CASE WHEN status IN ('RETRY_SUBMITTED', 'RECOVERED') THEN retry_task_id IS NOT NULL ELSE TRUE END"
                    + "))");
            s.execute("CREATE UNIQUE INDEX uq_ft_takeover_wi ON failed_task(takeover_work_item_id) WHERE takeover_work_item_id IS NOT NULL");
            s.execute("CREATE OR REPLACE FUNCTION failed_task_no_delete() RETURNS TRIGGER AS $$ BEGIN RAISE EXCEPTION 'failed_task is append-only' USING ERRCODE = 'P0001'; END; $$ LANGUAGE plpgsql");
            s.execute("CREATE TRIGGER trg_failed_task_no_delete BEFORE DELETE ON failed_task FOR EACH ROW EXECUTE FUNCTION failed_task_no_delete()");
        }
    }

    @BeforeEach
    void clear() throws Exception {
        try (Connection c = connection(); Statement s = c.createStatement()) {
            s.execute("TRUNCATE TABLE failed_task");
        }
    }

    @AfterAll
    static void close() { POSTGRES.stop(); }

    // --- ON CONFLICT 幂等注册 ---

    @Test
    void registerIdempotent_sameSourceReturnsSameId() throws Exception {
        UUID id1 = registerFailed(UUID.randomUUID(), "AGENT_RUN", "AGENT");
        UUID id2 = registerFailed(id1 == null ? null : getSourceId(id1), "AGENT_RUN", "AGENT");
        // Re-register with same source → same ID
        UUID sourceId = getSourceId(id1);
        UUID first = insertOnConflict(sourceId, "AGENT_RUN");
        UUID second = insertOnConflict(sourceId, "AGENT_RUN");
        assertEquals(first, second, "ON CONFLICT must return same ID for same source");
        assertEquals(1, countBySource(sourceId), "Only one row per source");
    }

    @Test
    void concurrentRegister_sameSourceReturnsOneRow() throws Exception {
        UUID sourceId = UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<UUID>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                calls.add(() -> insertOnConflict(sourceId, "AGENT_RUN"));
            }
            List<Future<UUID>> futures = pool.invokeAll(calls);
            UUID first = futures.get(0).get();
            for (int i = 1; i < 4; i++) {
                assertEquals(first, futures.get(i).get(),
                        "All concurrent registrations must return same ID");
            }
            assertEquals(1, countBySource(sourceId), "Only one row despite 4 concurrent inserts");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void differentSourceTypesCreateDistinctRows() throws Exception {
        UUID sourceId = UUID.randomUUID();
        UUID idAgent = insertOnConflictWithType(sourceId, "AGENT_RUN", "AGENT");
        UUID idWorkflow = insertOnConflictWithType(sourceId, "WORKFLOW_TASK", "WORK_ORDER");
        assertNotEquals(idAgent, idWorkflow, "Different source_type with same source_id → distinct rows");
        assertEquals(2, countAll());
    }

    // --- 四态合法转换 ---

    @Test
    void transition_failedToTakenOver() throws Exception {
        UUID id = insertFailed();
        int rows = updateStatusWithVersion(id, 0, "TAKEN_OVER",
                UUID.randomUUID(), UUID.randomUUID());
        assertEquals(1, rows, "FAILED → TAKEN_OVER must succeed");
        assertEquals(1, getVersion(id), "Version must increment");
    }

    @Test
    void transition_failedToRetrySubmitted() throws Exception {
        UUID id = insertFailed();
        int rows = updateStatusAndRetryTask(id, 0, "RETRY_SUBMITTED", UUID.randomUUID());
        assertEquals(1, rows, "FAILED → RETRY_SUBMITTED must succeed");
    }

    @Test
    void transition_takenOverToRetrySubmitted() throws Exception {
        UUID id = insertFailed();
        updateStatusWithVersion(id, 0, "TAKEN_OVER", UUID.randomUUID(), UUID.randomUUID());
        int rows = updateStatusAndRetryTask(id, 1, "RETRY_SUBMITTED", UUID.randomUUID());
        assertEquals(1, rows, "TAKEN_OVER → RETRY_SUBMITTED must succeed");
    }

    @Test
    void transition_retrySubmittedToRecovered() throws Exception {
        UUID id = insertFailed();
        updateStatusAndRetryTask(id, 0, "RETRY_SUBMITTED", UUID.randomUUID());
        int rows = updateStatusWithVersionOnly(id, 1, "RECOVERED");
        assertEquals(1, rows, "RETRY_SUBMITTED → RECOVERED must succeed");
    }

    @Test
    void transition_retrySubmittedToFailed() throws Exception {
        UUID id = insertFailed();
        updateStatusAndRetryTask(id, 0, "RETRY_SUBMITTED", UUID.randomUUID());
        int rows = updateStatusWithVersionOnly(id, 1, "FAILED");
        assertEquals(1, rows, "RETRY_SUBMITTED → FAILED (回退) must succeed");
    }

    // --- 非法转换 (CHECK约束拒绝) ---

    @Test
    void illegal_takenOverWithoutFields() throws Exception {
        UUID id = insertFailed();
        assertThrows(SQLException.class,
                () -> updateStatusWithVersionOnly(id, 0, "TAKEN_OVER"),
                "TAKEN_OVER without takeover fields must be rejected by CHECK");
    }

    @Test
    void illegal_retrySubmittedWithoutRetryTaskId() throws Exception {
        UUID id = insertFailed();
        assertThrows(SQLException.class,
                () -> updateStatusWithVersionOnly(id, 0, "RETRY_SUBMITTED"),
                "RETRY_SUBMITTED without retry_task_id must be rejected by CHECK");
    }

    @Test
    void illegal_recoveredWithoutRetryTaskId() throws Exception {
        UUID id = insertFailed();
        assertThrows(SQLException.class,
                () -> updateStatusWithVersionOnly(id, 0, "RECOVERED"),
                "RECOVERED without retry_task_id must be rejected by CHECK");
    }

    @Test
    void illegal_invalidStatus() throws Exception {
        UUID id = insertFailed();
        assertThrows(SQLException.class,
                () -> updateStatusWithVersionOnly(id, 0, "INVALID"),
                "Invalid status must be rejected by CHECK");
    }

    @Test
    void illegal_invalidSourceType() throws Exception {
        assertThrows(SQLException.class,
                () -> insertOnConflictWithType(UUID.randomUUID(), "INVALID_TYPE", "AGENT"),
                "Invalid source_type must be rejected by CHECK");
    }

    @Test
    void illegal_invalidBusinessDomain() throws Exception {
        assertThrows(SQLException.class,
                () -> insertOnConflictWithTypeDomain(UUID.randomUUID(), "AGENT_RUN", "INVALID_DOMAIN"),
                "Invalid business_domain must be rejected by CHECK");
    }

    @Test
    void illegal_negativeAttempts() throws Exception {
        assertThrows(SQLException.class, () -> {
            try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                    "INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,version)"
                            + " VALUES(?,?,?,?,?,?,?,?,?,?,?)")) {
                p.setObject(1, UUID.randomUUID()); p.setObject(2, TENANT); p.setObject(3, COMMUNITY);
                p.setObject(4, UUID.randomUUID()); p.setString(5, "AGENT_RUN"); p.setString(6, "agent_run");
                p.setString(7, "AGENT"); p.setString(8, "FAILED"); p.setInt(9, -1); p.setInt(10, 10);
                p.setLong(11, 0); p.executeUpdate();
            }
        }, "Negative attempts must be rejected by CHECK");
    }

    @Test
    void illegal_attemptsExceedsMax() throws Exception {
        assertThrows(SQLException.class, () -> {
            try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                    "INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,version)"
                            + " VALUES(?,?,?,?,?,?,?,?,?,?,?)")) {
                p.setObject(1, UUID.randomUUID()); p.setObject(2, TENANT); p.setObject(3, COMMUNITY);
                p.setObject(4, UUID.randomUUID()); p.setString(5, "AGENT_RUN"); p.setString(6, "agent_run");
                p.setString(7, "AGENT"); p.setString(8, "FAILED"); p.setInt(9, 15); p.setInt(10, 10);
                p.setLong(11, 0); p.executeUpdate();
            }
        }, "attempts > max_attempts must be rejected by CHECK");
    }

    // --- 版本冲突 ---

    @Test
    void versionConflict_wrongVersionDoesNotUpdate() throws Exception {
        UUID id = insertFailed();
        int rows = updateStatusWithVersionOnly(id, 999, "TAKEN_OVER");
        assertEquals(0, rows, "Wrong version must not update any row");
        assertEquals(0, getVersion(id), "Version must remain unchanged");
    }

    @Test
    void versionConflict_concurrentUpdateOnlyOneWins() throws Exception {
        UUID id = insertFailed();
        UUID takeoverBy = UUID.randomUUID();
        UUID takeoverWorkItemId = UUID.randomUUID();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> update1 = () -> updateStatusWithVersion(id, 0, "TAKEN_OVER", takeoverBy, takeoverWorkItemId);
            Callable<Integer> update2 = () -> updateStatusWithVersion(id, 0, "TAKEN_OVER", UUID.randomUUID(), UUID.randomUUID());
            List<Future<Integer>> futures = pool.invokeAll(List.of(update1, update2));
            int total = futures.get(0).get() + futures.get(1).get();
            assertEquals(1, total, "Only one concurrent version-conditioned update must succeed");
            assertEquals(1, getVersion(id), "Version must be exactly 1");
        } finally {
            pool.shutdownNow();
        }
    }

    // --- DELETE 拒绝 ---

    @Test
    void deleteTrigger_rejectsDelete() throws Exception {
        UUID id = insertFailed();
        assertThrows(SQLException.class, () -> {
            try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                    "DELETE FROM failed_task WHERE id = ?")) {
                p.setObject(1, id); p.executeUpdate();
            }
        }, "DELETE trigger must reject all deletes");
    }

    @Test
    void truncateSucceeds_bypassesTrigger() throws Exception {
        insertFailed();
        try (Connection c = connection(); Statement s = c.createStatement()) {
            s.execute("TRUNCATE TABLE failed_task");
        }
        assertEquals(0, countAll(), "TRUNCATE must succeed (bypasses DELETE trigger)");
    }

    // --- Helpers ---

    private UUID insertFailed() throws SQLException {
        UUID id = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,last_error_code,version)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?)")) {
            p.setObject(1, id); p.setObject(2, TENANT); p.setObject(3, COMMUNITY);
            p.setObject(4, sourceId); p.setString(5, "AGENT_RUN"); p.setString(6, "agent_run");
            p.setString(7, "AGENT"); p.setString(8, "FAILED"); p.setInt(9, 1); p.setInt(10, 10);
            p.setString(11, "ERR_TEST"); p.setLong(12, 0); p.executeUpdate();
        }
        return id;
    }

    private UUID insertOnConflict(UUID sourceId, String sourceType) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,version)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?)"
                        + " ON CONFLICT (tenant_id, community_id, source_type, source_id) DO NOTHING")) {
            p.setObject(1, id); p.setObject(2, TENANT); p.setObject(3, COMMUNITY);
            p.setObject(4, sourceId); p.setString(5, sourceType); p.setString(6, "agent_run");
            p.setString(7, "AGENT"); p.setString(8, "FAILED"); p.setInt(9, 0); p.setInt(10, 10);
            p.setLong(11, 0); p.executeUpdate();
        }
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "SELECT id FROM failed_task WHERE tenant_id=? AND source_id=? AND source_type=?")) {
            p.setObject(1, TENANT); p.setObject(2, sourceId); p.setString(3, sourceType);
            try (ResultSet rs = p.executeQuery()) { rs.next(); return rs.getObject(1, UUID.class); }
        }
    }

    private UUID insertOnConflictWithType(UUID sourceId, String sourceType, String domain) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,version)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?)"
                        + " ON CONFLICT (tenant_id, community_id, source_type, source_id) DO NOTHING")) {
            p.setObject(1, id); p.setObject(2, TENANT); p.setObject(3, COMMUNITY);
            p.setObject(4, sourceId); p.setString(5, sourceType); p.setString(6, "test");
            p.setString(7, domain); p.setString(8, "FAILED"); p.setInt(9, 0); p.setInt(10, 10);
            p.setLong(11, 0); p.executeUpdate();
        }
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "SELECT id FROM failed_task WHERE tenant_id=? AND source_id=? AND source_type=?")) {
            p.setObject(1, TENANT); p.setObject(2, sourceId); p.setString(3, sourceType);
            try (ResultSet rs = p.executeQuery()) { rs.next(); return rs.getObject(1, UUID.class); }
        }
    }

    private UUID insertOnConflictWithTypeDomain(UUID sourceId, String sourceType, String domain) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "INSERT INTO failed_task(id,tenant_id,community_id,source_id,source_type,task_type,business_domain,status,attempts,max_attempts,version)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?)")) {
            p.setObject(1, id); p.setObject(2, TENANT); p.setObject(3, COMMUNITY);
            p.setObject(4, sourceId); p.setString(5, sourceType); p.setString(6, "test");
            p.setString(7, domain); p.setString(8, "FAILED"); p.setInt(9, 0); p.setInt(10, 10);
            p.setLong(11, 0); p.executeUpdate();
        }
        return id;
    }

    private UUID registerFailed(UUID sourceId, String sourceType, String domain) throws SQLException {
        if (sourceId == null) sourceId = UUID.randomUUID();
        return insertOnConflictWithType(sourceId, sourceType, domain);
    }

    private UUID getSourceId(UUID id) throws SQLException {
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "SELECT source_id FROM failed_task WHERE id=?")) {
            p.setObject(1, id);
            try (ResultSet rs = p.executeQuery()) { rs.next(); return rs.getObject(1, UUID.class); }
        }
    }

    private int updateStatusWithVersion(UUID id, long expectedVersion, String newStatus,
                                         UUID takeoverBy, UUID takeoverWorkItemId) throws SQLException {
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "UPDATE failed_task SET status=?, version=version+1, updated_at=NOW(),"
                        + " takeover_by=?, takeover_at=NOW(), takeover_work_item_id=?"
                        + " WHERE id=? AND version=?")) {
            p.setString(1, newStatus); p.setObject(2, takeoverBy); p.setObject(3, takeoverWorkItemId);
            p.setObject(4, id); p.setLong(5, expectedVersion);
            return p.executeUpdate();
        }
    }

    private int updateStatusWithVersionOnly(UUID id, long expectedVersion, String newStatus) throws SQLException {
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "UPDATE failed_task SET status=?, version=version+1, updated_at=NOW()"
                        + " WHERE id=? AND version=?")) {
            p.setString(1, newStatus); p.setObject(2, id); p.setLong(3, expectedVersion);
            return p.executeUpdate();
        }
    }

    private int updateStatusAndRetryTask(UUID id, long expectedVersion, String newStatus,
                                          UUID retryTaskId) throws SQLException {
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "UPDATE failed_task SET status=?, retry_task_id=?, version=version+1, updated_at=NOW()"
                        + " WHERE id=? AND version=?")) {
            p.setString(1, newStatus); p.setObject(2, retryTaskId);
            p.setObject(3, id); p.setLong(4, expectedVersion);
            return p.executeUpdate();
        }
    }

    private long getVersion(UUID id) throws SQLException {
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "SELECT version FROM failed_task WHERE id=?")) {
            p.setObject(1, id);
            try (ResultSet rs = p.executeQuery()) { rs.next(); return rs.getLong(1); }
        }
    }

    private int countBySource(UUID sourceId) throws SQLException {
        try (Connection c = connection(); PreparedStatement p = c.prepareStatement(
                "SELECT count(*) FROM failed_task WHERE tenant_id=? AND source_id=?")) {
            p.setObject(1, TENANT); p.setObject(2, sourceId);
            try (ResultSet rs = p.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }

    private int countAll() throws SQLException {
        try (Connection c = connection(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT count(*) FROM failed_task")) {
            rs.next(); return rs.getInt(1);
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
