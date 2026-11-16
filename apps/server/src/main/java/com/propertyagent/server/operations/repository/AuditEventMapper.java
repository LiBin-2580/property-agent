package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.operations.domain.AuditEvent;
import com.propertyagent.server.operations.repository.AuditEventRepository.DashboardActivityRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Mapper
public interface AuditEventMapper extends BaseMapper<AuditEvent> {

    String DOMAIN_PREDICATES = "<if test='domainPredicates != null and domainPredicates.size > 0'> AND ("
            + "<foreach item='dp' collection='domainPredicates' separator=' OR '>"
            + "(business_domain = #{dp.businessDomain}"
            + "<if test='dp.actorId != null'> AND actor_id = #{dp.actorId}</if>"
            + "<if test='dp.actorIdOrSubjectActorId'> AND (actor_id = #{dp.subjectActorId} OR subject_actor_id = #{dp.subjectActorId})</if>"
            + ")"
            + "</foreach>)</if>";

    @Select("""
            <script>
            SELECT action, occurred_at FROM audit_event
            WHERE tenant_id = #{tenantId} AND community_id = #{communityId}
              AND occurred_at &gt;= #{from} AND occurred_at &lt;= #{asOf}
              AND result = 'SUCCESS'
              AND action IN (
                'STAFF_CONVERSATION_CREATED', 'CONVERSATION_WORK_ORDER_CREATED',
                'BATCH_WORK_ORDER_ASSIGNED', 'CHARGE_STANDARDS_IMPORTED', 'CHARGE_STANDARD_ADJUSTED',
                'COLLECTION_TASK_CREATED', 'COLLECTION_REMINDER_BATCH_COMPLETED',
                'AGENT_CONTROL_PAUSED', 'AGENT_CONTROL_RESUMED'
              )
            """ + DOMAIN_PREDICATES + """
            ORDER BY occurred_at DESC, id DESC
            LIMIT 12
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "action", javaType = String.class),
            @Arg(column = "occurred_at", javaType = Instant.class)
    })
    List<DashboardActivityRow> selectDashboardActivity(
            @Param("tenantId") UUID tenantId,
            @Param("communityId") UUID communityId,
            @Param("domainPredicates") List<AuditEventRepository.DomainPredicate> domainPredicates,
            @Param("from") Instant from,
            @Param("asOf") Instant asOf);

    @Select("<script>"
            + "SELECT id, occurred_at, business_domain, actor_type, action, risk_level, "
            + "object_type, object_id, from_state, to_state, result, correlation_id "
            + "FROM audit_event WHERE tenant_id = #{tenantId}"
            + " AND community_id = #{communityId}"
            + " AND occurred_at &gt;= #{from} AND occurred_at &lt; #{to}"
            + "<if test='businessDomain != null'> AND business_domain = #{businessDomain}</if>"
            + "<if test='objectType != null'> AND object_type = #{objectType}</if>"
            + "<if test='objectId != null'> AND object_id = #{objectId}</if>"
            + "<if test='actorType != null'> AND actor_type = #{actorType}</if>"
            + "<if test='actorId != null'> AND actor_id = #{actorId}</if>"
            + "<if test='action != null'> AND action = #{action}</if>"
            + "<if test='riskLevel != null'> AND risk_level = #{riskLevel}</if>"
            + "<if test='result != null'> AND result = #{result}</if>"
            + "<if test='correlationId != null'> AND correlation_id = #{correlationId}</if>"
            + " ORDER BY occurred_at ASC, id ASC LIMIT 10001"
            + "</script>")
    List<AuditEvent> selectExportRows(
            @Param("tenantId") UUID tenantId,
            @Param("communityId") UUID communityId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("businessDomain") String businessDomain,
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId,
            @Param("actorType") String actorType,
            @Param("actorId") UUID actorId,
            @Param("action") String action,
            @Param("riskLevel") String riskLevel,
            @Param("result") String result,
            @Param("correlationId") String correlationId);

    @Insert("""
            INSERT INTO audit_event (
                id, tenant_id, community_id, business_domain, occurred_at,
                actor_type, actor_id, actor_name, subject_actor_id,
                action, risk_level, object_type, object_id,
                from_state, to_state, result, reason,
                correlation_id, context, event_hash, created_at
            ) VALUES (
                #{e.id}, #{e.tenantId}, #{e.communityId}, #{e.businessDomain}, #{e.occurredAt},
                #{e.actorType}, #{e.actorId}, #{e.actorName}, #{e.subjectActorId},
                #{e.action}, #{e.riskLevel}, #{e.objectType}, #{e.objectId},
                #{e.fromState}, #{e.toState}, #{e.result}, #{e.reason},
                #{e.correlationId}, #{e.context}::jsonb, #{e.eventHash}, #{e.createdAt}
            )
            ON CONFLICT DO NOTHING
            """)
    int insertOnConflictDoNothing(@Param("e") AuditEvent event);

    @Select("""
            SELECT (date_trunc('month', occurred_at AT TIME ZONE 'Asia/Shanghai'))::date AS month,
                   COUNT(*) AS event_count
            FROM audit_event
            WHERE tenant_id = #{tenantId}
              AND community_id = #{communityId}
              AND occurred_at >= #{from}
              AND occurred_at < #{to}
            GROUP BY 1
            ORDER BY 1
            """)
    @Results(id = "auditEventMonthlyCountRow", value = {
            @Result(column = "month", property = "month"),
            @Result(column = "event_count", property = "eventCount")
    })
    List<AuditEventMonthlyCountRow> countMonthlyEvents(
            @Param("tenantId") UUID tenantId,
            @Param("communityId") UUID communityId,
            @Param("from") Instant from,
            @Param("to") Instant to);

    @Select("""
            WITH login_failures AS (
                SELECT actor_id, occurred_at
                FROM audit_event
                WHERE tenant_id = #{tenantId}
                  AND community_id = #{communityId}
                  AND occurred_at >= #{from}
                  AND occurred_at < #{to}
                  AND actor_type = 'STAFF'
                  AND business_domain = 'SECURITY'
                  AND action = 'LOGIN_FAILED'
                  AND result = 'FAILURE'
                  AND object_type = 'internal_account'
                  AND actor_id IS NOT NULL
                  AND actor_id = object_id
            ), account_windows AS (
                SELECT actor_id,
                       occurred_at,
                       LEAD(occurred_at, 4) OVER (
                           PARTITION BY actor_id ORDER BY occurred_at
                       ) AS fifth_occurred_at
                FROM login_failures
            )
            SELECT COUNT(DISTINCT actor_id)
            FROM account_windows
            WHERE fifth_occurred_at IS NOT NULL
              AND fifth_occurred_at <= occurred_at + INTERVAL '10 minutes'
            """)
    long countSuspectedAnomalyAccounts(
            @Param("tenantId") UUID tenantId,
            @Param("communityId") UUID communityId,
            @Param("from") Instant from,
            @Param("to") Instant to);

    @Select("<script>"
            + "SELECT * FROM audit_event WHERE tenant_id = #{tenantId}"
            + DOMAIN_PREDICATES
            + "<if test='globalActorId != null'> AND actor_id = #{globalActorId}</if>"
            + "<if test='actorType != null'> AND actor_type = #{actorType}</if>"
            + "<if test='action != null'> AND action = #{action}</if>"
            + "<if test='objectType != null'> AND object_type = #{objectType}</if>"
            + "<if test='objectId != null'> AND object_id = #{objectId}</if>"
            + "<if test='result != null'> AND result = #{result}</if>"
            + "<if test='riskLevel != null'> AND risk_level = #{riskLevel}</if>"
            + "<if test='correlationId != null'> AND correlation_id = #{correlationId}</if>"
            + "<if test='from != null'> AND occurred_at &gt;= #{from}</if>"
            + "<if test='to != null'> AND occurred_at &lt;= #{to}</if>"
            + " ORDER BY occurred_at DESC, id DESC"
            + " LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<AuditEvent> selectByDomainPredicates(
            @Param("tenantId") UUID tenantId,
            @Param("domainPredicates") List<AuditEventRepository.DomainPredicate> domainPredicates,
            @Param("actorType") String actorType,
            @Param("globalActorId") UUID globalActorId,
            @Param("action") String action,
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId,
            @Param("result") String result,
            @Param("riskLevel") String riskLevel,
            @Param("correlationId") String correlationId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("<script>"
            + "SELECT COUNT(*) FROM audit_event WHERE tenant_id = #{tenantId}"
            + DOMAIN_PREDICATES
            + "<if test='globalActorId != null'> AND actor_id = #{globalActorId}</if>"
            + "<if test='actorType != null'> AND actor_type = #{actorType}</if>"
            + "<if test='action != null'> AND action = #{action}</if>"
            + "<if test='objectType != null'> AND object_type = #{objectType}</if>"
            + "<if test='objectId != null'> AND object_id = #{objectId}</if>"
            + "<if test='result != null'> AND result = #{result}</if>"
            + "<if test='riskLevel != null'> AND risk_level = #{riskLevel}</if>"
            + "<if test='correlationId != null'> AND correlation_id = #{correlationId}</if>"
            + "<if test='from != null'> AND occurred_at &gt;= #{from}</if>"
            + "<if test='to != null'> AND occurred_at &lt;= #{to}</if>"
            + "</script>")
    long countByDomainPredicates(
            @Param("tenantId") UUID tenantId,
            @Param("domainPredicates") List<AuditEventRepository.DomainPredicate> domainPredicates,
            @Param("actorType") String actorType,
            @Param("globalActorId") UUID globalActorId,
            @Param("action") String action,
            @Param("objectType") String objectType,
            @Param("objectId") UUID objectId,
            @Param("result") String result,
            @Param("riskLevel") String riskLevel,
            @Param("correlationId") String correlationId,
            @Param("from") Instant from,
            @Param("to") Instant to);
}
