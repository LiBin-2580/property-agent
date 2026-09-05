package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.WorkItemQueryService;
import com.propertyagent.server.operations.dto.WorkItemPage;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人待办端点（M8-4b，GET /my-work-items）。
 *
 * <p>角色门禁见 SecurityConfig（ROLE-001/002/003/004）。
 * 角色域裁剪在 QueryService 层执行。</p>
 */
@RestController
@RequestMapping("/api/v1/my-work-items")
public class WorkItemController {

    private final WorkItemQueryService queryService;

    public WorkItemController(WorkItemQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping
    public WorkItemPage listMyWorkItems(
            @RequestParam(defaultValue = "0") @Min(0) long offset,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) String status) {
        return queryService.listMyWorkItems(status, offset, limit);
    }
}
