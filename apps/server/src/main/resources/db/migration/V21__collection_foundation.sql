-- =============================================================
-- V21: 催缴任务、提醒、缴费承诺、服务争议（M7 基础）
-- =============================================================

-- ============================================================
-- 0. 复合唯一索引：为 composite FK 准备（参照 V18 uk_property_unit_tenant_community_id）
-- ============================================================
CREATE UNIQUE INDEX uk_bill_tenant_community_id
    ON bill (tenant_id, community_id, id);

CREATE UNIQUE INDEX uk_owner_account_tenant_community_id
    ON owner_account (tenant_id, community_id, id);

-- ============================================================
-- 1. collection_task: 催缴任务（FR-COL-001，每日扫描产物）
-- ============================================================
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
    CONSTRAINT ck_collection_task_status CHECK (status IN ('ACTIVE','PAUSED','COMPLETED','CANCELLED')),
    CONSTRAINT ck_collection_task_stage CHECK (current_stage IN (0, 1, 7, 15, 30)),
    CONSTRAINT fk_collection_task_bill_tenant_community
        FOREIGN KEY (tenant_id, community_id, bill_id)
        REFERENCES bill (tenant_id, community_id, id),
    CONSTRAINT fk_collection_task_unit_tenant_community
        FOREIGN KEY (tenant_id, community_id, unit_id)
        REFERENCES property_unit (tenant_id, community_id, id),
    CONSTRAINT fk_collection_task_owner_tenant_community
        FOREIGN KEY (tenant_id, community_id, owner_account_id)
        REFERENCES owner_account (tenant_id, community_id, id)
);

-- 复合唯一索引：collection_reminder 的 composite FK 目标
CREATE UNIQUE INDEX uk_collection_task_tenant_community_id
    ON collection_task (tenant_id, community_id, id);

-- 条件唯一索引：同一 tenant+bill 下仅允许一个 ACTIVE/PAUSED 任务
CREATE UNIQUE INDEX uq_collection_task_active ON collection_task(tenant_id, bill_id)
    WHERE status IN ('ACTIVE','PAUSED');

-- collection_task 查询索引
CREATE INDEX idx_collection_task_tenant_status ON collection_task(tenant_id, status);
CREATE INDEX idx_collection_task_tenant_unit ON collection_task(tenant_id, unit_id);
CREATE INDEX idx_collection_task_next_action ON collection_task(tenant_id, next_action_at)
    WHERE status = 'ACTIVE';

-- ============================================================
-- 2. collection_reminder: 催缴提醒记录（FR-COL-002/004）
-- ============================================================
CREATE TABLE collection_reminder (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    collection_task_id UUID NOT NULL,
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
    CONSTRAINT ck_collection_reminder_status
        CHECK (status IN ('PENDING','SENDING','SENT','SKIPPED','FAILED','RETRY','DRAFT_LETTER')),
    CONSTRAINT ck_collection_reminder_stage
        CHECK (stage IN (1, 7, 15, 30)),
    CONSTRAINT fk_collection_reminder_task_tenant_community
        FOREIGN KEY (tenant_id, community_id, collection_task_id)
        REFERENCES collection_task (tenant_id, community_id, id)
);

-- 同一 tenant 下 business_key 唯一（幂等防重）
CREATE UNIQUE INDEX uq_collection_reminder_biz ON collection_reminder(tenant_id, business_key);
CREATE UNIQUE INDEX uq_collection_reminder_task_stage ON collection_reminder(tenant_id, collection_task_id, stage);
CREATE INDEX idx_collection_reminder_task ON collection_reminder(tenant_id, collection_task_id);

-- ============================================================
-- 3. payment_promise: 缴费承诺（FR-COL-005，BR-015）
-- ============================================================
CREATE TABLE payment_promise (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenant(id),
    community_id UUID NOT NULL REFERENCES community(id),
    collection_task_id UUID,
    bill_id UUID,
    unit_id UUID NOT NULL,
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
    CONSTRAINT ck_payment_promise_status
        CHECK (status IN ('RECORDED','DUE','FULFILLED','BROKEN','CANCELLED')),
    CONSTRAINT fk_payment_promise_task_tenant_community
        FOREIGN KEY (tenant_id, community_id, collection_task_id)
        REFERENCES collection_task (tenant_id, community_id, id),
    CONSTRAINT fk_payment_promise_bill_tenant_community
        FOREIGN KEY (tenant_id, community_id, bill_id)
        REFERENCES bill (tenant_id, community_id, id),
    CONSTRAINT fk_payment_promise_unit_tenant_community
        FOREIGN KEY (tenant_id, community_id, unit_id)
        REFERENCES property_unit (tenant_id, community_id, id),
    CONSTRAINT fk_payment_promise_owner_tenant_community
        FOREIGN KEY (tenant_id, community_id, owner_account_id)
        REFERENCES owner_account (tenant_id, community_id, id)
);

-- 条件唯一索引：同一 unit 下仅允许一个活跃承诺
CREATE UNIQUE INDEX uq_payment_promise_active ON payment_promise(tenant_id, unit_id)
    WHERE status IN ('RECORDED','DUE');

CREATE INDEX idx_payment_promise_tenant_task ON payment_promise(tenant_id, collection_task_id);
CREATE INDEX idx_payment_promise_tenant_owner ON payment_promise(tenant_id, owner_account_id);
CREATE INDEX idx_payment_promise_tenant_status ON payment_promise(tenant_id, status);
CREATE INDEX idx_payment_promise_due ON payment_promise(tenant_id, promised_date, status)
    WHERE status = 'RECORDED';

-- ============================================================
-- 4. service_dispute: 服务争议（FR-COL-006，房屋级暂停）
-- ============================================================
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
    CONSTRAINT ck_service_dispute_status
        CHECK (status IN ('OPEN','SERVICE_RESOLVED','RECOVERY_PENDING','CLOSED')),
    CONSTRAINT fk_service_dispute_unit_tenant_community
        FOREIGN KEY (tenant_id, community_id, unit_id)
        REFERENCES property_unit (tenant_id, community_id, id),
    CONSTRAINT fk_service_dispute_owner_tenant_community
        FOREIGN KEY (tenant_id, community_id, owner_account_id)
        REFERENCES owner_account (tenant_id, community_id, id)
);

-- 条件唯一索引：同一 unit 下仅允许一个 OPEN 争议
CREATE UNIQUE INDEX uq_service_dispute_open ON service_dispute(tenant_id, unit_id)
    WHERE status IN ('OPEN', 'SERVICE_RESOLVED', 'RECOVERY_PENDING');

CREATE INDEX idx_service_dispute_tenant_unit ON service_dispute(tenant_id, unit_id);
CREATE INDEX idx_service_dispute_tenant_status ON service_dispute(tenant_id, status);

-- ============================================================
-- 5. RLS（强制行级安全，含 tenant + community 双条件）
--    模式与 V3/V6/V11/V18 一致：NULLIF 空串归一 + community_id 条件
-- ============================================================
ALTER TABLE collection_task ENABLE ROW LEVEL SECURITY;
ALTER TABLE collection_task FORCE ROW LEVEL SECURITY;
CREATE POLICY collection_task_rls ON collection_task
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE collection_reminder ENABLE ROW LEVEL SECURITY;
ALTER TABLE collection_reminder FORCE ROW LEVEL SECURITY;
CREATE POLICY collection_reminder_rls ON collection_reminder
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE payment_promise ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_promise FORCE ROW LEVEL SECURITY;
CREATE POLICY payment_promise_rls ON payment_promise
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE service_dispute ENABLE ROW LEVEL SECURITY;
ALTER TABLE service_dispute FORCE ROW LEVEL SECURITY;
CREATE POLICY service_dispute_rls ON service_dispute
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
