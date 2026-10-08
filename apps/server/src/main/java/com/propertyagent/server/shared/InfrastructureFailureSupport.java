package com.propertyagent.server.shared;

import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

import java.net.URI;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Deque;
import java.util.Set;

/** 数据库连接不可用时的统一分类与安全 Problem Details 响应。 */
public final class InfrastructureFailureSupport {

    private static final String UNAVAILABLE_DETAIL = "服务暂时不可用，请稍后重试";

    private InfrastructureFailureSupport() {
    }

    /** 只识别连接/资源不可用，不把普通 SQL 语法或业务约束错误升级为 503。 */
    public static boolean isDatabaseUnavailable(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Throwable> pending = new ArrayDeque<>();
        if (failure != null) {
            pending.add(failure);
        }
        while (!pending.isEmpty()) {
            Throwable current = pending.removeFirst();
            if (!visited.add(current)) {
                continue;
            }
            if (current instanceof CannotCreateTransactionException
                    || current instanceof TransactionSystemException
                    || current instanceof CannotGetJdbcConnectionException
                    || current instanceof SQLTransientConnectionException
                    || current instanceof SQLNonTransientConnectionException
                    || current instanceof SQLRecoverableException) {
                return true;
            }
            if (current instanceof SQLException sqlException) {
                String sqlState = sqlException.getSQLState();
                if (sqlState != null && (sqlState.startsWith("08") || sqlState.startsWith("57P"))) {
                    return true;
                }
            }
            if (current.getCause() != null) {
                pending.addLast(current.getCause());
            }
            Collections.addAll(pending, current.getSuppressed());
        }
        return false;
    }

    /** 创建不包含异常细节的稳定 503 Problem Details。 */
    public static ProblemDetail serviceUnavailableProblem() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE_DETAIL);
        problem.setType(URI.create("urn:problem:service_unavailable"));
        problem.setTitle("SERVICE_UNAVAILABLE");
        problem.setProperty("code", "SERVICE_UNAVAILABLE");
        return problem;
    }
}
