package com.propertyagent.server.billing;

import com.propertyagent.server.billing.application.ChargeStandardImportParser;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 31 收费标准批量导入 CSV 解析与行级校验单元测试（TEST-BILL-31 单元切片）。 */
class ChargeStandardImportParserTest {

    private static final String HEADER = "name,feeType,billingPeriod,unitPrice,effectiveFrom,effectiveTo";
    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));

    private byte[] csv(String... lines) {
        return String.join("\n", lines).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void parsesValidRowsAndNormalizesValues() {
        var result = ChargeStandardImportParser.parse(csv(HEADER,
                "物业费, PROPERTY_FEE, MONTH, 1.5, " + TODAY + ", " + TODAY.plusYears(1),
                "\"带,逗号名称\",PARKING_FEE,YEAR,200.00," + TODAY),
                Set.of());
        assertEquals(2, result.totalRows(), "errors=" + result.errors());
        assertEquals(2, result.rows().size());
        assertTrue(result.errors().isEmpty());
        assertEquals("物业费", result.rows().get(0).name());
        assertEquals(new BigDecimal("1.50"), result.rows().get(0).unitPrice());
        assertEquals("带,逗号名称", result.rows().get(1).name());
        assertEquals(2, result.rows().get(1).rowNo());
    }

    @Test
    void stripsUtf8Bom() {
        byte[] bom = new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = (HEADER + "\n物业费,PROPERTY_FEE,MONTH,1.5," + TODAY + "\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, bytes, 0, bom.length);
        System.arraycopy(body, 0, bytes, bom.length, body.length);
        var result = ChargeStandardImportParser.parse(bytes, Set.of());
        assertEquals(1, result.totalRows());
        assertEquals("物业费", result.rows().get(0).name());
    }

    @Test
    void handlesCrlfAndEscapedQuotes() {
        byte[] bytes = (HEADER + "\r\n\"称\"\"含\"\"引号\",PROPERTY_FEE,MONTH,1.5," + TODAY)
                .getBytes(StandardCharsets.UTF_8);
        var result = ChargeStandardImportParser.parse(bytes, Set.of());
        assertEquals(1, result.totalRows());
        assertEquals("称\"含\"引号", result.rows().get(0).name());
    }

    @Test
    void rejectsInvalidHeader() {
        assertThrows(ChargeStandardImportParser.InvalidHeaderException.class,
                () -> ChargeStandardImportParser.parse(csv("名称,费用类型,周期,单价,起,止"), Set.of()));
    }

    @Test
    void rejectsEmptyFileAndHeaderOnly() {
        assertThrows(IllegalArgumentException.class,
                () -> ChargeStandardImportParser.parse(new byte[0], Set.of()));
        var headerOnly = ChargeStandardImportParser.parse(csv(HEADER), Set.of());
        assertEquals(0, headerOnly.totalRows());
    }

    @Test
    void collectsFieldLevelErrorsWithRowNumbers() {
        var result = ChargeStandardImportParser.parse(csv(HEADER,
                ",PROPERTY_FEE,MONTH,1.5," + TODAY,
                "停车费,PARKING_FEE,WEEK,-1," + TODAY,
                "物业费,PROPERTY_FEE,MONTH,1.5,2020-01-01",
                "物业费,PROPERTY_FEE,MONTH,1.5," + TODAY + "," + TODAY.minusDays(1)),
                Set.of());
        assertEquals(0, result.rows().size());
        assertEquals(4, result.totalRows());
        assertEquals(5, result.errors().size());
        assertTrue(result.errors().stream()
                .anyMatch(e -> e.rowNo() == 1 && "name".equals(e.field()) && "MISSING_FIELD".equals(e.errorCode())));
        assertTrue(result.errors().stream()
                .anyMatch(e -> e.rowNo() == 2 && "billingPeriod".equals(e.field()) && "INVALID_ENUM".equals(e.errorCode())));
        assertTrue(result.errors().stream()
                .anyMatch(e -> e.rowNo() == 2 && "unitPrice".equals(e.field()) && "INVALID_NUMBER".equals(e.errorCode())));
        assertTrue(result.errors().stream()
                .anyMatch(e -> e.rowNo() == 3 && "effectiveFrom".equals(e.field()) && "INVALID_DATE".equals(e.errorCode())
                        && e.suggestion() != null));
        assertTrue(result.errors().stream()
                .anyMatch(e -> e.rowNo() == 4 && "effectiveTo".equals(e.field()) && "INVALID_DATE".equals(e.errorCode())));
    }

    @Test
    void marksDuplicateInFileAndKeepsFirstOccurrence() {
        var result = ChargeStandardImportParser.parse(csv(HEADER,
                "物业费,PROPERTY_FEE,MONTH,1.5," + TODAY,
                "物业费,PROPERTY_FEE,MONTH,2.0," + TODAY),
                Set.of());
        assertEquals(2, result.totalRows());
        assertEquals(1, result.rows().size());
        assertEquals(new BigDecimal("1.50"), result.rows().get(0).unitPrice());
        assertTrue(result.errors().stream()
                .anyMatch(e -> e.rowNo() == 2 && "DUPLICATE_IN_FILE".equals(e.errorCode())));
    }

    @Test
    void marksConflictWithExistingActiveStandard() {
        String key = ChargeStandardImportParser.conflictKey("物业费", "PROPERTY_FEE");
        var result = ChargeStandardImportParser.parse(csv(HEADER,
                "物业费,PROPERTY_FEE,MONTH,1.5," + TODAY), Set.of(key));
        assertEquals(0, result.rows().size());
        assertTrue(result.errors().stream()
                .anyMatch(e -> "CHARGE_STANDARD_CONFLICT".equals(e.errorCode()) && e.suggestion() != null));
    }

    @Test
    void rejectsMoreThanMaxRows() {
        String[] lines = new String[ChargeStandardImportParser.MAX_ROWS + 2];
        lines[0] = HEADER;
        for (int i = 1; i < lines.length; i++) {
            lines[i] = "标准" + i + ",PROPERTY_FEE,MONTH,1.5," + TODAY;
        }
        assertThrows(ChargeStandardImportParser.RowLimitExceededException.class,
                () -> ChargeStandardImportParser.parse(csv(lines), Set.of()));
    }

    @Test
    void conflictKeyIsCaseInsensitiveOnNameAndExactOnFeeType() {
        assertEquals(ChargeStandardImportParser.conflictKey("物业费", "PROPERTY_FEE"),
                ChargeStandardImportParser.conflictKey(" 物业费 ", "PROPERTY_FEE"));
        assertTrue(!ChargeStandardImportParser.conflictKey("物业费", "PROPERTY_FEE")
                .equals(ChargeStandardImportParser.conflictKey("物业费", "PARKING_FEE")));
    }
}
