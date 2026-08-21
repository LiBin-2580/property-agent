package com.propertyagent.server.agentbridge.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.agentbridge.domain.AgentRun;
import org.apache.ibatis.annotations.Mapper;

/**
 * agent_run 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律经 AgentRunRepository，SQL 显式携带租户条件
 * （编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface AgentRunMapper extends BaseMapper<AgentRun> {
}
