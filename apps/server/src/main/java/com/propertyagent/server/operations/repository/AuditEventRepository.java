package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.AuditEvent;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 审计事件仓库（只追加，无 update/delete 入口）。
 */
public interface AuditEventRepository {

    /** 追加审计事件。 */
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
