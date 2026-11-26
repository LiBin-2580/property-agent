package com.propertyagent.server.agentbridge.modelsetting;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.propertyagent.server.identity.api.RepairerQueryService;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import com.propertyagent.server.workorder.api.WorkOrderQueryService;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class DispatchAdviceService {
    private final JdbcTemplate db;
    private final AssistantModelService admission;
    private final WorkOrderQueryService orders;
    private final RepairerQueryService repairers;
    private final Set<String> permittedScopes;

    public DispatchAdviceService(
            JdbcTemplate db,
            AssistantModelService admission,
            WorkOrderQueryService orders,
            RepairerQueryService repairers,
            @Value("${P017_DISPATCH_ADVICE_ENABLED:false}") boolean enabled,
            @Value("${P017_DISPATCH_ADVICE_SCOPES:}") String scopes) {
        this.db = db;
        this.admission = admission;
        this.orders = orders;
        this.repairers = repairers;
        this.permittedScopes = enabled ? parseScopes(scopes) : Set.of();
    }

    private static Set<String> parseScopes(String input) {
        Set<String> result = new HashSet<>();
        for (String token : input.split(",", -1)) {
            String[] pair = token.trim().split("/", -1);
            if (pair.length != 2) return Set.of();
            try {
                String canonical = UUID.fromString(pair[0]) + "/" + UUID.fromString(pair[1]);
                if (!canonical.equalsIgnoreCase(token.trim())) return Set.of();
                result.add(canonical);
            } catch (IllegalArgumentException e) {
                return Set.of();
            }
        }
        return Set.copyOf(result);
    }

    public record Context(String sessionContext, boolean enabled) {}

    public record Current(
            boolean hasPendingAssignment, List<String> candidateNames, Instant readAt) {}

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Current current(TenantContext scope) {
        requireStaff(scope);
        boolean hasPending = pending(scope);
        var names =
                hasPending
                        ? candidates(scope).stream()
                                .map(RepairerQueryService.RepairerCandidate::name)
                                .sorted()
                                .toList()
                        : List.<String>of();
        return new Current(hasPending, names, Instant.now());
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record View(
            UUID turnId,
            String modelId,
            long modelConfigRevision,
            String status,
            String phase,
            Boolean hasPendingAssignment,
            Boolean currentHasPendingAssignment,
            List<String> candidateNames,
            String candidateLookupStatus,
            AssistantFailure failureReason) {}

    boolean permits(TenantContext scope) {
        return permittedScopes.contains(scope.tenantId() + "/" + scope.communityId());
    }

    @Transactional
    public Context context(TenantContext scope, String session) {
        requireStaff(scope);
        return new Context(session, permits(scope));
    }

    @Transactional
    public View accept(TenantContext scope, UUID key) {
        requireStaff(scope);
        var turn = admission.register(scope, key, "DISPATCH_ADVICE", null, null, permits(scope));
        if (turn.fresh()) {
            db.update(
                    """
                    INSERT INTO assistant_dispatch_advice(run_id,tenant_id,community_id,actor_id)
                    VALUES (?,?,?,?)
                    """,
                    turn.turnId(),
                    scope.tenantId(),
                    scope.communityId(),
                    scope.operatorId());
            admission.record(
                    scope,
                    "DISPATCH_ADVICE_ACCEPTED",
                    "ASSISTANT_TURN",
                    turn.turnId(),
                    java.util.Map.of(
                            "modelId", turn.modelId(), "modelConfigRevision", turn.revision()));
        }
        return read(scope, turn.turnId());
    }

    @Transactional
    public View get(TenantContext scope, UUID turnId) {
        requireStaff(scope);
        return read(scope, turnId);
    }

    @Transactional
    public AssistantModelService.Receipt receipt(TenantContext scope, UUID requestKey) {
        requireStaff(scope);
        return admission.receipt(scope, requestKey, "DISPATCH_ADVICE");
    }

    private void requireStaff(TenantContext scope) {
        if (!admission.canReadAdvice(scope)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "需要本小区客服或管理员权限");
        }
    }

    boolean pending(TenantContext scope) {
        return orders.hasPendingAssignment(scope.tenantId(), scope.communityId());
    }

    List<RepairerQueryService.RepairerCandidate> candidates(TenantContext scope) {
        return repairers.listActiveRepairers(scope.tenantId(), scope.communityId());
    }

    private record Row(
            String model,
            long revision,
            String phase,
            String stage,
            Boolean observed,
            UUID[] ids,
            String failure) {}

    private View read(TenantContext scope, UUID id) {
        var rows =
                db.query(
                        """
SELECT t.model_id,t.model_config_revision,d.phase,d.stage,d.has_pending,
       d.candidate_ids,d.failure_reason
  FROM assistant_dispatch_advice d JOIN assistant_turn t ON t.turn_id=d.run_id
 WHERE d.tenant_id=? AND d.community_id=? AND d.actor_id=? AND d.run_id=?
""",
                        (row, n) ->
                                new Row(
                                        row.getString(1),
                                        row.getLong(2),
                                        row.getString(3),
                                        row.getString(4),
                                        row.getObject(5, Boolean.class),
                                        row.getArray(6) == null
                                                ? null
                                                : (UUID[]) row.getArray(6).getArray(),
                                        row.getString(7)),
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        id);
        if (rows.isEmpty())
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未找到本次派单建议");
        var row = rows.get(0);
        String status =
                switch (row.stage()) {
                    case "SUCCEEDED", "FAILED" -> row.stage();
                    case "READY_DECISION" ->
                            "CHECK_PENDING".equals(row.phase()) ? "QUEUED" : "RUNNING";
                    default -> "RUNNING";
                };
        Boolean current = null;
        List<String> names = null;
        String lookup = null;
        if ("SUCCEEDED".equals(status)) {
            if (Boolean.TRUE.equals(row.observed())) {
                lookup = row.ids() == null ? "SKIPPED_QUEUE_CLEARED" : "READ";
            }
            current = pending(scope);
            if (current && row.ids() != null) {
                Set<UUID> saved = Set.copyOf(Arrays.asList(row.ids()));
                names =
                        candidates(scope).stream()
                                .filter(c -> saved.contains(c.id()))
                                .map(RepairerQueryService.RepairerCandidate::name)
                                .sorted()
                                .toList();
            }
        }
        return new View(
                id,
                row.model(),
                row.revision(),
                status,
                row.phase(),
                row.observed(),
                current,
                names,
                lookup,
                row.failure() == null ? null : AssistantFailure.valueOf(row.failure()));
    }
}
