package com.propertyagent.server.agentbridge.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Runtime 运维聚合的服务间 DTO，只包含可展示的计数。 */
public record RuntimeOperationsSnapshot(
        Instant observedAt,
        List<AgentType> agentTypes,
        ActiveRuns activeRuns,
        List<DailyRun> dailyRuns,
        Long recentFailures,
        Long longRunning) {

    public enum AgentType {
        CUSTOMER_SERVICE, WORK_ORDER, COLLECTION
    }

    public record Request(
            UUID tenantId,
            UUID communityId,
            List<AgentType> agentTypes,
            int failureWindowMinutes,
            int runningAgeSeconds) {
    }

    public record ActiveRuns(Long queued, Long running, Long waitingApproval, Long waitingHuman) {
    }

    public record DailyRun(LocalDate date, Long count) {
    }
}
