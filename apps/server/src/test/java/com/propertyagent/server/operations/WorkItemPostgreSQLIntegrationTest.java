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
import java.sql.SQLException;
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

/** 真实 PostgreSQL 验证 WorkItem business_key 原子防重与约束错误传播。 */
@Testcontainers(disabledWithoutDocker = true)
class WorkItemPostgreSQLIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18.4")
            .withDatabaseName("work_item_test").withUsername("postgres").withPassword("test");
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID COMMUNITY = UUID.randomUUID();

    @BeforeAll
    static void schema() throws Exception {
        try (Connection c = connection(); var s = c.createStatement()) {
            s.execute("CREATE TABLE work_item (id uuid primary key, tenant_id uuid not null, community_id uuid not null, type varchar(32) not null, status varchar(16) not null, object_id uuid, summary varchar(2000) not null, business_key varchar(200), version bigint not null, created_at timestamptz not null, updated_at timestamptz not null)");
            s.execute("CREATE UNIQUE INDEX uk_work_item_business ON work_item(tenant_id,business_key) WHERE business_key IS NOT NULL");
        }
    }

    @BeforeEach
    void clear() throws Exception { try (Connection c = connection(); var s = c.createStatement()) { s.execute("TRUNCATE TABLE work_item"); } }

    @AfterAll
    static void close() { POSTGRES.stop(); }

    @Test
    void sequentialSameBusinessKeyReturnsOneIdAndOneRow() throws Exception {
        UUID first = insertIfAbsent("same"); UUID second = insertIfAbsent("same");
        assertEquals(first, second); assertEquals(1, count("same"));
    }

    @Test
    void concurrentSameBusinessKeyReturnsOneIdWithoutError() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<UUID>> calls = List.of(() -> insertIfAbsent("concurrent"), () -> insertIfAbsent("concurrent"));
            List<Future<UUID>> futures = pool.invokeAll(calls);
            UUID first = futures.get(0).get(); UUID second = futures.get(1).get();
            assertEquals(first, second); assertEquals(1, count("concurrent"));
        } finally { pool.shutdownNow(); }
    }

    @Test
    void differentBusinessKeysAndTimeoutTypeCreateDistinctRows() throws Exception {
        UUID first = insertIfAbsent("one"); UUID second = insertIfAbsent("two");
        assertNotEquals(first, second); assertEquals(2, countAll());
        try (Connection c = connection(); var p = c.prepareStatement("INSERT INTO work_item(id,tenant_id,community_id,type,status,summary,business_key,version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,NOW(),NOW())")) {
            p.setObject(1, UUID.randomUUID()); p.setObject(2, TENANT); p.setObject(3, COMMUNITY); p.setString(4, "WORK_ORDER_TIMEOUT"); p.setString(5, "PENDING"); p.setString(6, "timeout"); p.setString(7, "timeout-key"); p.setLong(8, 0); p.executeUpdate();
        }
        assertEquals(3, countAll());
    }

    @Test
    void nonBusinessKeyConstraintErrorsAreNotSilentlyIgnored() throws Exception {
        assertThrows(SQLException.class, () -> {
            try (Connection c = connection(); var p = c.prepareStatement("INSERT INTO work_item(id,tenant_id,community_id,type,status,summary,business_key,version,created_at,updated_at) VALUES(?,?,?,?,NULL,?, ?,0,NOW(),NOW())")) {
                p.setObject(1, UUID.randomUUID()); p.setObject(2, TENANT); p.setObject(3, COMMUNITY); p.setString(4, "L3_CASE"); p.setString(5, "bad"); p.setString(6, "bad-key"); p.executeUpdate();
            }
        });
    }

    private static UUID insertIfAbsent(String key) throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection c = connection(); var p = c.prepareStatement("INSERT INTO work_item(id,tenant_id,community_id,type,status,summary,business_key,version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,NOW(),NOW()) ON CONFLICT (tenant_id,business_key) WHERE business_key IS NOT NULL DO NOTHING")) {
            p.setObject(1, id); p.setObject(2, TENANT); p.setObject(3, COMMUNITY); p.setString(4, "L3_CASE"); p.setString(5, "PENDING"); p.setString(6, key); p.setString(7, key); p.setLong(8, 0); p.executeUpdate();
        }
        try (Connection c = connection(); var p = c.prepareStatement("SELECT id FROM work_item WHERE tenant_id=? AND business_key=?")) {
            p.setObject(1, TENANT); p.setString(2, key); try (var rs = p.executeQuery()) { rs.next(); return rs.getObject(1, UUID.class); }
        }
    }

    private static int count(String key) throws SQLException { try (Connection c = connection(); var p = c.prepareStatement("SELECT count(*) FROM work_item WHERE tenant_id=? AND business_key=?")) { p.setObject(1, TENANT); p.setString(2, key); try (var rs = p.executeQuery()) { rs.next(); return rs.getInt(1); } } }
    private static int countAll() throws SQLException { try (Connection c = connection(); var s = c.createStatement(); var rs = s.executeQuery("SELECT count(*) FROM work_item")) { rs.next(); return rs.getInt(1); } }
    private static Connection connection() throws SQLException { return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()); }
}
