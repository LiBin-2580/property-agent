package com.propertyagent.server.shared;

/**
 * serviceAuth 认证失败（原因分类仅用于审计日志，不返回给客户端）。
 */
public class ServiceAuthException extends RuntimeException {

    private final String reason;

    public ServiceAuthException(String reason) {
        super(reason);
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
