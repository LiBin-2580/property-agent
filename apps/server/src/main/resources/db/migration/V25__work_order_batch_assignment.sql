-- P016-B01-C03：持久化批量工单派单及逐项恢复状态。
CREATE TABLE work_order_assignment_batch (
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    batch_id UUID NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    requested_by UUID NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_work_order_assignment_batch PRIMARY KEY (tenant_id, batch_id),
    CONSTRAINT uk_work_order_assignment_batch_key UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT uk_work_order_assignment_batch_scope UNIQUE (tenant_id, batch_id, community_id),
    CONSTRAINT ck_work_order_assignment_batch_status CHECK (status IN ('RUNNING', 'COMPLETED'))
);

CREATE INDEX idx_work_order_assignment_batch_expiry
    ON work_order_assignment_batch (expires_at);

CREATE TABLE work_order_assignment_batch_item (
    tenant_id UUID NOT NULL,
    community_id UUID NOT NULL,
    batch_id UUID NOT NULL,
    position INTEGER NOT NULL,
    work_order_id UUID NOT NULL,
    requested_version VARCHAR(32) NOT NULL,
    item_idempotency_key VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL,
    error_code VARCHAR(32),
    error_detail VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_work_order_assignment_batch_item PRIMARY KEY (tenant_id, batch_id, position),
    CONSTRAINT uk_work_order_assignment_batch_item_key UNIQUE (tenant_id, item_idempotency_key),
    CONSTRAINT fk_work_order_assignment_batch_item_batch
        FOREIGN KEY (tenant_id, batch_id, community_id)
        REFERENCES work_order_assignment_batch (tenant_id, batch_id, community_id) ON DELETE CASCADE,
    CONSTRAINT ck_work_order_assignment_batch_item_position CHECK (position >= 0),
    CONSTRAINT ck_work_order_assignment_batch_item_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT ck_work_order_assignment_batch_item_error CHECK (
        (status = 'FAILED' AND error_code IS NOT NULL AND error_detail IS NOT NULL)
        OR (status <> 'FAILED' AND error_code IS NULL AND error_detail IS NULL)
    )
);

CREATE INDEX idx_work_order_assignment_batch_item_expiry
    ON work_order_assignment_batch_item (expires_at);

ALTER TABLE work_order_assignment_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_assignment_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_assignment_batch_rls ON work_order_assignment_batch
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE work_order_assignment_batch_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_assignment_batch_item FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_assignment_batch_item_rls ON work_order_assignment_batch_item
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
