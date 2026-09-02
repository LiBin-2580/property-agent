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
import java.util.Optional;
import java.util.UUID;

/**
 * AgentControl pause 幂等服务（类型安全，复用 idempotency_record）。
 *
 * <p>存储 key：agent-control:pause:&lt;SHA-256(raw Idempotency-Key)&gt;
 * requestHash 覆盖 canonical scopeType+scopeId+reason。
 * 响应使用 ObjectMapper 反序列化为 AgentControlResponse（不使用 Map）。</p>
 */
@Component
public class AgentControlPauseIdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(AgentControlPauseIdempotencyService.class);
    private static final String NAMESPACE = "agent-control:pause:";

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

        // 查询已有记录（使用 List 避免 MyBatis Optional 映射问题）
        List<Map<String, Object>> existingList =
                idempotencyMapper.findListByKey(tenantId.toString(), storageKey);

        if (!existingList.isEmpty()) {
            Map<String, Object> record = existingList.get(0);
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

            // 同键同载荷 → 类型安全重放
            log.debug("幂等重放: tenantId={}, key={}", tenantId, storageKey);
            return deserializeResponse(record.get("response"));
        }

        // 尝试插入 RUNNING 状态
        int inserted = idempotencyMapper.tryInsertRunning(tenantId.toString(), storageKey, requestHash);
        if (inserted == 0) {
            // 并发插入失败，重试查询
            return execute(tenantId, rawIdempotencyKey, requestHash, action);
        }

        try {
            AgentControlManagementService.AgentControlResponse result = action.get();
            // 标记完成，保存响应快照
            idempotencyMapper.complete(tenantId.toString(), storageKey, serializeResponse(result));
            return result;
        } catch (BusinessException e) {
            // 业务异常：清理 RUNNING 记录允许重试（与 IdempotentCommand 语义一致但更精确）
            cleanRunningIfMatch(tenantId, storageKey, requestHash);
            throw e;
        } catch (RuntimeException e) {
            cleanRunningIfMatch(tenantId, storageKey, requestHash);
            throw e;
        }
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

    private void cleanRunningIfMatch(UUID tenantId, String storageKey, String requestHash) {
        try {
            List<Map<String, Object>> records = idempotencyMapper.findListByKey(tenantId.toString(), storageKey);
            if (!records.isEmpty()) {
                Map<String, Object> rec = records.get(0);
                if ("RUNNING".equals(rec.get("status"))
                        && requestHash.equals(rec.get("request_hash"))) {
                    idempotencyMapper.complete(tenantId.toString(), storageKey, null);
                }
            }
        } catch (Exception ex) {
            log.warn("清理 RUNNING 幂等记录失败 tenantId={}", tenantId, ex);
        }
    }

    private AgentControlManagementService.AgentControlResponse deserializeResponse(Object responseJson) {
        if (responseJson == null) {
            return null;
        }
        try {
            return objectMapper.readValue(responseJson.toString(),
                    AgentControlManagementService.AgentControlResponse.class);
        } catch (Exception ex) {
            log.warn("幂等响应反序列化失败", ex);
            return null;
        }
    }

    private String serializeResponse(AgentControlManagementService.AgentControlResponse response) {
        if (response == null) return null;
        try {
            return objectMapper.writeValueAsString(response);
        } catch (Exception ex) {
            log.warn("幂等响应序列化失败", ex);
            return response.toString();
        }
    }
}
