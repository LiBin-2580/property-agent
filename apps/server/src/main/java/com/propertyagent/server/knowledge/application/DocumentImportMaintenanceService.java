package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository;
import com.propertyagent.server.knowledge.repository.DocumentImportCredentialRepository.OriginalCleanupCandidate;
import com.propertyagent.server.shared.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/** 21.b 限量维护：对账、失败对象补偿、24 小时凭据和 90 天原件分开执行。 */
@Service
public class DocumentImportMaintenanceService {

    private static final Logger log = LoggerFactory.getLogger(DocumentImportMaintenanceService.class);
    private static final int BATCH_SIZE = 20;
    private static final String INTERRUPTED_RESPONSE = "{\"code\":\"IMPORT_INTERRUPTED\","
            + "\"status\":500,\"detail\":\"导入处理已中断，未生成草稿。请使用新的幂等键安全重试\"}";

    private final DocumentImportCredentialRepository credentials;
    private final DocumentImportDatabaseTransactions transactions;
    private final DocumentImportObjectStorage objects;
    private final DocumentImportActivityRegistry activity;

    public DocumentImportMaintenanceService(DocumentImportCredentialRepository credentials,
                                            DocumentImportDatabaseTransactions transactions,
                                            DocumentImportObjectStorage objects,
                                            DocumentImportActivityRegistry activity) {
        this.credentials = credentials;
        this.transactions = transactions;
        this.objects = objects;
        this.activity = activity;
    }

    public void maintain(TenantContext scope) {
        List<DocumentImportCredential> stale = transactions.run(scope,
                () -> credentials.findReconciliationCandidates(scope.tenantId(), scope.communityId(), BATCH_SIZE));
        int reconciled = 0;
        for (DocumentImportCredential candidate : stale) {
            reconciled += transactions.run(scope, () -> credentials.reconcileInterrupted(scope.tenantId(),
                    scope.communityId(), candidate.physicalKey(), candidate.claimToken(), INTERRUPTED_RESPONSE));
        }

        List<DocumentImportCompensationCandidate> compensation = transactions.run(scope,
                () -> credentials.findCompensationCandidates(scope.tenantId(), scope.communityId(), BATCH_SIZE));
        int removed = 0;
        int failedDeletes = 0;
        for (DocumentImportCompensationCandidate candidate : compensation) {
            if (activity.isActive(candidate.physicalKey())) continue;
            try {
                objects.delete(candidate.objectKey());
                removed += transactions.run(scope, () -> credentials.clearPendingAfterDelete(candidate));
            } catch (Exception failure) {
                failedDeletes++;
                transactions.run(scope, () -> credentials.deferCompensation(candidate));
            }
        }

        List<OriginalCleanupCandidate> originals = transactions.run(scope,
                () -> credentials.findExpiredOriginals(scope.tenantId(), scope.communityId(), BATCH_SIZE));
        int originalsDeleted = 0;
        int originalFailures = 0;
        for (OriginalCleanupCandidate candidate : originals) {
            try {
                objects.delete(candidate.objectKey());
                originalsDeleted += transactions.run(scope, () -> credentials.markOriginalDeleted(candidate));
            } catch (Exception failure) {
                originalFailures++;
                transactions.run(scope, () -> credentials.recordOriginalCleanupFailure(candidate));
            }
        }

        int credentialsDeleted = transactions.run(scope,
                () -> credentials.deleteExpiredCredentials(scope.tenantId(), scope.communityId(), 100));
        if (reconciled + removed + credentialsDeleted + originalsDeleted > 0) {
            log.info("ops_event=knowledge_document_import_maintenance reconciled={} compensated={} "
                            + "credentialsDeleted={} originalsDeleted={}",
                    reconciled, removed, credentialsDeleted, originalsDeleted);
        }
        if (failedDeletes > 0 || originalFailures > 0) {
            log.error("ops_alert event=knowledge_document_import_maintenance status=object_delete_retry "
                    + "failedCompensations={} failedOriginals={}", failedDeletes, originalFailures);
        }
    }
}
