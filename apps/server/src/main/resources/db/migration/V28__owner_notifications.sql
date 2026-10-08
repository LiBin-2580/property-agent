-- P016-B02-C09：物业服务站内公告批次和收件快照。
CREATE TABLE owner_notification_batch (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    created_by UUID NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    scope_type VARCHAR(16) NOT NULL,
    scope_ids JSONB NOT NULL,
    title VARCHAR(100) NOT NULL,
    content VARCHAR(1000) NOT NULL,
    preview_fingerprint CHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL,
    recipient_count INTEGER NOT NULL,
    accepted_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    CONSTRAINT uk_owner_notification_batch_key UNIQUE (tenant_id, community_id, idempotency_key),
    CONSTRAINT uk_owner_notification_batch_scope UNIQUE (tenant_id, community_id, id),
    CONSTRAINT ck_owner_notification_batch_scope CHECK (scope_type IN ('COMMUNITY', 'BUILDINGS', 'ACCOUNTS')),
    CONSTRAINT ck_owner_notification_batch_status CHECK (status IN ('RUNNING', 'COMPLETED', 'INTERRUPTED')),
    CONSTRAINT ck_owner_notification_batch_count CHECK (recipient_count BETWEEN 1 AND 1000),
    CONSTRAINT ck_owner_notification_batch_title CHECK (length(btrim(title)) BETWEEN 1 AND 100),
    CONSTRAINT ck_owner_notification_batch_content CHECK (length(btrim(content)) BETWEEN 1 AND 1000)
);

CREATE UNIQUE INDEX uk_owner_notification_running
    ON owner_notification_batch (tenant_id, community_id) WHERE status = 'RUNNING';
CREATE INDEX idx_owner_notification_accepted
    ON owner_notification_batch (tenant_id, community_id, accepted_at DESC);

CREATE TABLE owner_notification_batch_item (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    community_id UUID NOT NULL,
    batch_id UUID NOT NULL,
    owner_account_id UUID NOT NULL,
    status VARCHAR(16) NOT NULL,
    error_code VARCHAR(64),
    processed_at TIMESTAMPTZ,
    CONSTRAINT fk_owner_notification_item_batch FOREIGN KEY (tenant_id, community_id, batch_id)
        REFERENCES owner_notification_batch (tenant_id, community_id, id),
    CONSTRAINT fk_owner_notification_item_owner FOREIGN KEY (tenant_id, community_id, owner_account_id)
        REFERENCES owner_account (tenant_id, community_id, id),
    CONSTRAINT uk_owner_notification_item UNIQUE (tenant_id, community_id, batch_id, owner_account_id),
    CONSTRAINT ck_owner_notification_item_status CHECK (status IN ('PENDING', 'SENT', 'SKIPPED', 'FAILED')),
    CONSTRAINT ck_owner_notification_item_error CHECK
        ((status = 'FAILED' AND error_code IS NOT NULL) OR (status <> 'FAILED' AND error_code IS NULL)),
    CONSTRAINT ck_owner_notification_item_processed CHECK
        ((status = 'PENDING' AND processed_at IS NULL) OR (status <> 'PENDING' AND processed_at IS NOT NULL))
);
CREATE INDEX idx_owner_notification_inbox
    ON owner_notification_batch_item (tenant_id, community_id, owner_account_id, status, processed_at DESC, id DESC);

ALTER TABLE owner_notification_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE owner_notification_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY owner_notification_batch_rls ON owner_notification_batch
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE owner_notification_batch_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE owner_notification_batch_item FORCE ROW LEVEL SECURITY;
CREATE POLICY owner_notification_batch_item_rls ON owner_notification_batch_item
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
