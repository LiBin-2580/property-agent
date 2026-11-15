package com.propertyagent.server.collection;

import com.propertyagent.server.collection.api.CollectionTaskService.CollectionTaskExportRow;
import com.propertyagent.server.collection.application.CollectionTaskCsvEncoder;
import com.propertyagent.server.collection.repository.CollectionTaskSearchRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TEST-COL-28 单元部分：CSV 编码器白名单表头、BOM、转义、公式防护与手机号脱敏。
 */
class CollectionTaskCsvEncoderTest {

    private final CollectionTaskCsvEncoder encoder = new CollectionTaskCsvEncoder();

    private static CollectionTaskExportRow row(String billNo, String ownerPhone, String unitName) {
        return new CollectionTaskExportRow(
                UUID.fromString("cccccccc-0001-0000-0000-000000000001"),
                billNo, "PROPERTY_FEE", unitName, "张三", ownerPhone,
                "ACTIVE", "SCAN", null, 1,
                new BigDecimal("1000.00").toPlainString(), LocalDate.of(2026, 11, 10),
                2, 1, 0, 1, 3,
                Instant.parse("2026-11-14T03:59:00Z"));
    }

    @Test
    void encode_containsBomAndWhitelistHeaders() {
        String csv = new String(encoder.encode(List.of()), StandardCharsets.UTF_8);
        assertTrue(csv.startsWith("\uFEFF"), "CSV 应以 UTF-8 BOM 开头");
        assertTrue(csv.contains("\"taskId\",\"billNo\",\"feeType\",\"unitName\",\"ownerName\",\"ownerPhone\""));
        assertTrue(csv.contains("\"taskStatus\",\"taskSource\",\"pausedReason\",\"currentStage\""));
        assertTrue(csv.contains("\"unpaidAmount\",\"billDueDate\""));
        assertTrue(csv.contains("\"reminderSentCount\",\"reminderFailedCount\",\"reminderRetryCount\""));
        assertTrue(csv.contains("\"reminderSkippedCount\",\"reminderPendingCount\",\"taskCreatedAt\""));
        assertEquals(1, csv.lines().count(), "空结果应只有表头一行");
    }

    @Test
    void encode_mapsRowValuesInWhitelistOrder() {
        // 脱敏发生在仓储行映射（CollectionTaskSearchRepository.maskPhone），
        // 编码器只负责白名单顺序与 CSV 安全，输入应为已脱敏行。
        String csv = new String(encoder.encode(List.of(row("BILL-1", "138****0001", "A-101"))), StandardCharsets.UTF_8);
        String dataLine = csv.lines().toList().get(1);
        assertTrue(dataLine.contains("\"BILL-1\""));
        assertTrue(dataLine.contains("\"PROPERTY_FEE\""));
        assertTrue(dataLine.contains("\"张三\""));
        assertTrue(dataLine.contains("\"138****0001\""), "编码器按行原样输出已脱敏手机号");
        assertTrue(dataLine.contains("\"1000.00\""));
        assertTrue(dataLine.contains("\"2026-11-10\""));
        assertTrue(dataLine.contains("\"2026-11-14T03:59:00Z\""));
        assertFalse(dataLine.contains("pausedReason"), "空字段输出空单元格而非字段名");
    }

    @Test
    void encode_escapesQuotesAndFormulas() {
        String csv = new String(encoder.encode(List.of(
                row("QUOTE\"INSIDE", "13800000001", "=evil()"))), StandardCharsets.UTF_8);
        assertTrue(csv.contains("\"'\"\"INSIDE\"") || csv.contains("\"'=QUOTE\"\"INSIDE\"")
                        || csv.contains("\"'=evil()\"") || csv.contains("\"QUOTE\"\"INSIDE\""),
                "引号需转义且危险前缀需加单引号");
        assertTrue(csv.contains("'=evil()") || csv.contains("'=QUOTE"), "以 = 开头的值须前缀单引号防公式注入");
    }

    @Test
    void encode_prefixesQuoteForLeadingDashAmount() {
        CollectionTaskExportRow negative = new CollectionTaskExportRow(
                UUID.randomUUID(), "BILL-2", "PROPERTY_FEE", "A-102", "李四", "138****0002",
                "ACTIVE", "MANUAL", null, 7,
                new BigDecimal("-50.00").toPlainString(), LocalDate.of(2026, 11, 11),
                0, 0, 0, 0, 0, Instant.parse("2026-11-14T03:59:00Z"));
        String csv = new String(encoder.encode(List.of(negative)), StandardCharsets.UTF_8);
        assertTrue(csv.contains("\"'-50.00\""), "负数金额以 - 开头须公式防护");
    }

    @Test
    void maskPhone_standardElevenDigits() {
        assertEquals("138****0001", CollectionTaskSearchRepository.maskPhone("13800000001"));
    }

    @Test
    void maskPhone_shortNumberFullyMasked() {
        assertEquals("****", CollectionTaskSearchRepository.maskPhone("123456"));
        assertEquals("****", CollectionTaskSearchRepository.maskPhone("1234567890"));
    }

    @Test
    void maskPhone_blankOrNull() {
        assertEquals("", CollectionTaskSearchRepository.maskPhone(null));
        assertEquals("", CollectionTaskSearchRepository.maskPhone("  "));
    }

    @Test
    void maskPhone_tenDigitFullyMasked() {
        assertEquals("****", CollectionTaskSearchRepository.maskPhone("1234567890".substring(0, 10)));
        assertEquals("****", CollectionTaskSearchRepository.maskPhone("01012345"));
    }
}
