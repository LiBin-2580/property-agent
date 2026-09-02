package com.propertyagent.server.agentbridge.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.agentbridge.domain.AgentControl;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * AgentControl Mapper（MyBatis-Plus，编码约定 §2.6）。
 */
@Mapper
public interface AgentControlMapper extends BaseMapper<AgentControl> {

    /**
     * 原子插入 PAUSED 控制项（ON CONFLICT DO NOTHING）。
     * 用于 pause 的"无行"路径，避免裸 DataIntegrityViolationException。
     *
     * @return 1=插入成功，0=已存在（唯一约束冲突）
     */
    @Insert("""
            INSERT INTO agent_control (id, tenant_id, community_id, scope_type, scope_id,
                state, reason, operated_by, operated_at, version, created_at, updated_at)
            VALUES (#{e.id}, #{e.tenantId}, #{e.communityId}, #{e.scopeType}, #{e.scopeId},
                #{e.state}, #{e.reason}, #{e.operatedBy}, #{e.operatedAt}, #{e.version},
                #{e.createdAt}, #{e.updatedAt})
            ON CONFLICT (tenant_id, community_id, scope_type, scope_id) DO NOTHING
            """)
    int insertPausedOnConflictDoNothing(@Param("e") AgentControl agentControl);
}
