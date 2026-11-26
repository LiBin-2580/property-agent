package com.propertyagent.server.agentbridge.modelsetting;

import com.propertyagent.server.identity.api.RepairerQueryService;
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
import java.util.Map;
import java.util.UUID;

/**
 * Durable staff workflow: role and data projections stay in Java, model decisions stay in Runtime.
 */
@Component
public class DispatchAdviceWorker {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final DispatchAdviceService advice;
    private final AssistantModelService admission;
    private final AssistantModelCatalog catalog;
    private final AssistantModelRuntime runtime;
    private final AuditEventService audit;
    private final AssistantTaskSlots slots;

    public DispatchAdviceWorker(
            JdbcTemplate db,
            TransactionTemplate tx,
            DispatchAdviceService advice,
            AssistantModelService admission,
            AssistantModelCatalog catalog,
            AssistantModelRuntime runtime,
            AuditEventService audit,
            @Value("${app.background-dispatchers.scheduling-enabled:true}") boolean scheduled) {
        this.db = db;
        this.tx = tx;
        this.advice = advice;
        this.admission = admission;
        this.catalog = catalog;
        this.runtime = runtime;
        this.audit = audit;
        this.slots = new AssistantTaskSlots("dispatch-advice", scheduled);
    }

    @PreDestroy
    public void close() {
        slots.close();
    }

    @Scheduled(fixedDelay = 400)
    public void tick() {
        slots.submit(this::dispatchOne);
    }

    private record Key(UUID run, TenantContext scope) {}

    private record State(
            Key key,
            String stage,
            String phase,
            String model,
            long revision,
            Boolean observed,
            String decision,
            boolean expired,
            String deployment,
            String capabilities,
            Instant acceptedAt) {}

    private record Attempt(State state, UUID id, String permittedAction) {}

    public void dispatchOne() {
        var attempt = tx.execute(status -> advance());
        if (attempt == null) return;
        var state = attempt.state();
        var reply =
                runtime.decide(
                        state.key().run(),
                        state.model(),
                        state.revision(),
                        state.phase(),
                        state.observed(),
                        attempt.permittedAction(),
                        state.deployment(),
                        state.acceptedAt());
        tx.executeWithoutResult(
                status -> {
                    var key = state.key();
                    try (var ignored = TenantContext.bind(key.scope())) {
                        admission.setScope(key.scope());
                        var valid =
                                db.queryForList(
                                        """
SELECT run_id FROM assistant_dispatch_advice WHERE run_id=? AND stage='SENDING'
  AND attempt_id=? AND started_at>clock_timestamp()-interval '60 seconds' FOR UPDATE
""",
                                        UUID.class,
                                        key.run(),
                                        attempt.id());
                        if (valid.isEmpty()) return;
                        var failure = eligibility(key.scope(), state);
                        if (failure == null) failure = reply.failure();
                        if (failure == null && !attempt.permittedAction().equals(reply.action()))
                            failure = AssistantFailure.INVALID_MODEL_OUTPUT;
                        if (failure != null) {
                            finish(state, failure, null);
                        } else {
                            db.update(
                                    """
UPDATE assistant_dispatch_advice SET stage='READY_TOOL',decision=?,attempt_id=NULL,started_at=NULL
 WHERE run_id=?
""",
                                    reply.action(),
                                    key.run());
                            stepEvent(state, "DISPATCH_ADVICE_DECISION_CONFIRMED", reply.action());
                        }
                    }
                });
    }

    private static String permittedAction(State s) {
        if ("CHECK_PENDING".equals(s.phase())) return "CHECK_PENDING";
        return Boolean.TRUE.equals(s.observed()) ? "LIST_CANDIDATES" : "FINISH";
    }

    private AssistantFailure eligibility(TenantContext scope, State state) {
        if (!admission.canReadAdvice(scope)) return AssistantFailure.ACCESS_CHANGED;
        if (!advice.permits(scope)) return AssistantFailure.POLICY_DENIED;
        if (!catalog.permitsExisting(state.model())) return AssistantFailure.MODEL_UNAVAILABLE;
        if (state.capabilities() != null
                && !state.capabilities().equals(catalog.capabilityFingerprint(state.model())))
            return AssistantFailure.DEPLOYMENT_CHANGED;
        return null;
    }

    private Attempt advance() {
        var keys =
                db.query(
                        "SELECT * FROM assistant_claim_dispatch_advice_v2()",
                        (r, n) ->
                                new Key(
                                        r.getObject(1, UUID.class),
                                        new TenantContext(
                                                r.getObject(2, UUID.class),
                                                r.getObject(3, UUID.class),
                                                r.getObject(4, UUID.class))));
        if (keys.isEmpty()) return null;
        var key = keys.get(0);
        try (var ignored = TenantContext.bind(key.scope())) {
            admission.setScope(key.scope());
            var s =
                    db.queryForObject(
                            """
SELECT d.stage,d.phase,t.model_id,t.model_config_revision,d.has_pending,d.decision,
       d.created_at<clock_timestamp()-interval '120 seconds', t.deployment_fingerprint,t.capability_fingerprint,
       t.created_at
  FROM assistant_dispatch_advice d JOIN assistant_turn t ON t.turn_id=d.run_id WHERE d.run_id=?
""",
                            (r, n) ->
                                    new State(
                                            key,
                                            r.getString(1),
                                            r.getString(2),
                                            r.getString(3),
                                            r.getLong(4),
                                            r.getObject(5, Boolean.class),
                                            r.getString(6),
                                            r.getBoolean(7),
                                            r.getString(8),
                                            r.getString(9),
                                            r.getTimestamp(10).toInstant()),
                            key.run());
            var failure = eligibility(key.scope(), s);
            if ("SENDING".equals(s.stage())) failure = AssistantFailure.RESULT_UNKNOWN;
            else if (s.expired()) failure = AssistantFailure.EXPIRED;
            if (failure != null) {
                finish(s, failure, null);
                return null;
            }
            if ("READY_TOOL".equals(s.stage())) {
                applyDecision(s);
                return null;
            }
            UUID attempt = UUID.randomUUID();
            String permitted = permittedAction(s);
            db.update(
                    """
UPDATE assistant_dispatch_advice SET stage='SENDING',attempt_id=?,permitted_action=?,started_at=clock_timestamp()
 WHERE run_id=? AND stage='READY_DECISION'
""",
                    attempt,
                    permitted,
                    key.run());
            return new Attempt(s, attempt, permitted);
        }
    }

    private void applyDecision(State s) {
        var key = s.key();
        if ("CHECK_PENDING".equals(s.decision())) {
            boolean pending = advice.pending(key.scope());
            db.update(
                    """
UPDATE assistant_dispatch_advice SET phase='SELECT_NEXT',stage='READY_DECISION',
    permitted_action=NULL,decision=NULL,has_pending=? WHERE run_id=?
""",
                    pending,
                    key.run());
            stepEvent(s, "DISPATCH_ADVICE_TOOL_READ", "CHECK_PENDING");
        } else {
            UUID[] ids = null;
            if ("LIST_CANDIDATES".equals(s.decision())) {
                if (advice.pending(key.scope())) {
                    ids =
                            advice.candidates(key.scope()).stream()
                                    .map(RepairerQueryService.RepairerCandidate::id)
                                    .toArray(UUID[]::new);
                    stepEvent(s, "DISPATCH_ADVICE_TOOL_READ", "LIST_CANDIDATES");
                } else {
                    stepEvent(s, "DISPATCH_ADVICE_TOOL_SKIPPED", "LIST_CANDIDATES");
                }
            }
            finish(s, null, ids);
        }
    }

    private void stepEvent(State state, String event, String operation) {
        appendAudit(
                state,
                event,
                AuditEventService.RESULT_SUCCESS,
                Map.of(
                        "phase",
                        state.phase(),
                        "operation",
                        operation,
                        "modelId",
                        state.model(),
                        "modelConfigRevision",
                        state.revision()));
    }

    private void finish(State state, AssistantFailure reason, UUID[] ids) {
        var key = state.key();
        db.update(
                """
UPDATE assistant_dispatch_advice SET phase='DONE',stage=?,failure_reason=?,candidate_ids=?,
    permitted_action=NULL,decision=NULL,attempt_id=NULL,started_at=NULL,finished_at=clock_timestamp()
 WHERE run_id=?
""",
                reason == null ? "SUCCEEDED" : "FAILED",
                reason == null ? null : reason.name(),
                ids,
                key.run());
        appendAudit(
                state,
                "DISPATCH_ADVICE_FINISHED",
                reason == null
                        ? AuditEventService.RESULT_SUCCESS
                        : AuditEventService.RESULT_FAILURE,
                Map.of(
                        "modelId",
                        state.model(),
                        "modelConfigRevision",
                        state.revision(),
                        "outcome",
                        reason == null ? "SUCCEEDED" : reason.name()));
    }

    private void appendAudit(
            State state, String event, String result, Map<String, Object> details) {
        var key = state.key();
        audit.append(
                new OperationsEvent(
                        UUID.randomUUID(),
                        key.scope().tenantId(),
                        key.scope().communityId(),
                        Instant.now(),
                        AuditEventService.DOMAIN_AGENT,
                        AuditEventService.ACTOR_SYSTEM,
                        null,
                        null,
                        null,
                        event,
                        null,
                        "ASSISTANT_TURN",
                        key.run(),
                        null,
                        null,
                        result,
                        null,
                        null,
                        details));
    }
}
