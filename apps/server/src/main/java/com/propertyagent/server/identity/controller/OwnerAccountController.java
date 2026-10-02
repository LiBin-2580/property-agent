package com.propertyagent.server.identity.controller;

import com.propertyagent.server.identity.application.OwnerAccountApplicationService;
import com.propertyagent.server.identity.dto.OwnerAccountCreateRequest;
import com.propertyagent.server.identity.dto.OwnerAccountPage;
import com.propertyagent.server.identity.dto.OwnerAccountResponse;
import com.propertyagent.server.identity.dto.OwnerAccountStatisticsResponse;
import com.propertyagent.server.identity.dto.OwnerAccountUpdateRequest;
import com.propertyagent.server.identity.dto.ResetPasswordRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 业主账号端点（契约 tag：owner-accounts）。
 *
 * <p>只做协议适配（编码约定 §2.3），业务与事务在 Application Service 内；
 * 写端点 M2-4 补齐（P003-M2-2 假设 4）；路由角色门禁见 SecurityConfig
 * （create/update ROLE-001/002、reset-password/disable/enable ROLE-001、
 * listOwnerAccounts ROLE-001/002、getOwnerAccount ROLE-001/002/003，契约 x-roles）。</p>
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

    @GetMapping("/statistics")
    public OwnerAccountStatisticsResponse getOwnerAccountStatistics() {
        return applicationService.getStatistics();
    }

    @GetMapping("/{ownerAccountId}")
    public OwnerAccountResponse getOwnerAccount(@PathVariable UUID ownerAccountId) {
        return applicationService.getOwnerAccount(ownerAccountId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OwnerAccountResponse createOwnerAccount(
            @Valid @RequestBody OwnerAccountCreateRequest request) {
        return applicationService.createOwnerAccount(request);
    }

    @PutMapping("/{ownerAccountId}")
    public OwnerAccountResponse updateOwnerAccount(
            @PathVariable UUID ownerAccountId,
            @Valid @RequestBody OwnerAccountUpdateRequest request) {
        return applicationService.updateOwnerAccount(ownerAccountId, request);
    }

    @PostMapping("/{ownerAccountId}/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetOwnerPassword(@PathVariable UUID ownerAccountId,
                                   @Valid @RequestBody ResetPasswordRequest request) {
        applicationService.resetOwnerPassword(ownerAccountId, request);
    }

    @PostMapping("/{ownerAccountId}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disableOwnerAccount(@PathVariable UUID ownerAccountId) {
        applicationService.disableOwnerAccount(ownerAccountId);
    }

    @PostMapping("/{ownerAccountId}/enable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void enableOwnerAccount(@PathVariable UUID ownerAccountId) {
        applicationService.enableOwnerAccount(ownerAccountId);
    }
}
