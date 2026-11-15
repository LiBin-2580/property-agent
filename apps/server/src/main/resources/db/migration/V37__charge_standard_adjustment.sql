-- V37: 收费标准调整申请与生效历史（16.d，B05 Phase 8，FR-BILL-017）
-- 完整小工作流：ROLE-003 发起调价申请（新价 + 生效日期 ≥ 当日）→ STATE-APR-001 审批
-- （requires_role003）→ 批准后原子生效：旧行 effective_to 收口、新行插入、history 追加。
-- 不做回滚：回滚 = 再发一次反向调整申请；历史账单不回算。

CREATE TABLE charge_standard_adjustment (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL REFERENCES tenant (id),
    community_id     UUID          NOT NULL REFERENCES community (id),
    standard_id      UUID          NOT NULL REFERENCES charge_standard (id),
    standard_name    VARCHAR(64)   NOT NULL,
    fee_type         VARCHAR(20)   NOT NULL,
    billing_period   VARCHAR(20)   NOT NULL,
    old_unit_price   NUMERIC(12,2) NOT NULL,
    new_unit_price   NUMERIC(12,2) NOT NULL CHECK (new_unit_price >= 0),
    effective_from   DATE          NOT NULL,
    old_version      BIGINT        NOT NULL,
    status           VARCHAR(20)   NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
    requested_by     UUID          NOT NULL,
    approval_id      UUID,
    decided_by       UUID,
    decided_at       TIMESTAMPTZ,
    version          BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX idx_charge_standard_adjustment_list
    ON charge_standard_adjustment (tenant_id, community_id, created_at DESC);
CREATE INDEX idx_charge_standard_adjustment_standard
    ON charge_standard_adjustment (tenant_id, community_id, standard_id, status);

-- 不变量：同一标准同时最多一个 PENDING 申请（FR-BILL-017/STATE-BILL-ADJ-001）
CREATE UNIQUE INDEX uq_charge_standard_adjustment_pending
    ON charge_standard_adjustment (tenant_id, standard_id) WHERE status = 'PENDING';

ALTER TABLE charge_standard_adjustment ENABLE ROW LEVEL SECURITY;
ALTER TABLE charge_standard_adjustment FORCE ROW LEVEL SECURITY;
CREATE POLICY charge_standard_adjustment_rls ON charge_standard_adjustment
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE TABLE charge_standard_history (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL REFERENCES tenant (id),
    community_id     UUID          NOT NULL REFERENCES community (id),
    adjustment_id    UUID          NOT NULL REFERENCES charge_standard_adjustment (id),
    standard_name    VARCHAR(64)   NOT NULL,
    fee_type         VARCHAR(20)   NOT NULL,
    billing_period   VARCHAR(20)   NOT NULL,
    old_standard_id  UUID,
    old_unit_price   NUMERIC(12,2),
    new_standard_id  UUID          NOT NULL,
    new_unit_price   NUMERIC(12,2) NOT NULL,
    effective_from   DATE          NOT NULL,
    decided_by       UUID,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX idx_charge_standard_history_list
    ON charge_standard_history (tenant_id, community_id, created_at DESC);

ALTER TABLE charge_standard_history ENABLE ROW LEVEL SECURITY;
ALTER TABLE charge_standard_history FORCE ROW LEVEL SECURITY;
CREATE POLICY charge_standard_history_rls ON charge_standard_history
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 16.d 审批动作类型白名单扩展（V19 ck_approval_action / ck_approval_role003 基础上新增）
ALTER TABLE approval_request DROP CONSTRAINT ck_approval_action;
ALTER TABLE approval_request ADD CONSTRAINT ck_approval_action
    CHECK (action_type IN ('WORK_ORDER_ASSIGNMENT', 'WORK_ORDER_PRIORITY_CHANGE',
                           'COLLECTION_RESUME', 'COLLECTION_LETTER_SEND',
                           'CHARGE_STANDARD_ADJUSTMENT'));
ALTER TABLE approval_request DROP CONSTRAINT ck_approval_role003;
ALTER TABLE approval_request ADD CONSTRAINT ck_approval_role003 CHECK (
    requires_role003 = (action_type IN ('COLLECTION_RESUME', 'COLLECTION_LETTER_SEND',
                                        'CHARGE_STANDARD_ADJUSTMENT'))
);
