package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.AuditExceptionCase;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AuditExceptionCaseRepository {

    /** 唯一源事件冲突时返回 0（未插入），由调用方读取既有 Case。 */
    int insertIfAbsent(AuditExceptionCase row);

    Optional<AuditExceptionCase> findById(UUID tenantId, UUID communityId, UUID caseId);

    Optional<AuditExceptionCase> findBySourceEvent(UUID tenantId, UUID communityId, UUID sourceAuditEventId);

    List<AuditExceptionCase> page(UUID tenantId, UUID communityId, List<String> statuses,
                                  UUID assigneeActorId, boolean unassigned, boolean excludeSecurity,
                                  long offset, int limit);

    long count(UUID tenantId, UUID communityId, List<String> statuses,
               UUID assigneeActorId, boolean unassigned, boolean excludeSecurity);

    /** 乐观锁更新；返回 0 表示版本已被并发修改。 */
    int update(AuditExceptionCase row, long expectedVersion);
}
