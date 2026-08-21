-- =====================================================================
-- V11: billing 最小 bill 表（客服账单摘要所需字段）
-- Domain Model ENTITY-BILL-002（Bill，最小摘要子集）；
-- FR-CS-010（客服账单摘要）、AC-031（字段级授权）、TEST-SEC-010；
-- 决策 1（M3 建立最小 bill 表，M6 扩展收费标准/缴费/分配/更正字段；
-- 唯一约束（同房屋同费用类型同账期单有效账单）M6 建立）；
-- ADR-009 §5/§6、System Design §7.1/§7.2（FORCE RLS，application_role 无
-- BYPASSRLS）、§8.1（UUID 主键、UTC、金额精度、version）
-- =====================================================================

-- 1. bill：已确认应收账单（ENTITY-BILL-002，最小摘要子集）
CREATE TABLE bill (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL REFERENCES tenant (id),
    community_id  UUID         NOT NULL REFERENCES community (id),
    unit_id       UUID         NOT NULL REFERENCES property_unit (id) ON DELETE RESTRICT, -- tenant 维度 FK（M2 风格，RESTRICT 防止删除有账单的房屋）
    fee_type      VARCHAR(20)  NOT NULL,   -- PROPERTY_FEE/PARKING_FEE（契约 FeeType）
    amount        NUMERIC(12,2) NOT NULL,
    paid_amount   NUMERIC(12,2) NOT NULL,
    unpaid_amount NUMERIC(12,2) NOT NULL,
    period_start  DATE         NOT NULL,
    period_end    DATE         NOT NULL,
    due_date      DATE         NOT NULL,
    status        VARCHAR(20)  NOT NULL,   -- DRAFT_PREVIEW/CONFIRMED_UNPAID/PARTIALLY_PAID/PAID/CANCELLED（契约 BillStatus）
    arrears_days  INT,                     -- 欠费时长，可空（未欠费/未到期无值）
    version       BIGINT       NOT NULL DEFAULT 0, -- 乐观锁（M6 写端点用）
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_bill_tenant_community ON bill (tenant_id, community_id);
CREATE INDEX idx_bill_unit ON bill (unit_id);
CREATE INDEX idx_bill_status ON bill (status);

-- 2. RLS 启用与强制（System Design §7.1/§7.2，与 V10 同构）
ALTER TABLE bill ENABLE ROW LEVEL SECURITY;
ALTER TABLE bill FORCE ROW LEVEL SECURITY;

-- 3. RLS Policy：同时校验 Tenant 与 Community（INV-001，未设上下文时 0 行）
CREATE POLICY bill_rls ON bill
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
