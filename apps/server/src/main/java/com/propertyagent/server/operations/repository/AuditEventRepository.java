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

    Optional<AuditEvent> append(AuditEvent event, UUID communityId);

    Optional<AuditEvent> findById(UUID tenantId, UUID id);

    List<AuditEventMonthlyCountRow> countMonthlyEvents(UUID tenantId, UUID communityId,
                                                       Instant from, Instant to);

    long countSuspectedAnomalyAccounts(UUID tenantId, UUID communityId, Instant from, Instant to);

    /** 单页工作台动态，只读取成功业务动作和发生时间。 */
    List<DashboardActivityRow> selectDashboardActivity(UUID tenantId, UUID communityId,
                                                       List<DomainPredicate> domainPredicates, Instant from, Instant asOf);

    record DashboardActivityRow(String type, Instant occurredAt) {}

    /** 单 SQL 稳定读取导出匹配集，最多返回 10,001 行作为超限哨兵。 */
    List<AuditEvent> selectExportRows(UUID tenantId, UUID communityId, Instant from, Instant to,
                                     String businessDomain, String objectType, UUID objectId,
                                     String actorType, UUID actorId, String action, String riskLevel,
                                     String result, String correlationId);

    List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                          String actorId, String action, String objectType, UUID objectId,
                          String result, String riskLevel, String correlationId,
                          long offset, int limit);

    long count(UUID tenantId, String businessDomain, String actorType,
               String actorId, String action, String objectType, UUID objectId,
               String result, String riskLevel, String correlationId);

    List<AuditEvent> list(UUID tenantId, String businessDomain, String actorType,
                          String actorId, String action, String objectType, UUID objectId,
                          String result, String riskLevel, String correlationId,
                          Instant from, Instant to,
                          long offset, int limit);

    long count(UUID tenantId, String businessDomain, String actorType,
               String actorId, String action, String objectType, UUID objectId,
               String result, String riskLevel, String correlationId,
               Instant from, Instant to);

    List<AuditEvent> list(UUID tenantId, String businessDomain, Set<String> allowedDomains,
                          String actorType, String actorId, String action, String objectType, UUID objectId,
                          String result, String riskLevel, String correlationId,
                          Instant from, Instant to,
                          long offset, int limit);

    long count(UUID tenantId, String businessDomain, Set<String> allowedDomains,
               String actorType, String actorId, String action, String objectType, UUID objectId,
               String result, String riskLevel, String correlationId,
               Instant from, Instant to);

    /**
     * 按域谓词列表分页查询（SQL-level OR，支持 ROLE-004 归属过滤 + SECURITY 并集）。
     *
     * <p>每个 {@link DomainPredicate} 代表一组 AND 条件，多个谓词之间 OR。
     * list 和 count 使用完全相同的谓词，保证 total 与分页一致。</p>
     *
     * @param globalActorId 用户请求的全局 actorId 过滤（独立于权限谓词中的操作人 UUID）
     */
    List<AuditEvent> listByDomainPredicates(UUID tenantId, List<DomainPredicate> domainPredicates,
                                            String actorType, UUID globalActorId,
                                            String action, String objectType,
                                            UUID objectId, String result, String riskLevel,
                                            String correlationId, Instant from, Instant to,
                                            long offset, int limit);

    long countByDomainPredicates(UUID tenantId, List<DomainPredicate> domainPredicates,
                                 String actorType, UUID globalActorId,
                                 String action, String objectType,
                                 UUID objectId, String result, String riskLevel,
                                 String correlationId, Instant from, Instant to);

    /**
     * 域谓词：businessDomain + 可选 actorId / subjectActorId / actorIdOrSubjectActorId 约束。
     * actorId 和 subjectActorId 使用 UUID 类型以匹配 PostgreSQL uuid 列。
     */
    record DomainPredicate(
            String businessDomain,
            UUID actorId,
            UUID subjectActorId,
            boolean actorIdOrSubjectActorId
    ) {
        /** 无额外约束的域（如 CUSTOMER_SERVICE、BILLING）。 */
        public static DomainPredicate of(String businessDomain) {
            return new DomainPredicate(businessDomain, null, null, false);
        }

        /** actorId=me 约束的域（如 SECURITY）。 */
        public static DomainPredicate withActor(String businessDomain, UUID actorId) {
            return new DomainPredicate(businessDomain, actorId, null, false);
        }

        /** (actorId=me OR subjectActorId=me) 约束的域（如 WORK_ORDER）。 */
        public static DomainPredicate withActorOrSubject(String businessDomain, UUID actorId) {
            return new DomainPredicate(businessDomain, null, actorId, true);
        }
    }
}
