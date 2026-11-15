-- V35: 收费标准批量导入批次（31，B05 Phase 7，FR-BILL-016）
-- 两段式导入：上传即完成全量校验（READY/INVALID，同步返回报告），
-- 确认后整批原子写入 charge_standard；任一行失败全批不落库，不留部分数据。
-- 校验通过行与错误报告均以 JSONB 内联存储（单批上限 500 行，无需行级子表）。

CREATE TABLE charge_standard_import_batch (
    id            UUID          PRIMARY KEY,
    tenant_id     UUID          NOT NULL REFERENCES tenant (id),
    community_id  UUID          NOT NULL REFERENCES community (id),
    file_name     VARCHAR(255)  NOT NULL,
    status        VARCHAR(20)   NOT NULL CHECK (status IN ('READY', 'INVALID', 'CONFIRMED', 'FAILED')),
    total_rows    INT           NOT NULL CHECK (total_rows >= 0),
    valid_rows    INT           NOT NULL CHECK (valid_rows >= 0),
    error_count   INT           NOT NULL CHECK (error_count >= 0),
    rows          JSONB         NOT NULL DEFAULT '[]'::jsonb,
    errors        JSONB         NOT NULL DEFAULT '[]'::jsonb,
    summary       JSONB,
    created_by    UUID          NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    confirmed_at  TIMESTAMPTZ,
    version       BIGINT        NOT NULL DEFAULT 0,
    CHECK (total_rows = valid_rows + error_count)
);

CREATE INDEX idx_charge_standard_import_batch_list
    ON charge_standard_import_batch (tenant_id, community_id, created_at DESC);

-- 业务不变量（FR-BILL-016/017）：同一 Tenant/Community 内同名同费型最多一行"现行"标准
-- （启用且未收口，effective_to IS NULL）；历史收口行与停用行不占用。
CREATE UNIQUE INDEX uq_charge_standard_current_name_fee
    ON charge_standard (tenant_id, community_id, lower(trim(name)), trim(fee_type))
    WHERE status = 'ACTIVE' AND effective_to IS NULL;

ALTER TABLE charge_standard_import_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE charge_standard_import_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY charge_standard_import_batch_rls ON charge_standard_import_batch
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
