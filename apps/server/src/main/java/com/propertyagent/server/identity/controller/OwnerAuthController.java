package com.propertyagent.server.identity.controller;

import com.propertyagent.server.identity.application.OwnerAccountApplicationService;
import com.propertyagent.server.identity.dto.OwnerLoginRequest;
import com.propertyagent.server.identity.dto.OwnerMeResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 业主认证端点（契约 tag：auth / owner-auth）。
 *
 * <p>只做协议适配（编码约定 §2.2），业务与事务在 Application Service 内；
 * login 匿名 + CSRF 豁免（登录前无 token），logout/me 角色门禁 ROLE-005
 * （SecurityConfig，BR-007 收口，假设 2）。</p>
 */
@RestController
@RequestMapping("/api/v1/auth/owner")
public class OwnerAuthController {

    private final OwnerAccountApplicationService applicationService;

    public OwnerAuthController(OwnerAccountApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    @PostMapping("/login")
    public OwnerMeResponse ownerLogin(@Valid @RequestBody OwnerLoginRequest request,
                                      HttpServletRequest servletRequest) {
        return applicationService.login(request, servletRequest);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void ownerLogout(HttpServletRequest servletRequest) {
        applicationService.logout(servletRequest);
    }

    @GetMapping("/me")
    public OwnerMeResponse ownerMe() {
        return applicationService.me();
    }
}
