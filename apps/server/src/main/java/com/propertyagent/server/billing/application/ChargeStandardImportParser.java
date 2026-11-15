package com.propertyagent.server.billing.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 收费标准批量导入 CSV 解析与行级校验（31，FR-BILL-016）。
 *
 * <p>纯函数组件：只做文本到结构化行的转换与校验，不访问数据库。
 * 文件级约束（大小、空文件、表头、行数上限）由本类以异常表达；
 * 既有标准冲突以键集合入参形式参与校验。</p>
 */
public final class ChargeStandardImportParser {

    /** 单批数据行上限。 */
    public static final int MAX_ROWS = 500;
    /** 文件大小上限（2 MiB）。 */
    public static final long MAX_FILE_BYTES = 2L * 1024 * 1024;

    private static final String[] HEADER = {"name", "feeType", "billingPeriod", "unitPrice", "effectiveFrom", "effectiveTo"};
    private static final Set<String> FEE_TYPES = Set.of("PROPERTY_FEE", "PARKING_FEE");
    private static final Set<String> BILLING_PERIODS = Set.of("MONTH", "QUARTER", "YEAR");
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private ChargeStandardImportParser() {
    }

    /** 校验通过的规范化行（rowNo 为数据行号，首行数据为 1）。 */
    public record ParsedRow(int rowNo, String name, String feeType, String billingPeriod, BigDecimal unitPrice,
                            LocalDate effectiveFrom, LocalDate effectiveTo) {

        public String conflictKey() {
            return ChargeStandardImportParser.conflictKey(name, feeType);
        }
    }

    /** 行级校验错误（结构与契约 ChargeStandardImportErrorItem 一致）。 */
    public record RowError(int rowNo, String field, String errorCode, String message, String suggestion) {
    }

    /** 解析结果：rows 与 errors 的行号并集即 totalRows（文件级拒绝由异常表达，不出现在结果中）。 */
    public record ParseResult(int totalRows, List<ParsedRow> rows, List<RowError> errors) {
    }

    /**
     * 表头缺失或列名不符（调用方转换为 400 INVALID_TEMPLATE）。
     */
    public static final class InvalidHeaderException extends RuntimeException {
        public InvalidHeaderException(String message) {
            super(message);
        }
    }

    /** 数据行超过 {@link #MAX_ROWS}（调用方转换为 400 INVALID_ROW_LIMIT）。 */
    public static final class RowLimitExceededException extends RuntimeException {
        public RowLimitExceededException(String message) {
            super(message);
        }
    }

    /**
     * 解析 CSV 文本（UTF-8，兼容 BOM，支持引号字段与 CRLF）。
     *
     * @param bytes              原始文件字节（调用方已校验非空且 ≤ {@link #MAX_FILE_BYTES}）
     * @param existingActiveKeys 既有 ACTIVE 收费标准的 conflictKey 集合
     * @throws IllegalArgumentException      空文件或解码非法
     * @throws InvalidHeaderException       表头缺失或列名不符
     * @throws RowLimitExceededException    数据行超过上限
     */
    public static ParseResult parse(byte[] bytes, Set<String> existingActiveKeys) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        List<String[]> table = splitTable(text);
        if (table.isEmpty()) {
            throw new IllegalArgumentException("EMPTY_FILE");
        }
        String[] header = table.get(0);
        if (header.length != HEADER.length || !matchHeader(header)) {
            throw new InvalidHeaderException("表头必须为 " + String.join(",", HEADER));
        }
        List<String[]> dataRows = table.subList(1, table.size());
        if (dataRows.size() > MAX_ROWS) {
            throw new RowLimitExceededException("单批最多导入 " + MAX_ROWS + " 行数据");
        }
        LocalDate today = LocalDate.now(SHANGHAI);
        List<ParsedRow> rows = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        Set<Integer> invalidRowNos = new HashSet<>();
        int rowNo = 0;
        for (String[] fields : dataRows) {
            rowNo++;
            if (fields.length > HEADER.length) {
                errors.add(new RowError(rowNo, "row", "INVALID_COLUMN_COUNT",
                        "数据行最多 " + HEADER.length + " 列", "检查逗号与引号是否配对"));
                invalidRowNos.add(rowNo);
                continue;
            }
            while (fields.length < HEADER.length) {
                // 缺省尾列（effectiveTo 可选）视同空值；必填缺失由 parseRow 如实报错
                String[] padded = new String[HEADER.length];
                System.arraycopy(fields, 0, padded, 0, fields.length);
                fields = padded;
            }
            ParsedRow row = parseRow(rowNo, fields, today, errors);
            if (row == null) {
                invalidRowNos.add(rowNo);
            } else {
                rows.add(row);
            }
        }
        // 批内重复与既有标准冲突：按行号标注，冲突行从合法行移出
        Set<String> seen = new HashSet<>();
        List<ParsedRow> accepted = new ArrayList<>();
        for (ParsedRow row : rows) {
            if (!seen.add(row.conflictKey())) {
                errors.add(new RowError(row.rowNo(), "name", "DUPLICATE_IN_FILE",
                        "批内存在重复的名称与费用类型组合", "同一 name+feeType 只允许出现一次"));
                invalidRowNos.add(row.rowNo());
            } else if (existingActiveKeys.contains(row.conflictKey())) {
                errors.add(new RowError(row.rowNo(), "name", "CHARGE_STANDARD_CONFLICT",
                        "已存在同名称同费用类型的 ACTIVE 收费标准",
                        "先停用既有标准或走调整申请流程，导入不改价"));
                invalidRowNos.add(row.rowNo());
            } else {
                accepted.add(row);
            }
        }
        int totalRows = accepted.size() + invalidRowNos.size();
        return new ParseResult(totalRows, List.copyOf(accepted), List.copyOf(errors));
    }

    public static String conflictKey(String name, String feeType) {
        return name.trim().toLowerCase(Locale.ROOT) + "\u0001" + feeType.trim();
    }

    private static boolean matchHeader(String[] header) {
        for (int i = 0; i < HEADER.length; i++) {
            if (!HEADER[i].equalsIgnoreCase(header[i] == null ? "" : header[i].trim())) {
                return false;
            }
        }
        return true;
    }

    private static ParsedRow parseRow(int rowNo, String[] fields, LocalDate today, List<RowError> errors) {
        String name = field(fields, 0);
        String feeType = field(fields, 1);
        String billingPeriod = field(fields, 2);
        String unitPrice = field(fields, 3);
        String effectiveFrom = field(fields, 4);
        String effectiveTo = field(fields, 5);

        boolean rowValid = true;
        String trimmedName = name == null ? "" : name.trim();
        if (trimmedName.isEmpty()) {
            errors.add(new RowError(rowNo, "name", "MISSING_FIELD", "名称必填", "填写收费标准名称"));
            rowValid = false;
        } else if (trimmedName.length() > 64) {
            errors.add(new RowError(rowNo, "name", "NAME_TOO_LONG", "名称最多 64 个字符", null));
            rowValid = false;
        }

        String normalizedFeeType = feeType == null ? "" : feeType.trim();
        if (normalizedFeeType.isEmpty()) {
            errors.add(new RowError(rowNo, "feeType", "MISSING_FIELD", "费用类型必填", null));
            rowValid = false;
        } else if (!FEE_TYPES.contains(normalizedFeeType)) {
            errors.add(new RowError(rowNo, "feeType", "INVALID_ENUM", "费用类型必须为 PROPERTY_FEE 或 PARKING_FEE", null));
            rowValid = false;
        }

        String normalizedPeriod = billingPeriod == null ? "" : billingPeriod.trim();
        if (normalizedPeriod.isEmpty()) {
            errors.add(new RowError(rowNo, "billingPeriod", "MISSING_FIELD", "收费周期必填", null));
            rowValid = false;
        } else if (!BILLING_PERIODS.contains(normalizedPeriod)) {
            errors.add(new RowError(rowNo, "billingPeriod", "INVALID_ENUM", "收费周期必须为 MONTH、QUARTER 或 YEAR", null));
            rowValid = false;
        }

        BigDecimal price = null;
        String trimmedPrice = unitPrice == null ? "" : unitPrice.trim();
        if (trimmedPrice.isEmpty()) {
            errors.add(new RowError(rowNo, "unitPrice", "MISSING_FIELD", "单价必填", null));
            rowValid = false;
        } else {
            try {
                price = new BigDecimal(trimmedPrice);
                if (price.compareTo(BigDecimal.ZERO) < 0) {
                    errors.add(new RowError(rowNo, "unitPrice", "INVALID_NUMBER", "单价不得为负数", null));
                    rowValid = false;
                }
            } catch (NumberFormatException ex) {
                errors.add(new RowError(rowNo, "unitPrice", "INVALID_NUMBER", "单价必须为数字", null));
                rowValid = false;
            }
        }

        LocalDate from = null;
        String trimmedFrom = effectiveFrom == null ? "" : effectiveFrom.trim();
        if (trimmedFrom.isEmpty()) {
            errors.add(new RowError(rowNo, "effectiveFrom", "MISSING_FIELD", "生效开始日期必填", null));
            rowValid = false;
        } else {
            from = parseDate(trimmedFrom);
            if (from == null) {
                errors.add(new RowError(rowNo, "effectiveFrom", "INVALID_DATE", "生效开始日期格式无效（需 yyyy-MM-dd）", null));
                rowValid = false;
            } else if (from.isBefore(today)) {
                errors.add(new RowError(rowNo, "effectiveFrom", "INVALID_DATE",
                        "生效开始日期不得早于当日", "填写当日或未来日期，历史价格不支持补录"));
                rowValid = false;
            }
        }

        LocalDate to = null;
        String trimmedTo = effectiveTo == null ? "" : effectiveTo.trim();
        if (!trimmedTo.isEmpty()) {
            to = parseDate(trimmedTo);
            if (to == null) {
                errors.add(new RowError(rowNo, "effectiveTo", "INVALID_DATE", "生效结束日期格式无效（需 yyyy-MM-dd）", null));
                rowValid = false;
            } else if (from != null && to.isBefore(from)) {
                errors.add(new RowError(rowNo, "effectiveTo", "INVALID_DATE", "生效结束日期不得早于开始日期", null));
                rowValid = false;
            }
        }

        if (!rowValid) {
            return null;
        }
        return new ParsedRow(rowNo, trimmedName, normalizedFeeType, normalizedPeriod,
                price.setScale(2, RoundingMode.HALF_UP), from, to);
    }

    private static LocalDate parseDate(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static String field(String[] fields, int index) {
        return index < fields.length ? fields[index] : null;
    }

    /** 按行拆分并逐行做 RFC4180 兼容字段拆分（引号字段内允许逗号与转义双引号）；完全空行忽略。 */
    private static List<String[]> splitTable(String text) {
        List<String[]> table = new ArrayList<>();
        for (String rawLine : text.split("\r\n|\n|\r", -1)) {
            if (rawLine.isEmpty()) {
                continue;
            }
            table.add(splitLine(rawLine));
        }
        return table;
    }

    private static String[] splitLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        int i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i += 2;
                        continue;
                    }
                    inQuotes = false;
                    i++;
                    continue;
                }
                current.append(c);
                i++;
                continue;
            }
            if (c == '"' && current.length() == 0) {
                inQuotes = true;
                i++;
                continue;
            }
            if (c == ',') {
                fields.add(current.toString());
                current.setLength(0);
                i++;
                continue;
            }
            current.append(c);
            i++;
        }
        fields.add(current.toString());
        return fields.toArray(new String[0]);
    }
}
