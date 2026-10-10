package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.repository.ConversationIdempotencyMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** customerservice 专属响应快照物理清理，运行于短 REQUIRES_NEW 事务和可信双域 RLS 上下文。 */
@Service
public class StaffConversationIdempotencyRetentionService {

    private static final int BATCH_SIZE = 1000;
    private static final Duration ONLINE_CLEANUP_TARGET = Duration.ofMinutes(5);

    private final ConversationIdempotencyMapper idempotencyMapper;

    public StaffConversationIdempotencyRetentionService(ConversationIdempotencyMapper idempotencyMapper) {
        this.idempotencyMapper = idempotencyMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public CleanupResult cleanup(UUID tenantId, UUID communityId) {
        int deleted = idempotencyMapper.deleteExpiredStaffConversationSnapshots(
                tenantId, communityId, BATCH_SIZE);
        long malformed = idempotencyMapper.countMalformedExpiredStaffConversationSnapshots(
                tenantId, communityId);
        Instant databaseNow = idempotencyMapper.selectDatabaseStatementTime();
        Instant oldestExpired = idempotencyMapper.selectOldestExpiredStaffConversationSnapshot(
                tenantId, communityId);
        Duration oldestAge = oldestExpired == null ? Duration.ZERO : Duration.between(oldestExpired, databaseNow);
        return new CleanupResult(databaseNow, deleted, malformed, oldestAge,
                oldestAge.compareTo(ONLINE_CLEANUP_TARGET) > 0);
    }

    public record CleanupResult(Instant databaseNow, int deletedRows, long malformedRows,
                                Duration oldestExpiredAge, boolean targetExceeded) { }
}
