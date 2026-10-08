package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OwnerNotificationAccount;
import com.propertyagent.server.operations.api.OwnerNotificationAccountPort;
import com.propertyagent.server.operations.api.OwnerNotificationAudiencePort;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.operations.api.OwnerNotificationExecutionPort;
import com.propertyagent.server.operations.api.OwnerNotificationTaskPort;
import com.propertyagent.server.operations.dto.OwnerNotificationDtos;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 物业服务站内公告；受理、逐项入箱和终态审计遵守 C09 事务边界。 */
@Service
public class OwnerNotificationApplicationService implements OwnerNotificationExecutionPort {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int MAX_RECIPIENTS = 1000;
    private final JdbcTemplate jdbc;
    private final OwnerNotificationAccountPort accounts;
    private final OwnerNotificationAudiencePort audiencePort;
    private final OwnerNotificationTaskPort tasks;
    private final AuditEventService audits;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;

    public OwnerNotificationApplicationService(JdbcTemplate jdbc, OwnerNotificationAccountPort accounts,
            OwnerNotificationAudiencePort audiencePort, OwnerNotificationTaskPort tasks,
            AuditEventService audits, ObjectMapper mapper, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.audiencePort = audiencePort;
        this.tasks = tasks;
        this.audits = audits;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(manager);
    }

    @Transactional(readOnly = true)
    public OwnerNotificationDtos.Preview preview(OwnerNotificationDtos.Draft draft) {
        TenantContext context = requireContext();
        scope(context.tenantId(), context.communityId());
        Prepared prepared = prepare(context, draft.title(), draft.content(), draft.audience());
        return new OwnerNotificationDtos.Preview(prepared.recipients().size(), prepared.recipients(),
                prepared.fingerprint());
    }

    @Transactional
    public Submission submit(OwnerNotificationDtos.Submit request, String key) {
        TenantContext context = requireContext();
        scope(context.tenantId(), context.communityId());
        if (key == null || key.isBlank() || key.length() > 64)
            throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "Idempotency-Key 无效");
        // 社区行锁使跨请求限频及 RUNNING 检查串行化。
        List<UUID> locked = jdbc.query("SELECT id FROM community WHERE tenant_id=? AND id=? FOR UPDATE",
                (rs, row) -> (UUID) rs.getObject(1), context.tenantId(), context.communityId());
        if (locked.isEmpty()) throw problem("NOT_FOUND", HttpStatus.NOT_FOUND, "社区不存在");
        String requestHash = hash(request.title().trim(), request.content().trim(), canonicalScope(request.audience()),
                request.previewFingerprint());
        List<Map<String, Object>> old = jdbc.queryForList("SELECT id,request_hash FROM owner_notification_batch "
                + "WHERE tenant_id=? AND community_id=? AND idempotency_key=?",
                context.tenantId(), context.communityId(), key);
        if (!old.isEmpty()) {
            if (!requestHash.equals(old.get(0).get("request_hash")))
                throw problem("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT, "同一请求键的内容不同");
            return new Submission(get((UUID) old.get(0).get("id")), true);
        }
        Prepared prepared = prepare(context, request.title(), request.content(), request.audience());
        if (!prepared.fingerprint().equals(request.previewFingerprint()))
            throw problem("PREVIEW_STALE", HttpStatus.CONFLICT, "预览已过期，请重新预览");
        Long running = jdbc.queryForObject("SELECT count(*) FROM owner_notification_batch "
                + "WHERE tenant_id=? AND community_id=? AND status='RUNNING'", Long.class,
                context.tenantId(), context.communityId());
        if (running != null && running > 0)
            throw problem("BATCH_IN_PROGRESS", HttpStatus.CONFLICT, "当前社区已有公告批次处理中");
        Instant now = Instant.now();
        List<Instant> accepted = jdbc.query("SELECT accepted_at FROM owner_notification_batch "
                + "WHERE tenant_id=? AND community_id=? ORDER BY accepted_at DESC LIMIT 1",
                (rs, row) -> rs.getTimestamp(1).toInstant(), context.tenantId(), context.communityId());
        if (!accepted.isEmpty() && now.isBefore(accepted.get(0).plus(Duration.ofMinutes(10)))) {
            long seconds = Math.max(1, (long) Math.ceil(Duration.between(now,
                    accepted.get(0).plus(Duration.ofMinutes(10))).toMillis() / 1000.0));
            throw new NotificationRateLimitException(seconds);
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO owner_notification_batch "
                + "(id,tenant_id,community_id,created_by,idempotency_key,request_hash,scope_type,scope_ids,"
                + "title,content,preview_fingerprint,status,recipient_count,accepted_at) "
                + "VALUES (?,?,?,?,?,?,?,?::jsonb,?,?,?,'RUNNING',?,?)",
                id, context.tenantId(), context.communityId(), context.operatorId(), key, requestHash,
                request.audience().scope(), scopeIdsJson(request.audience()),
                request.title().trim(), request.content().trim(), prepared.fingerprint(),
                prepared.recipients().size(), Timestamp.from(now));
        jdbc.batchUpdate("INSERT INTO owner_notification_batch_item "
                + "(id,tenant_id,community_id,batch_id,owner_account_id,status) VALUES (?,?,?,?,?,'PENDING')",
                prepared.recipients(), prepared.recipients().size(), (statement, recipient) -> {
                    statement.setObject(1, UUID.randomUUID());
                    statement.setObject(2, context.tenantId());
                    statement.setObject(3, context.communityId());
                    statement.setObject(4, id);
                    statement.setObject(5, recipient.ownerAccountId());
                });
        tasks.enqueue(id);
        audit(context.tenantId(), context.communityId(), context.operatorId(), id,
                "OWNER_NOTIFICATION_BATCH_CREATED", null, "RUNNING", request.audience().scope(),
                prepared.recipients().size(), 0, 0, 0, prepared.recipients().size());
        return new Submission(get(id), false);
    }

    @Transactional(readOnly = true)
    public OwnerNotificationDtos.Batch get(UUID batchId) {
        TenantContext context = requireContext();
        scope(context.tenantId(), context.communityId());
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM owner_notification_batch "
                + "WHERE tenant_id=? AND community_id=? AND id=?", context.tenantId(), context.communityId(), batchId);
        if (rows.isEmpty()) throw problem("NOT_FOUND", HttpStatus.NOT_FOUND, "公告批次不存在");
        Map<String, Object> row = rows.get(0);
        List<OwnerNotificationDtos.Item> items = jdbc.query("SELECT owner_account_id,status,error_code,processed_at "
                + "FROM owner_notification_batch_item WHERE tenant_id=? AND community_id=? AND batch_id=? "
                + "ORDER BY owner_account_id", (rs, number) -> new OwnerNotificationDtos.Item(
                (UUID) rs.getObject(1), rs.getString(2), rs.getString(3), instant(rs.getTimestamp(4))),
                context.tenantId(), context.communityId(), batchId);
        int sent = (int) items.stream().filter(i -> "SENT".equals(i.status())).count();
        int skipped = (int) items.stream().filter(i -> "SKIPPED".equals(i.status())).count();
        int failed = (int) items.stream().filter(i -> "FAILED".equals(i.status())).count();
        int pending = items.size() - sent - skipped - failed;
        return new OwnerNotificationDtos.Batch(batchId, (String) row.get("title"), (String) row.get("content"),
                (String) row.get("status"), (Integer) row.get("recipient_count"), sent, skipped,
                failed, pending, ((Timestamp) row.get("accepted_at")).toInstant(),
                instant((Timestamp) row.get("completed_at")), items);
    }

    @Transactional(readOnly = true)
    public OwnerNotificationDtos.NoticePage notices(long offset, int limit) {
        TenantContext context = requireContext();
        scope(context.tenantId(), context.communityId());
        Long total = jdbc.queryForObject("SELECT count(*) FROM owner_notification_batch_item "
                + "WHERE tenant_id=? AND community_id=? AND owner_account_id=? AND status='SENT'",
                Long.class, context.tenantId(), context.communityId(), context.operatorId());
        List<OwnerNotificationDtos.Notice> items = jdbc.query("SELECT i.id,i.batch_id,b.title,b.content,i.processed_at "
                + "FROM owner_notification_batch_item i JOIN owner_notification_batch b "
                + "ON b.id=i.batch_id AND b.tenant_id=i.tenant_id AND b.community_id=i.community_id "
                + "WHERE i.tenant_id=? AND i.community_id=? AND i.owner_account_id=? AND i.status='SENT' "
                + "ORDER BY i.processed_at DESC,i.id DESC LIMIT ? OFFSET ?",
                (rs, row) -> new OwnerNotificationDtos.Notice((UUID) rs.getObject(1), (UUID) rs.getObject(2),
                        rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant()),
                context.tenantId(), context.communityId(), context.operatorId(), limit, offset);
        return new OwnerNotificationDtos.NoticePage(offset, limit, total == null ? 0 : total, items);
    }

    @Override
    public void process(UUID tenantId, UUID communityId, UUID batchId) {
        List<UUID> pending = transactions.execute(status -> {
            scope(tenantId, communityId);
            return jdbc.query("SELECT i.owner_account_id FROM owner_notification_batch_item i "
                    + "JOIN owner_notification_batch b ON b.id=i.batch_id "
                    + "WHERE i.tenant_id=? AND i.community_id=? AND i.batch_id=? "
                    + "AND b.status='RUNNING' AND i.status='PENDING' ORDER BY i.owner_account_id",
                    (rs, row) -> (UUID) rs.getObject(1), tenantId, communityId, batchId);
        });
        for (UUID accountId : pending) {
            try {
                transactions.executeWithoutResult(status -> {
                    scope(tenantId, communityId);
                    List<String> state = jdbc.query("SELECT i.status FROM owner_notification_batch_item i "
                            + "JOIN owner_notification_batch b ON b.id=i.batch_id "
                            + "WHERE i.tenant_id=? AND i.community_id=? AND i.batch_id=? "
                            + "AND i.owner_account_id=? AND b.status='RUNNING' FOR UPDATE OF i",
                            (rs, row) -> rs.getString(1), tenantId, communityId, batchId, accountId);
                    if (state.isEmpty() || !"PENDING".equals(state.get(0))) return;
                    LocalDate today = LocalDate.now(SHANGHAI);
                    boolean eligible = audiencePort.eligibleExplicitAccountIds(tenantId, communityId,
                            List.of(accountId), today).contains(accountId)
                            && accounts.findAccounts(tenantId, List.of(accountId)).values().stream()
                                    .anyMatch(a -> "ACTIVE".equals(a.status()));
                    jdbc.update("UPDATE owner_notification_batch_item SET status=?,processed_at=now() "
                            + "WHERE tenant_id=? AND community_id=? AND batch_id=? AND owner_account_id=? AND status='PENDING'",
                            eligible ? "SENT" : "SKIPPED", tenantId, communityId, batchId, accountId);
                });
            } catch (DataIntegrityViolationException permanentRecipientFailure) {
                // 完整回滚该账号的事务后，单独记录安全错误码并继续后续收件人。
                transactions.executeWithoutResult(status -> {
                    scope(tenantId, communityId);
                    jdbc.update("UPDATE owner_notification_batch_item SET status='FAILED',"
                            + "error_code='RECIPIENT_PROCESSING_FAILED',processed_at=now() "
                            + "WHERE tenant_id=? AND community_id=? AND batch_id=? "
                            + "AND owner_account_id=? AND status='PENDING'",
                            tenantId, communityId, batchId, accountId);
                });
            }
        }
        transactions.executeWithoutResult(status -> {
            scope(tenantId, communityId);
            completeIfDone(tenantId, communityId, batchId);
        });
    }

    @Override
    @Transactional
    public boolean completed(UUID tenantId, UUID communityId, UUID batchId) {
        scope(tenantId, communityId);
        completeIfDone(tenantId, communityId, batchId);
        List<String> state = jdbc.query("SELECT status FROM owner_notification_batch "
                + "WHERE tenant_id=? AND community_id=? AND id=?", (rs, row) -> rs.getString(1),
                tenantId, communityId, batchId);
        return !state.isEmpty() && "COMPLETED".equals(state.get(0));
    }

    @Override
    @Transactional
    public void interrupt(UUID tenantId, UUID communityId, UUID batchId) {
        scope(tenantId, communityId);
        if (completeIfDone(tenantId, communityId, batchId)) return;
        List<Map<String, Object>> batches = jdbc.queryForList("SELECT created_by,scope_type,recipient_count "
                + "FROM owner_notification_batch WHERE tenant_id=? AND community_id=? AND id=? "
                + "AND status='RUNNING' FOR UPDATE", tenantId, communityId, batchId);
        if (batches.isEmpty()) return;
        Map<String, Object> batch = batches.get(0);
        Counts count = counts(tenantId, communityId, batchId);
        jdbc.update("UPDATE owner_notification_batch SET status='INTERRUPTED',completed_at=now() "
                + "WHERE tenant_id=? AND community_id=? AND id=? AND status='RUNNING'",
                tenantId, communityId, batchId);
        audit(tenantId, communityId, (UUID) batch.get("created_by"), batchId,
                "OWNER_NOTIFICATION_BATCH_INTERRUPTED", "RUNNING", "INTERRUPTED",
                (String) batch.get("scope_type"), (Integer) batch.get("recipient_count"),
                count.sent(), count.skipped(), count.failed(), count.pending());
    }

    private boolean completeIfDone(UUID tenantId, UUID communityId, UUID batchId) {
        List<Map<String, Object>> batches = jdbc.queryForList("SELECT created_by,scope_type,recipient_count,status "
                + "FROM owner_notification_batch WHERE tenant_id=? AND community_id=? AND id=? FOR UPDATE",
                tenantId, communityId, batchId);
        if (batches.isEmpty()) return false;
        Map<String, Object> batch = batches.get(0);
        if ("COMPLETED".equals(batch.get("status"))) return true;
        if (!"RUNNING".equals(batch.get("status"))) return false;
        Counts count = counts(tenantId, communityId, batchId);
        if (count.pending() != 0) return false;
        jdbc.update("UPDATE owner_notification_batch SET status='COMPLETED',completed_at=now() "
                + "WHERE tenant_id=? AND community_id=? AND id=? AND status='RUNNING'",
                tenantId, communityId, batchId);
        audit(tenantId, communityId, (UUID) batch.get("created_by"), batchId,
                "OWNER_NOTIFICATION_BATCH_COMPLETED", "RUNNING", "COMPLETED",
                (String) batch.get("scope_type"), (Integer) batch.get("recipient_count"),
                count.sent(), count.skipped(), count.failed(), count.pending());
        return true;
    }

    private Counts counts(UUID tenantId, UUID communityId, UUID batchId) {
        return jdbc.query("SELECT count(*) FILTER (WHERE status='SENT'), "
                + "count(*) FILTER (WHERE status='SKIPPED'),count(*) FILTER (WHERE status='FAILED'),"
                + "count(*) FILTER (WHERE status='PENDING') FROM owner_notification_batch_item "
                + "WHERE tenant_id=? AND community_id=? AND batch_id=?",
                rs -> { rs.next(); return new Counts(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)); },
                tenantId, communityId, batchId);
    }

    private Prepared prepare(TenantContext context, String title, String content, OwnerNotificationDtos.Audience audience) {
        if (title == null || title.trim().isEmpty() || title.trim().length() > 100
                || content == null || content.trim().isEmpty() || content.trim().length() > 1000)
            throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "公告标题或正文长度无效");
        List<UUID> selected = scopeIds(audience);
        LocalDate today = LocalDate.now(SHANGHAI);
        List<UUID> bound;
        switch (audience.scope()) {
            case "COMMUNITY" -> bound = audiencePort.eligibleAccountIds(context.tenantId(),
                    context.communityId(), List.of(), today);
            case "BUILDINGS" -> {
                if (audiencePort.countBuildings(context.tenantId(), context.communityId(), selected) != selected.size())
                    throw problem("NOT_FOUND", HttpStatus.NOT_FOUND, "筛选对象不存在");
                bound = audiencePort.eligibleAccountIds(context.tenantId(), context.communityId(), selected, today);
            }
            case "ACCOUNTS" -> bound = audiencePort.eligibleExplicitAccountIds(context.tenantId(),
                    context.communityId(), selected, today);
            default -> throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "受众范围无效");
        }
        Map<UUID, OwnerNotificationAccount> briefs = accounts.findAccounts(context.tenantId(),
                "ACCOUNTS".equals(audience.scope()) ? selected : bound);
        if ("ACCOUNTS".equals(audience.scope())) {
            if (briefs.size() != selected.size())
                throw problem("NOT_FOUND", HttpStatus.NOT_FOUND, "筛选对象不存在");
            if (bound.size() != selected.size() || briefs.values().stream().anyMatch(a -> !"ACTIVE".equals(a.status())))
                throw problem("INELIGIBLE_RECIPIENT", HttpStatus.BAD_REQUEST, "受众账号不可接收公告");
        }
        List<OwnerNotificationDtos.Recipient> recipients = bound.stream()
                .filter(id -> briefs.containsKey(id) && "ACTIVE".equals(briefs.get(id).status()))
                .distinct().sorted(Comparator.comparing(UUID::toString))
                .map(id -> new OwnerNotificationDtos.Recipient(id, briefs.get(id).contactName())).toList();
        if (recipients.isEmpty() || recipients.size() > MAX_RECIPIENTS)
            throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "收件人数必须在 1–1000 之间");
        String fingerprint = hash(title.trim(), content.trim(), canonicalScope(audience),
                recipients.stream().map(r -> r.ownerAccountId().toString()).toList().toString());
        return new Prepared(recipients, fingerprint);
    }

    private List<UUID> scopeIds(OwnerNotificationDtos.Audience audience) {
        if (audience == null || audience.scope() == null)
            throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "受众范围无效");
        List<UUID> buildings = audience.buildingIds();
        List<UUID> owners = audience.ownerAccountIds();
        List<UUID> ids;
        int max;
        switch (audience.scope()) {
            case "COMMUNITY" -> {
                if (buildings != null || owners != null)
                    throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "社区受众不能带 ID");
                return List.of();
            }
            case "BUILDINGS" -> {
                if (owners != null) throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "楼栋受众不能带账号 ID");
                ids = buildings;
                max = 100;
            }
            case "ACCOUNTS" -> {
                if (buildings != null) throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "账号受众不能带楼栋 ID");
                ids = owners;
                max = 1000;
            }
            default -> throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "受众范围无效");
        }
        if (ids == null || ids.isEmpty() || ids.size() > max || ids.contains(null)
                || Set.copyOf(ids).size() != ids.size())
            throw problem("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "受众 ID 数量或格式无效");
        return ids.stream().sorted(Comparator.comparing(UUID::toString)).toList();
    }

    private String canonicalScope(OwnerNotificationDtos.Audience audience) {
        return audience.scope() + ":" + scopeIds(audience);
    }

    private String scopeIdsJson(OwnerNotificationDtos.Audience audience) {
        try { return mapper.writeValueAsString(scopeIds(audience)); }
        catch (Exception exception) { throw new IllegalStateException("公告筛选序列化失败"); }
    }

    private static String hash(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }

    private void audit(UUID tenantId, UUID communityId, UUID actor, UUID batchId, String action,
            String from, String to, String scopeType, int recipient, int sent, int skipped, int failed, int pending) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("scopeType", scopeType);
        context.put("recipientCount", recipient);
        context.put("sentCount", sent);
        context.put("skippedCount", skipped);
        context.put("failedCount", failed);
        context.put("pendingCount", pending);
        audits.append(new OperationsEvent(UUID.randomUUID(), tenantId, communityId, Instant.now(),
                AuditEventService.DOMAIN_OPERATIONS, AuditEventService.ACTOR_STAFF, actor, null, null,
                action, "L2", "owner_notification_batch", batchId, from, to,
                AuditEventService.RESULT_SUCCESS, null, batchId.toString(), context));
    }

    private void scope(UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
    }

    private TenantContext requireContext() {
        TenantContext context = TenantContext.current();
        if (context == null || context.operatorId() == null)
            throw problem("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "未登录或会话已过期");
        return context;
    }

    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
    private static BusinessException problem(String code, HttpStatus status, String message) {
        return new BusinessException(code, status, message);
    }

    public record Submission(OwnerNotificationDtos.Batch batch, boolean replayed) { }
    private record Prepared(List<OwnerNotificationDtos.Recipient> recipients, String fingerprint) { }
    private record Counts(int sent, int skipped, int failed, int pending) { }
}
