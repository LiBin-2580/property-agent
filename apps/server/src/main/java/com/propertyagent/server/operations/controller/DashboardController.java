package com.propertyagent.server.operations.controller;

import com.propertyagent.server.operations.application.DashboardBriefingExportService;
import com.propertyagent.server.operations.application.DashboardOperationsService;
import com.propertyagent.server.operations.application.DashboardQueryService;
import com.propertyagent.server.operations.dto.DashboardOperationsResponse;
import com.propertyagent.server.operations.dto.DashboardSummaryResponse;
import com.propertyagent.server.shared.RequestScopeGuard;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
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
    private final DashboardBriefingExportService briefingExportService;
    private final DashboardOperationsService operationsService;

    public DashboardController(DashboardQueryService dashboardQueryService,
                               DashboardBriefingExportService briefingExportService,
                               DashboardOperationsService operationsService) {
        this.dashboardQueryService = dashboardQueryService;
        this.briefingExportService = briefingExportService;
        this.operationsService = operationsService;
    }

    @GetMapping("/summary")
    public DashboardSummaryResponse getSummary() {
        return dashboardQueryService.getSummary();
    }

    @GetMapping("/operations")
    public ResponseEntity<DashboardOperationsResponse> getOperations(
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expectedScope) {
        RequestScopeGuard.requireMatch(expectedScope, "FORBIDDEN", "当前会话与总览请求的范围不一致");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(operationsService.getOperations());
    }

    @PostMapping("/summary/export")
    public ResponseEntity<byte[]> exportBriefing(
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expectedScope) {
        RequestScopeGuard.requireMatch(expectedScope, "DASHBOARD_SESSION_CHANGED", "当前会话与简报导出请求的范围不一致");
        var file = briefingExportService.export();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.filename()).build().toString())
                .body(file.csv());
    }
}
