package com.propertyagent.server.importjob.repository;

import com.propertyagent.server.importjob.domain.IdempotencyRecord;

import java.util.Optional;
import java.util.UUID;

/**
 * 幂等记录仓库接口（System Design §9.1）。
 *
 * <p>写入走 INSERT ... ON CONFLICT（Mapper 原生 SQL）：并发首次请求
 * 只有一个能建立 RUNNING 记录，其余视为重复请求；复合主键 (tenant_id, key)。</p>
 */
public interface IdempotencyRepository {

    Optional<IdempotencyRecord> findByKey(UUID tenantId, String key);

    /** 插入 RUNNING 记录；同 Key 已存在（含过期未清理）返回 false。 */
    boolean tryInsertRunning(UUID tenantId, String key, String requestHash,
                             java.time.Instant now, java.time.Instant expiresAt);

    /** 完成：写入响应快照并置 COMPLETED（仅当仍为 RUNNING）。 */
    int complete(UUID tenantId, String key, String responseJson, java.time.Instant now);

    /** 删除过期记录（惰性清理，24 小时窗口内重放仍可命中）。 */
    int deleteExpired(java.time.Instant now);
}