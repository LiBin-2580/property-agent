package com.propertyagent.server.operations.dto;

import java.util.List;

/**
 * 失败任务分页响应（API Contract FailedTaskPage，M8-3d）。
 */
public record FailedTaskPage(
        long offset,
        long limit,
        long total,
        List<FailedTaskResponse> items
) {}
