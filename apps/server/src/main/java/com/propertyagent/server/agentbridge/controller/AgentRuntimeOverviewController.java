package com.propertyagent.server.agentbridge.controller;

import com.propertyagent.server.agentbridge.application.AgentRuntimeOverviewService;
import com.propertyagent.server.shared.RequestScopeGuard;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AgentRuntimeOverviewController {
    private final AgentRuntimeOverviewService service;

    public AgentRuntimeOverviewController(AgentRuntimeOverviewService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/agent-controls/runtime-overview")
    public ResponseEntity<AgentRuntimeOverviewService.Overview> getAgentRuntimeOverview(
            @RequestHeader(name = RequestScopeGuard.OVERVIEW_HEADER, required = false) String expectedScope) {
        RequestScopeGuard.requireMatch(expectedScope, "FORBIDDEN", "当前会话与总览请求的范围不一致");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.getOverview());
    }
}
