package com.propertyagent.server.agentbridge.queryloop;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.shared.BusinessException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;

class StaffToolCatalogTest {
    final JsonMapper json = new JsonMapper();

    @Test
    void sharedCatalogueRejectsUnknownKeysAndRoleEscalation() throws Exception {
        var c = new StaffToolCatalog("");
        assertTrue(c.available());
        assertTrue(c.digest().matches("[a-f0-9]{64}"));
        assertEquals(6, c.maxToolSteps());
        assertTrue(c.hasTools("ROLE-001"));
        assertFalse(c.hasTools("ROLE-002"));
        c.validate(
                "ROLE-003", StaffToolCatalog.RECEIPTS, json.readTree("{\"period\":\"2026-03\"}"));
        for (String invalid :
                new String[] {
                    "{}", "{\"period\":\"2026-13\"}", "{\"period\":\"2026-03\",\"tenantId\":\"x\"}"
                }) {
            assertThrows(
                    BusinessException.class,
                    () ->
                            c.validate(
                                    "ROLE-001", StaffToolCatalog.RECEIPTS, json.readTree(invalid)));
        }
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-003",
                                StaffToolCatalog.UNPAID,
                                json.readTree("{\"minArrearsDays\":true}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-003",
                                StaffToolCatalog.TASKS,
                                json.readTree("{\"billNos\":[\"A\",\"A\"]}")));
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-002", StaffToolCatalog.UNPAID, json.createObjectNode()));
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-001", "fin.write", json.createObjectNode()));
    }

    @Test
    void v2CatalogueRegistersOpsReadToolsAndRejectsWrongRolesOrArguments() throws Exception {
        var c = new StaffToolCatalog("");
        assertTrue(c.available());
        assertEquals("staff-query-tools-v2", c.version());
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.AUDIT));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.APPROVAL));
        assertTrue(c.permits("ROLE-003", StaffToolCatalog.APPROVAL));
        assertFalse(c.permits("ROLE-003", StaffToolCatalog.AUDIT));
        assertFalse(c.permits("ROLE-002", StaffToolCatalog.AUDIT));

        c.validate("ROLE-001", StaffToolCatalog.AUDIT, json.createObjectNode());
        c.validate(
                "ROLE-001",
                StaffToolCatalog.AUDIT,
                json.readTree("{\"businessDomain\":\"BILLING\",\"result\":\"FAILURE\"}"));
        c.validate(
                "ROLE-001",
                StaffToolCatalog.AUDIT,
                json.readTree("{\"from\":\"2026-11-23T00:00:00Z\"}"));
        c.validate(
                "ROLE-003",
                StaffToolCatalog.APPROVAL,
                json.readTree("{\"view\":\"pending\"}"));

        // 越角色
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-003", StaffToolCatalog.AUDIT, json.createObjectNode()));
        // SECURITY 域不进入工具枚举
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.AUDIT,
                                json.readTree("{\"businessDomain\":\"SECURITY\"}")));
        // 非法枚举 / 非法时间
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.AUDIT,
                                json.readTree("{\"result\":\"PARTIAL\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.AUDIT,
                                json.readTree("{\"from\":\"2026-13-40T00:00:00Z\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-003",
                                StaffToolCatalog.APPROVAL,
                                json.readTree("{\"view\":\"all\"}")));
        // 未注册写工具 ID 恒拒
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-001", "ops.approval.approve", json.createObjectNode()));
    }

    @Test
    void invalidOrWidenedCatalogueFailsClosed(@TempDir Path tmp) throws Exception {
        String trusted;
        try (var in = getClass().getResourceAsStream("/staff_tool_catalog.json")) {
            trusted = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        Path file = tmp.resolve("tools.json");
        Files.writeString(file, trusted.replace("ROLE-003", "ROLE-002"));
        assertFalse(new StaffToolCatalog(file.toString()).available());
        Files.writeString(file, "{}");
        assertFalse(new StaffToolCatalog(file.toString()).available());
        Files.writeString(file, trusted.replace("\r\n", "\n").replace("\n", "\r\n"));
        assertEquals(
                new StaffToolCatalog("").digest(), new StaffToolCatalog(file.toString()).digest());
    }
}
