package com.propertyagent.server.collection.controller;

import com.propertyagent.server.collection.application.PaymentPromiseApplicationService;
import com.propertyagent.server.collection.application.ServiceDisputeApplicationService;
import com.propertyagent.server.collection.dto.CollectionDtos;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * 催缴模块 REST 控制器（collection tag）。
 *
 * <p>覆盖缴费承诺列表、业主承诺列表、服务争议列表/详情端点。</p>
 */
@RestController
@RequestMapping("/api/v1")
public class CollectionController {

    private final PaymentPromiseApplicationService promiseService;
    private final ServiceDisputeApplicationService disputeService;

    public CollectionController(PaymentPromiseApplicationService promiseService,
                                 ServiceDisputeApplicationService disputeService) {
        this.promiseService = promiseService;
        this.disputeService = disputeService;
    }

    // ── 缴费承诺 ──

    @GetMapping("/payment-promises")
    public ResponseEntity<CollectionDtos.PaymentPromisePage> listPromises(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        TenantContext ctx = TenantContext.current();
        return ResponseEntity.ok(promiseService.listPromises(ctx.tenantId(), status, offset, Math.min(limit, 100)));
    }

    @GetMapping("/owner/payment-promises")
    public ResponseEntity<CollectionDtos.OwnerPaymentPromisePage> listOwnerPromises(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        TenantContext ctx = TenantContext.current();
        return ResponseEntity.ok(promiseService.listOwnerPromises(
                ctx.tenantId(), ctx.operatorId(), offset, Math.min(limit, 100)));
    }

    // ── 服务争议 ──

    @GetMapping("/service-disputes")
    public ResponseEntity<CollectionDtos.ServiceDisputePage> listDisputes(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        TenantContext ctx = TenantContext.current();
        return ResponseEntity.ok(disputeService.listDisputes(ctx.tenantId(), status, offset, Math.min(limit, 100)));
    }

    @GetMapping("/service-disputes/{disputeId}")
    public ResponseEntity<CollectionDtos.ServiceDisputeResponse> getDispute(
            @PathVariable UUID disputeId) {
        TenantContext ctx = TenantContext.current();
        return ResponseEntity.ok(disputeService.getDispute(ctx.tenantId(), disputeId));
    }
}
