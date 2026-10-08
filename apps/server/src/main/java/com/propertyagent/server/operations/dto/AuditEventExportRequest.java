package com.propertyagent.server.operations.dto;

/** 审计事件 CSV 导出筛选；具体时间区间校验在应用服务中执行以便记录审计结果。 */
public record AuditEventExportRequest(
        String from,
        String to,
        String businessDomain,
        String objectType,
        String objectId,
        String actorType,
        String actorId,
        String action,
        String riskLevel,
        String result,
        String correlationId
) {
}
