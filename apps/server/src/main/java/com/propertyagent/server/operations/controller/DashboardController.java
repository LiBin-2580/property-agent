package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.DashboardQueryService;
import com.propertyagent.server.operations.dto.DashboardSummaryResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dashboard 端点（M8-4d，GET /dashboard/summary）。
 *
 * <p>角色门禁见 SecurityConfig（ROLE-001/002/003/004）。
 * 各指标独立收集，失败指标为 null + unavailableMetrics。</p>
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardQueryService dashboardQueryService;

    public DashboardController(DashboardQueryService dashboardQueryService) {
        this.dashboardQueryService = dashboardQueryService;
    }

    @GetMapping("/summary")
    public DashboardSummaryResponse getSummary() {
        return dashboardQueryService.getSummary();
    }
}
