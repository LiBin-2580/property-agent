package com.propertyagent.server.operations.api;

/**
 * 审计事件幂等冲突：同一 eventId 已存在但 event_hash 不同。
 *
 * <p>表示来源尝试用相同 eventId 重放不同内容，属于编程错误或重放攻击。</p>
 */
public class AuditIdempotencyConflictException extends RuntimeException {

    public AuditIdempotencyConflictException(String message) {
        super(message);
    }
}
