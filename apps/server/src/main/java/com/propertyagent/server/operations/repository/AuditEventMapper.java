package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.operations.domain.AuditEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AuditEventMapper extends BaseMapper<AuditEvent> {

    /**
     * PostgreSQL 原子插入：INSERT ... ON CONFLICT (id) DO NOTHING。
     * 返回受影响行数：1 = 新增成功，0 = 已存在（幂等重放）。
     */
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
}
