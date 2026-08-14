package com.propertyagent.server.config;

import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.propertyagent.server.shared.TenantContext;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.PreparedStatement;

/**
 * 租户上下文注入拦截器（System Design §7.2）。
 *
 * <p>每个业务事务第一次 SQL 执行前，通过当前事务连接执行
 * {@code set_config('app.tenant_id'/'app.community_id', ..., true)} 设置事务局部变量；
 * 连接归还连接池时事务局部设置随事务结束自动失效（ADR-009 §5，禁止跨事务 Session 变量）。</p>
 *
 * <p>实现要点（P003-M2-1 实现注记 1）：</p>
 * <ul>
 *   <li>必须使用当前 Executor 的事务连接，禁止新开连接（新连接事务与业务 SQL 无关）；</li>
 *   <li>仅在存在活动事务时注入：{@code set_config(..., true)} 为事务局部变量，
 *       无事务时执行不会作用于后续语句，且可能泄漏为会话级变量；</li>
 *   <li>{@code INJECTED} ThreadLocal 经事务同步在 {@code afterCompletion} 清除，
 *       防止线程池复用连接后新事务漏注入（FORCE RLS 下静默 0 行）。</li>
 * </ul>
 */
@Component
public class TenantSqlInterceptor implements InnerInterceptor {

    private static final ThreadLocal<Boolean> INJECTED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Override
    public void beforeQuery(Executor executor, MappedStatement ms, Object parameter,
                            RowBounds rowBounds, ResultHandler resultHandler, BoundSql boundSql) {
        injectTenantContext(executor);
    }

    @Override
    public void beforeUpdate(Executor executor, MappedStatement ms, Object parameter) {
        injectTenantContext(executor);
    }

    private void injectTenantContext(Executor executor) {
        if (Boolean.TRUE.equals(INJECTED.get())) {
            return;
        }
        TenantContext ctx = TenantContext.current();
        if (ctx == null) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        try {
            Connection conn = executor.getTransaction().getConnection();
            setConfig(conn, "app.tenant_id", ctx.tenantId().toString());
            setConfig(conn, "app.community_id", ctx.communityId().toString());
        } catch (Exception ex) {
            throw new IllegalStateException("注入租户上下文失败", ex);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                INJECTED.remove();
            }
        });
        INJECTED.set(Boolean.TRUE);
    }

    private static void setConfig(Connection conn, String name, String value) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT set_config(?, ?, true)")) {
            ps.setString(1, name);
            ps.setString(2, value);
            ps.execute();
        }
    }
}