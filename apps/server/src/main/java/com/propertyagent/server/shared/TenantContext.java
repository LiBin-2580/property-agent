package com.propertyagent.server.shared;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.Serializable;
import java.util.UUID;

/**
 * 当前请求的可信租户上下文（System Design §6.2）。
 *
 * <p>登录成功后由认证流程写入 {@code Authentication#getDetails()}；
 * 业务事务通过 {@code TenantSqlInterceptor} 注入 RLS 事务局部变量（System Design §7.2）。
 * 客户端传入的 Tenant/Community 只可作为普通筛选值，不得覆盖本上下文（INV-001）。
 * {@code operatorId} 为操作者账号 ID（审计字段 created_by/updated_by 来源，
 * P003-M2-2 新增；非内部账号认证时为 {@code null}）。</p>
 *
 * <p>实现 {@link Serializable}：随 SecurityContext 一起存入服务端 Session（Spring Session JDBC）。</p>
 */
public record TenantContext(UUID tenantId, UUID communityId, UUID operatorId) implements Serializable {

    /**
     * 从 SecurityContext 读取当前可信上下文；无认证或非内部账号认证时为 {@code null}。
     */
    public static TenantContext current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getDetails() instanceof TenantContext ctx)) {
            return null;
        }
        return ctx;
    }
}