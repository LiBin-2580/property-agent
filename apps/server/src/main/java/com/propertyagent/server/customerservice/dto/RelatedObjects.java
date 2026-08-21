package com.propertyagent.server.customerservice.dto;

import java.util.List;

/**
 * 关联对象响应（契约 RelatedObjects，M3 恒空数组，M4+ 接线）。
 */
public record RelatedObjects(
        List<String> workOrderIds,
        List<String> billIds,
        List<String> collectionTaskIds,
        List<String> disputeIds) {
}