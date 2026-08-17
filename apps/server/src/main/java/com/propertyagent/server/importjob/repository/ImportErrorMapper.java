package com.propertyagent.server.importjob.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.importjob.domain.ImportError;
import org.apache.ibatis.annotations.Mapper;

/**
 * import_error 数据访问（MyBatis-Plus，ADR-011）。
 *
 * <p>SQL 显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）。</p>
 */
@Mapper
public interface ImportErrorMapper extends BaseMapper<ImportError> {
}