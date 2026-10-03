package com.propertyagent.server.operations.application;

import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;

/** 公告限频，向调用方提供重试秒数。 */
public class NotificationRateLimitException extends BusinessException {
    private final long retryAfter;
    public NotificationRateLimitException(long retryAfter) {
        super("NOTIFICATION_RATE_LIMITED", HttpStatus.TOO_MANY_REQUESTS, "公告发送过于频繁，请稍后再试");
        this.retryAfter = retryAfter;
    }
    public long retryAfter() { return retryAfter; }
}
