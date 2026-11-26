package com.propertyagent.server.agentbridge.modelsetting;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AssistantModelService {
    private static final String AMBIGUITY_MODEL = "deepseek-v4-pro";
    private final JdbcTemplate db;
    private final AssistantModelCatalog catalog;
    private final AuditEventService audit;
    private final boolean accepting;
    private final AssistantModelRuntime runtime;
    private final AssistantModelRuntimeStatusClient readiness;
    private final TransactionTemplate transactions;
    private final TransactionTemplate withoutCallerTransaction;

    public AssistantModelService(
            JdbcTemplate db,
            AssistantModelCatalog catalog,
            AuditEventService audit,
            AssistantModelRuntime runtime,
            AssistantModelRuntimeStatusClient readiness,
            TransactionTemplate transactions,
            @Value("${P017_MODEL_CHECK_ACCEPTING:true}") boolean accepting) {
        this.db = db;
        this.catalog = catalog;
        this.audit = audit;
        this.accepting = accepting;
        this.runtime = runtime;
        this.readiness = readiness;
        this.transactions = transactions;
        this.withoutCallerTransaction =
                new TransactionTemplate(transactions.getTransactionManager());
        this.withoutCallerTransaction.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    public record Setting(
            String modelId,
            long modelConfigRevision,
            List<AssistantModelCatalog.Choice> allowedModels,
            boolean currentDiagnosticAvailable,
            boolean deploymentBound,
            String sessionContext) {}

    public record Saved(String modelId, long modelConfigRevision, boolean changed) {}

    @com.fasterxml.jackson.annotation.JsonInclude(
            com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Turn(
            UUID turnId,
            String modelId,
            long modelConfigRevision,
            String status,
            AssistantFailure failureReason,
            Instant verificationExpiresAt) {}

    record Acceptance(UUID turnId, String modelId, long revision, boolean fresh) {}

    public record Receipt(UUID turnId) {}

    private record Binding(String modelId, long revision, String deployment, String capabilities) {}

    public record QueryLoopBinding(String modelId, long revision, String deployment) {}

    /** Bind against the same row/lock as model settings; caller already checked the staff-tool role. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public QueryLoopBinding bindQueryLoop(TenantContext scope) {
        return bindQueryLoop(scope, false, false);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public QueryLoopBinding bindQueryLoop(TenantContext scope, boolean preferPro, boolean nativeTools) {
        setScope(scope);
        var current = binding(scope, " FOR SHARE");
        if (!catalog.permitsQueryLoop(current.modelId(), true)) throw unavailable();
        if (current.capabilities() != null
                && !current.capabilities().equals(catalog.capabilityFingerprint(current.modelId())))
            throw deploymentChanged();
        if (preferPro && !AMBIGUITY_MODEL.equals(current.modelId())
                && catalog.permitsQueryLoop(AMBIGUITY_MODEL, true)
                && (!nativeTools || catalog.admissible(AMBIGUITY_MODEL)))
            return new QueryLoopBinding(AMBIGUITY_MODEL, current.revision(), null);
        return new QueryLoopBinding(current.modelId(), current.revision(), current.deployment());
    }

    private record Proof(String deployment, String capabilities) {}

    /**
     * Read the Runtime's local model readiness.
     *
     * <p>The caller check needs a transaction because the scoped role query uses transaction-local
     * RLS settings. The Runtime probe then runs after that transaction commits, so a slow or down
     * Runtime never holds a pooled database connection.
     */
    public AssistantModelRuntimeStatusClient.RuntimeStatus runtimeStatus(TenantContext scope) {
        transactions.executeWithoutResult(status -> requireManager(scope));
        return readiness.read();
    }

    @Transactional
    public Setting setting(TenantContext scope, String session) {
        requireManager(scope);
        var binding = binding(scope, "");
        return new Setting(
                binding.modelId(),
                binding.revision(),
                catalog.choices(),
                catalog.allowsNewDiagnostic(binding.modelId()),
                binding.deployment() != null,
                session);
    }

    public Saved save(
            TenantContext scope, long expectedRevision, String model, UUID verifiedTurnId) {
        // A profile request is internal and spends no model tokens. Never wait on Runtime
        // inside the normal settings transaction or before checking the caller and proof.
        Proof authorized =
                withoutCallerTransaction.execute(
                        ignored -> {
                            Proof proof =
                                    transactions.execute(
                                            status -> {
                                                Binding old =
                                                        currentForSave(
                                                                scope,
                                                                expectedRevision,
                                                                model,
                                                                " FOR SHARE");
                                                if (verifiedTurnId == null
                                                        && old.modelId().equals(model)) return null;
                                                return successfulProof(
                                                        scope,
                                                        expectedRevision,
                                                        model,
                                                        verifiedTurnId);
                                            });
                            if (proof == null) return null;
                            String live = runtime.deploymentProfile(model);
                            if (live == null) throw unavailable();
                            if (!live.equals(proof.deployment())) throw deploymentChanged();
                            return proof;
                        });
        if (authorized == null) return new Saved(model, expectedRevision, false);
        String live = authorized.deployment();
        return transactions.execute(
                status -> {
                    Binding old = currentForSave(scope, expectedRevision, model, " FOR UPDATE");
                    Proof proof = successfulProof(scope, expectedRevision, model, verifiedTurnId);
                    if (!authorized.equals(proof)
                            || !catalog.capabilityFingerprint(model).equals(proof.capabilities()))
                        throw deploymentChanged();
                    if (old.modelId().equals(model)
                            && live.equals(old.deployment())
                            && proof.capabilities().equals(old.capabilities()))
                        return new Saved(model, expectedRevision, false);
                    if (old.revision() == 9007199254740991L) throw unavailable();
                    long revision = old.revision() + 1;
                    db.update(
                            """
UPDATE assistant_model_setting SET model_id=?,version=?,updated_at=clock_timestamp(),updated_by=?,
       verified_turn_id=?,deployment_fingerprint=?,capability_fingerprint=?
 WHERE tenant_id=? AND community_id=?
""",
                            model,
                            revision,
                            scope.operatorId(),
                            verifiedTurnId,
                            live,
                            proof.capabilities(),
                            scope.tenantId(),
                            scope.communityId());
                    record(
                            scope,
                            "MODEL_SETTING_CHANGED",
                            "ASSISTANT_MODEL_SETTING",
                            scope.communityId(),
                            Map.of(
                                    "previousModelId",
                                    old.modelId(),
                                    "previousRevision",
                                    old.revision(),
                                    "modelId",
                                    model,
                                    "modelConfigRevision",
                                    revision));
                    return new Saved(model, revision, true);
                });
    }

    private Binding currentForSave(
            TenantContext scope, long expectedRevision, String model, String lock) {
        requireManager(scope);
        if (!catalog.available()) throw unavailable();
        var old = binding(scope, lock);
        if (old.revision() != expectedRevision)
            throw new BusinessException(
                    "MODEL_SETTING_VERSION_CONFLICT", HttpStatus.CONFLICT, "设置已被修改，请重新读取当前设置");
        if (!catalog.admissible(model))
            throw new BusinessException(
                    "MODEL_NOT_SELECTABLE", HttpStatus.UNPROCESSABLE_ENTITY, "所选型号当前不可用于员工任务");
        return old;
    }

    private Proof successfulProof(TenantContext scope, long revision, String model, UUID id) {
        if (id != null) {
            var rows =
                    db.query(
                            """
SELECT r.verified_deployment_fingerprint,r.verified_capability_fingerprint
  FROM assistant_turn t JOIN assistant_gateway_run r ON r.run_id=t.turn_id
 WHERE t.tenant_id=? AND t.community_id=? AND t.actor_id=? AND t.turn_id=?
   AND t.gateway_protocol=2 AND t.purpose='CANDIDATE_CHECK' AND t.model_id=?
   AND t.model_config_revision=? AND r.status='SUCCEEDED'
   AND r.verified_deployment_fingerprint IS NOT NULL
   AND r.finished_at>clock_timestamp()-interval '10 minutes'
""",
                            (r, n) -> new Proof(r.getString(1), r.getString(2)),
                            scope.tenantId(),
                            scope.communityId(),
                            scope.operatorId(),
                            id,
                            model,
                            revision);
            if (!rows.isEmpty()) return rows.get(0);
        }
        throw new BusinessException(
                "MODEL_VERIFICATION_REQUIRED", HttpStatus.CONFLICT, "请重新验证该型号当前部署");
    }

    private static BusinessException deploymentChanged() {
        return new BusinessException(
                "DEPLOYMENT_CHANGED", HttpStatus.CONFLICT, "部署或型号能力已变更，请重新验证后启用");
    }

    @Transactional
    public Turn accept(TenantContext scope, UUID key) {
        return diagnostic(scope, key, null, null);
    }

    @Transactional
    public Turn diagnostic(TenantContext scope, UUID key, String candidate, Long expectedRevision) {
        requireManager(scope);
        String purpose = candidate == null ? "MODEL_CHECK" : "CANDIDATE_CHECK";
        var accepted = register(scope, key, purpose, candidate, expectedRevision, true);
        if (!accepted.fresh()) return get(scope, accepted.turnId());
        var id = accepted.turnId();
        db.update(
                """
INSERT INTO assistant_gateway_run(run_id,tenant_id,community_id,actor_id) VALUES (?,?,?,?)
""",
                id,
                scope.tenantId(),
                scope.communityId(),
                scope.operatorId());
        record(
                scope,
                candidate == null ? "MODEL_CHECK_ACCEPTED" : "CANDIDATE_CHECK_ACCEPTED",
                "ASSISTANT_TURN",
                id,
                Map.of("modelId", accepted.modelId(), "modelConfigRevision", accepted.revision()));
        return new Turn(id, accepted.modelId(), accepted.revision(), "QUEUED", null, null);
    }

    Acceptance register(
            TenantContext scope,
            UUID key,
            String purpose,
            String candidate,
            Long expectedRevision,
            boolean authorizedAdmission) {
        var old = existing(scope, key, purpose, candidate, expectedRevision);
        if (old != null) return old;
        var base = binding(scope, " FOR SHARE");
        old = existing(scope, key, purpose, candidate, expectedRevision);
        if (old != null) return old;
        if (!authorizedAdmission)
            throw new BusinessException("POLICY_DENIED", HttpStatus.FORBIDDEN, "该小区未启用派单建议");
        if (!accepting || !catalog.available()) throw unavailable();
        String model = candidate == null ? base.modelId() : candidate;
        if (candidate != null
                && (expectedRevision == null || base.revision() != expectedRevision)) {
            throw new BusinessException(
                    "MODEL_SETTING_VERSION_CONFLICT", HttpStatus.CONFLICT, "请刷新型号设置");
        }
        if ("MODEL_CHECK".equals(purpose)
                ? !catalog.allowsNewDiagnostic(model)
                : !catalog.admissible(model)) {
            if (candidate != null)
                throw new BusinessException(
                        "MODEL_NOT_SELECTABLE", HttpStatus.UNPROCESSABLE_ENTITY, "所选型号当前不可用于员工任务");
            throw unavailable();
        }
        if (candidate == null
                && base.capabilities() != null
                && !base.capabilities().equals(catalog.capabilityFingerprint(model)))
            throw deploymentChanged();
        var id = UUID.randomUUID();
        int inserted =
                db.update(
                        """
INSERT INTO assistant_turn(turn_id,tenant_id,community_id,actor_id,request_key,model_id,model_config_revision,purpose,gateway_protocol,deployment_fingerprint,capability_fingerprint)
VALUES (?,?,?,?,?,?,?,?,2,?,?) ON CONFLICT(tenant_id,community_id,actor_id,request_key) DO NOTHING
""",
                        id,
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        key,
                        model,
                        base.revision(),
                        purpose,
                        candidate == null ? base.deployment() : null,
                        candidate == null ? base.capabilities() : null);
        if (inserted == 0) return existing(scope, key, purpose, candidate, expectedRevision);
        return new Acceptance(id, model, base.revision(), true);
    }

    private Acceptance existing(
            TenantContext scope, UUID key, String purpose, String candidate, Long revision) {
        var rows =
                db.query(
                        """
                        SELECT turn_id,purpose,model_id,model_config_revision FROM assistant_turn
                         WHERE tenant_id=? AND community_id=? AND actor_id=? AND request_key=?
                        """,
                        (r, n) -> {
                            if (!purpose.equals(r.getString("purpose"))
                                    || (candidate != null
                                            && (!candidate.equals(r.getString("model_id"))
                                                    || revision == null
                                                    || revision
                                                            != r.getLong(
                                                                    "model_config_revision")))) {
                                throw new BusinessException(
                                        "IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "该编号已受理另一项请求");
                            }
                            return new Acceptance(
                                    r.getObject("turn_id", UUID.class),
                                    r.getString("model_id"),
                                    r.getLong("model_config_revision"),
                                    false);
                        },
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional
    public Turn get(TenantContext scope, UUID id) {
        requireManager(scope);
        var rows =
                db.query(
                        SELECT_TURN + " AND t.turn_id=?",
                        AssistantModelService::turn,
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        id);
        if (rows.isEmpty())
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未找到本轮验证");
        return rows.get(0);
    }

    @Transactional
    public Receipt diagnosticReceipt(TenantContext scope, UUID requestKey) {
        requireManager(scope);
        return receipt(scope, requestKey, "MODEL_CHECK", "CANDIDATE_CHECK");
    }

    Receipt receipt(TenantContext scope, UUID requestKey, String... purposes) {
        return db.query(
                """
                SELECT turn_id,purpose FROM assistant_turn
                 WHERE tenant_id=? AND community_id=? AND actor_id=? AND request_key=?
                """,
                rows -> {
                    if (rows.next() && List.of(purposes).contains(rows.getString("purpose"))) {
                        return new Receipt(rows.getObject("turn_id", UUID.class));
                    }
                    throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "未找到可见的受理回执");
                },
                scope.tenantId(),
                scope.communityId(),
                scope.operatorId(),
                requestKey);
    }

    private static final String SELECT_TURN =
            """
SELECT t.turn_id,t.model_id,t.model_config_revision,r.status,r.failure_reason,
       CASE WHEN t.gateway_protocol=2 AND t.purpose='CANDIDATE_CHECK' AND r.status='SUCCEEDED'
                 AND r.verified_deployment_fingerprint IS NOT NULL
                 AND r.verified_capability_fingerprint IS NOT NULL
            THEN r.finished_at+interval '10 minutes' END AS proof_until
       FROM assistant_turn t
JOIN assistant_gateway_run r ON r.run_id=t.turn_id
WHERE t.tenant_id=? AND t.community_id=? AND t.actor_id=?
""";

    private static Turn turn(ResultSet r, int n) throws SQLException {
        String reason = r.getString(5);
        return new Turn(
                r.getObject(1, UUID.class),
                r.getString(2),
                r.getLong(3),
                r.getString(4),
                reason == null
                        ? ("FAILED".equals(r.getString(4)) ? AssistantFailure.RESULT_UNKNOWN : null)
                        : AssistantFailure.valueOf(reason),
                r.getTimestamp("proof_until") == null
                        ? null
                        : r.getTimestamp("proof_until").toInstant());
    }

    private Binding binding(TenantContext scope, String lock) {
        var rows =
                db.query(
                        "SELECT model_id,version,deployment_fingerprint,capability_fingerprint FROM"
                                + " assistant_model_setting WHERE tenant_id=? AND community_id=?"
                                + lock,
                        (r, n) ->
                                new Binding(
                                        r.getString(1),
                                        r.getLong(2),
                                        r.getString(3),
                                        r.getString(4)),
                        scope.tenantId(),
                        scope.communityId());
        if (rows.isEmpty()) throw unavailable();
        return rows.get(0);
    }

    void setScope(TenantContext scope) {
        db.queryForMap(
                """
                SELECT set_config('app.tenant_id',?,true) AS tenant,
                       set_config('app.community_id',?,true) AS community,
                       set_config('app.assistant_actor_id',?,true) AS actor
                """,
                scope.tenantId().toString(),
                scope.communityId().toString(),
                scope.operatorId().toString());
    }

    boolean isManager(TenantContext scope) {
        return hasStaffRole(scope, "ROLE-001");
    }

    boolean canReadAdvice(TenantContext scope) {
        return hasStaffRole(scope, "ROLE-002");
    }

    private boolean hasStaffRole(TenantContext scope, String additionalRole) {
        setScope(scope);
        return !db.queryForList(
                        """
SELECT a.id FROM internal_account a JOIN role_assignment r ON r.account_id=a.id AND r.tenant_id=a.tenant_id
WHERE a.id=? AND a.tenant_id=? AND a.community_id=? AND a.status='ACTIVE'
  AND r.role IN ('ROLE-001',?) AND r.effective_to IS NULL FOR SHARE OF a,r
""",
                        UUID.class,
                        scope.operatorId(),
                        scope.tenantId(),
                        scope.communityId(),
                        additionalRole)
                .isEmpty();
    }

    private void requireManager(TenantContext scope) {
        if (!isManager(scope))
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "需要本小区管理员权限");
    }

    void record(
            TenantContext scope, String action, String type, UUID id, Map<String, Object> context) {
        audit.append(
                new OperationsEvent(
                        UUID.randomUUID(),
                        scope.tenantId(),
                        scope.communityId(),
                        Instant.now(),
                        AuditEventService.DOMAIN_AGENT,
                        AuditEventService.ACTOR_STAFF,
                        scope.operatorId(),
                        null,
                        null,
                        action,
                        null,
                        type,
                        id,
                        null,
                        null,
                        AuditEventService.RESULT_SUCCESS,
                        null,
                        null,
                        context));
    }

    private static BusinessException unavailable() {
        return new BusinessException(
                "MODEL_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "当前无法受理模型请求");
    }
}
