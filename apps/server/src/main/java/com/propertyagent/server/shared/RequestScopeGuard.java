package com.propertyagent.server.shared;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.stream.Collectors;

/** 将页面预期的内部会话范围与请求的可信认证比较。 */
public final class RequestScopeGuard {

    public static final String OVERVIEW_HEADER = "X-Expected-Overview-Scope";
    public static final String APPROVAL_HEADER = "X-Expected-Approval-Scope";
    private static final Set<String> INTERNAL_ROLES = Set.of("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004");

    private RequestScopeGuard() {}

    public static void requireApprovalMatch(String expectedScope) {
        requireMatch(expectedScope, "APPROVAL_SESSION_CHANGED", "当前会话与审批请求的范围不一致");
    }

    public static void requireMatch(String expectedScope, String code, String message) {
        if (expectedScope != null && !expectedScope.equals(currentScope())) {
            throw new BusinessException(code, HttpStatus.FORBIDDEN, message);
        }
    }

    private static String currentScope() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getDetails() instanceof TenantContext context)
                || context.operatorId() == null || context.tenantId() == null || context.communityId() == null) {
            return null;
        }
        String roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(INTERNAL_ROLES::contains)
                .distinct()
                .sorted()
                .collect(Collectors.joining(","));
        return roles.isEmpty() ? null : context.operatorId() + "/" + context.tenantId() + "/"
                + context.communityId() + "/" + roles;
    }
}
