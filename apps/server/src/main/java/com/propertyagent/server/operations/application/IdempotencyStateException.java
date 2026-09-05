package com.propertyagent.server.operations.application;

/**
 * 幂等记录状态异常（complete 返回 0、响应快照缺失等）。
 */
public class IdempotencyStateException extends RuntimeException {

    public IdempotencyStateException(String message, Throwable cause) {
        super(message, cause);
    }
}
