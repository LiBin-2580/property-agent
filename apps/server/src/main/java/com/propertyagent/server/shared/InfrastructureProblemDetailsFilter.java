package com.propertyagent.server.shared;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 在 Session Filter 外侧将数据库连接故障转换为契约化 503 响应。 */
public class InfrastructureProblemDetailsFilter implements Filter {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureProblemDetailsFilter.class);

    private final ObjectMapper objectMapper;

    public InfrastructureProblemDetailsFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        try {
            chain.doFilter(request, response);
        } catch (Exception failure) {
            if (!InfrastructureFailureSupport.isDatabaseUnavailable(failure)) {
                rethrow(failure);
                return;
            }
            if (!(request instanceof HttpServletRequest httpRequest)
                    || !(response instanceof HttpServletResponse httpResponse)
                    || httpResponse.isCommitted()) {
                rethrow(failure);
                return;
            }

            // 仅记录无 query 的 URI 与异常类别，不打印异常 message/堆栈
            // （可能携带 SQL 与绑定参数值；P016-B04 11.b M0 取证 evidence §3.5）
            log.warn("数据库连接不可用，API 返回 503：method={} uri={} cause={}",
                    httpRequest.getMethod(), httpRequest.getRequestURI(),
                    failure.getClass().getName());
            httpResponse.resetBuffer();
            httpResponse.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            httpResponse.setCharacterEncoding(StandardCharsets.UTF_8.name());
            httpResponse.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            objectMapper.writeValue(httpResponse.getOutputStream(),
                    InfrastructureFailureSupport.serviceUnavailableProblem());
        }
    }

    private static void rethrow(Exception failure) throws IOException, ServletException {
        if (failure instanceof IOException ioException) {
            throw ioException;
        }
        if (failure instanceof ServletException servletException) {
            throw servletException;
        }
        if (failure instanceof RuntimeException runtimeException) {
            throw runtimeException;
        }
        throw new ServletException(failure);
    }
}
