package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.AuditEvent;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 审计事件仓库（只追加，无 update/delete 入口）。
 *
 * <p>M8-1 Review follow-up：append 使用 INSERT ... ON CONFLICT (id) DO NOTHING
 * 保证幂等重放只保留一条。</p>
 */
public interface AuditEventRepository {

    /**
     * 追加审计事件（幂等：相同 id 重放只保留一条）。
     */
    void append(AuditEvent event);

    /** 按 ID 查询。 */
    Optional<AuditEvent> findById(UUID tenantId, UUID id);

    /** 按条件分页查询。 */
    List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                          String actorId, String action, String objectType, UUID objectId,
                          String result, String riskLevel, String correlationId,
                          long offset, int limit);

    /** 按条件计数。 */
    long count(UUID tenantId, String businessDomain, String actorType,
               String actorId, String action, String objectType, UUID objectId,
               String result, String riskLevel, String correlationId);
}
