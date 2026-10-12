package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;

import java.time.Duration;

/** 单次同步导入的 15 秒处理预算（不含客户端上传传输时间）。 */
public final class DocumentImportRequestBudget {

    public static final Duration TOTAL_BUDGET = Duration.ofSeconds(15);
    private final long deadlineNanos;

    public DocumentImportRequestBudget() {
        this(TOTAL_BUDGET);
    }

    DocumentImportRequestBudget(Duration budget) {
        this.deadlineNanos = System.nanoTime() + budget.toNanos();
    }

    public long remainingMillis() {
        return Math.max(0, Duration.ofNanos(Math.max(0, deadlineNanos - System.nanoTime())).toMillis());
    }

    public long requireRemainingMillis(long reserveMillis) {
        long available = remainingMillis() - reserveMillis;
        if (available <= 0) {
            throw new BusinessException("IMPORT_STORAGE_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "导入处理超出 15 秒预算，请稍后使用新的幂等键重试");
        }
        return available;
    }

    public int transactionTimeoutSeconds() {
        long availableSeconds = remainingMillis() / 1000;
        if (availableSeconds < 1) {
            throw new BusinessException("IMPORT_STORAGE_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "导入处理超出 15 秒预算，请稍后使用新的幂等键重试");
        }
        return (int) Math.min(5, availableSeconds);
    }
}
