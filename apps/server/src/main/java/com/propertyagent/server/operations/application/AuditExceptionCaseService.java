package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.dto.AuditExceptionCasePage;
import com.propertyagent.server.operations.dto.AuditExceptionCaseResponse;

import java.util.UUID;

/** 审计异常 Case 查询与人工处置（P016-B02-C05，仅 ROLE-001）。 */
public interface AuditExceptionCaseService {

    /** 从源事件建案；首次插入返回 created=true（201），已存在返回 false（200）。 */
    CreateResult createFromEvent(UUID eventId);

    AuditExceptionCasePage list(String status, UUID assigneeActorId, boolean unassigned, long offset, int limit);

    AuditExceptionCaseResponse get(UUID caseId);

    AuditExceptionCaseResponse claim(UUID caseId, long expectedVersion);

    AuditExceptionCaseResponse reassign(UUID caseId, long expectedVersion, UUID assigneeActorId);

    AuditExceptionCaseResponse close(UUID caseId, long expectedVersion, String resolution, String reason);

    AuditExceptionCaseResponse reopen(UUID caseId, long expectedVersion, String reason);

    record CreateResult(boolean created, AuditExceptionCaseResponse body) {}
}
