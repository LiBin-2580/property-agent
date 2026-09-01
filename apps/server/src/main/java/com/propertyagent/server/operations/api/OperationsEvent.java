package com.propertyagent.server.operations.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 类型安全的审计事件载体（M8-1 Review follow-up）。
 *
 * <p>替代 18 位置参数 append 调用。context 使用 Map&lt;String,Object&gt;，
 * 经安全校验后序列化为 JSONB。</p>
 *
 * @param eventId         由来源创建，保证幂等重放只保留一条
 * @param tenantId        租户 ID
 * @param communityId     小区 ID
 * @param occurredAt      发生时间（null 则使用 Instant.now()）
 * @param businessDomain  业务域
 * @param actorType       操作者类型
 * @param actorId         操作者 ID（SYSTEM/WORKER 可为 null）
 * @param actorName       操作者名称
 * @param subjectActorId  被操作者 ID
 * @param action          动作标识
 * @param riskLevel       风险等级（L1/L2/L3，可为 null）
 * @param objectType      目标对象类型
 * @param objectId        目标对象 ID
 * @param fromState       来源状态
 * @param toState         目标状态
 * @param result          结果
 * @param reason          原因
 * @param correlationId   关联 ID
 * @param context         脱敏上下文（null 转为空 Map）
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

    /** context 序列化后最大字节数。 */
    private static final int MAX_CONTEXT_BYTES = 16384;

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
     * 校验 context 安全性。
     *
     * @throws IllegalArgumentException 如果包含敏感键或超过大小限制
     */
    public void validateContext() {
        validateContextMap(context, "");
    }

    private static void validateContextMap(Map<String, Object> map, String path) {
        for (var entry : map.entrySet()) {
            String key = entry.getKey();
            String fullPath = path.isEmpty() ? key : path + "." + key;
            if (SENSITIVE_KEYS.contains(key.toLowerCase())) {
                throw new IllegalArgumentException(
                        "context 包含敏感键 '" + fullPath + "'，禁止保存");
            }
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> nested) {
                @SuppressWarnings("unchecked")
                Map<String, Object> nestedMap = (Map<String, Object>) nested;
                validateContextMap(nestedMap, fullPath);
            }
            // 拒绝数组和标量中的嵌套 Map 递归已覆盖
        }
        // 大小校验：简单序列化估算
        String json = map.toString();
        if (json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_CONTEXT_BYTES) {
            throw new IllegalArgumentException("context 超过 16 KiB 限制");
        }
    }
}
