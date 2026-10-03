package com.propertyagent.server.operations.dto;

import java.util.List;

/** 审计异常 Case 分页队列。 */
public record AuditExceptionCasePage(
        long offset,
        long limit,
        long total,
        List<AuditExceptionCaseListItem> items
) {}
