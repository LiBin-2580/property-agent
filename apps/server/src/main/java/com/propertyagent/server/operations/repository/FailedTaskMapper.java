package com.propertyagent.server.operations.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.operations.domain.FailedTask;
import org.apache.ibatis.annotations.Mapper;

/**
 * FailedTask Mapper（MyBatis-Plus，编码约定 §2.6）。
 */
@Mapper
public interface FailedTaskMapper extends BaseMapper<FailedTask> {
}
