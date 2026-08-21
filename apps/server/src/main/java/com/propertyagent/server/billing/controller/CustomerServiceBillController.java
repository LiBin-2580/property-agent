package com.propertyagent.server.billing.controller;

import com.propertyagent.server.billing.application.BillSummaryApplicationService;
import com.propertyagent.server.billing.dto.CustomerServiceBillSummaryResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 客服账单摘要端点（契约 tag：billing，ROLE-001/002）。
 *
 * <p>只做协议适配（编码约定 §2.3）；路由角色门禁见 SecurityConfig
 * （/api/v1/customer-service/bills/** → ROLE-001/002）。</p>
 */
@RestController
@RequestMapping("/api/v1/customer-service/bills")
public class CustomerServiceBillController {

    private final BillSummaryApplicationService applicationService;

    public CustomerServiceBillController(BillSummaryApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping("/{billId}")
    public CustomerServiceBillSummaryResponse getCustomerServiceBillSummary(@PathVariable UUID billId) {
        return applicationService.getSummary(billId);
    }
}
