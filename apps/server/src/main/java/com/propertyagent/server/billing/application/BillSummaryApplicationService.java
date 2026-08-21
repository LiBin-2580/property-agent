package com.propertyagent.server.billing.application;

import com.propertyagent.server.billing.domain.Bill;
import com.propertyagent.server.billing.dto.CustomerServiceBillSummaryResponse;
import com.propertyagent.server.billing.repository.BillRepository;
import com.propertyagent.server.property.api.ConversationUnitQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 客服账单摘要应用服务（P004-M3-4 步骤 2，ROLE-001/002 门禁）。
 *
 * <p>unitName 经 {@link ConversationUnitQueryService} 获取（billing 依赖 property 只读能力，
 * 符合 System Design §5.2）；金额一律字符串输出（Money 契约，假设 1）；
 * paymentPromise/disputeStatus 恒 null（假设 6，M7 接线）；
 * 404 统一表示「不存在或跨租户」，不泄露存在性（AC-031）。</p>
 */
@Service
public class BillSummaryApplicationService {

    private static final Logger log = LoggerFactory.getLogger(BillSummaryApplicationService.class);

    private final BillRepository billRepository;
    private final ConversationUnitQueryService conversationUnitQueryService;

    public BillSummaryApplicationService(BillRepository billRepository,
                                         ConversationUnitQueryService conversationUnitQueryService) {
        this.billRepository = billRepository;
        this.conversationUnitQueryService = conversationUnitQueryService;
    }

    /**
     * GET /api/v1/customer-service/bills/{billId}：客服账单摘要（字段级授权核心）。
     */
    @Transactional(readOnly = true)
    public CustomerServiceBillSummaryResponse getSummary(UUID billId) {
        TenantContext ctx = requireContext();
        Bill bill = billRepository.findBill(ctx.tenantId(), billId)
                .orElseThrow(() -> {
                    log.warn("security_event operatorId={} targetType={} targetId={} action={} result=DENIED",
                            ctx.operatorId(), "bill", billId, "getCustomerServiceBillSummary");
                    return new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "账单不存在");
                });

        String unitName = resolveUnitName(ctx.tenantId(), bill.getUnitId());
        return toResponse(bill, unitName);
    }

    private String resolveUnitName(UUID tenantId, UUID unitId) {
        if (unitId == null) {
            return "";
        }
        Map<UUID, String> unitNames = conversationUnitQueryService.findUnitNames(tenantId, List.of(unitId));
        return unitNames.getOrDefault(unitId, "");
    }

    private CustomerServiceBillSummaryResponse toResponse(Bill bill, String unitName) {
        return new CustomerServiceBillSummaryResponse(
                bill.getId(),
                unitName,
                bill.getFeeType(),
                bill.getPeriodStart(),
                bill.getPeriodEnd(),
                formatMoney(bill.getAmount()),
                formatMoney(bill.getPaidAmount()),
                formatMoney(bill.getUnpaidAmount()),
                bill.getDueDate(),
                bill.getStatus(),
                bill.getArrearsDays(),
                null, // paymentPromise M3 恒 null（假设 6，M7 接线）
                null  // disputeStatus M3 恒 null（假设 6，M7 接线）
        );
    }

    /**
     * 金额格式化（假设 1：Money 契约类型为字符串，pattern ^\d+(\.\d{1,2})?$）。
     * BigDecimal.stripTrailingZeros().toPlainString()：128.50 → "128.50"、100.00 → "100"。
     */
    private String formatMoney(BigDecimal amount) {
        if (amount == null) {
            return "0";
        }
        return amount.stripTrailingZeros().toPlainString();
    }

    private TenantContext requireContext() {
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        }
        return ctx;
    }
}
