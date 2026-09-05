package com.propertyagent.server.operations.dto;

import java.util.List;

/**
 * 审计事件分页响应（M8-5a）。
 */
public record AuditEventPage(
        long offset,
        long limit,
        long total,
        List<AuditEventResponse> items
) {}
