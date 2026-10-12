package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** 21.b 使用种子配置的可信双域调度，不跨 Tenant/Community 扫描。 */
@Component
public class DocumentImportMaintenanceScheduler {

    private static final Logger log = LoggerFactory.getLogger(DocumentImportMaintenanceScheduler.class);
    private final DocumentImportMaintenanceService maintenance;
    private final String tenant;
    private final String community;

    public DocumentImportMaintenanceScheduler(DocumentImportMaintenanceService maintenance,
                                              @Value("${app.seed.tenant-id:}") String tenant,
                                              @Value("${app.seed.community-id:}") String community) {
        this.maintenance = maintenance;
        this.tenant = tenant;
        this.community = community;
    }

    @Scheduled(initialDelayString = "${app.knowledge.document-import.maintenance-initial-delay-ms:30000}",
            fixedRateString = "${app.knowledge.document-import.maintenance-ms:60000}")
    public void runPeriodically() {
        try {
            if (tenant == null || tenant.isBlank() || community == null || community.isBlank()) {
                log.error("ops_alert event=knowledge_document_import_maintenance status=missing_trusted_scope");
                return;
            }
            TenantContext scope = new TenantContext(UUID.fromString(tenant), UUID.fromString(community), null);
            try (TenantContext.Scope ignored = TenantContext.bind(scope)) {
                maintenance.maintain(scope);
            }
        } catch (RuntimeException failure) {
            log.error("ops_alert event=knowledge_document_import_maintenance status=failed failureType={}",
                    failure.getClass().getSimpleName());
        }
    }
}
