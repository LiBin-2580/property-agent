-- P016 B05 27.d：可恢复的批量催缴受理及逐项结果。
CREATE TABLE collection_reminder_batch (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    created_by UUID NOT NULL,
    key_hash CHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    parent_batch_id UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT uk_collection_reminder_batch_scope UNIQUE (tenant_id, community_id, id),
    CONSTRAINT uk_collection_reminder_batch_key UNIQUE (tenant_id, community_id, created_by, key_hash),
    CONSTRAINT fk_collection_reminder_batch_parent FOREIGN KEY (tenant_id, community_id, parent_batch_id)
        REFERENCES collection_reminder_batch (tenant_id, community_id, id),
    CONSTRAINT ck_collection_reminder_batch_status
        CHECK (status IN ('RUNNING', 'COMPLETED', 'INTERRUPTED')),
    CONSTRAINT ck_collection_reminder_batch_completed
        CHECK ((status = 'RUNNING' AND completed_at IS NULL)
            OR (status <> 'RUNNING' AND completed_at IS NOT NULL))
);

CREATE INDEX idx_collection_reminder_batch_recent
    ON collection_reminder_batch (tenant_id, community_id, created_at DESC, id DESC);

CREATE TABLE collection_reminder_batch_item (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL,
    community_id UUID NOT NULL,
    batch_id UUID NOT NULL,
    task_id UUID NOT NULL,
    stage INTEGER,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    reason_code VARCHAR(64),
    reminder_id UUID,
    approval_id UUID,
    message_id UUID,
    processed_at TIMESTAMPTZ,
    CONSTRAINT fk_collection_reminder_batch_item_batch FOREIGN KEY (tenant_id, community_id, batch_id)
        REFERENCES collection_reminder_batch (tenant_id, community_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_collection_reminder_batch_item_task FOREIGN KEY (tenant_id, community_id, task_id)
        REFERENCES collection_task (tenant_id, community_id, id) ON DELETE RESTRICT,
    CONSTRAINT uk_collection_reminder_batch_item UNIQUE (tenant_id, community_id, batch_id, task_id),
    CONSTRAINT ck_collection_reminder_batch_item_stage CHECK (stage IS NULL OR stage IN (1, 7, 15, 30)),
    CONSTRAINT ck_collection_reminder_batch_item_status
        CHECK (status IN ('PENDING', 'SENT', 'AWAITING_APPROVAL', 'SKIPPED', 'FAILED')),
    CONSTRAINT ck_collection_reminder_batch_item_processed
        CHECK ((status = 'PENDING' AND processed_at IS NULL)
            OR (status <> 'PENDING' AND processed_at IS NOT NULL)),
    CONSTRAINT ck_collection_reminder_batch_item_failure
        CHECK (status <> 'FAILED' OR reason_code IS NOT NULL),
    -- 结果组合：SENT 必须有 stage/提醒/消息且无审批；AWAITING_APPROVAL 仅 D30 草稿审批；
    -- PENDING 不得提前写入任何结果；SKIPPED/FAILED 必须给出稳定原因码。
    CONSTRAINT ck_collection_reminder_batch_item_result
        CHECK ((status <> 'SENT' OR (stage IS NOT NULL AND message_id IS NOT NULL AND reminder_id IS NOT NULL
                AND approval_id IS NULL))
            AND (status <> 'AWAITING_APPROVAL' OR (stage = 30 AND approval_id IS NOT NULL AND reminder_id IS NOT NULL
                AND message_id IS NULL))
            AND (status <> 'PENDING' OR (reminder_id IS NULL AND approval_id IS NULL AND message_id IS NULL))
            AND (status NOT IN ('SKIPPED', 'FAILED') OR reason_code IS NOT NULL))
);

CREATE INDEX idx_collection_reminder_batch_item_pending
    ON collection_reminder_batch_item (tenant_id, community_id, batch_id, status, task_id);

ALTER TABLE collection_reminder_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE collection_reminder_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY collection_reminder_batch_rls ON collection_reminder_batch
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE collection_reminder_batch_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE collection_reminder_batch_item FORCE ROW LEVEL SECURITY;
CREATE POLICY collection_reminder_batch_item_rls ON collection_reminder_batch_item
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
