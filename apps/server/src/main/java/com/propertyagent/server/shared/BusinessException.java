package com.propertyagent.server.shared;

import org.springframework.http.HttpStatus;

/**
 * 业务异常（编码约定 §2.4）。
 *
 * <p>携带稳定错误码（契约 {@code ProblemDetails.code}），由全局异常处理器转换为
 * RFC 9457 Problem Details；禁止向客户端泄露堆栈、SQL 或内部路径。</p>
 */
public class BusinessException extends RuntimeException {

    private final String code;
    private final HttpStatus status;

    public BusinessException(String code, HttpStatus status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }
}