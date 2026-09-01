package com.propertyagent.server.collection.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.propertyagent.server.collection.domain.PaymentPromise;
import org.apache.ibatis.annotations.Mapper;

/**
 * payment_promise 数据访问（MyBatis-Plus，ADR-011）。
 */
@Mapper
public interface PaymentPromiseMapper extends BaseMapper<PaymentPromise> {
}
