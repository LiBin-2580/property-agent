-- M6 线下缴费、分配与冲销/更正（P005-M6-3/4）。
-- FR-BILL-008~013，BR-014/024，INV-009，ADR-009。

CREATE TABLE payment (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL REFERENCES tenant (id),
    community_id     UUID          NOT NULL REFERENCES community (id),
    amount           NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    paid_at          TIMESTAMPTZ   NOT NULL,
    method           VARCHAR(24)   NOT NULL CHECK (method IN ('CASH', 'BANK_TRANSFER', 'WECHAT', 'ALIPAY', 'OTHER')),
    reference        VARCHAR(128),
    note             VARCHAR(500),
    operator_id      UUID,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0
);

CREATE INDEX idx_payment_tenant_paid_at ON payment (tenant_id, paid_at);

CREATE TABLE payment_allocation (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL REFERENCES tenant (id),
    community_id     UUID          NOT NULL REFERENCES community (id),
    payment_id       UUID          NOT NULL REFERENCES payment (id) ON DELETE RESTRICT,
    bill_id          UUID          NOT NULL REFERENCES bill (id) ON DELETE RESTRICT,
    amount           NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (payment_id, bill_id)
);

CREATE INDEX idx_payment_allocation_tenant_bill ON payment_allocation (tenant_id, bill_id);

CREATE TABLE payment_adjustment (
    id               UUID          PRIMARY KEY,
    tenant_id        UUID          NOT NULL REFERENCES tenant (id),
    community_id     UUID          NOT NULL REFERENCES community (id),
    payment_id       UUID          NOT NULL REFERENCES payment (id) ON DELETE RESTRICT,
    bill_id          UUID          NOT NULL REFERENCES bill (id) ON DELETE RESTRICT,
    type             VARCHAR(20)   NOT NULL CHECK (type IN ('REVERSAL', 'CORRECTION')),
    amount           NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    reason           VARCHAR(500)  NOT NULL,
    operator_id      UUID,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0
);

CREATE INDEX idx_payment_adjustment_tenant_payment ON payment_adjustment (tenant_id, payment_id);
CREATE INDEX idx_payment_adjustment_tenant_bill ON payment_adjustment (tenant_id, bill_id);

ALTER TABLE payment ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment FORCE ROW LEVEL SECURITY;
CREATE POLICY payment_rls ON payment
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE payment_allocation ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_allocation FORCE ROW LEVEL SECURITY;
CREATE POLICY payment_allocation_rls ON payment_allocation
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

ALTER TABLE payment_adjustment ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_adjustment FORCE ROW LEVEL SECURITY;
CREATE POLICY payment_adjustment_rls ON payment_adjustment
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

