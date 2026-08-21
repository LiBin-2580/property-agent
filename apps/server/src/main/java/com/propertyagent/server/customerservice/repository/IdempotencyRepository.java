package com.propertyagent.server.customerservice.repository;

import com.propertyagent.server.customerservice.domain.IdempotencyRecord;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * 幂等记录仓库接口（System Design §9.1，复用共享表 idempotency_record）。
 *
 * <p>语义与 M2-3 完全同构（P004-M3-2 spec 假设 4）：复合主键 (tenant_id, key)。</p>
 */
public interface IdempotencyRepository {

    Optional<IdempotencyRecord> findByKey(UUID tenantId, String key);

    /** 插入 RUNNING 记录；同 Key 已存在（含过期未清理）返回 false（并发抢占）。 */
    boolean tryInsertRunning(UUID tenantId, String key, String requestHash,
                             Instant now, Instant expiresAt);

    /** 完成：写入响应快照并置 COMPLETED（仅当仍为 RUNNING）。 */
    int complete(UUID tenantId, String key, String responseJson, Instant now);

    /** 删除过期记录（惰性清理，24 小时窗口内重放仍可命中）。 */
    int deleteExpired(Instant now);
}