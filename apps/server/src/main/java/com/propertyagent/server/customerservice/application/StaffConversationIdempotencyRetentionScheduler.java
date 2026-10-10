package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** 23.b 快照清理调度；只使用 app.seed 的可信双域配置，不枚举或绕过 RLS。 */
@Component
public class StaffConversationIdempotencyRetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(StaffConversationIdempotencyRetentionScheduler.class);

    private final StaffConversationIdempotencyRetentionService retentionService;
    private final String configuredTenantId;
    private final String configuredCommunityId;

    public StaffConversationIdempotencyRetentionScheduler(
            StaffConversationIdempotencyRetentionService retentionService,
            @Value("${app.seed.tenant-id:}") String configuredTenantId,
            @Value("${app.seed.community-id:}") String configuredCommunityId) {
        this.retentionService = retentionService;
        this.configuredTenantId = configuredTenantId;
        this.configuredCommunityId = configuredCommunityId;
    }

    /** 服务启动后立即执行，并按已批准的 60 秒频率续跑。 */
    @Scheduled(initialDelay = 0, fixedRateString = "${app.customerservice.idempotency-cleanup.fixed-rate-ms:60000}")
    public void runPeriodically() {
        runSafely();
    }

    private void runSafely() {
        UUID tenantId;
        UUID communityId;
        try {
            if (configuredTenantId == null || configuredTenantId.isBlank()
                    || configuredCommunityId == null || configuredCommunityId.isBlank()) {
                log.error("ops_alert event=staff_conversation_snapshot_cleanup status=missing_trusted_scope");
                return;
            }
            tenantId = UUID.fromString(configuredTenantId);
            communityId = UUID.fromString(configuredCommunityId);
        } catch (IllegalArgumentException exception) {
            log.error("ops_alert event=staff_conversation_snapshot_cleanup status=invalid_trusted_scope");
            return;
        }

        try (TenantContext.Scope ignored = TenantContext.bind(new TenantContext(tenantId, communityId, null))) {
            StaffConversationIdempotencyRetentionService.CleanupResult result =
                    retentionService.cleanup(tenantId, communityId);
            log.info("ops_event=staff_conversation_snapshot_cleanup lastSuccessAt={} deletedRows={} "
                            + "oldestExpiredAgeSeconds={}", result.databaseNow(), result.deletedRows(),
                    result.oldestExpiredAge().toSeconds());
            if (result.malformedRows() > 0) {
                log.error("ops_alert event=staff_conversation_snapshot_cleanup status=malformed_envelope "
                        + "affectedRows={}", result.malformedRows());
            }
            if (result.targetExceeded()) {
                log.error("ops_alert event=staff_conversation_snapshot_cleanup status=online_cleanup_target_exceeded "
                                + "oldestExpiredAgeSeconds={}", result.oldestExpiredAge().toSeconds());
            }
        } catch (RuntimeException exception) {
            // 不输出异常对象，避免 SQL 参数、Key 或快照信息进入日志。
            log.error("ops_alert event=staff_conversation_snapshot_cleanup status=failed failureType={}",
                    exception.getClass().getSimpleName());
        }
    }
}
