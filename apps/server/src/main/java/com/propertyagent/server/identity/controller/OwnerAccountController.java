package com.propertyagent.server.identity.controller;

import com.propertyagent.server.identity.application.OwnerAccountApplicationService;
import com.propertyagent.server.identity.dto.OwnerAccountPage;
import com.propertyagent.server.identity.dto.OwnerAccountResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 业主账号端点（契约 tag：owner-accounts）。
 *
 * <p>只做协议适配（编码约定 §2.3），业务与事务在 Application Service 内；
 * M2-2 仅实现只读两端点（P003-M2-2 假设 4），写接口留 M2-4；
 * 路由角色门禁见 SecurityConfig（listOwnerAccounts ROLE-001/002、
 * getOwnerAccount ROLE-001/002/003，契约 x-roles）。</p>
 */
@RestController
@RequestMapping("/api/v1/owner-accounts")
@Validated
public class OwnerAccountController {

    private final OwnerAccountApplicationService applicationService;

    public OwnerAccountController(OwnerAccountApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @GetMapping
    public OwnerAccountPage listOwnerAccounts(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return applicationService.listOwnerAccounts(keyword, offset, limit);
    }

    @GetMapping("/{ownerAccountId}")
    public OwnerAccountResponse getOwnerAccount(@PathVariable UUID ownerAccountId) {
        return applicationService.getOwnerAccount(ownerAccountId);
    }
}