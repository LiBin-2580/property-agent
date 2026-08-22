-- M6 收费标准、账单预览与 bill 扩展（P005-M6-1/2）。
-- FR-BILL-001~007/014，STATE-BILL-001，INV-008，ADR-009。

CREATE SEQUENCE bill_no_seq START WITH 1 INCREMENT BY 1;

CREATE TABLE charge_standard (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL REFERENCES tenant (id),
    community_id     UUID          NOT NULL REFERENCES community (id),
    name             VARCHAR(64)   NOT NULL,
    fee_type         VARCHAR(20)   NOT NULL CHECK (fee_type IN ('PROPERTY_FEE', 'PARKING_FEE')),
    unit_price       NUMERIC(12,2) NOT NULL CHECK (unit_price >= 0),
    billing_period   VARCHAR(20)   NOT NULL CHECK (billing_period IN ('MONTH', 'QUARTER', 'YEAR')),
    effective_from   DATE          NOT NULL,
    effective_to     DATE,
    status           VARCHAR(20)   NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    version          BIGINT        NOT NULL DEFAULT 0,
    created_by       UUID,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by       UUID,
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE INDEX idx_charge_standard_tenant_fee_status
    ON charge_standard (tenant_id, fee_type, status);

CREATE TABLE bill_preview (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    community_id     UUID         NOT NULL REFERENCES community (id),
    fee_type         VARCHAR(20)  NOT NULL CHECK (fee_type IN ('PROPERTY_FEE', 'PARKING_FEE')),
    period_start     DATE         NOT NULL,
    period_end       DATE         NOT NULL,
    unit_ids         JSONB,
    items            JSONB        NOT NULL,
    error_count      INT          NOT NULL CHECK (error_count >= 0),
    summary          JSONB,
    expires_at       TIMESTAMPTZ  NOT NULL,
    status           VARCHAR(20)  NOT NULL CHECK (status IN ('ACTIVE', 'CONSUMED', 'EXPIRED')),
    created_by       UUID,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CHECK (period_end >= period_start)
);

CREATE INDEX idx_bill_preview_tenant_status ON bill_preview (tenant_id, status, expires_at);

ALTER TABLE bill
    ADD COLUMN no VARCHAR(32),
    ADD COLUMN basis VARCHAR(500),
    ADD COLUMN confirmed_at TIMESTAMPTZ,
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD COLUMN cancelled_reason VARCHAR(500),
    ADD COLUMN preview_id UUID REFERENCES bill_preview (id) ON DELETE SET NULL;

ALTER TABLE bill ADD CONSTRAINT uk_bill_tenant_no UNIQUE (tenant_id, no);

CREATE UNIQUE INDEX uk_bill_active_period
    ON bill (tenant_id, unit_id, fee_type, period_start, period_end)
    WHERE status IN ('CONFIRMED_UNPAID', 'PARTIALLY_PAID', 'PAID');

CREATE INDEX idx_bill_tenant_status_period ON bill (tenant_id, status, period_start);
CREATE INDEX idx_bill_tenant_status_due ON bill (tenant_id, status, due_date);
CREATE INDEX idx_bill_preview_id ON bill (preview_id);

ALTER TABLE charge_standard ENABLE ROW LEVEL SECURITY;
ALTER TABLE charge_standard FORCE ROW LEVEL SECURITY;
CREATE POLICY charge_standard_rls ON charge_standard
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE bill_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE bill_preview FORCE ROW LEVEL SECURITY;
CREATE POLICY bill_preview_rls ON bill_preview
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

