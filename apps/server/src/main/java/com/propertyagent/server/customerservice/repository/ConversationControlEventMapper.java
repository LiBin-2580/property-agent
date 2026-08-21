package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.customerservice.domain.ConversationControlEvent;
import org.apache.ibatis.annotations.Mapper;

/**
 * conversation_control_event 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>只追加（STATE-CS-001 控制状态审计，System Design §8.3）；
 * M3-2 无写入路径，写入在 P004-M3-3（takeover/release）。</p>
 */
@Mapper
public interface ConversationControlEventMapper extends BaseMapper<ConversationControlEvent> {
}