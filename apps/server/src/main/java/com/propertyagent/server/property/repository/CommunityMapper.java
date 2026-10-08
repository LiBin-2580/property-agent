package com.propertyagent.server.property.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.property.domain.Community;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.UUID;

/**
 * community 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>V3 种子表（V6 扩展 address 列），RLS 已 FORCE（V3）；
 * 查询显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface CommunityMapper extends BaseMapper<Community> {

    /**
     * 台账最近编辑时间（FR-ADM-013/AC-052）：三类台账记录 `updated_at` 的最大值。
     *
     * <p>单条 SQL 聚合 community/building/property_unit（台账编辑范围，联系人/绑定/账号不计入）；
     * 三表 FORCE RLS 由可信上下文过滤，SQL 显式携带 Tenant/Community 条件双保险；
     * 台账记录不可删除且 `updated_at` NOT NULL，community 记录存在时结果必非空。</p>
     */
    @Select("""
            SELECT MAX(ts) FROM (
                SELECT MAX(updated_at) AS ts FROM community
                    WHERE tenant_id = #{tenantId}
                UNION ALL
                SELECT MAX(updated_at) FROM building
                    WHERE tenant_id = #{tenantId} AND community_id = #{communityId}
                UNION ALL
                SELECT MAX(updated_at) FROM property_unit
                    WHERE tenant_id = #{tenantId} AND community_id = #{communityId}
            ) ledger
            """)
    Instant selectLastLedgerEdit(@Param("tenantId") UUID tenantId,
                                 @Param("communityId") UUID communityId);
}
