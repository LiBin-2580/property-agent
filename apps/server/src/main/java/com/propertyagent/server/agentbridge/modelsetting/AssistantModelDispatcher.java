package com.propertyagent.server.agentbridge.modelsetting;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.TenantContext;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class AssistantModelDispatcher {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final AssistantModelService service;
    private final AssistantModelCatalog catalog;
    private final AssistantModelRuntime runtime;
    private final AuditEventService audit;
    private final AssistantTaskSlots slots;

    public AssistantModelDispatcher(
            JdbcTemplate db,
            TransactionTemplate tx,
            AssistantModelService service,
            AssistantModelCatalog catalog,
            AssistantModelRuntime runtime,
            AuditEventService audit,
            @Value("${app.background-dispatchers.scheduling-enabled:true}") boolean scheduled) {
        this.db = db;
        this.tx = tx;
        this.service = service;
        this.catalog = catalog;
        this.runtime = runtime;
        this.audit = audit;
        this.slots = new AssistantTaskSlots("model-check", scheduled);
    }

    @PreDestroy
    public void close() {
        slots.close();
    }

    @Scheduled(fixedDelay = 1000)
    public void tick() {
        slots.submit(this::dispatchOne);
    }

    public void dispatchOne() {
        var work = tx.execute(status -> claim());
        if (work == null) return;
        try (var ignored = TenantContext.bind(work.scope())) {
            // Claim was committed first. A process loss ends this attempt; no consumer resends a
            // RUNNING row.
            AssistantModelRuntime.Receipt receipt;
            if (work.capturesDeployment()) {
                receipt = runtime.checkCandidate(work.id(), work.model(), work.revision());
            } else if (work.candidate()) {
                receipt = runtime.checkLegacyCandidate(work.id(), work.model(), work.revision());
            } else {
                receipt =
                        runtime.probe(
                                work.id(),
                                work.model(),
                                work.revision(),
                                work.deployment(),
                                work.acceptedAt());
            }
            var failure =
                    receipt.failure() == null
                                    && work.capturesDeployment()
                                    && !AssistantModelRuntime.validFingerprint(
                                            receipt.deploymentFingerprint())
                            ? AssistantFailure.RESULT_UNKNOWN
                            : receipt.failure();
            tx.executeWithoutResult(
                    status -> finish(work, failure, receipt.deploymentFingerprint()));
        }
    }

    private record Keys(UUID run, UUID tenant, UUID community, UUID actor) {}

    private record Work(
            UUID id,
            TenantContext scope,
            String model,
            long revision,
            boolean candidate,
            int protocol,
            String deployment,
            String capabilities,
            Instant acceptedAt) {
        boolean capturesDeployment() {
            return candidate && protocol == 2;
        }
    }

    private Work claim() {
        List<Keys> candidates =
                db.query(
                        """
SELECT run_id,tenant_id,community_id,actor_id FROM assistant_claim_model_check_v2()
""",
                        (r, n) ->
                                new Keys(
                                        r.getObject(1, UUID.class),
                                        r.getObject(2, UUID.class),
                                        r.getObject(3, UUID.class),
                                        r.getObject(4, UUID.class)));
        if (candidates.isEmpty()) return null;
        var key = candidates.get(0);
        var scope = new TenantContext(key.tenant(), key.community(), key.actor());
        try (var ignored = TenantContext.bind(scope)) {
            boolean manager = service.isManager(scope);
            var turn =
                    db.queryForMap(
                            """
SELECT model_id,model_config_revision,purpose,gateway_protocol,deployment_fingerprint,capability_fingerprint,created_at FROM assistant_turn
WHERE turn_id=? AND tenant_id=? AND community_id=? AND actor_id=?
""",
                            key.run(),
                            key.tenant(),
                            key.community(),
                            key.actor());
            String model = (String) turn.get("model_id");
            long revision = ((Number) turn.get("model_config_revision")).longValue();
            int claimed =
                    db.update(
                            """
UPDATE assistant_gateway_run SET status='RUNNING',started_at=clock_timestamp()
WHERE run_id=? AND status='QUEUED' AND created_at>clock_timestamp()-interval '60 seconds'
""",
                            key.run());
            boolean candidate = "CANDIDATE_CHECK".equals(turn.get("purpose"));
            var work =
                    new Work(
                            key.run(),
                            scope,
                            model,
                            revision,
                            candidate,
                            ((Number) turn.get("gateway_protocol")).intValue(),
                            (String) turn.get("deployment_fingerprint"),
                            (String) turn.get("capability_fingerprint"),
                            ((java.sql.Timestamp) turn.get("created_at")).toInstant());
            AssistantFailure reason = null;
            if (claimed == 0) {
                String status =
                        db.queryForObject(
                                "SELECT status FROM assistant_gateway_run WHERE run_id=?",
                                String.class,
                                key.run());
                reason =
                        "RUNNING".equals(status)
                                ? AssistantFailure.RESULT_UNKNOWN
                                : AssistantFailure.EXPIRED;
            } else if (!manager) {
                reason = AssistantFailure.ACCESS_CHANGED;
            } else if (work.capabilities() != null
                    && !work.capabilities().equals(catalog.capabilityFingerprint(model))) {
                reason = AssistantFailure.DEPLOYMENT_CHANGED;
            } else if (!(candidate
                    ? catalog.permitsExisting(model)
                    : catalog.permitsDiagnostic(model))) {
                reason = AssistantFailure.MODEL_UNAVAILABLE;
            }
            if (reason != null) {
                finish(work, reason, null);
                return null;
            }
            return work;
        }
    }

    private void finish(Work work, AssistantFailure failure, String fingerprint) {
        boolean success = failure == null;
        var scope = work.scope();
        service.setScope(scope);
        int updated =
                db.update(
                        """
UPDATE assistant_gateway_run SET status=?,failure_reason=?,finished_at=clock_timestamp(),
    verified_deployment_fingerprint=?,verified_capability_fingerprint=?
WHERE run_id=? AND tenant_id=? AND community_id=? AND actor_id=? AND status IN ('QUEUED','RUNNING')
""",
                        success ? "SUCCEEDED" : "FAILED",
                        failure == null ? null : failure.name(),
                        work.capturesDeployment() && success ? fingerprint : null,
                        work.capturesDeployment() && success
                                ? catalog.capabilityFingerprint(work.model())
                                : null,
                        work.id(),
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId());
        if (updated == 1)
            audit.append(
                    new OperationsEvent(
                            UUID.randomUUID(),
                            scope.tenantId(),
                            scope.communityId(),
                            Instant.now(),
                            AuditEventService.DOMAIN_AGENT,
                            AuditEventService.ACTOR_SYSTEM,
                            null,
                            null,
                            null,
                            "MODEL_CHECK_FINISHED",
                            null,
                            "ASSISTANT_TURN",
                            work.id(),
                            null,
                            null,
                            success
                                    ? AuditEventService.RESULT_SUCCESS
                                    : AuditEventService.RESULT_FAILURE,
                            null,
                            null,
                            Map.of(
                                    "modelId",
                                    work.model(),
                                    "modelConfigRevision",
                                    work.revision(),
                                    "outcome",
                                    success ? "SUCCEEDED" : failure.name())));
    }
}
