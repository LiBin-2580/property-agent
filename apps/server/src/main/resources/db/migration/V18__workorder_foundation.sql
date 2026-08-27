-- M5-1 workorder 模块基础设施（P007）。
-- 五张新表 + workflow_task/work_item 扩展 + RLS。
-- 对应 TASK-017（Migration V18）。

CREATE UNIQUE INDEX uk_property_unit_tenant_community_id
    ON property_unit (tenant_id, community_id, id);
CREATE UNIQUE INDEX uk_internal_account_tenant_community_id
    ON internal_account (tenant_id, community_id, id);

-- ============================================================
-- 1. work_order 工单主表
-- ============================================================
CREATE TABLE work_order (
    id                              UUID         PRIMARY KEY,
    tenant_id                       UUID         NOT NULL REFERENCES tenant(id),
    community_id                    UUID         NOT NULL REFERENCES community(id),
    unit_id                         UUID         NOT NULL,
    no                              VARCHAR(32)  NOT NULL,
    category                        VARCHAR(64),
    description                     VARCHAR(2000) NOT NULL,
    contact_phone                   VARCHAR(20)  NOT NULL,
    status                          VARCHAR(32)  NOT NULL DEFAULT 'PENDING_ASSIGNMENT',
    risk_level                      VARCHAR(16)  NOT NULL DEFAULT 'NORMAL',
    assigned_repairer_id            UUID,
    recommended_repairer_id         UUID,
    recommendation_reason           VARCHAR(500),
    classification_confidence       NUMERIC(5,4) CHECK (classification_confidence >= 0 AND classification_confidence <= 1),
    l3_reason                       VARCHAR(500),
    classified_at                   TIMESTAMPTZ,
    expected_completion_at          TIMESTAMPTZ,
    cancel_requested                BOOLEAN      NOT NULL DEFAULT false,
    cancel_request_reason           VARCHAR(500),
    reject_reason                   VARCHAR(500),
    owner_feedback                  VARCHAR(1000),
    owner_feedback_satisfied        BOOLEAN,
    reopen_requested                BOOLEAN      NOT NULL DEFAULT false,
    reopen_requested_at             TIMESTAMPTZ,
    closed_without_owner_confirmation BOOLEAN     NOT NULL DEFAULT false,
    completed_at                    TIMESTAMPTZ,
    version                         BIGINT       NOT NULL DEFAULT 0,
    created_at                      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_work_order_no UNIQUE (tenant_id, no),
    CONSTRAINT ck_work_order_status CHECK (status IN (
        'PENDING_INFO', 'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE',
        'IN_PROGRESS', 'PENDING_INSPECTION', 'CLOSED', 'CANCELLED', 'REJECTED'
    )),
    CONSTRAINT ck_work_order_risk_level CHECK (risk_level IN ('NORMAL', 'EMERGENCY', 'L3_RISK')),
    CONSTRAINT fk_work_order_unit_tenant_community FOREIGN KEY (tenant_id, community_id, unit_id)
        REFERENCES property_unit (tenant_id, community_id, id),
    CONSTRAINT fk_work_order_assigned_tenant_community FOREIGN KEY (tenant_id, community_id, assigned_repairer_id)
        REFERENCES internal_account (tenant_id, community_id, id),
    CONSTRAINT fk_work_order_recommended_tenant_community FOREIGN KEY (tenant_id, community_id, recommended_repairer_id)
        REFERENCES internal_account (tenant_id, community_id, id)
);

CREATE INDEX idx_wo_tenant_status ON work_order (tenant_id, status);
CREATE INDEX idx_wo_tenant_unit   ON work_order (tenant_id, unit_id);
CREATE INDEX idx_wo_tenant_updated ON work_order (tenant_id, updated_at);
CREATE UNIQUE INDEX uk_work_order_tenant_community_id ON work_order (tenant_id, community_id, id);

-- ============================================================
-- 2. work_order_assignment 派单记录
-- ============================================================
CREATE TABLE work_order_assignment (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL REFERENCES tenant(id),
    community_id    UUID         NOT NULL REFERENCES community(id),
    work_order_id   UUID         NOT NULL,
    repairer_id     UUID         NOT NULL,
    assigned_by_type VARCHAR(16) NOT NULL,
    assigned_by     UUID,
    reason          VARCHAR(500) NOT NULL,
    assigned_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    status          VARCHAR(16)  NOT NULL DEFAULT 'ASSIGNED',
    accepted_at     TIMESTAMPTZ,
    rejected_at     TIMESTAMPTZ,
    reject_reason   VARCHAR(500),
    CONSTRAINT ck_woa_status CHECK (status IN ('ASSIGNED', 'ACCEPTED', 'REJECTED')),
    CONSTRAINT ck_woa_assigned_by_type CHECK (assigned_by_type IN ('STAFF', 'AGENT', 'SYSTEM')),
    CONSTRAINT fk_woa_work_order_tenant_community FOREIGN KEY (tenant_id, community_id, work_order_id)
        REFERENCES work_order (tenant_id, community_id, id),
    CONSTRAINT fk_woa_repairer_tenant_community FOREIGN KEY (tenant_id, community_id, repairer_id)
        REFERENCES internal_account (tenant_id, community_id, id)
);

CREATE INDEX idx_woa_tenant_wo ON work_order_assignment (tenant_id, work_order_id);

-- ============================================================
-- 3. work_order_event 操作日志
-- ============================================================
CREATE TABLE work_order_event (
    id                  UUID         PRIMARY KEY,
    tenant_id           UUID         NOT NULL REFERENCES tenant(id),
    community_id        UUID         NOT NULL REFERENCES community(id),
    work_order_id       UUID         NOT NULL,
    action              VARCHAR(64)  NOT NULL,
    from_state          VARCHAR(32),
    to_state            VARCHAR(32),
    actor_type          VARCHAR(16)  NOT NULL,
    actor_id            UUID,
    actor_name          VARCHAR(64)  NOT NULL,
    comment             VARCHAR(1000),
    approval_request_id UUID,
    occurred_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_woe_work_order_tenant_community FOREIGN KEY (tenant_id, community_id, work_order_id)
        REFERENCES work_order (tenant_id, community_id, id),
    CONSTRAINT ck_woe_actor_type CHECK (actor_type IN ('STAFF', 'OWNER', 'AGENT', 'SYSTEM')),
    CONSTRAINT ck_woe_from_state CHECK (from_state IS NULL OR from_state IN (
        'PENDING_INFO', 'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE', 'IN_PROGRESS',
        'PENDING_INSPECTION', 'CLOSED', 'CANCELLED', 'REJECTED')),
    CONSTRAINT ck_woe_to_state CHECK (to_state IS NULL OR to_state IN (
        'PENDING_INFO', 'PENDING_ASSIGNMENT', 'PENDING_ACCEPTANCE', 'IN_PROGRESS',
        'PENDING_INSPECTION', 'CLOSED', 'CANCELLED', 'REJECTED'))
);

CREATE INDEX idx_woe_tenant_wo ON work_order_event (tenant_id, work_order_id, occurred_at);

-- ============================================================
-- 4. work_order_attachment 附件
-- ============================================================
CREATE TABLE work_order_attachment (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL REFERENCES tenant(id),
    community_id    UUID         NOT NULL REFERENCES community(id),
    work_order_id   UUID         NOT NULL,
    object_key      VARCHAR(500) NOT NULL,
    file_name       VARCHAR(255) NOT NULL,
    mime_type       VARCHAR(64)  NOT NULL,
    size_bytes      BIGINT       NOT NULL,
    uploaded_by     UUID         NOT NULL,
    uploaded_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_woatt_work_order_tenant_community FOREIGN KEY (tenant_id, community_id, work_order_id)
        REFERENCES work_order (tenant_id, community_id, id),
    CONSTRAINT ck_woatt_size_positive CHECK (size_bytes > 0)
);

CREATE INDEX idx_woatt_tenant_wo ON work_order_attachment (tenant_id, work_order_id);

-- ============================================================
-- 5. work_order_timeout_settings 超时配置
-- ============================================================
CREATE TABLE work_order_timeout_settings (
    id                          UUID    PRIMARY KEY,
    tenant_id                   UUID    NOT NULL REFERENCES tenant(id),
    community_id                UUID    NOT NULL REFERENCES community(id),
    work_order_id               UUID,
    acceptance_timeout_minutes  INT     NOT NULL DEFAULT 30,
    inspection_timeout_hours    INT     NOT NULL DEFAULT 24,
    updated_by                  UUID    NOT NULL,
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    version                     BIGINT  NOT NULL DEFAULT 0,
    CONSTRAINT fk_wots_work_order_tenant_community FOREIGN KEY (tenant_id, community_id, work_order_id)
        REFERENCES work_order (tenant_id, community_id, id),
    CONSTRAINT ck_wots_acceptance_positive CHECK (acceptance_timeout_minutes > 0),
    CONSTRAINT ck_wots_inspection_positive CHECK (inspection_timeout_hours > 0)
);

CREATE UNIQUE INDEX uk_wots_default ON work_order_timeout_settings (tenant_id)
    WHERE work_order_id IS NULL;
CREATE UNIQUE INDEX uk_wots_override ON work_order_timeout_settings (tenant_id, community_id, work_order_id)
    WHERE work_order_id IS NOT NULL;

-- ============================================================
-- 6. workflow_task 扩展列
-- ============================================================
ALTER TABLE workflow_task ADD COLUMN IF NOT EXISTS available_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE workflow_task ADD COLUMN IF NOT EXISTS max_attempts INT NOT NULL DEFAULT 10;
ALTER TABLE workflow_task DROP CONSTRAINT IF EXISTS ck_workflow_task_max_attempts;
ALTER TABLE workflow_task ADD CONSTRAINT ck_workflow_task_max_attempts CHECK (max_attempts > 0);

-- workflow_task 状态 CHECK 扩展：增加 RETRY_WAIT, CANCELLED
-- 需要先删除旧约束再建新的（Flyway 幂等：IF EXISTS + IF NOT EXISTS 不适用于 CHECK，用 DROP + ADD）
ALTER TABLE workflow_task DROP CONSTRAINT IF EXISTS ck_workflow_task_status;
ALTER TABLE workflow_task ADD CONSTRAINT ck_workflow_task_status
    CHECK (status IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'RETRY_WAIT', 'CANCELLED'));

-- ============================================================
-- 7. work_item 扩展：business_key
-- ============================================================
ALTER TABLE work_item ADD COLUMN IF NOT EXISTS business_key VARCHAR(200);
DROP INDEX IF EXISTS uk_wi_tenant_bizkey;
CREATE UNIQUE INDEX IF NOT EXISTS uk_wi_tenant_bizkey
    ON work_item (tenant_id, business_key)
    WHERE business_key IS NOT NULL;

-- ============================================================
-- 8. work_order 工单号序列
-- ============================================================
CREATE SEQUENCE IF NOT EXISTS work_order_no_seq START 1;

-- ============================================================
-- 9. RLS Policy（五张新表）
-- ============================================================
ALTER TABLE work_order ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_rls ON work_order
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE work_order_assignment ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_assignment FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_assignment_rls ON work_order_assignment
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE work_order_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_event FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_event_rls ON work_order_event
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE work_order_attachment ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_attachment FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_attachment_rls ON work_order_attachment
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE work_order_timeout_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_order_timeout_settings FORCE ROW LEVEL SECURITY;
CREATE POLICY work_order_timeout_settings_rls ON work_order_timeout_settings
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
