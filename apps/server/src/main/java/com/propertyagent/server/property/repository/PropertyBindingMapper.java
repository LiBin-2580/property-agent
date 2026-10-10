package com.propertyagent.server.property.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.property.domain.PropertyOwnerBinding;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * property_owner_binding 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>SQL 显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface PropertyBindingMapper extends BaseMapper<PropertyOwnerBinding> {

    /** 23.b 锁定该双域内尚未终止的业主-房屋绑定。 */
    @Select("SELECT id FROM property_owner_binding WHERE tenant_id = #{tenantId} "
            + "AND community_id = #{communityId} AND owner_account_id = #{ownerAccountId} "
            + "AND unit_id = #{unitId} AND effective_to IS NULL FOR SHARE")
    UUID lockCurrentOwnerBindingForStaffConversation(@Param("tenantId") UUID tenantId,
                                                     @Param("communityId") UUID communityId,
                                                     @Param("ownerAccountId") UUID ownerAccountId,
                                                     @Param("unitId") UUID unitId);

    @Select("""
            <script>
            SELECT * FROM property_owner_binding
            WHERE tenant_id = #{tenantId}
              AND effective_to IS NULL
              AND is_primary_payer = TRUE
              AND unit_id IN
            <foreach collection="unitIds" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<PropertyOwnerBinding> selectPrimaryPayers(@Param("tenantId") UUID tenantId,
                                                    @Param("unitIds") Collection<UUID> unitIds);

    @Select("""
            SELECT * FROM property_owner_binding
            WHERE tenant_id = #{tenantId}
              AND owner_account_id = #{ownerAccountId}
              AND effective_to IS NULL
            ORDER BY effective_from
            """)
    List<PropertyOwnerBinding> selectOwnerBindings(@Param("tenantId") UUID tenantId,
                                                    @Param("ownerAccountId") UUID ownerAccountId);
}
