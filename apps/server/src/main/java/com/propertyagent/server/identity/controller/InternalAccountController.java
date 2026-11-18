package com.propertyagent.server.identity.controller;

import com.propertyagent.server.identity.application.InternalAccountApplicationService;
import com.propertyagent.server.identity.dto.InternalAccountCreateRequest;
import com.propertyagent.server.identity.dto.InternalAccountPage;
import com.propertyagent.server.identity.dto.InternalAccountResponse;
import com.propertyagent.server.identity.dto.InternalAccountUpdateRequest;
import com.propertyagent.server.identity.dto.InternalLoginRequest;
import com.propertyagent.server.identity.dto.InternalMeResponse;
import com.propertyagent.server.identity.dto.PasswordChangeRequest;
import com.propertyagent.server.identity.dto.ResetPasswordRequest;
import com.propertyagent.server.shared.RequestScopeGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 内部账号端点（契约 tag：auth / admin-accounts）。
 *
 * <p>只做协议适配（编码约定 §2.3），全部业务与事务在 Application Service 内；
 * 统一前缀 /api/v1（契约 servers.url）。</p>
 */
@RestController
@RequestMapping("/api/v1")
public class InternalAccountController {

    private final InternalAccountApplicationService applicationService;

    public InternalAccountController(InternalAccountApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping("/auth/internal/login")
    public InternalMeResponse internalLogin(@Valid @RequestBody InternalLoginRequest request,
                                            HttpServletRequest servletRequest) {
        return applicationService.login(request, servletRequest);
    }

    @PostMapping("/auth/internal/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void internalLogout(HttpServletRequest servletRequest) {
        applicationService.logout(servletRequest);
    }

    @GetMapping("/auth/internal/me")
    public InternalMeResponse internalMe() {
        return applicationService.me();
    }

    @PostMapping("/auth/internal/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeOwnPassword(@Valid @RequestBody PasswordChangeRequest request,
                                  HttpServletRequest servletRequest) {
        applicationService.changeOwnPassword(request, servletRequest);
    }

    @GetMapping("/admin/accounts")
    public InternalAccountPage listInternalAccounts(
            @RequestHeader(name = RequestScopeGuard.APPROVAL_HEADER, required = false) String expectedScope,
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") long offset,
            @RequestParam(defaultValue = "20") int limit) {
        RequestScopeGuard.requireApprovalMatch(expectedScope);
        return applicationService.listInternalAccounts(role, status, sort, offset, limit);
    }

    @PostMapping("/admin/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public InternalAccountResponse createInternalAccount(
            @Valid @RequestBody InternalAccountCreateRequest request) {
        return applicationService.createInternalAccount(request);
    }

    @GetMapping("/admin/accounts/{accountId}")
    public InternalAccountResponse getInternalAccount(@PathVariable UUID accountId) {
        return applicationService.getInternalAccount(accountId);
    }

    @PutMapping("/admin/accounts/{accountId}")
    public InternalAccountResponse updateInternalAccount(
            @PathVariable UUID accountId,
            @Valid @RequestBody InternalAccountUpdateRequest request) {
        return applicationService.updateInternalAccount(accountId, request);
    }

    @PostMapping("/admin/accounts/{accountId}/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetInternalPassword(@PathVariable UUID accountId,
                                      @Valid @RequestBody ResetPasswordRequest request) {
        applicationService.resetInternalPassword(accountId, request);
    }

    @PostMapping("/admin/accounts/{accountId}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disableInternalAccount(@PathVariable UUID accountId) {
        applicationService.disableInternalAccount(accountId);
    }

    @PostMapping("/admin/accounts/{accountId}/enable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void enableInternalAccount(@PathVariable UUID accountId) {
        applicationService.enableInternalAccount(accountId);
    }
}
