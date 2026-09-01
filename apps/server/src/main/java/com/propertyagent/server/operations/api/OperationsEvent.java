package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 类型安全的审计事件载体（M8-1）。
 *
 * <p>替代 18 位置参数 append 调用。context 使用 Map&lt;String,Object&gt;，
 * 经安全校验后由 {@link com.propertyagent.server.operations.application.AuditEventCanonicalizer}
 * 规范化为 JSONB 并计算 eventHash。</p>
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
            validateMap(map, path);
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

    private static void validateMap(Map<?, ?> map, String path) {
        for (var entry : map.entrySet()) {
            Object rawKey = entry.getKey();
            if (!(rawKey instanceof String key)) {
                throw new IllegalArgumentException(
                        "context Map key 必须是 String，实际"
                                + (rawKey == null ? "null" : rawKey.getClass().getName())
                                + (path.isEmpty() ? "" : "（路径: " + path + "）"));
            }
            String fullPath = path.isEmpty() ? key : path + "." + key;
            if (SENSITIVE_KEYS.contains(key.toLowerCase())) {
                throw new IllegalArgumentException(
                        "context 包含敏感键 '" + fullPath + "'，禁止保存");
            }
            validateValue(entry.getValue(), fullPath);
        }
    }
}
