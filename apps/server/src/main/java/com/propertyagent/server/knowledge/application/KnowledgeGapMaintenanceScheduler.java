package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.repository.KnowledgeGapRepository;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 知识缺口 90 天归档维护（P018 §5.2.4）。
 *
 * <p>与 {@link DocumentImportMaintenanceScheduler} 同一约定：V1 单 Tenant 单小区，
 * 使用种子配置的可信双域，不跨 Tenant/Community 扫描。每日运行一次，只把超过
 * 90 天未再触发的 {@code OPEN} 缺口置 {@code ARCHIVED}，不删除任何样本。</p>
 */
@Component
public class KnowledgeGapMaintenanceScheduler {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGapMaintenanceScheduler.class);

    private final KnowledgeGapMaintenanceService maintenance;
    private final String tenant;
    private final String community;

    public KnowledgeGapMaintenanceScheduler(KnowledgeGapMaintenanceService maintenance,
                                            @Value("${app.seed.tenant-id:}") String tenant,
                                            @Value("${app.seed.community-id:}") String community) {
        this.maintenance = maintenance;
        this.tenant = tenant;
        this.community = community;
    }

    @Scheduled(cron = "${app.knowledge.gap.archive-cron:0 20 3 * * *}")
    public void archiveStaleGaps() {
        try {
            if (tenant == null || tenant.isBlank() || community == null || community.isBlank()) {
                log.error("ops_alert event=knowledge_gap_archive status=missing_trusted_scope");
                return;
            }
            UUID tenantId = UUID.fromString(tenant);
            UUID communityId = UUID.fromString(community);
            TenantContext scope = new TenantContext(tenantId, communityId, null);
            int archived;
            try (TenantContext.Scope ignored = TenantContext.bind(scope)) {
                archived = maintenance.archiveStaleOpenGaps(tenantId, communityId);
            }
            if (archived > 0) {
                log.info("knowledge_gap_archived tenantId={} communityId={} archived={}",
                        tenantId, communityId, archived);
            }
        } catch (RuntimeException failure) {
            log.error("ops_alert event=knowledge_gap_archive status=failed failureType={}",
                    failure.getClass().getSimpleName());
        }
    }
}
