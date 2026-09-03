package com.propertyagent.server.operations.dto;

import java.util.List;

/**
 * 个人待办分页响应（M8-4b）。
 */
public record WorkItemPage(
        long offset,
        long limit,
        long total,
        List<WorkItemBrief> items
) {}
