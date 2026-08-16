package com.propertyagent.server.property.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.property.domain.Community;
import org.apache.ibatis.annotations.Mapper;

/**
 * community 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>V3 种子表（V6 扩展 address 列），RLS 已 FORCE（V3）；
 * 查询显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface CommunityMapper extends BaseMapper<Community> {
}