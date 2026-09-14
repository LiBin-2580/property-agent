package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.operations.domain.WorkItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import java.time.Instant;
import java.util.UUID;

/**
 * WorkItem Mapper（MyBatis-Plus，编码约定 §2.6）。
 */
@Mapper
public interface WorkItemMapper extends BaseMapper<WorkItem> {
    @Insert("INSERT INTO work_item(id,tenant_id,community_id,type,status,object_id,summary,assigned_to_id,business_key,business_domain,version,created_at,updated_at) VALUES(#{id},#{tenantId},#{communityId},#{type},#{status},#{objectId},#{summary},#{assignedToId},#{businessKey},#{businessDomain},0,#{createdAt},#{updatedAt}) ON CONFLICT (tenant_id,business_key) WHERE business_key IS NOT NULL DO NOTHING")
    int insertIfAbsent(@Param("id") UUID id, @Param("tenantId") UUID tenantId, @Param("communityId") UUID communityId,
                       @Param("type") String type, @Param("status") String status, @Param("objectId") UUID objectId,
                       @Param("summary") String summary, @Param("assignedToId") UUID assignedToId, @Param("businessKey") String businessKey,
                       @Param("businessDomain") String businessDomain,
                       @Param("createdAt") Instant createdAt, @Param("updatedAt") Instant updatedAt);

    @Update("UPDATE work_item SET status='DONE', updated_at=#{updatedAt}, version=version+1 "
            + "WHERE tenant_id=#{tenantId} AND id=#{id} AND status IN ('PENDING','IN_PROGRESS')")
    int completeIfActive(@Param("tenantId") UUID tenantId, @Param("id") UUID id,
                         @Param("updatedAt") Instant updatedAt);
}
