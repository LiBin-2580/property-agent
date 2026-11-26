package com.propertyagent.server.agentbridge.queryloop;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Repository
public class AssistantChatQuota {
    private static final UUID ACTOR = new UUID(0, 0);
    private final JdbcTemplate db;
    private final List<Window> actorLimits;
    private final Window toolLimit;

    public AssistantChatQuota(
            JdbcTemplate db,
            @Value("${assistant-chat.quota.actor-per-minute:10}") int minute,
            @Value("${assistant-chat.quota.actor-per-hour:120}") int hour,
            @Value("${assistant-chat.quota.actor-per-day:600}") int day,
            @Value("${assistant-chat.quota.conversation-tools-per-ten-minutes:${P017_CHAT_CONVERSATION_MAX_TOOL_CALLS:30}}") int tools,
            @Value("${assistant-chat.quota.conversation-window-minutes:${P017_CHAT_CONVERSATION_WINDOW_MINUTES:10}}") int minutes) {
        if (minutes < 1 || minutes > 1440) throw new IllegalArgumentException("Invalid tool quota window");
        this.db = db;
        this.actorLimits =
                List.of(new Window(60, minute), new Window(3600, hour), new Window(86400, day));
        this.toolLimit = new Window(60L * minutes, tools);
    }

    private record Window(long seconds, int limit) {
        Window {
            if (limit < 1) throw new IllegalArgumentException("Assistant chat quota must be positive");
        }
    }

    public static final class LimitExceeded extends BusinessException {
        private final long retryAfter;

        LimitExceeded(long retryAfter) {
            super("RATE_LIMITED", HttpStatus.TOO_MANY_REQUESTS, "查询过于频繁，请稍后再试");
            this.retryAfter = retryAfter;
        }

        public long retryAfter() {
            return retryAfter;
        }
    }

    /** Committed in the same transaction as the new idempotency receipt. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void admitTurn(TenantContext scope, UUID turnId) {
        charge(scope, ACTOR, turnId, 0, actorLimits, null);
    }

    /** Admission has already checked that the same conversation has no other active turn. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public void requireToolRoom(TenantContext scope, UUID conversation) {
        checkRoom(scope, conversation, List.of(toolLimit), databaseNow());
    }

    /** Its caller commits the validated tool attempt before opening the business read transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void admitTool(TenantContext scope, UUID turnId, int stepNo, String requestIntent) {
        UUID conversation =
                db.queryForObject(
                        """
                        SELECT conversation_id FROM assistant_finance_chat_turn
                         WHERE tenant_id=? AND community_id=? AND actor_id=? AND turn_id=?
                        """,
                        UUID.class,
                        scope.tenantId(),
                        scope.communityId(),
                        scope.operatorId(),
                        turnId);
        if (conversation != null) charge(scope, conversation, turnId, stepNo, List.of(toolLimit), digest(requestIntent));
    }

    private void charge(TenantContext scope, UUID bucket, UUID turn, int step, List<Window> limits, String intent) {
        // Under REPEATABLE READ a conflicting write produces 40001. The caller retries the
        // whole admission so that counts and the idempotency receipt are read on a fresh snapshot.
        db.update(
                """
                INSERT INTO assistant_chat_quota_lock(tenant_id,community_id,actor_id,bucket_id,touched_at)
                VALUES (?,?,?,?,clock_timestamp())
                ON CONFLICT (tenant_id,community_id,actor_id,bucket_id)
                DO UPDATE SET touched_at=clock_timestamp()
                """,
                scope.tenantId(), scope.communityId(), scope.operatorId(), bucket);
        var previous = db.query(
                """
                SELECT intent_digest FROM assistant_chat_quota_event WHERE
                    (tenant_id,community_id,actor_id,bucket_id,turn_id,step_no)=(?,?,?,?,?,?)
                """,
                (rs, index) -> rs.getString(1),
                scope.tenantId(), scope.communityId(), scope.operatorId(), bucket, turn, step);
        if (!previous.isEmpty()) {
            if (!Objects.equals(previous.get(0), intent))
                throw new BusinessException("TOOL_STEP_CONFLICT", HttpStatus.CONFLICT, "工具步骤参数与原请求不符");
            return;
        }
        var now = databaseNow();
        checkRoom(scope, bucket, limits, now);
        db.update(
                """
                INSERT INTO assistant_chat_quota_event(tenant_id,community_id,actor_id,bucket_id,turn_id,step_no,intent_digest,occurred_at)
                VALUES (?,?,?,?,?,?,?,?)
                """,
                scope.tenantId(), scope.communityId(), scope.operatorId(), bucket, turn, step, intent, now);
    }

    private OffsetDateTime databaseNow() {
        return db.queryForObject(
                "SELECT clock_timestamp()", (rs, n) -> rs.getObject(1, OffsetDateTime.class));
    }

    private static String digest(String input) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private void checkRoom(TenantContext scope, UUID bucket, List<Window> limits, OffsetDateTime now) {
        long retryAfter = 0;
        for (Window window : limits) {
            var latest = db.query(
                    """
                    SELECT occurred_at FROM assistant_chat_quota_event
                     WHERE (tenant_id,community_id,actor_id,bucket_id)=(?,?,?,?) AND occurred_at>?
                     ORDER BY occurred_at DESC OFFSET ? LIMIT 1
                    """,
                    (rs, n) -> rs.getObject(1, OffsetDateTime.class),
                    scope.tenantId(), scope.communityId(), scope.operatorId(), bucket,
                    now.minusSeconds(window.seconds()), window.limit() - 1);
            if (!latest.isEmpty()) {
                var wait = Duration.between(now, latest.get(0).plusSeconds(window.seconds()));
                retryAfter = Math.max(retryAfter, wait.toSeconds() + (wait.getNano() == 0 ? 0 : 1));
            }
        }
        if (retryAfter > 0) throw new LimitExceeded(retryAfter);
    }
}
