package com.propertyagent.server.agentbridge.application;

import org.springframework.http.HttpStatus;
import com.propertyagent.server.shared.BusinessException;

/**
 * 幂等响应反序列化失败时抛出。
 * 表示存储的响应快照损坏，客户端应使用新 key 重试。
 */
public class IdempotencyStateException extends BusinessException {
    public IdempotencyStateException(String message, Throwable cause) {
        super("IDEMPOTENCY_STATE_ERROR", HttpStatus.INTERNAL_SERVER_ERROR, message);
        initCause(cause);
    }
}
