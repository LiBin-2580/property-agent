package com.propertyagent.server.workflow.application;

import tools.jackson.databind.ObjectMapper;
import com.propertyagent.server.workflow.api.WorkflowTaskPayloadRetentionService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** 仅开放批量派单所需的窄范围 WorkflowTask 载荷清理能力。 */
@Service
public class WorkflowTaskPayloadRetentionServiceImpl implements WorkflowTaskPayloadRetentionService {
    private static final String BATCH_ASSIGNMENT_TYPE = "batch_work_order_assignment";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public WorkflowTaskPayloadRetentionServiceImpl(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public int scrubBatchAssignmentPayloads(UUID tenantId, UUID communityId, UUID batchId) {
        try {
            String tombstone = mapper.writeValueAsString(new Tombstone("v1", batchId, true));
            return jdbc.update("UPDATE workflow_task SET payload=?::jsonb,updated_at=now() "
                            + "WHERE tenant_id=? AND community_id=? AND type=? AND correlation_id=?",
                    tombstone, tenantId, communityId, BATCH_ASSIGNMENT_TYPE, batchId.toString());
        } catch (Exception ex) {
            throw new IllegalStateException("无法编码批量任务清理标记", ex);
        }
    }

    private record Tombstone(String schemaVersion, UUID batchId, boolean reasonScrubbed) { }
}
