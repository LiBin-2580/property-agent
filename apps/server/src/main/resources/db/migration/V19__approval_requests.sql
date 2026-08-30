CREATE TABLE approval_request (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    action_type VARCHAR(64) NOT NULL,
    target_type VARCHAR(32) NOT NULL,
    target_id UUID NOT NULL,
    target_summary VARCHAR(1000) NOT NULL,
    target_version BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    risk_level VARCHAR(8) NOT NULL,
    requires_role003 BOOLEAN NOT NULL DEFAULT false,
    requester_id UUID NOT NULL,
    requester_name VARCHAR(64) NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    expected_side_effects VARCHAR(1000),
    comment VARCHAR(1000),
    agent_run_id UUID,
    previous_request_id UUID,
    payload JSONB,
    expires_at TIMESTAMPTZ NOT NULL,
    decided_by_id UUID,
    decided_by_name VARCHAR(64),
    decided_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uk_approval_tenant_community_id UNIQUE (tenant_id, community_id, id),
    CONSTRAINT ck_approval_action CHECK (action_type IN ('WORK_ORDER_ASSIGNMENT','WORK_ORDER_PRIORITY_CHANGE','COLLECTION_RESUME','COLLECTION_LETTER_SEND')),
    CONSTRAINT ck_approval_status CHECK (status IN ('PENDING','APPROVED','REJECTED','RETURNED','WITHDRAWN','EXPIRED','INVALIDATED')),
    CONSTRAINT ck_approval_risk CHECK (risk_level IN ('L1','L2','L3')),
    CONSTRAINT ck_approval_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_approval_previous_not_self CHECK (previous_request_id IS NULL OR previous_request_id <> id),
    CONSTRAINT ck_approval_role003 CHECK (
        requires_role003 = (action_type IN ('COLLECTION_RESUME','COLLECTION_LETTER_SEND'))
    ),
    CONSTRAINT fk_approval_previous FOREIGN KEY (tenant_id, community_id, previous_request_id) REFERENCES approval_request(tenant_id, community_id, id)
);
CREATE UNIQUE INDEX uk_approval_tenant_id ON approval_request(tenant_id, id);
CREATE INDEX idx_approval_tenant_status ON approval_request(tenant_id, status);
CREATE INDEX idx_approval_pending_expiry ON approval_request(tenant_id, community_id, expires_at)
    WHERE status = 'PENDING';
CREATE UNIQUE INDEX uk_approval_pending_occurrence
    ON approval_request(tenant_id, community_id, action_type, target_id, target_version)
    WHERE status = 'PENDING';
CREATE INDEX idx_approval_target ON approval_request(tenant_id, target_type, target_id);
CREATE INDEX idx_approval_requester ON approval_request(tenant_id, requester_id);
ALTER TABLE approval_request ENABLE ROW LEVEL SECURITY;
ALTER TABLE approval_request FORCE ROW LEVEL SECURITY;
CREATE POLICY approval_request_tenant_isolation ON approval_request
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
