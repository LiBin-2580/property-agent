package com.propertyagent.server.property.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.property.domain.OwnerContactUnit;
import org.apache.ibatis.annotations.Mapper;

/**
 * owner_contact_unit 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>SQL 显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface OwnerContactUnitMapper extends BaseMapper<OwnerContactUnit> {
}