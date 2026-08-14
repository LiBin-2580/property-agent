package com.propertyagent.server.identity.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.identity.domain.InternalAccount;
import org.apache.ibatis.annotations.Mapper;

/**
 * internal_account 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>SQL 显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface InternalAccountMapper extends BaseMapper<InternalAccount> {
}