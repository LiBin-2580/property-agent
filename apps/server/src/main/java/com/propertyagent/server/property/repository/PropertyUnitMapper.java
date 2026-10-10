package com.propertyagent.server.property.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.property.domain.PropertyUnit;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * property_unit 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>SQL 显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * 房屋名称批量查询供联系人关联展示与 unitIds 存在性校验。</p>
 */
@Mapper
public interface PropertyUnitMapper extends BaseMapper<PropertyUnit> {

    /** 23.b 锁定指定双域房屋；调用方随后按固定顺序锁当前绑定。 */
    @Select("SELECT id FROM property_unit WHERE tenant_id = #{tenantId} "
            + "AND community_id = #{communityId} AND id = #{unitId} FOR SHARE")
    UUID lockForStaffConversation(@Param("tenantId") UUID tenantId,
                                 @Param("communityId") UUID communityId,
                                 @Param("unitId") UUID unitId);

    /** 按房屋 ID 批量返回名称（tenant 内，供 OwnerContactResponse.units 组装与 unitIds 校验）。 */
    @Select("""
            <script>
            SELECT id, name FROM property_unit
            WHERE tenant_id = #{tenantId} AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<Map<String, Object>> selectNamesByIds(@Param("tenantId") Object tenantId,
                                               @Param("ids") Collection<UUID> ids);

    /** 按房屋名称关键词模糊匹配返回房屋 ID（customerservice 对话关键词房屋段，P004-M3-2 假设 1；keyword 已转义）。 */
    @Select("""
            SELECT id FROM property_unit
            WHERE tenant_id = #{tenantId} AND name LIKE '%' || #{keyword} || '%' ESCAPE '\\'
            """)
    List<UUID> selectIdsByNameKeyword(@Param("tenantId") Object tenantId,
                                      @Param("keyword") String keyword);

    /** 账单预览读取全部房屋（租户显式双保险）。 */
    @Select("SELECT * FROM property_unit WHERE tenant_id = #{tenantId} ORDER BY name")
    List<PropertyUnit> selectAllForBilling(@Param("tenantId") UUID tenantId);

    /** 账单预览读取指定房屋集合。 */
    @Select("""
            <script>
            SELECT * FROM property_unit
            WHERE tenant_id = #{tenantId} AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            ORDER BY name
            </script>
            """)
    List<PropertyUnit> selectByIdsForBilling(@Param("tenantId") UUID tenantId,
                                              @Param("ids") Collection<UUID> ids);
}
