package com.propertyagent.server.operations;

import com.propertyagent.server.operations.application.AuditEventCsvEncoder;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TEST-OPS-005：审计 CSV 编码器纯单元测试。
 *
 * <p>覆盖 UTF-8 BOM、固定列顺序与白名单、null 空单元格、双引号/分隔符/换行转义、
 * 公式起始字符与前导空白控制字符防护、CRLF 行分隔。</p>
 */
class AuditEventCsvEncoderTest {

    private static final List<String> HEADERS = List.of(
            "id", "occurredAt", "businessDomain", "actorType", "action", "riskLevel",
            "objectType", "objectId", "fromState", "toState", "result", "correlationId");

    private final AuditEventCsvEncoder encoder = new AuditEventCsvEncoder();

    @Test
    void encode_startsWithUtf8Bom() {
        byte[] csv = encoder.encode(List.of(sampleEvent()));

        assertEquals((byte) 0xEF, csv[0]);
        assertEquals((byte) 0xBB, csv[1]);
        assertEquals((byte) 0xBF, csv[2]);
    }

    @Test
    void encode_headerIsFixedWhitelistOrder() {
        List<List<String>> rows = parseCsv(encoder.encode(List.of()));

        assertEquals(1, rows.size(), "空集合只应输出表头");
        assertEquals(HEADERS, rows.get(0));
    }

    @Test
    void encode_businessRowFollowsColumnOrder() {
        AuditEvent event = sampleEvent();
        event.setId(UUID.fromString("11111111-1111-1111-1111-111111111111"));
        event.setOccurredAt(Instant.parse("2026-10-03T01:02:03Z"));
        event.setBusinessDomain("OPERATIONS");
        event.setActorType("STAFF");
        event.setAction("AUDIT_EVENTS_EXPORTED");
        event.setRiskLevel("L2");
        event.setObjectType("audit_event_export");
        event.setObjectId(UUID.fromString("22222222-2222-2222-2222-222222222222"));
        event.setFromState("PENDING");
        event.setToState("DONE");
        event.setResult("SUCCESS");
        event.setCorrelationId("corr-1");

        List<String> row = parseCsv(encoder.encode(List.of(event))).get(1);

        assertEquals(List.of(
                "11111111-1111-1111-1111-111111111111",
                "2026-10-03T01:02:03Z",
                "OPERATIONS",
                "STAFF",
                "AUDIT_EVENTS_EXPORTED",
                "L2",
                "audit_event_export",
                "22222222-2222-2222-2222-222222222222",
                "PENDING",
                "DONE",
                "SUCCESS",
                "corr-1"), row);
    }

    @Test
    void encode_nullValuesBecomeEmptyCells() {
        AuditEvent event = sampleEvent();
        event.setRiskLevel(null);
        event.setObjectId(null);
        event.setFromState(null);
        event.setToState(null);
        event.setCorrelationId(null);

        List<String> row = parseCsv(encoder.encode(List.of(event))).get(1);

        assertEquals("", row.get(5), "riskLevel");
        assertEquals("", row.get(7), "objectId");
        assertEquals("", row.get(8), "fromState");
        assertEquals("", row.get(9), "toState");
        assertEquals("", row.get(11), "correlationId");
    }

    @Test
    void encode_escapesQuotesCommasAndLineBreaks() {
        AuditEvent event = sampleEvent();
        event.setAction("he said \"hi\", then\nleft");

        List<String> row = parseCsv(encoder.encode(List.of(event))).get(1);

        assertEquals("he said \"hi\", then\nleft", row.get(4));
    }

    @Test
    void encode_wrapsEveryCellInQuotes() {
        String text = new String(encoder.encode(List.of(sampleEvent())), StandardCharsets.UTF_8);

        assertTrue(text.contains("\"id\",\"occurredAt\""), "每个单元格都应以双引号包裹");
    }

    @Test
    void encode_usesCrlfRowSeparator() {
        AuditEvent first = sampleEvent();
        AuditEvent second = sampleEvent();
        String text = new String(encoder.encode(List.of(first, second)), StandardCharsets.UTF_8);

        assertEquals(3, text.split("\r\n", -1).length - 1, "表头与两行数据共 3 个 CRLF");
        assertFalse(text.replace("\r\n", "").contains("\n"), "不应存在裸 LF 行分隔");
    }

    @Test
    void encode_prefixesFormulaStartCharacters() {
        assertEquals("'=SUM(A1)", formulaSafeCell("=SUM(A1)"));
        assertEquals("'+1", formulaSafeCell("+1"));
        assertEquals("'-1", formulaSafeCell("-1"));
        assertEquals("'@cmd", formulaSafeCell("@cmd"));
    }

    @Test
    void encode_prefixesFormulaBehindLeadingWhitespaceAndControls() {
        assertEquals("' =A1", formulaSafeCell(" =A1"));
        assertEquals("'\t@x", formulaSafeCell("\t@x"));
        assertEquals("'\r-1", formulaSafeCell("\r-1"));
        assertEquals("'\n+1", formulaSafeCell("\n+1"));
        assertEquals("'   -2", formulaSafeCell("   -2"));
    }

    @Test
    void encode_leavesSafeValuesUntouched() {
        assertEquals("LOGIN_SUCCEEDED", formulaSafeCell("LOGIN_SUCCEEDED"));
        assertEquals("1+1", formulaSafeCell("1+1"), "非首位 + 不触发");
        assertEquals("abc=1", formulaSafeCell("abc=1"));
        assertEquals("", formulaSafeCell(""));
    }

    @Test
    void encode_excludesNonWhitelistedFields() {
        AuditEvent event = sampleEvent();
        event.setActorId(UUID.fromString("33333333-3333-3333-3333-333333333333"));
        event.setActorName("敏感操作人姓名");
        event.setSubjectActorId(UUID.fromString("44444444-4444-4444-4444-444444444444"));
        event.setReason("敏感原因");
        event.setContext("{\"secret\":\"不应导出\"}");

        String text = new String(encoder.encode(List.of(event)), StandardCharsets.UTF_8);

        assertFalse(text.contains("33333333-3333-3333-3333-333333333333"), "actorId 不得导出");
        assertFalse(text.contains("敏感操作人姓名"), "actorName 不得导出");
        assertFalse(text.contains("44444444-4444-4444-4444-444444444444"), "subjectActorId 不得导出");
        assertFalse(text.contains("敏感原因"), "reason 不得导出");
        assertFalse(text.contains("不应导出"), "context 不得导出");
        assertEquals(HEADERS.size(), parseCsv(encoder.encode(List.of(event))).get(0).size());
    }

    // ==================== Helpers ====================

    /** 取第 5 列（action）读回值，验证公式防护。 */
    private String formulaSafeCell(String action) {
        AuditEvent event = sampleEvent();
        event.setAction(action);
        return parseCsv(encoder.encode(List.of(event))).get(1).get(4);
    }

    private static AuditEvent sampleEvent() {
        AuditEvent event = new AuditEvent();
        event.setId(UUID.randomUUID());
        event.setOccurredAt(Instant.parse("2026-10-03T00:00:00Z"));
        event.setBusinessDomain("AGENT");
        event.setActorType("AGENT");
        event.setAction("TEST_ACTION");
        event.setRiskLevel("L1");
        event.setObjectType("agent_run");
        event.setObjectId(UUID.randomUUID());
        event.setResult("SUCCESS");
        event.setCorrelationId("test-correlation");
        return event;
    }

    /** 解析编码器输出（BOM 已去除）；空格与 CRLF 行分隔按标准 CSV 处理。 */
    private static List<List<String>> parseCsv(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        return rows;
    }
}
