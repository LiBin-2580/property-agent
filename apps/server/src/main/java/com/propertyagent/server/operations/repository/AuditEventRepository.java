package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.AuditEvent;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 审计事件仓库（只追加，无 update/delete 入口）。
 *
 * <p>M8-1 Review follow-up：append 使用 INSERT ... ON CONFLICT (id) DO NOTHING
 * 保证幂等重放只保留一条。</p>
 */
public interface AuditEventRepository {

    /**
     * 追加审计事件。
     *
     * <p>Returns the inserted event, or empty if an event with the same id AND
     * event_hash already exists (exact idempotent replay). Throws if same id
     * but different event_hash (conflict).</p>
     */
    Optional<AuditEvent> append(AuditEvent event, UUID communityId);

    /** 按 ID 查询。 */
    Optional<AuditEvent> findById(UUID tenantId, UUID id);

    /** 按条件分页查询。稳定排序：occurred_at DESC, id DESC。 */
    List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                          String actorId, String action, String objectType, UUID objectId,
                          String result, String riskLevel, String correlationId,
                          long offset, int limit);

    /** 按条件计数（与 list 共用同一条件构造器）。 */
    long count(UUID tenantId, String businessDomain, String actorType,
               String actorId, String action, String objectType, UUID objectId,
               String result, String riskLevel, String correlationId);

    /** 按条件分页查询（含时间范围）。稳定排序：occurred_at DESC, id DESC。 */
    List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                          String actorId, String action, String objectType, UUID objectId,
                          String result, String riskLevel, String correlationId,
                          Instant from, Instant to,
                          long offset, int limit);

    /** 按条件计数（含时间范围，与 list 共用同一条件构造器）。 */
    long count(UUID tenantId, String businessDomain, String actorType,
               String actorId, String action, String objectType, UUID objectId,
               String result, String riskLevel, String correlationId,
               Instant from, Instant to);
    /** 按条件分页查询（含时间范围 + 业务域集合过滤）。稳定排序：occurred_at DESC, id DESC。 */
    List<AuditEvent> list(UUID tenantId, String businessDomain, Set<String> allowedDomains,
                          String actorType, String actorId, String action, String objectType, UUID objectId,
                          String result, String riskLevel, String correlationId,
                          Instant from, Instant to,
                          long offset, int limit);

    /** 按条件计数（含时间范围 + 业务域集合过滤，与 list 共用同一条件构造器）。 */
    long count(UUID tenantId, String businessDomain, Set<String> allowedDomains,
               String actorType, String actorId, String action, String objectType, UUID objectId,
               String result, String riskLevel, String correlationId,
               Instant from, Instant to);
}
