package com.propertyagent.server.identity.application;

import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

/**
 * 业主认证主体（P003-M2-4 假设 4）。
 *
 * <p>实现 {@link Principal}（Spring Session 会话索引依据）与 {@link Serializable}
 * （SecurityContext 存服务端 Session，ADR-012）；{@code getName()} 返回手机号，
 * 与内部账号以 username 索引会话一致：停用/重置密码时按手机号撤销全部会话（BR-005）；
 * 角色恒为 ROLE-005（业主体系唯一角色，BR-007）。</p>
 */
public record OwnerAccountPrincipal(
        UUID accountId,
        String phone,
        UUID tenantId,
        UUID communityId) implements Principal, Serializable {

    @Override
    public String getName() {
        return phone;
    }
}
