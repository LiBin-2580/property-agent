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
 * AgentControl pause 幂等服务（类型安全，复用 idempotency_record）。
 *
 * <p>存储 key：agent-control:pause:&lt;SHA-256(raw Idempotency-Key)&gt;
 * requestHash 覆盖 canonical scopeType+scopeId+reason。
 * 响应使用 ObjectMapper 反序列化为 AgentControlResponse（不使用 Map，不使用 toString）。</p>
 */
@Component
public class AgentControlPauseIdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(AgentControlPauseIdempotencyService.class);
    private static final String NAMESPACE = "agent-control:pause:";
    private static final int MAX_CLAIM_RETRIES = 3;

    private final AgentIdempotencyMapper idempotencyMapper;
    private final ObjectMapper objectMapper;

    public AgentControlPauseIdempotencyService(AgentIdempotencyMapper idempotencyMapper,
                                                ObjectMapper objectMapper) {
        this.idempotencyMapper = idempotencyMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 执行幂等 pause。
     *
     * @return 已有记录时返回重放结果；新记录时执行 action 并保存快照
     */
    public AgentControlManagementService.AgentControlResponse execute(
            UUID tenantId, String rawIdempotencyKey, String requestHash,
            java.util.function.Supplier<AgentControlManagementService.AgentControlResponse> action) {

        String storageKey = toStorageKey(rawIdempotencyKey);

        // 1. 先原子 claim
        int claimed = idempotencyMapper.atomicClaim(tenantId.toString(), storageKey, requestHash);
        if (claimed == 1) {
            try {
                AgentControlManagementService.AgentControlResponse result = action.get();
                String json = serializeResponse(result);
                int completed = idempotencyMapper.complete(tenantId.toString(), storageKey, requestHash, json);
                if (completed != 1) {
                    throw new IdempotencyStateException("幂等完成标记受影响行数异常", null);
                }
                return result;
            } catch (BusinessException e) {
                deleteRunningIfMatch(tenantId, storageKey, requestHash);
                throw e;
            } catch (RuntimeException e) {
                deleteRunningIfMatch(tenantId, storageKey, requestHash);
                throw e;
            }
        }

        // 2. claim=0：读取现有记录
        return handleExistingRecord(tenantId, storageKey, requestHash, action, 0);
    }

    private AgentControlManagementService.AgentControlResponse handleExistingRecord(
            UUID tenantId, String storageKey, String requestHash,
            java.util.function.Supplier<AgentControlManagementService.AgentControlResponse> action,
            int retryCount) {

        List<Map<String, Object>> existingList =
                idempotencyMapper.findListByKey(tenantId.toString(), storageKey);

        if (existingList.isEmpty()) {
            // 记录被并发删除，重试 claim（有限次数）
            if (retryCount >= MAX_CLAIM_RETRIES) {
                throw new BusinessException("IDEMPOTENCY_STATE_ERROR", HttpStatus.INTERNAL_SERVER_ERROR,
                        "幂等记录并发状态异常，已达最大重试次数");
            }
            int reClaimed = idempotencyMapper.atomicClaim(tenantId.toString(), storageKey, requestHash);
            if (reClaimed == 1) {
                try {
                    AgentControlManagementService.AgentControlResponse result = action.get();
                    String json = serializeResponse(result);
                    int completed = idempotencyMapper.complete(tenantId.toString(), storageKey, requestHash, json);
                    if (completed != 1) {
                        throw new IdempotencyStateException("幂等完成标记受影响行数异常", null);
                    }
                    return result;
                } catch (BusinessException e) {
                    deleteRunningIfMatch(tenantId, storageKey, requestHash);
                    throw e;
                } catch (RuntimeException e) {
                    deleteRunningIfMatch(tenantId, storageKey, requestHash);
                    throw e;
                }
            }
            return handleExistingRecord(tenantId, storageKey, requestHash, action, retryCount + 1);
        }

        Map<String, Object> record = existingList.get(0);
        String storedStatus = (String) record.get("status");
        String storedRequestHash = (String) record.get("request_hash");
        Object storedExpiresAt = record.get("expires_at");

        // 未过期 RUNNING → TASK_IN_PROGRESS
        if ("RUNNING".equals(storedStatus)) {
            throw new BusinessException("TASK_IN_PROGRESS", HttpStatus.CONFLICT, "请求处理中");
        }

        // 未过期 COMPLETED + 不同 hash → IDEMPOTENCY_CONFLICT
        if (!requestHash.equals(storedRequestHash)) {
            throw new BusinessException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "幂等键冲突");
        }

        // 未过期 COMPLETED + 同 hash → 类型安全重放
        log.debug("幂等重放: tenantId={}, key={}", tenantId, storageKey);
        return deserializeResponse(record.get("response"));
    }

    /**
     * 计算 requestHash（canonical scopeType+scopeId+reason）。
     */
    public static String generateRequestHash(String scopeType, UUID scopeId, String reason) {
        String raw = scopeType + "|" + scopeId + "|" + (reason != null ? reason : "");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private String toStorageKey(String rawKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String hash = HexFormat.of().formatHex(digest.digest(rawKey.getBytes(StandardCharsets.UTF_8)));
            return NAMESPACE + hash;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private void deleteRunningIfMatch(UUID tenantId, String storageKey, String requestHash) {
        try {
            idempotencyMapper.deleteRunningIfMatch(tenantId.toString(), storageKey, requestHash);
        } catch (Exception ex) {
            log.warn("清理 RUNNING 幂等记录失败 tenantId={}", tenantId, ex);
        }
    }

    private AgentControlManagementService.AgentControlResponse deserializeResponse(Object responseJson) {
        if (responseJson == null) {
            throw new IdempotencyStateException("幂等响应快照为空，无法重放", null);
        }
        try {
            return objectMapper.readValue(responseJson.toString(),
                    AgentControlManagementService.AgentControlResponse.class);
        } catch (Exception ex) {
            throw new IdempotencyStateException("幂等响应反序列化失败: " + ex.getMessage(), ex);
        }
    }

    private String serializeResponse(AgentControlManagementService.AgentControlResponse response) {
        if (response == null) {
            throw new IllegalStateException("幂等响应快照不能为 null");
        }
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception ex) {
            throw new IllegalStateException("幂等响应序列化失败: " + ex.getMessage(), ex);
        }
    }
}
