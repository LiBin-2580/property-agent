package com.propertyagent.server.identity.controller;

import com.propertyagent.server.identity.api.RepairerQueryService.RepairerCandidate;
import com.propertyagent.server.identity.application.RepairerQueryServiceImpl;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 人工派单只读候选，不暴露内部账号详情。 */
@RestController
public class RepairerCandidateController {
    private final RepairerQueryServiceImpl repairers;

    public RepairerCandidateController(RepairerQueryServiceImpl repairers) {
        this.repairers = repairers;
    }

    @GetMapping("/api/v1/work-orders/repairer-candidates")
    public List<RepairerCandidate> listWorkOrderRepairerCandidates() {
        return repairers.listAssignmentCandidates();
    }
}
