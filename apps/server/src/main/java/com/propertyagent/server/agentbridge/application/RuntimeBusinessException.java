package com.propertyagent.server.agentbridge.application;

/**
 * Runtime 业务错误异常（401/403/409/422）。
 *
 * <p>Dispatcher 收到此异常后 markTerminal(FAILED) 不重试。</p>
 */
public class RuntimeBusinessException extends RuntimeException {

    private final int statusCode;
    private final String responseBody;

    public RuntimeBusinessException(int statusCode, String responseBody) {
        super("Runtime business error: status=" + statusCode + ", body=" + responseBody);
        this.statusCode = statusCode;
        this.responseBody = responseBody;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getResponseBody() {
        return responseBody;
    }
}
