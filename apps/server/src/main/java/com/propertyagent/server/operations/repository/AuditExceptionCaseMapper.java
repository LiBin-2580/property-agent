package com.propertyagent.server.operations.repository;

import com.propertyagent.server.operations.domain.AuditExceptionCase;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.UUID;

@Mapper
public interface AuditExceptionCaseMapper {

    /** 唯一源事件由数据库裁决并发创建；冲突返回 0 行。 */
    @Insert("INSERT INTO audit_exception_case (id, tenant_id, community_id, source_audit_event_id, status, "
            + "assignee_actor_id, resolution, reason, created_by_actor_id, closed_by_actor_id, closed_at, "
            + "created_at, updated_at, version) VALUES (#{c.id}, #{c.tenantId}, #{c.communityId}, "
            + "#{c.sourceAuditEventId}, #{c.status}, #{c.assigneeActorId}, #{c.resolution}, #{c.reason}, "
            + "#{c.createdByActorId}, #{c.closedByActorId}, #{c.closedAt}, #{c.createdAt}, #{c.updatedAt}, "
            + "#{c.version}) ON CONFLICT (tenant_id, community_id, source_audit_event_id) DO NOTHING")
    int insertIfAbsent(@Param("c") AuditExceptionCase row);

    @Select("SELECT c.id, c.tenant_id, c.community_id, c.source_audit_event_id, c.status, c.assignee_actor_id, "
            + "c.resolution, c.reason, c.created_by_actor_id, c.closed_by_actor_id, c.closed_at, "
            + "c.created_at, c.updated_at, c.version, e.occurred_at AS source_occurred_at, "
            + "e.business_domain AS source_business_domain, e.action AS source_action, e.result AS source_result "
            + "FROM audit_exception_case c JOIN audit_event e ON e.tenant_id = c.tenant_id "
            + "AND e.community_id = c.community_id AND e.id = c.source_audit_event_id "
            + "WHERE c.tenant_id = #{tenantId} AND c.community_id = #{communityId} AND c.id = #{caseId} LIMIT 1")
    AuditExceptionCase selectById(@Param("tenantId") UUID tenantId,
                                  @Param("communityId") UUID communityId,
                                  @Param("caseId") UUID caseId);

    @Select("SELECT c.id, c.tenant_id, c.community_id, c.source_audit_event_id, c.status, c.assignee_actor_id, "
            + "c.resolution, c.reason, c.created_by_actor_id, c.closed_by_actor_id, c.closed_at, "
            + "c.created_at, c.updated_at, c.version, e.occurred_at AS source_occurred_at, "
            + "e.business_domain AS source_business_domain, e.action AS source_action, e.result AS source_result "
            + "FROM audit_exception_case c JOIN audit_event e ON e.tenant_id = c.tenant_id "
            + "AND e.community_id = c.community_id AND e.id = c.source_audit_event_id "
            + "WHERE c.tenant_id = #{tenantId} AND c.community_id = #{communityId} "
            + "AND c.source_audit_event_id = #{eventId} LIMIT 1")
    AuditExceptionCase selectBySourceEvent(@Param("tenantId") UUID tenantId,
                                           @Param("communityId") UUID communityId,
                                           @Param("eventId") UUID eventId);

    @Select("<script>"
            + "SELECT c.id, c.tenant_id, c.community_id, c.source_audit_event_id, c.status, c.assignee_actor_id, "
            + "c.resolution, c.reason, c.created_by_actor_id, c.closed_by_actor_id, c.closed_at, "
            + "c.created_at, c.updated_at, c.version, e.occurred_at AS source_occurred_at, "
            + "e.business_domain AS source_business_domain, e.action AS source_action, e.result AS source_result "
            + "FROM audit_exception_case c JOIN audit_event e ON e.tenant_id = c.tenant_id "
            + "AND e.community_id = c.community_id AND e.id = c.source_audit_event_id "
            + "WHERE c.tenant_id = #{tenantId} AND c.community_id = #{communityId}"
            + "<if test='statuses != null and statuses.size() > 0'> AND c.status IN "
            + "<foreach item='s' collection='statuses' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + "<if test='assigneeActorId != null'> AND c.assignee_actor_id = #{assigneeActorId}</if>"
            + "<if test='unassigned'> AND c.assignee_actor_id IS NULL</if>"
            + "<if test='excludeSecurity'> AND e.business_domain != 'SECURITY'</if>"
            + " ORDER BY c.updated_at DESC, c.id DESC LIMIT #{limit} OFFSET #{offset}"
            + "</script>")
    List<AuditExceptionCase> selectPage(@Param("tenantId") UUID tenantId,
                                        @Param("communityId") UUID communityId,
                                        @Param("statuses") List<String> statuses,
                                        @Param("assigneeActorId") UUID assigneeActorId,
                                        @Param("unassigned") boolean unassigned,
                                        @Param("excludeSecurity") boolean excludeSecurity,
                                        @Param("offset") long offset,
                                        @Param("limit") int limit);

    @Select("<script>"
            + "SELECT count(*) FROM audit_exception_case c "
            + "<if test='excludeSecurity'> JOIN audit_event e ON e.tenant_id = c.tenant_id "
            + "AND e.community_id = c.community_id AND e.id = c.source_audit_event_id</if> "
            + "WHERE c.tenant_id = #{tenantId} AND c.community_id = #{communityId}"
            + "<if test='statuses != null and statuses.size() > 0'> AND c.status IN "
            + "<foreach item='s' collection='statuses' open='(' separator=',' close=')'>#{s}</foreach></if>"
            + "<if test='assigneeActorId != null'> AND c.assignee_actor_id = #{assigneeActorId}</if>"
            + "<if test='unassigned'> AND c.assignee_actor_id IS NULL</if>"
            + "<if test='excludeSecurity'> AND e.business_domain != 'SECURITY'</if>"
            + "</script>")
    long countPage(@Param("tenantId") UUID tenantId,
                   @Param("communityId") UUID communityId,
                   @Param("statuses") List<String> statuses,
                   @Param("assigneeActorId") UUID assigneeActorId,
                   @Param("unassigned") boolean unassigned,
                   @Param("excludeSecurity") boolean excludeSecurity);

    /** 乐观锁更新；版本不匹配返回 0 行。 */
    @Update("UPDATE audit_exception_case SET status = #{c.status}, assignee_actor_id = #{c.assigneeActorId}, "
            + "resolution = #{c.resolution}, reason = #{c.reason}, closed_by_actor_id = #{c.closedByActorId}, "
            + "closed_at = #{c.closedAt}, updated_at = #{c.updatedAt}, version = version + 1 "
            + "WHERE tenant_id = #{c.tenantId} AND community_id = #{c.communityId} AND id = #{c.id} "
            + "AND version = #{expectedVersion}")
    int updateWithVersion(@Param("c") AuditExceptionCase row, @Param("expectedVersion") long expectedVersion);
}
