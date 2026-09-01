package com.propertyagent.server.operations.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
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
            Object[] arr = (Object[]) value;
            for (int i = 0; i < arr.length; i++) {
                validateValue(arr[i], path + "[" + i + "]");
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
     * 计算规范化事件哈希（SHA-256），用于幂等冲突检测。
     *
     * <p>覆盖所有业务字段：tenantId, communityId, businessDomain, actorType, actorId,
     * subjectActorId, action, riskLevel, objectType, objectId, fromState, toState,
     * result, reason, correlationId, contextJson。
     * 排除 occurredAt/createdAt（时间戳不影响业务语义）。
     * context Map key 递归排序后再序列化。</p>
     *
     * @param contextJson 已排序的 context JSON 字符串
     */
    public String computeHash(String contextJson) {
        String canonical = String.join("|",
                str(tenantId), str(communityId),
                str(businessDomain), str(actorType), str(actorId), str(actorName),
                str(subjectActorId),
                str(action), str(riskLevel),
                str(objectType), str(objectId),
                str(fromState), str(toState),
                str(result), str(reason), str(correlationId),
                contextJson != null ? contextJson : "{}");
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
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
        }
        return value;
    }
}
