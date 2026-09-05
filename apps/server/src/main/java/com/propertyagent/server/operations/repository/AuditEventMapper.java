package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Mapper
public interface AuditEventMapper extends BaseMapper<AuditEvent> {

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
            ON CONFLICT (id) DO NOTHING
            """)
    int insertOnConflictDoNothing(@Param("e") AuditEvent event);

    @Select("<script>"
            + "SELECT * FROM audit_event WHERE tenant_id = #{tenantId}"
            + "<if test='domainPredicates != null and domainPredicates.size > 0'> AND ("
            + "<foreach item='dp' index='i' collection='domainPredicates' separator=' OR '>"
            + "(business_domain = #{dp.businessDomain}"
            + "<if test='dp.actorId != null'> AND actor_id = #{dp.actorId}</if>"
            + "<if test='dp.actorIdOrSubjectActorId'> AND (actor_id = #{dp.subjectActorId} OR subject_actor_id = #{dp.subjectActorId})</if>"
            + ")"
            + "</foreach>)</if>"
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
            + "<if test='domainPredicates != null and domainPredicates.size > 0'> AND ("
            + "<foreach item='dp' index='i' collection='domainPredicates' separator=' OR '>"
            + "(business_domain = #{dp.businessDomain}"
            + "<if test='dp.actorId != null'> AND actor_id = #{dp.actorId}</if>"
            + "<if test='dp.actorIdOrSubjectActorId'> AND (actor_id = #{dp.subjectActorId} OR subject_actor_id = #{dp.subjectActorId})</if>"
            + ")"
            + "</foreach>)</if>"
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
