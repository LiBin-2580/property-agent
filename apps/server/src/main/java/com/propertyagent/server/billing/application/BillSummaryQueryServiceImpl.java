package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.api.BillSummaryQueryService;
import com.propertyagent.server.billing.domain.Bill;
import com.propertyagent.server.billing.repository.BillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 客服账单摘要只读查询服务实现（@NamedInterface billing.api）。
 *
 * <p>复用 M3 白名单逻辑（BillSummaryApplicationService 白名单裁剪），
 * paymentPromise/disputeStatus 恒 null（M4 阶段）。</p>
 */
@Service
@Transactional(readOnly = true)
public class BillSummaryQueryServiceImpl implements BillSummaryQueryService {

    private final BillRepository billRepository;

    public BillSummaryQueryServiceImpl(BillRepository billRepository) {
        this.billRepository = billRepository;
    }

    @Override
    public List<CustomerServiceBillSummary> listByUnit(UUID tenantId, UUID unitId) {
        List<Bill> bills = billRepository.findByUnitId(tenantId, unitId);

        return bills.stream()
                .map(bill -> new CustomerServiceBillSummary(
                        bill.getId(),
                        bill.getNo(),
                        bill.getFeeType(),
                        bill.getUnpaidAmount(),
                        bill.getPaidAmount(),
                        bill.getDueDate() != null ? bill.getDueDate().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant() : null,
                        bill.getStatus()))
                .collect(Collectors.toList());
    }
}
