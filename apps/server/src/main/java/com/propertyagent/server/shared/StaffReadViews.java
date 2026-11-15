package com.propertyagent.server.shared;

import com.propertyagent.server.shared.StaffReadToolSource.Column;
import com.propertyagent.server.shared.StaffReadToolSource.Row;
import com.propertyagent.server.shared.StaffReadToolSource.Section;
import com.propertyagent.server.shared.StaffReadToolSource.Tool;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Type checks and result construction for read tools backed by existing staff queries. */
public final class StaffReadViews {
    public static final int LIMIT = 10;
    public static final List<String> ALL_STAFF = List.of("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004");
    public static final List<String> SERVICE_STAFF = List.of("ROLE-001", "ROLE-002");
    public static final List<String> FINANCE_STAFF = List.of("ROLE-001", "ROLE-003");
    public static final List<String> ADMIN_STAFF = List.of("ROLE-001", "ROLE-002", "ROLE-003");

    private StaffReadViews() {}

    public static void authorize(List<Tool> catalog, String tool) {
        var definition = catalog.stream().filter(item -> item.name().equals(tool)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown staff query"));
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getAuthorities().stream()
                .noneMatch(authority -> definition.roles().contains(authority.getAuthority()))) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前角色无权执行此查询");
        }
    }

    public static long offset(int page) {
        return ((long) page - 1) * LIMIT;
    }

    public static String string(Map<String, Object> filters, String key) {
        Object value = filters.get(key);
        if (value == null) return null;
        if (value instanceof String text && !text.isBlank() && text.length() <= 200) return text.strip();
        throw invalid(key);
    }

    public static UUID uuid(Map<String, Object> filters, String key, boolean required) {
        String value = string(filters, key);
        if (value == null && !required) return null;
        if (value == null) throw invalid(key);
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw invalid(key);
            return id;
        } catch (IllegalArgumentException exception) {
            throw invalid(key);
        }
    }

    public static LocalDate date(Map<String, Object> filters, String key) {
        String value = string(filters, key);
        if (value == null) return null;
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() < 1 || date.getYear() > 9999) throw invalid(key);
            return date;
        } catch (DateTimeParseException exception) {
            throw invalid(key);
        }
    }

    public static Boolean flag(Map<String, Object> filters, String key) {
        Object value = filters.get(key);
        if (value == null || value instanceof Boolean) return (Boolean) value;
        if ("true".equals(value)) return Boolean.TRUE;
        if ("false".equals(value)) return Boolean.FALSE;
        throw invalid(key);
    }

    public static <T extends Enum<T>> T enumValue(Map<String, Object> filters, String key, Class<T> type) {
        String value = string(filters, key);
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            throw invalid(key);
        }
    }

    public static BusinessException invalid(String key) {
        return new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "查询字段无效：" + key);
    }

    public static List<Column> columns(String... fields) {
        var columns = new ArrayList<Column>();
        for (int index = 0; index < fields.length; index += 2) {
            columns.add(new Column(fields[index], fields[index + 1]));
        }
        return List.copyOf(columns);
    }

    public static Row row(UUID id, Object... fields) {
        var values = new LinkedHashMap<String, Object>();
        for (int index = 0; index < fields.length; index += 2) {
            Object value = fields[index + 1];
            if (value != null) {
                values.put((String) fields[index], value instanceof BigDecimal amount ? amount.toPlainString() : value);
            }
        }
        return new Row(Map.copyOf(values), id == null ? null : id.toString());
    }

    public static Section table(String title, String destination, List<Column> columns, List<Row> rows) {
        return new Section(title, columns, rows, null, null, null, destination, null);
    }

    public static Section page(String title, String destination, List<Column> columns, List<Row> rows,
                               long total, int page) {
        return new Section(title, columns, rows, total, page, LIMIT, destination, null);
    }

    public static Section paginate(String title, String destination, List<Column> columns, List<Row> rows, int page) {
        int from = (int) Math.min(offset(page), rows.size());
        int to = Math.min(from + LIMIT, rows.size());
        return page(title, destination, columns, rows.subList(from, to), rows.size(), page);
    }
}
