package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.FailedTask;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * FailedTask Repository 接口（编码约定 §2.2/§2.6）。
 *
 * <p>selectList 纪律：确需单条时用 selectList 取首元素，防止 RLS 上下文缺失 0 行崩溃。
 * sourceId = 来源对象 ID（V24_2 由 task_id 重命名）。
 * 注册使用 INSERT ON CONFLICT（不 check-first）。
 * 版本条件更新防止无版本覆盖。</p>
 */
public interface FailedTaskRepository {

    Optional<FailedTask> findById(UUID tenantId, UUID communityId, UUID id);

    Optional<FailedTask> findBySourceId(UUID tenantId, UUID communityId,
                                        String sourceType, UUID sourceId);

    /**
     * 幂等注册（INSERT ON CONFLICT DO NOTHING + SELECT）。
     *
     * @return 已存在行的 ID 或新插入行的 ID
     */
    UUID registerIdempotent(FailedTask failedTask);

    List<FailedTask> list(UUID tenantId, UUID communityId,
                          String status, Boolean retryable,
                          Set<String> allowedDomains,
                          long offset, int limit);

    long count(UUID tenantId, UUID communityId,
               String status, Boolean retryable,
               Set<String> allowedDomains);

    /**
     * 版本条件状态更新（乐观锁）。
     *
     * @return 受影响行数（0 = 版本冲突或行不存在）
     */
    int updateStatusWithVersion(UUID tenantId, UUID communityId, UUID id,
                                long expectedVersion, String newStatus);

    /**
     * 版本条件接管更新（FAILED → TAKEN_OVER，原子设置 takeover 字段）。
     *
     * @return 受影响行数（0 = 版本冲突或行不存在）
     */
    int takeoverWithVersion(UUID tenantId, UUID communityId, UUID id,
                            long expectedVersion,
                            UUID takeoverBy, UUID takeoverWorkItemId);

    /**
     * 版本条件重试提交（FAILED/TAKEN_OVER → RETRY_SUBMITTED，原子设置 retryTaskId）。
     *
     * @return 受影响行数（0 = 版本冲突或状态不匹配）
     */
    int retryWithVersion(UUID tenantId, UUID communityId, UUID id,
                         long expectedVersion, UUID retryTaskId);

    /**
     * 结果回写：重试成功（RETRY_SUBMITTED → RECOVERED，条件：retryTaskId 匹配）。
     *
     * @return 受影响行数（0 = 不匹配或已回写）
     */
    int writeRecovered(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId);

    /**
     * 结果回写：重试失败（RETRY_SUBMITTED → FAILED，条件：retryTaskId 匹配）。
     * attempts + 1，更新错误摘要，达到 maxAttempts 时 retryable=false。
     *
     * @return 受影响行数（0 = 不匹配或已回写）
     */
    int writeFailed(UUID tenantId, UUID communityId, UUID failedTaskId, UUID retryTaskId,
                    String errorCode, String errorMessage, boolean retryableAfterFailure);

    /**
     * 按 retryTaskId 查找 RETRY_SUBMITTED 状态的失败任务。
     * 用于 Dispatcher 在重试任务到达终态时回写结果。
     */
    Optional<FailedTask> findByRetryTaskId(UUID retryTaskId);
}
