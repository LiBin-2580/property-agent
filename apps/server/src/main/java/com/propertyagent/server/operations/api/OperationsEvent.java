package com.propertyagent.server.operations.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 类型安全的审计事件载体（M8-1 Review follow-up）。
 *
 * <p>替代 18 位置参数 append 调用。context 使用 Map&lt;String,Object&gt;，
 * 经安全校验后序列化为 JSONB。</p>
 */
public record OperationsEvent(
        UUID eventId,
        UUID tenantId,
        UUID communityId,
        Instant occurredAt,
        String businessDomain,
        String actorType,
        UUID actorId,
        String actorName,
        UUID subjectActorId,
        String action,
        String riskLevel,
        String objectType,
        UUID objectId,
        String fromState,
        String toState,
        String result,
        String reason,
        String correlationId,
        Map<String, Object> context
) {

    /** context 中禁止出现的敏感键（不区分大小写）。 */
    private static final List<String> SENSITIVE_KEYS = List.of(
            "password", "token", "authorization", "nonce", "signature",
            "bodyhash", "prompt", "objectkey", "sql", "stacktrace",
            "secret", "credential"
    );

    public OperationsEvent {
        if (eventId == null) throw new IllegalArgumentException("eventId 不能为空");
        if (tenantId == null) throw new IllegalArgumentException("tenantId 不能为空");
        if (communityId == null) throw new IllegalArgumentException("communityId 不能为空");
        if (businessDomain == null) throw new IllegalArgumentException("businessDomain 不能为空");
        if (actorType == null) throw new IllegalArgumentException("actorType 不能为空");
        if (action == null) throw new IllegalArgumentException("action 不能为空");
        if (objectType == null) throw new IllegalArgumentException("objectType 不能为空");
        if (objectId == null) throw new IllegalArgumentException("objectId 不能为空");
        if (result == null) throw new IllegalArgumentException("result 不能为空");
        if (context == null) context = Map.of();
    }

    /**
     * 校验 context 安全性：递归检查 Map、Iterable、Object array 中的敏感键。
     *
     * @throws IllegalArgumentException 如果包含敏感键
     */
    public void validateContext() {
        validateValue(context, "");
    }

    private static void validateValue(Object value, String path) {
        if (value instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> cast = (Map<String, Object>) map;
            validateMap(cast, path);
        } else if (value instanceof Iterable<?> iterable) {
            int i = 0;
            for (Object item : iterable) {
                validateValue(item, path + "[" + i + "]");
                i++;
            }
        } else if (value != null && value.getClass().isArray()) {
            int len = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < len; i++) {
                validateValue(java.lang.reflect.Array.get(value, i), path + "[" + i + "]");
            }
        }
    }

    private static void validateMap(Map<String, Object> map, String path) {
        for (var entry : map.entrySet()) {
            String key = entry.getKey();
            String fullPath = path.isEmpty() ? key : path + "." + key;
            if (SENSITIVE_KEYS.contains(key.toLowerCase())) {
                throw new IllegalArgumentException(
                        "context 包含敏感键 '" + fullPath + "'，禁止保存");
            }
            validateValue(entry.getValue(), fullPath);
        }
    }

    /**
     * 计算规范化事件哈希（SHA-256）。
     *
     * <p>使用手动构建的规范化 JSON（不经 Jackson ObjectMapper），
     * 确保完全确定性输出。字段顺序固定，Map key 递归排序，
     * Iterable 保留元素顺序，数组通过 java.lang.reflect.Array 递归处理。
     * null → "null"，布尔/数字/字符串保持明确 JSON 类型。</p>
     */
    public String computeHash() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append('{');
            appendStringField(sb, "tenantId", str(tenantId), true);
            appendStringField(sb, "communityId", str(communityId), false);
            appendStringField(sb, "businessDomain", str(businessDomain), false);
            appendStringField(sb, "actorType", str(actorType), false);
            appendStringField(sb, "actorId", str(actorId), false);
            appendStringField(sb, "actorName", str(actorName), false);
            appendStringField(sb, "subjectActorId", str(subjectActorId), false);
            appendStringField(sb, "action", str(action), false);
            appendValue(sb, "riskLevel", riskLevel, false);
            appendStringField(sb, "objectType", str(objectType), false);
            appendStringField(sb, "objectId", str(objectId), false);
            appendValue(sb, "fromState", fromState, false);
            appendValue(sb, "toState", toState, false);
            appendStringField(sb, "result", str(result), false);
            appendValue(sb, "reason", reason, false);
            appendValue(sb, "correlationId", correlationId, false);
            sb.append(',').append(jsonEscape("context")).append(':');
            appendCanonicalValue(sb, sortContextKeys(context));
            sb.append('}');

            String json = sb.toString();
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(json.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String str(Object o) {
        return o != null ? o.toString() : "";
    }

    /**
     * 递归排序 context Map 的 key，确保相同语义产生相同 JSON。
     * Map key 递归排序，Iterable 保留元素顺序，
     * Object/primitive 数组通过 java.lang.reflect.Array 递归处理。
     */
    public static Object sortContextKeys(Object value) {
        if (value instanceof Map<?, ?> map) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (var entry : map.entrySet()) {
                sorted.put(entry.getKey().toString(), sortContextKeys(entry.getValue()));
            }
            return sorted;
        } else if (value instanceof List<?> list) {
            return list.stream().map(OperationsEvent::sortContextKeys).toList();
        } else if (value != null && value.getClass().isArray()) {
            int len = java.lang.reflect.Array.getLength(value);
            Object[] result = new Object[len];
            for (int i = 0; i < len; i++) {
                result[i] = sortContextKeys(java.lang.reflect.Array.get(value, i));
            }
            return result;
        }
        return value;
    }

    // ---- 规范化 JSON 构建辅助方法 ----

    private static void appendStringField(StringBuilder sb, String key, String value, boolean first) {
        if (!first) sb.append(',');
        sb.append(jsonEscape(key)).append(':').append(jsonEscape(value));
    }

    private static void appendValue(StringBuilder sb, String key, Object value, boolean first) {
        if (!first) sb.append(',');
        sb.append(jsonEscape(key)).append(':');
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value);
        } else {
            sb.append(jsonEscape(value.toString()));
        }
    }

    /**
     * 递归追加规范化 JSON 值。
     * Map → 排序 key 的 JSON object，Iterable → JSON array，
     * 数组 → JSON array（通过 java.lang.reflect.Array），
     * null/boolean/number/string → 明确 JSON 类型。
     */
    private static void appendCanonicalValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value);
        } else if (value instanceof String s) {
            sb.append(jsonEscape(s));
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (var entry : map.entrySet()) {
                if (!first) sb.append(',');
                sb.append(jsonEscape(entry.getKey().toString())).append(':');
                appendCanonicalValue(sb, entry.getValue());
                first = false;
            }
            sb.append('}');
        } else if (value instanceof List<?> list) {
            sb.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) sb.append(',');
                appendCanonicalValue(sb, item);
                first = false;
            }
            sb.append(']');
        } else if (value.getClass().isArray()) {
            sb.append('[');
            int len = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < len; i++) {
                if (i > 0) sb.append(',');
                appendCanonicalValue(sb, java.lang.reflect.Array.get(value, i));
            }
            sb.append(']');
        } else {
            sb.append(jsonEscape(value.toString()));
        }
    }

    /** JSON 字符串转义（RFC 8259）。 */
    private static String jsonEscape(String s) {
        if (s == null) return "null";
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        out.append("\\u").append(String.format("%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
        return out.toString();
    }
}
