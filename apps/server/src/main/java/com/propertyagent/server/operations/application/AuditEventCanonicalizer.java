package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.OperationsEvent;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 审计事件规范化器。
 *
 * <p>一次调用同时生成 canonicalContextJson 和 eventHash，
 * 确保存储 JSON 与 hash 使用同一份规范化结果。</p>
 *
 * <p>canonical root object 包含 OperationsEvent 全部 17 个业务语义字段
 * （排除 occurredAt/createdAt）。Map key 递归排序，Iterable 保留顺序，
 * 数组通过 java.lang.reflect.Array 递归。null 保留为 JSON null。</p>
 */
@Component
public class AuditEventCanonicalizer {

    private static final int MAX_CONTEXT_BYTES = 16384;

    private final ObjectMapper objectMapper;

    public AuditEventCanonicalizer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record CanonicalAuditData(String canonicalContextJson, String eventHash) {}

    /**
     * 一次性生成规范化 context JSON 和 event hash。
     */
    public CanonicalAuditData canonicalize(OperationsEvent event) {
        // 1. 构建规范化 root object（17 字段，固定顺序）
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("tenantId", event.tenantId());
        root.put("communityId", event.communityId());
        root.put("businessDomain", event.businessDomain());
        root.put("actorType", event.actorType());
        root.put("actorId", event.actorId());
        root.put("actorName", event.actorName());
        root.put("subjectActorId", event.subjectActorId());
        root.put("action", event.action());
        root.put("riskLevel", event.riskLevel());
        root.put("objectType", event.objectType());
        root.put("objectId", event.objectId());
        root.put("fromState", event.fromState());
        root.put("toState", event.toState());
        root.put("result", event.result());
        root.put("reason", event.reason());
        root.put("correlationId", event.correlationId());
        root.put("context", normalizeValue(event.context()));

        // 2. 提取规范化 context JSON
        Object normalizedContext = root.get("context");
        String canonicalContextJson;
        try {
            canonicalContextJson = objectMapper.writeValueAsString(normalizedContext);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("context 序列化失败", e);
        }
        if (canonicalContextJson.getBytes(StandardCharsets.UTF_8).length > MAX_CONTEXT_BYTES) {
            throw new IllegalArgumentException("context 超过 16 KiB 限制");
        }

        // 3. 用同一个 root 计算 hash
        String eventHash;
        try {
            String rootJson = objectMapper.writeValueAsString(root);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(rootJson.getBytes(StandardCharsets.UTF_8));
            eventHash = HexFormat.of().formatHex(digest);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("规范化 JSON 序列化失败", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }

        return new CanonicalAuditData(canonicalContextJson, eventHash);
    }

    /**
     * 递归规范化值：Map key 排序，Iterable/array 保留顺序，标量保持类型。
     * 非字符串 Map key 抛异常。
     * 不支持的自定义对象类型抛异常。
     */
    private Object normalizeValue(Object value) {
        if (value == null) {
            return null;
        } else if (value instanceof Map<?, ?> map) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (var entry : map.entrySet()) {
                Object key = entry.getKey();
                if (!(key instanceof String s)) {
                    throw new IllegalArgumentException(
                            "context Map key 必须是 String，实际类型: " + key.getClass().getName());
                }
                sorted.put(s, normalizeValue(entry.getValue()));
            }
            return sorted;
        } else if (value instanceof Iterable<?> iterable) {
            List<Object> result = new java.util.ArrayList<>();
            for (Object item : iterable) {
                result.add(normalizeValue(item));
            }
            return result;
        } else if (value.getClass().isArray()) {
            int len = java.lang.reflect.Array.getLength(value);
            List<Object> result = new java.util.ArrayList<>(len);
            for (int i = 0; i < len; i++) {
                result.add(normalizeValue(java.lang.reflect.Array.get(value, i)));
            }
            return result;
        } else if (value instanceof Boolean || value instanceof Number || value instanceof String) {
            return value;
        } else if (value instanceof java.util.UUID) {
            return value.toString();
        } else {
            throw new IllegalArgumentException(
                    "context 包含不支持的类型: " + value.getClass().getName()
                            + "。只允许 Map、Iterable、数组、null、Boolean、Number、String、UUID。");
        }
    }
}
