package com.propertyagent.server.agentbridge.application;

import com.propertyagent.server.agentbridge.repository.AgentIdempotencyMapper;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 写工具幂等三态（复用共享表 idempotency_record，独立 Mapper 显式 bean 名防 P004 发现 20）。
 *
 * <p>三态语义（System Design §9.1）：
 * <ul>
 *   <li>同键同载荷 → 200 重放 + Idempotency-Replayed header</li>
 *   <li>同键异载荷 → 409 IDEMPOTENCY_CONFLICT</li>
 *   <li>处理中 → 409 TASK_IN_PROGRESS</li>
 * </ul>
 *
 * <p>幂等键由 Runtime tool_client 生成（`agent-tool:` 前缀 + agentRunId + toolName + payload 哈希）。</p>
 */
@Component
public class IdempotentCommand {

    private static final String OPERATION = "agent-tool";

    private final AgentIdempotencyMapper idempotencyMapper;

    public IdempotentCommand(AgentIdempotencyMapper idempotencyMapper) {
        this.idempotencyMapper = idempotencyMapper;
    }

    /**
     * 执行幂等命令。
     *
     * @param idempotencyKey 幂等键（Idempotency-Key header）
     * @param requestHash    请求哈希（SHA-256(agentRunId|toolName|payload)）
     * @param action         实际执行逻辑
     * @return 执行结果
     */
    public <T> T execute(String idempotencyKey, String requestHash, java.util.function.Supplier<T> action) {
        // 查询已有记录
        Optional<Map<String, Object>> existing = idempotencyMapper.findByKey(idempotencyKey);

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

            // 同键同载荷 → 重放
            return deserializeResult(record);
        }

        // 尝试插入 RUNNING 状态
        boolean inserted = idempotencyMapper.tryInsertRunning(idempotencyKey, OPERATION, requestHash) > 0;
        if (!inserted) {
            // 并发插入失败，重试查询
            return execute(idempotencyKey, requestHash, action);
        }

        try {
            // 执行实际逻辑
            T result = action.get();

            // 标记完成
            idempotencyMapper.complete(idempotencyKey, serializeResult(result));

            return result;
        } catch (Exception e) {
            // 标记失败（删除记录，允许重试）
            idempotencyMapper.deleteByIdempotencyKey(idempotencyKey);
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
    private <T> T deserializeResult(Map<String, Object> record) {
        // 简单实现：返回 response 字段
        return (T) record.get("response");
    }

    private String serializeResult(Object result) {
        return result == null ? null : result.toString();
    }
}
