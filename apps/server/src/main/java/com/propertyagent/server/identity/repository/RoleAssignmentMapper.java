package com.propertyagent.server.identity.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.identity.domain.RoleAssignment;
import org.apache.ibatis.annotations.Mapper;

/**
 * role_assignment 数据访问（MyBatis-Plus，ADR-011）。
 */
@Mapper
public interface RoleAssignmentMapper extends BaseMapper<RoleAssignment> {
}