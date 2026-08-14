package com.propertyagent.server.identity.application;

import java.io.Serializable;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

/**
 * 内部账号认证主体（System Design §6.2 可信上下文）。
 *
 * <p>实现 {@link Principal}（{@code getName()} 返回 username，供 Spring Session
 * 建立 principal 索引）与 {@link Serializable}（随 SecurityContext 存入服务端 Session）。</p>
 */
public record InternalAccountPrincipal(
        UUID accountId,
        String username,
        String displayName,
        UUID tenantId,
        UUID communityId,
        String communityName,
        List<String> roles) implements Principal, Serializable {

    @Override
    public String getName() {
        return username;
    }
}