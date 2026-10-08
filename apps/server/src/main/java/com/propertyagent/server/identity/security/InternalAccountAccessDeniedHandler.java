package com.propertyagent.server.identity.security;

import com.propertyagent.server.identity.application.InternalAccountPrincipal;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Component("internalAccountAccessDeniedHandler")
public class InternalAccountAccessDeniedHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger(InternalAccountAccessDeniedHandler.class);
    private static final String ACCOUNT_PATH = "/api/v1/admin/accounts";

    private final AuditEventService auditEventService;

    public InternalAccountAccessDeniedHandler(AuditEventService auditEventService) {
        this.auditEventService = auditEventService;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       org.springframework.security.access.AccessDeniedException exception) throws IOException {
        InternalAccountPrincipal principal = currentInternalPrincipal();
        if (principal != null && isAccountMutationRequest(request)
                && !hasRole001(SecurityContextHolder.getContext().getAuthentication())) {
            try {
                auditEventService.appendIsolated(new OperationsEvent(
                        UUID.randomUUID(), principal.tenantId(), principal.communityId(), Instant.now(),
                        AuditEventService.DOMAIN_SECURITY, AuditEventService.ACTOR_STAFF,
                        principal.accountId(), principal.username(), principal.accountId(),
                        "INTERNAL_ACCOUNT_MUTATION_REJECTED", null,
                        "internal_account_management", principal.communityId(),
                        null, null, AuditEventService.RESULT_REJECTED,
                        null, null, Map.of("operationId", operationId(request))));
            } catch (RuntimeException auditFailure) {
                log.error("账号变更权限拒绝审计写入失败 accountId={} method={}；拒绝请求返回服务端错误",
                        principal.accountId(), request.getMethod(), auditFailure);
                writeProblem(response, 500, "AUDIT_UNAVAILABLE", "安全审计暂不可用");
                return;
            }
        }
        writeProblem(response, 403, "FORBIDDEN", "无权限执行该操作");
    }

    private InternalAccountPrincipal currentInternalPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) return null;
        Object principal = authentication.getPrincipal();
        return principal instanceof InternalAccountPrincipal internal ? internal : null;
    }

    private boolean hasRole001(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE-001"::equals);
    }

    private boolean isAccountMutationRequest(HttpServletRequest request) {
        String path = request.getRequestURI();
        if ("POST".equals(request.getMethod())) {
            return path.equals(ACCOUNT_PATH)
                    || path.matches("^/api/v1/admin/accounts/[^/]+/(reset-password|disable|enable)$");
        }
        return "PUT".equals(request.getMethod())
                && path.matches("^/api/v1/admin/accounts/[^/]+$");
    }

    private String operationId(HttpServletRequest request) {
        String path = request.getRequestURI();
        if ("POST".equals(request.getMethod()) && path.equals(ACCOUNT_PATH)) {
            return "createInternalAccount";
        }
        if ("PUT".equals(request.getMethod())) return "updateInternalAccount";
        if (path.endsWith("/reset-password")) return "resetInternalPassword";
        if (path.endsWith("/disable")) return "disableInternalAccount";
        return "enableInternalAccount";
    }

    private void writeProblem(HttpServletResponse response, int status, String code, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                "{\"type\":\"urn:problem:" + code.toLowerCase() + "\",\"title\":\"" + code
                        + "\",\"status\":" + status + ",\"detail\":\"" + detail
                        + "\",\"code\":\"" + code + "\"}");
    }
}
