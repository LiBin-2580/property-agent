package com.propertyagent.server.identity.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.identity.domain.OwnerAccount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * owner_account 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>SQL 显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * brief 查询 JOIN owner_contact 取展示名（identity 只读引用联系人资料表，
 * 仅用于响应组装，不写该表；P003-M2-2 假设 2：ownerName/contactName 由 identity 公开服务提供）。</p>
 */
@Mapper
public interface OwnerAccountMapper extends BaseMapper<OwnerAccount> {

    /** 23.b 资格检查：显式双域 + ACTIVE，并持有 FOR SHARE 锁到外层事务结束。 */
    @Select("SELECT id FROM owner_account WHERE tenant_id = #{tenantId} "
            + "AND community_id = #{communityId} AND id = #{ownerAccountId} "
            + "AND status = 'ACTIVE' FOR SHARE")
    UUID lockActiveForStaffConversation(@Param("tenantId") UUID tenantId,
                                        @Param("communityId") UUID communityId,
                                        @Param("ownerAccountId") UUID ownerAccountId);

    /** 本周创建账号聚合；租户/社区条件与 RLS 双重限定。 */
    @Select("SELECT COUNT(*) FROM owner_account WHERE tenant_id = #{tenantId} "
            + "AND community_id = #{communityId} AND created_at >= #{fromInclusive} "
            + "AND created_at < #{toExclusive}")
    long countCreated(@Param("tenantId") UUID tenantId,
                      @Param("communityId") UUID communityId,
                      @Param("fromInclusive") Instant fromInclusive,
                      @Param("toExclusive") Instant toExclusive);

    /** 批量返回账号摘要（含联系人姓名，供绑定响应与账号列表组装）。 */
    @Select("""
            <script>
            SELECT oa.id          AS account_id,
                   oa.contact_id  AS contact_id,
                   oc.name        AS contact_name,
                   oa.phone       AS phone,
                   oa.status      AS status
            FROM owner_account oa
            LEFT JOIN owner_contact oc ON oc.id = oa.contact_id
            WHERE oa.tenant_id = #{tenantId} AND oa.id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            ORDER BY oa.phone
            </script>
            """)
    List<Map<String, Object>> selectBriefs(@Param("tenantId") Object tenantId,
                                           @Param("ids") Collection<UUID> ids);

    /** 联系人姓名校验查询（创建账号校验 contactId 存在且同 Tenant，假设 7；identity 只读引用）。 */
    @Select("SELECT name FROM owner_contact WHERE id = #{contactId} AND tenant_id = #{tenantId} LIMIT 1")
    String selectContactName(@Param("tenantId") Object tenantId,
                             @Param("contactId") UUID contactId);

    /** 按联系人姓名关键词模糊匹配返回账号 ID（customerservice 对话关键词姓名段，P004-M3-2 假设 1；keyword 已转义）。 */
    @Select("""
            SELECT DISTINCT oa.id
            FROM owner_account oa
            JOIN owner_contact oc ON oc.id = oa.contact_id
            WHERE oa.tenant_id = #{tenantId} AND oc.name LIKE '%' || #{keyword} || '%' ESCAPE '\\'
            """)
    List<UUID> selectAccountIdsByContactNameKeyword(@Param("tenantId") Object tenantId,
                                                    @Param("keyword") String keyword);

    @Select("SELECT DISTINCT oa.id FROM owner_account oa LEFT JOIN owner_contact oc ON oc.id=oa.contact_id "
            + "WHERE oa.tenant_id=#{tenantId} AND (oa.phone ILIKE '%' || #{keyword} || '%' "
            + "OR oc.name ILIKE '%' || #{keyword} || '%')")
    List<UUID> selectAccountIdsByKeyword(@Param("tenantId") Object tenantId,
                                         @Param("keyword") String keyword);
}
