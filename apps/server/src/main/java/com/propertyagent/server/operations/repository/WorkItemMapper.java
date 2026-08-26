package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.operations.domain.WorkItem;
import org.apache.ibatis.annotations.Mapper;

/**
 * WorkItem Mapper（MyBatis-Plus，编码约定 §2.6）。
 */
@Mapper
public interface WorkItemMapper extends BaseMapper<WorkItem> {
}
