package com.propertyagent.server.customerservice.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.customerservice.domain.Message;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * message 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>只提供插入与只读查询（消息不可变，FR-CS-009：无更新/删除方法）；
 * JSONB 列在自定义 SQL 中以 ::text 显式转换（自动映射不应用字段
 * typeHandler，P004-M3-2 spec 注记）。</p>
 */
@Mapper
public interface MessageMapper extends BaseMapper<Message> {

    /**
     * 批量取每条对话的最后一条消息（列表预览组装，假设 2）。
     * DISTINCT ON 为 PostgreSQL 特性（System Design §7.1 已锁定 PG 18.x）。
     */
    @Select("""
            <script>
            SELECT DISTINCT ON (m.conversation_id)
                   m.id, m.tenant_id, m.community_id, m.conversation_id,
                   m.sender_type, m.sender_id, m.sender_name, m.channel, m.content,
                   m.attachment_ids::text AS attachment_ids,
                   m.related_object_ids::text AS related_object_ids,
                   m.created_at
            FROM message m
            WHERE m.tenant_id = #{tenantId} AND m.conversation_id IN
            <foreach collection="conversationIds" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            ORDER BY m.conversation_id, m.created_at DESC
            </script>
            """)
    List<Message> selectLastByConversationIds(@Param("tenantId") Object tenantId,
                                              @Param("conversationIds") Collection<UUID> conversationIds);

    @Select("""
            SELECT id, tenant_id, community_id, conversation_id, sender_type,
                   LEFT(content, 500) AS content, created_at
            FROM message
            WHERE tenant_id = #{tenantId}
              AND conversation_id = #{conversationId}
              AND (#{excludedMessageId}::uuid IS NULL OR id != #{excludedMessageId})
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<Message> selectRecentByConversation(@Param("tenantId") UUID tenantId,
                                             @Param("conversationId") UUID conversationId,
                                             @Param("excludedMessageId") UUID excludedMessageId,
                                             @Param("limit") int limit);
}
