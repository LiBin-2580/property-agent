package com.propertyagent.server.billing.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.billing.domain.Bill;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 账单仓库实现（MyBatis-Plus，ADR-011）。
 *
 * <p>查询一律 selectList（P003 §12 发现 1：selectOne 不触发
 * TenantSqlInterceptor）；租户条件显式携带（RLS 之外的双保险）。</p>
 */
@Repository
public class BillRepositoryImpl implements BillRepository {

    private final BillMapper billMapper;

    public BillRepositoryImpl(BillMapper billMapper) {
        this.billMapper = billMapper;
    }

    @Override
    public Optional<Bill> findBill(UUID tenantId, UUID billId) {
        return billMapper.selectList(new LambdaQueryWrapper<Bill>()
                        .eq(Bill::getTenantId, tenantId)
                        .eq(Bill::getId, billId)
                        .last("LIMIT 1"))
                .stream().findFirst();
    }

    @Override
    public List<Bill> findByUnitId(UUID tenantId, UUID unitId) {
        return billMapper.selectList(new LambdaQueryWrapper<Bill>()
                .eq(Bill::getTenantId, tenantId)
                .eq(Bill::getUnitId, unitId)
                .orderByDesc(Bill::getCreatedAt));
    }
}
