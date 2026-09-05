package com.propertyagent.server.owner.controller;

import com.propertyagent.server.owner.application.OwnerDashboardService;
import com.propertyagent.server.owner.dto.OwnerDashboardSummary;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/owner")
public class OwnerDashboardController {

    private final OwnerDashboardService service;

    public OwnerDashboardController(OwnerDashboardService service) {
        this.service = service;
    }

    @GetMapping("/dashboard-summary")
    public OwnerDashboardSummary summary() {
        return service.summary();
    }
}
