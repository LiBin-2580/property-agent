package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/** 导入专用短事务边界；每个 JDBC 事务都显式绑定可信双域 RLS 上下文。 */
@Component
public class DocumentImportDatabaseTransactions {

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager manager;

    public DocumentImportDatabaseTransactions(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.manager = manager;
    }

    public <T> T run(TenantContext scope, Supplier<T> work) {
        return run(scope, 5, work);
    }

    public <T> T run(TenantContext scope, DocumentImportRequestBudget budget, Supplier<T> work) {
        return run(scope, budget.transactionTimeoutSeconds(), work);
    }

    /** 长事务（如策展整作业原子落库）显式放宽超时；仍使用同一可信双域 GUC。 */
    public <T> T runWithTimeout(TenantContext scope, int timeoutSeconds, Supplier<T> work) {
        return run(scope, timeoutSeconds, work);
    }

    private <T> T run(TenantContext scope, int timeoutSeconds, Supplier<T> work) {
        TransactionTemplate transactions = new TransactionTemplate(manager);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transactions.setTimeout(timeoutSeconds);
        return transactions.execute(status -> {
            jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class,
                    scope.tenantId().toString());
            jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class,
                    scope.communityId().toString());
            return work.get();
        });
    }

    public void run(TenantContext scope, Runnable work) {
        run(scope, () -> {
            work.run();
            return null;
        });
    }

    public void run(TenantContext scope, DocumentImportRequestBudget budget, Runnable work) {
        run(scope, budget, () -> {
            work.run();
            return null;
        });
    }
}
