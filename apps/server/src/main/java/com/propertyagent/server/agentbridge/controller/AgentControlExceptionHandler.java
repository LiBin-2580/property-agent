package com.propertyagent.server.agentbridge.controller;

import com.propertyagent.server.agentbridge.application.AgentControlVersionConflictException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;
import java.util.Locale;

/**
 * AgentControl VERSION_CONFLICT 异常处理器。
 *
 * <p>在 GlobalExceptionHandler 之前执行，将 current 快照加入 ProblemDetail。
 * 独立于 config 模块，避免 config → agentbridge 循环依赖。</p>
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AgentControlExceptionHandler {

    @ExceptionHandler(AgentControlVersionConflictException.class)
    public ProblemDetail handleVersionConflict(AgentControlVersionConflictException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(ex.getStatus(), ex.getMessage());
        pd.setType(URI.create("urn:problem:" + ex.getCode().toLowerCase(Locale.ROOT)));
        pd.setTitle(ex.getCode());
        pd.setProperty("code", ex.getCode());
        if (ex.getCurrent() != null) {
            pd.setProperty("current", ex.getCurrent());
        }
        return pd;
    }
}
