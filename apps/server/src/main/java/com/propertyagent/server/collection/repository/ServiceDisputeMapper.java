package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.collection.domain.ServiceDispute;
import org.apache.ibatis.annotations.Mapper;

/**
 * service_dispute 数据访问（MyBatis-Plus，ADR-011）。
 */
@Mapper
public interface ServiceDisputeMapper extends BaseMapper<ServiceDispute> {
}
