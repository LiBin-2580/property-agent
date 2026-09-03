package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.FailedTaskConflictException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;

/**
 * 失败任务冲突异常处理器（M8-3e）。
 *
 * <p>返回 FailedTaskConflictProblem：ProblemDetails + current 快照。
 * 三类 409 统一格式，前端无需猜子类型。</p>
 */
@RestControllerAdvice(basePackages = "com.propertyagent.server.operations.controller")
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class FailedTaskExceptionHandler {

    @ExceptionHandler(FailedTaskConflictException.class)
    public ProblemDetail handleConflict(FailedTaskConflictException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        pd.setType(URI.create("urn:problem:" + ex.getConflictType().toLowerCase()));
        pd.setTitle(ex.getConflictType());
        pd.setProperty("code", ex.getConflictType());
        if (ex.getCurrent() != null) {
            pd.setProperty("current", ex.getCurrent());
        }
        return pd;
    }
}
