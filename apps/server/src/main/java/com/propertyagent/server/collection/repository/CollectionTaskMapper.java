package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.collection.domain.CollectionTask;
import org.apache.ibatis.annotations.Mapper;

/**
 * collection_task 数据访问（MyBatis-Plus，ADR-011）。
 */
@Mapper
public interface CollectionTaskMapper extends BaseMapper<CollectionTask> {
}
