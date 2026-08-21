package com.propertyagent.server.agentbridge.application;

/**
 * Runtime 瞬时不可用异常（连接/超时/5xx/429）。
 *
 * <p>Dispatcher 收到此异常后退避重试（租约过期自动重领）。</p>
 */
public class RuntimeUnavailableException extends RuntimeException {

    public RuntimeUnavailableException(String message) {
        super(message);
    }

    public RuntimeUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
