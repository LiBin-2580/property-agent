package com.propertyagent.server.billing.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.propertyagent.server.billing.api.CollectionBillingQueryService;
import com.propertyagent.server.billing.domain.Bill;
import com.propertyagent.server.billing.repository.BillMapper;
import com.propertyagent.server.billing.repository.BillRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class CollectionBillingQueryServiceImpl implements CollectionBillingQueryService {

    private static final Set<String> UNPAID_STATUSES = Set.of(
            Bill.STATUS_CONFIRMED_UNPAID, Bill.STATUS_PARTIALLY_PAID);

    private final BillRepository billRepository;
    private final BillMapper billMapper;
    private final JdbcTemplate jdbc;

    public CollectionBillingQueryServiceImpl(BillRepository billRepository, BillMapper billMapper,
                                              JdbcTemplate jdbc) {
        this.billRepository = billRepository;
        this.billMapper = billMapper;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<BillInfo> findUnpaidBills(UUID tenantId, UUID communityId) {
        return billMapper.selectList(new LambdaQueryWrapper<Bill>()
                .eq(Bill::getTenantId, tenantId)
                .in(Bill::getStatus, UNPAID_STATUSES)
                .gt(Bill::getUnpaidAmount, 0)
        ).stream().map(this::toBillInfo).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BillInfo> findBillForCollection(UUID tenantId, UUID billId) {
        return billRepository.findBill(tenantId, billId)
                .filter(b -> UNPAID_STATUSES.contains(b.getStatus()))
                .map(this::toBillInfo);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BillInfo> findBill(UUID tenantId, UUID billId) {
        return billRepository.findBill(tenantId, billId).map(this::toBillInfo);
    }

    @Override
    @Transactional
    public Optional<BillInfo> findBillForCollectionForUpdate(UUID tenantId, UUID communityId, UUID billId) {
        List<Bill> bills = jdbc.query("SELECT id,tenant_id,community_id,unit_id,no,fee_type,unpaid_amount,due_date,status "
                        + "FROM bill WHERE tenant_id=? AND community_id=? AND id=? FOR UPDATE",
                (rs, row) -> {
                    Bill bill = new Bill();
                    bill.setId(rs.getObject("id", UUID.class));
                    bill.setTenantId(rs.getObject("tenant_id", UUID.class));
                    bill.setCommunityId(rs.getObject("community_id", UUID.class));
                    bill.setUnitId(rs.getObject("unit_id", UUID.class));
                    bill.setNo(rs.getString("no"));
                    bill.setFeeType(rs.getString("fee_type"));
                    bill.setUnpaidAmount(rs.getBigDecimal("unpaid_amount"));
                    bill.setDueDate(rs.getObject("due_date", java.time.LocalDate.class));
                    bill.setStatus(rs.getString("status"));
                    return bill;
                }, tenantId, communityId, billId);
        return bills.stream().findFirst().map(this::toBillInfo);
    }

    private BillInfo toBillInfo(Bill bill) {
        UUID ownerId = resolveOwner(bill.getTenantId(), bill.getUnitId());
        return new BillInfo(bill.getId(), bill.getUnitId(), ownerId,
                bill.getFeeType(), bill.getUnpaidAmount(), bill.getDueDate(),
                bill.getStatus(), bill.getNo());
    }

    private UUID resolveOwner(UUID tenantId, UUID unitId) {
        if (unitId == null) return null;
        List<UUID> result = jdbc.query(
                "SELECT owner_account_id FROM property_owner_binding "
                        + "WHERE tenant_id=? AND unit_id=? AND (effective_to IS NULL OR effective_to >= CURRENT_DATE) "
                        + "ORDER BY is_primary_payer DESC LIMIT 1",
                (rs, n) -> rs.getObject(1, UUID.class),
                tenantId, unitId);
        return result.isEmpty() ? null : result.get(0);
    }
}
