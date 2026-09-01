package com.propertyagent.server.shared;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.Serializable;
import java.util.Collections;
import java.util.UUID;

/**
 * 当前请求的可信租户上下文（System Design §6.2）。
 *
 * <p>登录成功后由认证流程写入 {@code Authentication#getDetails()}；
 * 工具端点由 ToolPipeline 通过 {@link #set(TenantContext)} 绑定；
 * 业务事务通过 {@code TenantSqlInterceptor} 注入 RLS 事务局部变量（System Design §7.2）。
 * 客户端传入的 Tenant/Community 只可作为普通筛选值，不得覆盖本上下文（INV-001）。
 * {@code operatorId} 为操作者账号 ID（审计字段 created_by/updated_by 来源，
 * P003-M2-2 新增；非内部账号认证时为 {@code null}）。</p>
 *
 * <p>实现 {@link Serializable}：随 SecurityContext 一起存入服务端 Session（Spring Session JDBC）。</p>
 */
public record TenantContext(UUID tenantId, UUID communityId, UUID operatorId) implements Serializable {

    private static final ThreadLocal<TenantContext> HOLDER = new ThreadLocal<>();

    /**
     * 从 ThreadLocal 或 SecurityContext 读取当前可信上下文；
     * 工具端点优先读 ThreadLocal（ToolPipeline.set 绑定），
     * 控制器端点读 SecurityContext（认证流程绑定）。
     */
    public static TenantContext current() {
        TenantContext tc = HOLDER.get();
        if (tc != null) {
            return tc;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getDetails() instanceof TenantContext ctx)) {
            return null;
        }
        return ctx;
    }

    /**
     * 设置可信租户上下文（工具端点使用）。
     *
     * <p>同时写入 ThreadLocal 和 SecurityContextHolder：
     * ThreadLocal 供 {@link #current()} 快速读取，
     * SecurityContextHolder 供 TenantSqlInterceptor 等 Spring Security 集成使用。</p>
     */
    public static void set(TenantContext ctx) {
        HOLDER.set(ctx);
        Authentication existing = SecurityContextHolder.getContext().getAuthentication();
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "agent-tool", null, Collections.emptyList());
        auth.setDetails(ctx);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /**
     * 清除 ThreadLocal 中的租户上下文（工具端点 finally 块使用）。
     * 不清除 SecurityContextHolder（由认证流程管理生命周期）。
     */
    public static void clear() {
        HOLDER.remove();
    }

    /**
     * 临时绑定可信租户上下文，并在作用域关闭时精确恢复调用前状态。
     *
     * <p>同时保存 ThreadLocal 与 SecurityContext，避免工具调用完成后把请求认证
     * 覆盖为 {@code agent-tool}，也避免线程池复用时泄漏上一请求的 TenantContext。</p>
     */
    public static Scope bind(TenantContext ctx) {
        TenantContext previousHolder = HOLDER.get();
        Authentication previousAuthentication =
                SecurityContextHolder.getContext().getAuthentication();
        set(ctx);
        return new Scope(previousHolder, previousAuthentication);
    }

    /** 可用于 try-with-resources 的上下文恢复句柄。 */
    public static final class Scope implements AutoCloseable {
        private final TenantContext previousHolder;
        private final Authentication previousAuthentication;
        private boolean closed;

        private Scope(TenantContext previousHolder, Authentication previousAuthentication) {
            this.previousHolder = previousHolder;
            this.previousAuthentication = previousAuthentication;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;

            if (previousHolder == null) {
                HOLDER.remove();
            } else {
                HOLDER.set(previousHolder);
            }

            if (previousAuthentication == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.getContext().setAuthentication(previousAuthentication);
            }
        }
    }
}
