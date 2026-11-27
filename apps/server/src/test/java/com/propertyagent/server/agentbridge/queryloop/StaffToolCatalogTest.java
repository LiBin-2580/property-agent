package com.propertyagent.server.agentbridge.queryloop;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.propertyagent.server.shared.BusinessException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;

class StaffToolCatalogTest {
    final JsonMapper json = new JsonMapper();

    @Test
    void sharedCatalogueRejectsUnknownKeysAndRoleEscalation() throws Exception {
        var c = new StaffToolCatalog("");
        assertTrue(c.available());
        assertTrue(c.digest().matches("[a-f0-9]{64}"));
        assertEquals(6, c.maxToolSteps());
        assertTrue(c.hasTools("ROLE-001"));
        assertTrue(c.hasTools("ROLE-002"));
        assertEquals(
                List.of(
                        StaffToolCatalog.UNPAID,
                        StaffToolCatalog.RECEIPTS,
                        StaffToolCatalog.BILLS,
                        StaffToolCatalog.ARREARS,
                        StaffToolCatalog.CHARGE_STANDARD,
                        StaffToolCatalog.TASKS,
                        StaffToolCatalog.AUDIT,
                        StaffToolCatalog.APPROVAL,
                        StaffToolCatalog.AUDIT_EXCEPTION,
                        StaffToolCatalog.DASHBOARD,
                        StaffToolCatalog.KNOWLEDGE,
                        StaffToolCatalog.WORK_ORDER,
                        StaffToolCatalog.CONVERSATION),
                c.toolIds("ROLE-001"));
        assertEquals(
                List.of(
                        StaffToolCatalog.UNPAID,
                        StaffToolCatalog.RECEIPTS,
                        StaffToolCatalog.BILLS,
                        StaffToolCatalog.ARREARS,
                        StaffToolCatalog.CHARGE_STANDARD,
                        StaffToolCatalog.TASKS,
                        StaffToolCatalog.APPROVAL,
                        StaffToolCatalog.KNOWLEDGE),
                c.toolIds("ROLE-003"));
        assertEquals(
                List.of(
                        StaffToolCatalog.KNOWLEDGE,
                        StaffToolCatalog.WORK_ORDER,
                        StaffToolCatalog.CONVERSATION),
                c.toolIds("ROLE-002"));
        assertEquals(
                List.of(
                        StaffToolCatalog.UNPAID,
                        StaffToolCatalog.RECEIPTS,
                        StaffToolCatalog.BILLS,
                        StaffToolCatalog.ARREARS,
                        StaffToolCatalog.CHARGE_STANDARD,
                        StaffToolCatalog.TASKS,
                        StaffToolCatalog.APPROVAL,
                        StaffToolCatalog.KNOWLEDGE,
                        StaffToolCatalog.WORK_ORDER,
                        StaffToolCatalog.CONVERSATION),
                c.toolIds(List.of("ROLE-003", "ROLE-002")));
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
    void v4CatalogueRegistersOpsAndStaffReadToolsAndRejectsWrongRolesOrArguments() throws Exception {
        var c = new StaffToolCatalog("");
        assertTrue(c.available());
        assertEquals("staff-query-tools-v7", c.version());
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.AUDIT));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.APPROVAL));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.AUDIT_EXCEPTION));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.BILLS));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.ARREARS));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.CHARGE_STANDARD));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.DASHBOARD));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.KNOWLEDGE));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.WORK_ORDER));
        assertTrue(c.permits("ROLE-001", StaffToolCatalog.CONVERSATION));
        assertTrue(c.permits("ROLE-003", StaffToolCatalog.APPROVAL));
        assertTrue(c.permits("ROLE-003", StaffToolCatalog.BILLS));
        assertTrue(c.permits("ROLE-003", StaffToolCatalog.ARREARS));
        assertTrue(c.permits("ROLE-003", StaffToolCatalog.CHARGE_STANDARD));
        assertTrue(c.permits("ROLE-003", StaffToolCatalog.KNOWLEDGE));
        assertFalse(c.permits("ROLE-003", StaffToolCatalog.AUDIT));
        assertFalse(c.permits("ROLE-003", StaffToolCatalog.AUDIT_EXCEPTION));
        assertFalse(c.permits("ROLE-003", StaffToolCatalog.DASHBOARD));
        assertFalse(c.permits("ROLE-003", StaffToolCatalog.WORK_ORDER));
        assertFalse(c.permits("ROLE-003", StaffToolCatalog.CONVERSATION));
        assertFalse(c.permits("ROLE-002", StaffToolCatalog.AUDIT));
        assertFalse(c.permits("ROLE-002", StaffToolCatalog.BILLS));
        assertTrue(c.permits("ROLE-002", StaffToolCatalog.KNOWLEDGE));
        c.validate("ROLE-002", StaffToolCatalog.KNOWLEDGE,
                json.readTree("{\"keyword\":\"装修\",\"limit\":5,\"pageType\":\"POLICY\"}"));
        assertThrows(BusinessException.class, () -> c.validate(
                "ROLE-002", StaffToolCatalog.KNOWLEDGE,
                json.readTree("{\"keyword\":\"装修\",\"pageType\":\"UNKNOWN\"}")));
        assertTrue(c.readableDigests().contains(StaffToolCatalog.V6_DIGEST));
        assertTrue(c.readableDigests().contains(StaffToolCatalog.V5_DIGEST));
        assertTrue(c.readableDigests().contains(StaffToolCatalog.V4_DIGEST));
        assertTrue(c.readableDigests().contains(StaffToolCatalog.V3_DIGEST));
        assertTrue(c.readableDigests().contains(StaffToolCatalog.V2_DIGEST));
        assertTrue(c.readableDigests().contains(StaffToolCatalog.V1_DIGEST));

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
        c.validate("ROLE-001", StaffToolCatalog.AUDIT_EXCEPTION, json.createObjectNode());
        c.validate(
                "ROLE-001",
                StaffToolCatalog.AUDIT_EXCEPTION,
                json.readTree("{\"status\":\"CLOSED\",\"assignment\":\"mine\"}"));
        c.validate("ROLE-002", StaffToolCatalog.WORK_ORDER, json.createObjectNode());
        c.validate(
                "ROLE-002",
                StaffToolCatalog.WORK_ORDER,
                json.readTree("{\"status\":\"PENDING_ASSIGNMENT\",\"riskLevel\":\"NORMAL\"}"));
        c.validate("ROLE-002", StaffToolCatalog.CONVERSATION, json.createObjectNode());
        c.validate(
                "ROLE-002",
                StaffToolCatalog.CONVERSATION,
                json.readTree(
                        "{\"statDate\":\"2026-11-24\",\"status\":\"OPEN\","
                                + "\"controlState\":\"AGENT_ACTIVE\"}"));
        c.validate(
                "ROLE-003",
                StaffToolCatalog.BILLS,
                json.readTree(
                        "{\"feeType\":\"PROPERTY_FEE\",\"status\":\"CONFIRMED_UNPAID\","
                                + "\"periodStart\":\"2026-11-01\",\"periodEnd\":\"2026-11-30\"}"));
        c.validate(
                "ROLE-003",
                StaffToolCatalog.ARREARS,
                json.readTree("{\"feeType\":\"PROPERTY_FEE\"}"));
        c.validate(
                "ROLE-001",
                StaffToolCatalog.CHARGE_STANDARD,
                json.readTree("{\"status\":\"ACTIVE\",\"includeHistory\":true}"));
        c.validate(
                "ROLE-001",
                StaffToolCatalog.DASHBOARD,
                json.readTree("{\"includeActivity\":false}"));
        c.validate(
                "ROLE-001",
                StaffToolCatalog.KNOWLEDGE,
                json.readTree("{\"keyword\":\"装修押金\",\"limit\":5}"));
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-003", StaffToolCatalog.WORK_ORDER, json.createObjectNode()));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-002",
                                StaffToolCatalog.WORK_ORDER,
                                json.readTree("{\"riskLevel\":\"L1\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-002",
                                StaffToolCatalog.CONVERSATION,
                                json.readTree("{\"keyword\":\"张三\"}")));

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
        // 财务明细：越角色、未声明字段、非法枚举
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-002", StaffToolCatalog.BILLS, json.createObjectNode()));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-003",
                                StaffToolCatalog.BILLS,
                                json.readTree("{\"unitId\":\"b3d4c0f8-6e2a-4a4f-a4b8-3d5d8b8f7f18\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-003",
                                StaffToolCatalog.BILLS,
                                json.readTree("{\"status\":\"DRAFT_PREVIEW\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-003",
                                StaffToolCatalog.ARREARS,
                                json.readTree("{\"unitId\":\"x\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.CHARGE_STANDARD,
                                json.readTree("{\"includeHistory\":\"yes\"}")));
        // 看板仅 ROLE-001；知识检索在 P018 Phase 3 v7 开放至 ROLE-001/002/003，仍严格校验参数与写动作拒绝
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-003", StaffToolCatalog.DASHBOARD, json.createObjectNode()));
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-002", StaffToolCatalog.DASHBOARD, json.createObjectNode()));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.DASHBOARD,
                                json.readTree("{\"includeActivity\":\"true\"}")));
        c.validate("ROLE-002", StaffToolCatalog.KNOWLEDGE, json.readTree("{\"keyword\":\"制度\"}"));
        c.validate("ROLE-003", StaffToolCatalog.KNOWLEDGE, json.readTree("{\"keyword\":\"制度\",\"pageType\":\"POLICY\"}"));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.KNOWLEDGE,
                                json.readTree("{\"keyword\":\"\",\"limit\":5}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.KNOWLEDGE,
                                json.readTree("{\"keyword\":\"制度\",\"limit\":11}")));
        // 未注册写工具 ID 恒拒
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-001", "ops.approval.approve", json.createObjectNode()));
        // 异常处置：越角色、非法枚举与写动作恒拒
        assertThrows(
                BusinessException.class,
                () -> c.validate("ROLE-003", StaffToolCatalog.AUDIT_EXCEPTION, json.createObjectNode()));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.AUDIT_EXCEPTION,
                                json.readTree("{\"status\":\"UNKNOWN\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                StaffToolCatalog.AUDIT_EXCEPTION,
                                json.readTree("{\"assignment\":\"other\"}")));
        assertThrows(
                BusinessException.class,
                () ->
                        c.validate(
                                "ROLE-001",
                                "ops.audit_exception.claim",
                                json.createObjectNode()));
    }

    @Test
    void invalidOrWidenedCatalogueFailsClosed(@TempDir Path tmp) throws Exception {
        String trusted;
        try (var in = getClass().getResourceAsStream("/staff_tool_catalog.json")) {
            trusted = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        Path file = tmp.resolve("tools.json");
        Files.writeString(file, trusted.replace("ROLE-003", "ROLE-004"));
        assertFalse(new StaffToolCatalog(file.toString()).available());
        Files.writeString(file, "{}");
        assertFalse(new StaffToolCatalog(file.toString()).available());
        Files.writeString(file, trusted.replace("\r\n", "\n").replace("\n", "\r\n"));
        assertEquals(
                new StaffToolCatalog("").digest(), new StaffToolCatalog(file.toString()).digest());
    }
}
