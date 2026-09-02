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
import java.util.List;
import java.util.Map;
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
     */
    public <T> T execute(UUID tenantId, String idempotencyKey, String requestHash,
                         java.util.function.Supplier<T> action) {
        // 查询已有记录
        List<Map<String, Object>> existingList =
                idempotencyMapper.findListByKey(tenantId.toString(), idempotencyKey);

        if (!existingList.isEmpty()) {
            Map<String, Object> record = existingList.get(0);
            String storedStatus = (String) record.get("status");
            String storedRequestHash = (String) record.get("request_hash");

            if ("RUNNING".equals(storedStatus)) {
                throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求处理中");
            }
            if (!requestHash.equals(storedRequestHash)) {
                throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "幂等键冲突");
            }
            log.debug("幂等重放: tenantId={}, key={}", tenantId, idempotencyKey);
            return deserializeResult(record.get("response"));
        }

        // 原子 claim
        int claimed = idempotencyMapper.atomicClaim(tenantId.toString(), idempotencyKey, requestHash);
        if (claimed == 0) {
            return execute(tenantId, idempotencyKey, requestHash, action);
        }

        try {
            T result = action.get();
            idempotencyMapper.complete(tenantId.toString(), idempotencyKey, requestHash, serializeResult(result));
            return result;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("幂等命令执行失败，删除记录允许重试: tenantId={}, key={}", tenantId, idempotencyKey, e);
            idempotencyMapper.deleteRunningIfMatch(tenantId.toString(), idempotencyKey, requestHash);
            throw e;
        }
    }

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
