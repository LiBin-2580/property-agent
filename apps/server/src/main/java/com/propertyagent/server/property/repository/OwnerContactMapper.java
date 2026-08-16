package com.propertyagent.server.property.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.property.domain.OwnerContact;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * owner_contact 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>SQL 显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * 联系人姓名批量查询供绑定响应组装（P003-M2-2：ownerName 由 property 侧组装）。</p>
 */
@Mapper
public interface OwnerContactMapper extends BaseMapper<OwnerContact> {

    /** 按联系人 ID 批量返回姓名（tenant 内，供 BindingResponse.ownerName 组装）。 */
    @Select("""
            <script>
            SELECT id, name FROM owner_contact
            WHERE tenant_id = #{tenantId} AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<Map<String, Object>> selectNamesByIds(@Param("tenantId") Object tenantId,
                                               @Param("ids") Collection<UUID> ids);
}