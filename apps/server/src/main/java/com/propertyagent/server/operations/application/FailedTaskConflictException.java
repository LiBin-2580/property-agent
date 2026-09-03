package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.dto.FailedTaskResponse;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * 失败任务冲突异常（M8-3e），携带最新 FailedTaskResponse 快照。
 *
 * <p>三类冲突统一使用此异常：VERSION_CONFLICT / STATE_CONFLICT / IDEMPOTENCY_CONFLICT。
 * 前端可用 current 字段直接刷新列表。</p>
 */
public class FailedTaskConflictException extends BusinessException {

    private final String conflictType;
    private final FailedTaskResponse current;

    public FailedTaskConflictException(String conflictType, String detail, FailedTaskResponse current) {
        super(conflictType, HttpStatus.CONFLICT, detail);
        this.conflictType = conflictType;
        this.current = current;
    }

    public String getConflictType() { return conflictType; }
    public FailedTaskResponse getCurrent() { return current; }
}
