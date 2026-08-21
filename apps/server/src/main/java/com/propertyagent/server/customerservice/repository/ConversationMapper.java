package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.customerservice.domain.Conversation;
import org.apache.ibatis.annotations.Mapper;

/**
 * conversation 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律经 ConversationRepository，SQL 显式携带租户条件
 * （编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface ConversationMapper extends BaseMapper<Conversation> {
}