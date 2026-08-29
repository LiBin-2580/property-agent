package com.propertyagent.server.billing.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.billing.domain.Bill;
import com.propertyagent.server.billing.repository.BillMapper;
import com.propertyagent.server.billing.repository.BillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * CollectionBillingQueryService 实现（billing 模块内部）。
 *
 * <p>查询 CONFIRMED_UNPAID / PARTIALLY_PAID 状态的账单，
 * 提供催缴扫描所需的未缴账单信息。Modulith 依赖方向：collection → billing.api。</p>
 */
@Service
public class CollectionBillingQueryServiceImpl implements CollectionBillingQueryService {

    private static final Set<String> UNPAID_STATUSES = Set.of(
            Bill.STATUS_CONFIRMED_UNPAID, Bill.STATUS_PARTIALLY_PAID);

    private final BillRepository billRepository;
    private final BillMapper billMapper;

    public CollectionBillingQueryServiceImpl(BillRepository billRepository, BillMapper billMapper) {
        this.billRepository = billRepository;
        this.billMapper = billMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public List<UnpaidBillInfo> findUnpaidBills(UUID tenantId, UUID communityId) {
        return billMapper.selectList(new LambdaQueryWrapper<Bill>()
                .eq(Bill::getTenantId, tenantId)
                .in(Bill::getStatus, UNPAID_STATUSES)
                .gt(Bill::getUnpaidAmount, 0)
        ).stream().map(this::toUnpaidBillInfo).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UnpaidBillInfo> findBillForCollection(UUID tenantId, UUID billId) {
        return billRepository.findBill(tenantId, billId)
                .filter(b -> UNPAID_STATUSES.contains(b.getStatus()))
                .map(this::toUnpaidBillInfo);
    }

    private UnpaidBillInfo toUnpaidBillInfo(Bill bill) {
        return new UnpaidBillInfo(
                bill.getId(),
                bill.getUnitId(),
                null,
                bill.getFeeType(),
                bill.getUnpaidAmount(),
                bill.getDueDate(),
                bill.getStatus(),
                bill.getNo()
        );
    }
}
