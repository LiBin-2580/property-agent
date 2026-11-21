package com.propertyagent.server.agentbridge;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Scope and current login-instance binding shared by staff-assistant modules. */
public final class StaffAssistantSession {
    private StaffAssistantSession() {}

    public static TenantContext scope() {
        var scope = TenantContext.current();
        if (scope == null
                || scope.operatorId() == null
                || scope.communityId() == null
                || scope.tenantId() == null) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号没有工作人员身份");
        }
        return scope;
    }

    public static String sessionContext(HttpServletRequest request, TenantContext scope) {
        var session = request.getSession(false);
        if (session == null)
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "管理会话已失效");
        String value =
                "p017-session-v1/"
                        + session.getId()
                        + "/"
                        + scope.tenantId()
                        + "/"
                        + scope.communityId()
                        + "/"
                        + scope.operatorId();
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void matchSession(
            HttpServletRequest request, TenantContext scope, String expected) {
        if (!sessionContext(request, scope).equals(expected))
            throw new BusinessException(
                    "ASSISTANT_SESSION_CHANGED", HttpStatus.FORBIDDEN, "管理会话已变更，请重新读取当前设置");
    }
}
