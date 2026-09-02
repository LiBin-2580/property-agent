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
 *   <li>同键同载荷 → 重放</li>
 *   <li>同键异载荷 → 409 IDEMPOTENCY_CONFLICT</li>
 *   <li>处理中 → 409 TASK_IN_PROGRESS</li>
 * </ul>
 *
 * <p>流程：先 atomicClaim，再读取；过期记录可被重新 claim。</p>
 */
@Component
public class IdempotentCommand {

    private static final Logger log = LoggerFactory.getLogger(IdempotentCommand.class);
    private static final int MAX_CLAIM_RETRIES = 3;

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
        // 1. 先原子 claim
        int claimed = idempotencyMapper.atomicClaim(tenantId.toString(), idempotencyKey, requestHash);
        if (claimed == 1) {
            try {
                T result = action.get();
                int completed = idempotencyMapper.complete(
                        tenantId.toString(), idempotencyKey, requestHash, serializeResult(result));
                if (completed != 1) {
                    throw new IdempotencyStateException("幂等完成标记受影响行数异常: " + completed, null);
                }
                return result;
            } catch (BusinessException e) {
                idempotencyMapper.deleteRunningIfMatch(tenantId.toString(), idempotencyKey, requestHash);
                throw e;
            } catch (RuntimeException e) {
                idempotencyMapper.deleteRunningIfMatch(tenantId.toString(), idempotencyKey, requestHash);
                throw e;
            }
        }

        // 2. claim=0：读取现有记录
        return handleExistingRecord(tenantId, idempotencyKey, requestHash, action, 0);
    }

    private <T> T handleExistingRecord(UUID tenantId, String key, String requestHash,
                                        java.util.function.Supplier<T> action, int retryCount) {
        List<Map<String, Object>> existingList =
                idempotencyMapper.findListByKey(tenantId.toString(), key);

        if (existingList.isEmpty()) {
            if (retryCount >= MAX_CLAIM_RETRIES) {
                throw new IdempotencyStateException("幂等记录并发状态异常，已达最大重试次数", null);
            }
            int reClaimed = idempotencyMapper.atomicClaim(tenantId.toString(), key, requestHash);
            if (reClaimed == 1) {
                try {
                    T result = action.get();
                    int completed = idempotencyMapper.complete(
                            tenantId.toString(), key, requestHash, serializeResult(result));
                    if (completed != 1) {
                        throw new IdempotencyStateException("幂等完成标记受影响行数异常: " + completed, null);
                    }
                    return result;
                } catch (BusinessException e) {
                    idempotencyMapper.deleteRunningIfMatch(tenantId.toString(), key, requestHash);
                    throw e;
                } catch (RuntimeException e) {
                    idempotencyMapper.deleteRunningIfMatch(tenantId.toString(), key, requestHash);
                    throw e;
                }
            }
            return handleExistingRecord(tenantId, key, requestHash, action, retryCount + 1);
        }

        Map<String, Object> record = existingList.get(0);
        String storedStatus = (String) record.get("status");
        String storedRequestHash = (String) record.get("request_hash");

        if ("RUNNING".equals(storedStatus)) {
            throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求处理中");
        }
        if (!requestHash.equals(storedRequestHash)) {
            throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "幂等键冲突");
        }
        log.debug("幂等重放: tenantId={}, key={}", tenantId, key);
        return deserializeResult(record.get("response"));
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
            throw new IdempotencyStateException("幂等响应快照为空，无法重放", null);
        }
        try {
            return (T) objectMapper.readValue(responseJson.toString(), Map.class);
        } catch (Exception ex) {
            throw new IdempotencyStateException("幂等响应反序列化失败", ex);
        }
    }

    private String serializeResult(Object result) {
        if (result == null) {
            throw new IllegalStateException("幂等响应快照不能为 null");
        }
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception ex) {
            throw new IllegalStateException("幂等响应序列化失败", ex);
        }
    }
}
