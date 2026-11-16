package com.propertyagent.server.agentbridge.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.propertyagent.server.agentbridge.application.RuntimeOperationsSnapshot.AgentType;
import com.propertyagent.server.identity.api.CurrentActorService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;

@Service
public class AgentRuntimeOverviewService {

    private static final Logger log = LoggerFactory.getLogger(AgentRuntimeOverviewService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int TREND_DAYS = 7;

    private final CurrentActorService actors;
    private final RuntimeClient runtime;
    private final Thresholds thresholds;

    public AgentRuntimeOverviewService(
            CurrentActorService actors,
            RuntimeClient runtime,
            @Value("${app.agent-ops.failure-window-minutes:15}") int failureWindowMinutes,
            @Value("${app.agent-ops.failure-count-threshold:3}") long failureCountThreshold,
            @Value("${app.agent-ops.running-age-seconds:60}") int runningAgeSeconds) {
        this.actors = actors;
        this.runtime = runtime;
        this.thresholds = new Thresholds(failureWindowMinutes, failureCountThreshold, runningAgeSeconds);
    }

    public Overview getOverview() {
        TenantContext scope = TenantContext.current();
        if (scope == null || scope.tenantId() == null || scope.communityId() == null) {
            throw unauthenticated();
        }
        var actor = actors.currentInternalActor().orElseThrow(AgentRuntimeOverviewService::unauthenticated);
        List<AgentType> types = visibleTypes(actor.roles());
        if (types.isEmpty()) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前角色无权查看 Agent 运维概览");
        }

        RuntimeOperationsSnapshot snapshot;
        try {
            var request = new RuntimeOperationsSnapshot.Request(scope.tenantId(), scope.communityId(), types,
                    thresholds.failureWindowMinutes(), thresholds.runningAgeSeconds());
            snapshot = runtime.readRuntimeOperationsSnapshot(request);
        } catch (RuntimeUnavailableException ex) {
            return unavailable();
        }
        if (!validSnapshot(snapshot, types)) {
            log.warn("runtime_operations_snapshot_invalid");
            return unavailable();
        }

        List<Alert> alerts = new ArrayList<>();
        if (snapshot.recentFailures() >= thresholds.failureCountThreshold()) {
            alerts.add(Alert.RECENT_FAILURE_LIMIT);
        }
        if (snapshot.longRunning() > 0) {
            alerts.add(Alert.RUNNING_AGE_LIMIT);
        }
        return new Overview(Availability.AVAILABLE, thresholds, snapshot, List.copyOf(alerts));
    }

    private static List<AgentType> visibleTypes(List<String> roles) {
        if (roles == null) {
            return List.of();
        }
        if (roles.contains("ROLE-001")) {
            return List.of(AgentType.values());
        }
        EnumSet<AgentType> allowed = EnumSet.noneOf(AgentType.class);
        if (roles.contains("ROLE-002")) {
            allowed.add(AgentType.CUSTOMER_SERVICE);
        }
        if (roles.contains("ROLE-003")) {
            allowed.add(AgentType.COLLECTION);
        }
        return List.copyOf(allowed);
    }

    private static boolean validSnapshot(RuntimeOperationsSnapshot snapshot, List<AgentType> types) {
        if (snapshot == null || snapshot.observedAt() == null || snapshot.agentTypes() == null
                || snapshot.agentTypes().size() != types.size()
                || !new HashSet<>(snapshot.agentTypes()).containsAll(types)
                || !validCount(snapshot.recentFailures()) || !validCount(snapshot.longRunning())) {
            return false;
        }
        var counts = snapshot.activeRuns();
        if (counts == null || !validCount(counts.queued()) || !validCount(counts.running())
                || !validCount(counts.waitingApproval()) || !validCount(counts.waitingHuman())
                || snapshot.longRunning() > counts.running()) {
            return false;
        }
        var days = snapshot.dailyRuns();
        if (days == null || days.size() != TREND_DAYS) {
            return false;
        }
        LocalDate firstDay;
        try {
            firstDay = snapshot.observedAt().atZone(SHANGHAI).toLocalDate().minusDays(TREND_DAYS - 1L);
        } catch (DateTimeException ex) {
            return false;
        }
        for (int i = 0; i < TREND_DAYS; i++) {
            var entry = days.get(i);
            if (entry == null || !firstDay.plusDays(i).equals(entry.date()) || !validCount(entry.count())) {
                return false;
            }
        }
        return true;
    }

    private static boolean validCount(Long count) {
        return count != null && count >= 0;
    }

    private Overview unavailable() {
        return new Overview(Availability.UNAVAILABLE, thresholds, null, List.of(Alert.RUNTIME_UNAVAILABLE));
    }

    private static BusinessException unauthenticated() {
        return new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "请登录后查看 Agent 运维概览");
    }

    public enum Availability {
        AVAILABLE, UNAVAILABLE
    }

    public enum Alert {
        RUNTIME_UNAVAILABLE, RECENT_FAILURE_LIMIT, RUNNING_AGE_LIMIT
    }

    public record Thresholds(int failureWindowMinutes, long failureCountThreshold, int runningAgeSeconds) {
        public Thresholds {
            if (failureWindowMinutes < 1 || failureWindowMinutes > 1440) {
                throw new IllegalArgumentException("app.agent-ops.failure-window-minutes 必须在 1 至 1440 之间");
            }
            if (failureCountThreshold < 1) {
                throw new IllegalArgumentException("app.agent-ops.failure-count-threshold 必须大于等于 1");
            }
            if (runningAgeSeconds < 1 || runningAgeSeconds > 86400) {
                throw new IllegalArgumentException("app.agent-ops.running-age-seconds 必须在 1 至 86400 之间");
            }
        }
    }

    public record Overview(
            Availability availability,
            Thresholds thresholds,
            @JsonInclude(JsonInclude.Include.ALWAYS) RuntimeOperationsSnapshot snapshot,
            List<Alert> alerts) {
    }
}
