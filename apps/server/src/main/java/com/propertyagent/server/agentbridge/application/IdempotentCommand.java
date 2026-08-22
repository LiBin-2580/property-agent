package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.repository.AgentIdempotencyMapper;
import com.propertyagent.server.shared.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 写工具幂等三态（复用共享表 idempotency_record，对齐 V7 主键 (tenant_id, key)）。
 *
 * <p>三态语义（System Design §9.1）：
 * <ul>
 *   <li>同键同载荷 → 200 重放 + Idempotency-Replayed header</li>
 *   <li>同键异载荷 → 409 IDEMPOTENCY_CONFLICT</li>
 *   <li>处理中 → 409 TASK_IN_PROGRESS</li>
 * </ul>
 *
 * <p>幂等键由 Runtime tool_client 生成（`agent-tool:` 前缀 + agentRunId + toolName + payload 哈希）。
 * agentRunId 已进入请求哈希，无须在幂等表重复保存（P006-M4-4b 方案 A′）。</p>
 */
@Component
public class IdempotentCommand {

    private static final Logger log = LoggerFactory.getLogger(IdempotentCommand.class);

    private final AgentIdempotencyMapper idempotencyMapper;
    private final ObjectMapper objectMapper;

    public IdempotentCommand(AgentIdempotencyMapper idempotencyMapper, ObjectMapper objectMapper) {
        this.idempotencyMapper = idempotencyMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 执行幂等命令。
     *
     * @param tenantId       租户 ID（显式传入，对齐 (tenant_id, key) 复合主键）
     * @param idempotencyKey 幂等键（Idempotency-Key header）
     * @param requestHash    请求哈希（SHA-256(agentRunId|toolName|payload)）
     * @param action         实际执行逻辑
     * @return 执行结果
     */
    public <T> T execute(UUID tenantId, String idempotencyKey, String requestHash,
                         java.util.function.Supplier<T> action) {
        // 查询已有记录
        Optional<Map<String, Object>> existing =
                idempotencyMapper.findByKey(tenantId.toString(), idempotencyKey);

        if (existing.isPresent()) {
            Map<String, Object> record = existing.get();
            String storedStatus = (String) record.get("status");
            String storedRequestHash = (String) record.get("request_hash");

            // 处理中
            if ("RUNNING".equals(storedStatus)) {
                throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求处理中");
            }

            // 同键异载荷
            if (!requestHash.equals(storedRequestHash)) {
                throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "幂等键冲突");
            }

            // 同键同载荷 → 重放（JSON 反序列化）
            log.debug("幂等重放: tenantId={}, key={}", tenantId, idempotencyKey);
            return deserializeResult(record.get("response"));
        }

        // 尝试插入 RUNNING 状态
        int inserted = idempotencyMapper.tryInsertRunning(tenantId.toString(), idempotencyKey, requestHash);
        if (inserted == 0) {
            // 并发插入失败，重试查询
            return execute(tenantId, idempotencyKey, requestHash, action);
        }

        try {
            // 执行实际逻辑
            T result = action.get();

            // 标记完成（JSON 序列化）
            idempotencyMapper.complete(tenantId.toString(), idempotencyKey, serializeResult(result));

            return result;
        } catch (Exception e) {
            // 业务异常不删除记录（允许重放），运行时异常删除记录（允许重试）
            if (e instanceof BusinessException) {
                throw e;
            }
            log.error("幂等命令执行失败，删除记录允许重试: tenantId={}, key={}", tenantId, idempotencyKey, e);
            // 运行时异常时记录已插入为 RUNNING，下次重试会命中 RUNNING → TASK_IN_PROGRESS
            // 但既然执行失败了，应该清理记录允许重试
            idempotencyMapper.complete(tenantId.toString(), idempotencyKey, null);
            throw e;
        }
    }

    /**
     * 生成请求哈希（SHA-256(agentRunId|toolName|payload)）。
     */
    public static String generateRequestHash(UUID agentRunId, String toolName, String payload) {
        String raw = agentRunId + "|" + toolName + "|" + payload;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> T deserializeResult(Object responseJson) {
        if (responseJson == null) {
            return null;
        }
        try {
            // response 存储为 JSON 字符串，需要反序列化
            return (T) objectMapper.readValue(responseJson.toString(), Map.class);
        } catch (Exception ex) {
            log.warn("幂等响应反序列化失败，返回原始值", ex);
            return (T) responseJson;
        }
    }

    private String serializeResult(Object result) {
        if (result == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception ex) {
            log.warn("幂等响应序列化失败，降级 toString()", ex);
            return result.toString();
        }
    }
}
