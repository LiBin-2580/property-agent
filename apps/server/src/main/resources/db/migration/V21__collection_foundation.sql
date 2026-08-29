-- =============================================================
-- V21: 催缴任务、提醒、缴费承诺、服务争议（M7 基础）
-- =============================================================

-- collection_task: 催缴任务（FR-COL-001，每日扫描产物）
CREATE TABLE collection_task (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    bill_id UUID NOT NULL,
    unit_id UUID NOT NULL,
    owner_account_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    current_stage INTEGER NOT NULL DEFAULT 0,
    paused_reason VARCHAR(64),
    paused_at TIMESTAMPTZ,
    next_action_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_collection_task_status CHECK (status IN ('ACTIVE','PAUSED','COMPLETED','CANCELLED'))
);

-- 条件唯一索引：同一 tenant+bill 下仅允许一个 ACTIVE/PAUSED 任务
CREATE UNIQUE INDEX uq_collection_task_active ON collection_task(tenant_id, bill_id)
    WHERE status IN ('ACTIVE','PAUSED');

-- collection_task 外键索引
CREATE INDEX idx_collection_task_tenant_status ON collection_task(tenant_id, status);
CREATE INDEX idx_collection_task_tenant_unit ON collection_task(tenant_id, unit_id);
CREATE INDEX idx_collection_task_next_action ON collection_task(tenant_id, next_action_at)
    WHERE status = 'ACTIVE';

-- collection_reminder: 催缴提醒记录（FR-COL-002/004）
CREATE TABLE collection_reminder (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    collection_task_id UUID NOT NULL REFERENCES collection_task(id),
    stage INTEGER NOT NULL,
    template_id VARCHAR(64) NOT NULL,
    content TEXT,
    channel VARCHAR(32) NOT NULL DEFAULT 'OWNER_WEB',
    business_key VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    sent_at TIMESTAMPTZ,
    skip_reason VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_collection_reminder_status CHECK (status IN ('PENDING','SENT','SKIPPED','FAILED'))
);

-- 同一 tenant 下 business_key 唯一（幂等防重）
CREATE UNIQUE INDEX uq_collection_reminder_biz ON collection_reminder(tenant_id, business_key);
CREATE INDEX idx_collection_reminder_task ON collection_reminder(tenant_id, collection_task_id);

-- payment_promise: 缴费承诺（FR-COL-005，BR-015）
CREATE TABLE payment_promise (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    collection_task_id UUID REFERENCES collection_task(id),
    bill_id UUID,
    owner_account_id UUID NOT NULL,
    promised_date DATE NOT NULL,
    amount NUMERIC(12,2),
    source_message_id UUID,
    status VARCHAR(32) NOT NULL DEFAULT 'RECORDED',
    follow_up_task_id UUID,
    fulfilled_at TIMESTAMPTZ,
    broken_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    cancel_reason VARCHAR(500),
    version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_payment_promise_status CHECK (status IN ('RECORDED','DUE','FULFILLED','BROKEN','CANCELLED'))
);

CREATE INDEX idx_payment_promise_tenant_task ON payment_promise(tenant_id, collection_task_id);
CREATE INDEX idx_payment_promise_tenant_owner ON payment_promise(tenant_id, owner_account_id);
CREATE INDEX idx_payment_promise_tenant_status ON payment_promise(tenant_id, status);
CREATE INDEX idx_payment_promise_due ON payment_promise(tenant_id, promised_date, status)
    WHERE status = 'RECORDED';

-- service_dispute: 服务争议（FR-COL-006，房屋级暂停）
CREATE TABLE service_dispute (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    unit_id UUID NOT NULL,
    owner_account_id UUID NOT NULL,
    reason TEXT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    source_message_id UUID,
    related_work_order_id UUID,
    paused_at TIMESTAMPTZ,
    paused_by VARCHAR(200),
    recovery_suggestion TEXT,
    recovery_suggested_at TIMESTAMPTZ,
    decision_outcome VARCHAR(32),
    decision_decided_by VARCHAR(200),
    decision_decided_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_service_dispute_status CHECK (status IN ('OPEN','SERVICE_RESOLVED','RECOVERY_PENDING','CLOSED'))
);

CREATE INDEX idx_service_dispute_tenant_unit ON service_dispute(tenant_id, unit_id);
CREATE INDEX idx_service_dispute_tenant_status ON service_dispute(tenant_id, status);

-- RLS（强制行级安全）
ALTER TABLE collection_task ENABLE ROW LEVEL SECURITY;
ALTER TABLE collection_task FORCE ROW LEVEL SECURITY;
CREATE POLICY collection_task_tenant ON collection_task
    USING (tenant_id::text = current_setting('app.tenant_id', true));

ALTER TABLE collection_reminder ENABLE ROW LEVEL SECURITY;
ALTER TABLE collection_reminder FORCE ROW LEVEL SECURITY;
CREATE POLICY collection_reminder_tenant ON collection_reminder
    USING (tenant_id::text = current_setting('app.tenant_id', true));

ALTER TABLE payment_promise ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_promise FORCE ROW LEVEL SECURITY;
CREATE POLICY payment_promise_tenant ON payment_promise
    USING (tenant_id::text = current_setting('app.tenant_id', true));

ALTER TABLE service_dispute ENABLE ROW LEVEL SECURITY;
ALTER TABLE service_dispute FORCE ROW LEVEL SECURITY;
CREATE POLICY service_dispute_tenant ON service_dispute
    USING (tenant_id::text = current_setting('app.tenant_id', true));

-- Grants（与 V3 一致：authenticated + service_role）
GRANT SELECT, INSERT, UPDATE ON collection_task TO authenticated, service_role;
GRANT SELECT, INSERT, UPDATE ON collection_reminder TO authenticated, service_role;
GRANT SELECT, INSERT, UPDATE ON payment_promise TO authenticated, service_role;
GRANT SELECT, INSERT, UPDATE ON service_dispute TO authenticated, service_role;
