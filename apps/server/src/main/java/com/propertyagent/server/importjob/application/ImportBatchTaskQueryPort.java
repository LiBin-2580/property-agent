package com.propertyagent.server.importjob.application;

import com.propertyagent.server.importjob.domain.ImportBatch;
import com.propertyagent.server.importjob.repository.ImportJobRepository;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.TaskQueryPort;
import com.propertyagent.server.operations.api.TaskSnapshot;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * ImportBatch 任务查询端口实现（M8-4c）。
 *
 * <p>operations 通过 TaskQueryPort 查询 ImportBatch 脱敏快照，
 * 不直查 import_batch 表。ImportBatch 的 taskId 为最近一次校验 WorkflowTask ID。</p>
 */
@Component
public class ImportBatchTaskQueryPort implements TaskQueryPort {

    private final ImportJobRepository importJobRepository;

    public ImportBatchTaskQueryPort(ImportJobRepository importJobRepository) {
        this.importJobRepository = importJobRepository;
    }

    @Override
    public String sourceType() {
        return "IMPORT_BATCH";
    }

    @Override
    public Optional<TaskSnapshot> findById(UUID tenantId, UUID communityId, UUID taskId) {
        return importJobRepository.findBatchById(tenantId, taskId)
                .filter(batch -> communityId.equals(batch.getCommunityId()))
                .map(batch -> new TaskSnapshot(
                        batch.getId(),
                        "IMPORT_BATCH",
                        "import_validate",
                        batch.getStatus(),
                        AuditEventService.DOMAIN_PROPERTY,
                        null, java.util.Set.of(), // assignedRepairerId, ownerAccountIds
                        0,
                        null,
                        buildResultSummary(batch),
                        null,
                        batch.getVersion() != null ? batch.getVersion() : null,
                        batch.getCreatedAt(),
                        isTerminal(batch.getStatus()) ? batch.getConfirmedAt() : null
                ));
    }

    private static String buildResultSummary(ImportBatch batch) {
        if (batch.getTotalRows() != null) {
            return "total=" + batch.getTotalRows();
        }
        return null;
    }

    private static boolean isTerminal(String status) {
        return ImportBatch.STATUS_CONFIRMED.equals(status)
                || ImportBatch.STATUS_FAILED.equals(status)
                || ImportBatch.STATUS_INVALID.equals(status)
                || ImportBatch.STATUS_READY.equals(status);
    }
}
