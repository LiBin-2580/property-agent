-- =====================================================================
-- V6: property 基础台账（业主账号预建 + 楼栋/房屋/联系人/绑定）
-- Domain Model ENTITY-IDN-002（OwnerAccount）/ ENTITY-PROP-001~004；
-- FR-ADM-003/004/005/010；INV-003（同房屋同刻唯一主要缴费责任人）；
-- 决策 6：M2-2 台账 Migration 编号由 V5 顺延为 V6；
-- ADR-009 §5/§6、System Design §7.1/§7.2（FORCE RLS，application_role 无 BYPASSRLS）
-- =====================================================================

-- 0. 既有表扩展（Migration 只前进，不修改 V3；契约 CommunityResponse/UpdateRequest 含 address）
ALTER TABLE community ADD COLUMN address VARCHAR(256);

-- 1. owner_contact：业主联系人资料（ENTITY-PROP-003，FR-ADM-005）
CREATE TABLE owner_contact (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    name         VARCHAR(64)  NOT NULL,
    phone        VARCHAR(20)  NOT NULL,                -- 手机号（登录标识来源，Tenant 内唯一）
    version      BIGINT       NOT NULL DEFAULT 0,      -- 乐观锁（System Design §8.3）
    created_by   UUID,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by   UUID,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 手机号在 Tenant 内唯一（FR-ADM-005，契约 createOwnerContact 409 DUPLICATE_KEY）
CREATE UNIQUE INDEX uq_owner_contact_phone_tenant
    ON owner_contact (tenant_id, phone);

CREATE INDEX idx_owner_contact_community ON owner_contact (community_id);

-- 2. owner_account：业主账号（ENTITY-IDN-002，identity 模块事实；写接口 M2-4 落地）
-- 本表在 V6 预建：property_owner_binding 需要 owner_account_id 外键（P003-M2-2 假设 2）
CREATE TABLE owner_account (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL REFERENCES tenant (id),
    community_id  UUID         NOT NULL REFERENCES community (id),
    contact_id    UUID         NOT NULL REFERENCES owner_contact (id),
    phone         VARCHAR(20)  NOT NULL,               -- 登录标识，Tenant 内唯一（FR-ADM-006）
    password_hash VARCHAR(255) NOT NULL,               -- Argon2id（NFR-SEC-003，禁止明文）
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE/DISABLED（BR-005，停用代替删除）
    version       BIGINT       NOT NULL DEFAULT 0,     -- 乐观锁（System Design §8.3）
    created_by    UUID,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by    UUID,
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_owner_account_phone_tenant
    ON owner_account (tenant_id, phone);

CREATE INDEX idx_owner_account_contact    ON owner_account (contact_id);
CREATE INDEX idx_owner_account_community  ON owner_account (community_id);

-- 3. building：楼栋（ENTITY-PROP-001，FR-ADM-004）
-- 契约 BuildingResponse 无 version 字段：本表不带乐观锁（P003-M2-2 假设 8）
CREATE TABLE building (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    name         VARCHAR(64)  NOT NULL,
    code         VARCHAR(32),                          -- 编码可空（契约 BuildingCreateRequest）
    created_by   UUID,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by   UUID,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 楼栋名与编码在同一 Community 内唯一（契约 createBuilding 409 DUPLICATE_KEY）
CREATE UNIQUE INDEX uq_building_name_community
    ON building (community_id, name);
CREATE UNIQUE INDEX uq_building_code_community
    ON building (community_id, code) WHERE code IS NOT NULL;

CREATE INDEX idx_building_community ON building (community_id);

-- 4. property_unit：房屋（ENTITY-PROP-002，FR-ADM-004）
-- 字段以 Active 契约 v1.0.1 UnitCreateRequest/UnitResponse 为准（P003-M2-2 假设 1）
CREATE TABLE property_unit (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    building_id  UUID         NOT NULL REFERENCES building (id),
    name         VARCHAR(64)  NOT NULL,                -- 房屋编号（Community 内唯一）
    area         NUMERIC(10,2) NOT NULL,               -- 面积（平方米），固定精度（System Design §8.2）
    remark       VARCHAR(256),
    version      BIGINT       NOT NULL DEFAULT 0,      -- 乐观锁（契约 UnitResponse.version）
    created_by   UUID,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by   UUID,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 房屋编号在 Community 内唯一（契约 createUnit 409 DUPLICATE_KEY）
CREATE UNIQUE INDEX uq_unit_name_community
    ON property_unit (community_id, name);

CREATE INDEX idx_unit_building   ON property_unit (building_id);
CREATE INDEX idx_unit_community  ON property_unit (community_id);

-- 5. owner_contact_unit：联系人↔房屋多对多关联（契约 OwnerContactCreateRequest.unitIds）
CREATE TABLE owner_contact_unit (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    contact_id   UUID         NOT NULL REFERENCES owner_contact (id),
    unit_id      UUID         NOT NULL REFERENCES property_unit (id)
);

CREATE UNIQUE INDEX uq_contact_unit
    ON owner_contact_unit (contact_id, unit_id);

CREATE INDEX idx_contact_unit_unit ON owner_contact_unit (unit_id);

-- 6. property_owner_binding：房屋↔业主账号时态绑定（ENTITY-PROP-004，FR-ADM-010）
CREATE TABLE property_owner_binding (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    community_id     UUID         NOT NULL REFERENCES community (id),
    unit_id          UUID         NOT NULL REFERENCES property_unit (id),
    owner_account_id UUID         NOT NULL REFERENCES owner_account (id),
    is_primary_payer BOOLEAN      NOT NULL DEFAULT FALSE, -- 当前主要缴费责任人（BR-023）
    effective_from   DATE         NOT NULL,            -- 生效日期（契约 format: date）
    effective_to     DATE,                             -- NULL = 当前有效；失效代替删除（Domain Model §8）
    terminated_reason VARCHAR(256),                    -- 契约 BindingTerminateRequest.reason（响应不含，仅审计）
    version          BIGINT       NOT NULL DEFAULT 0,  -- 乐观锁（契约 BindingResponse.version）
    created_by       UUID,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by       UUID,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同房屋同刻唯一主要缴费责任人（INV-003 数据库侧）：部分唯一索引
CREATE UNIQUE INDEX uq_binding_primary_payer
    ON property_owner_binding (unit_id)
    WHERE is_primary_payer AND effective_to IS NULL;

CREATE INDEX idx_binding_unit            ON property_owner_binding (unit_id);
CREATE INDEX idx_binding_owner_account   ON property_owner_binding (owner_account_id);
CREATE INDEX idx_binding_effective_to    ON property_owner_binding (effective_to);

-- 7. RLS 启用与强制（System Design §7.1/§7.2）
ALTER TABLE owner_contact         ENABLE ROW LEVEL SECURITY;
ALTER TABLE owner_contact         FORCE ROW LEVEL SECURITY;
ALTER TABLE owner_account         ENABLE ROW LEVEL SECURITY;
ALTER TABLE owner_account         FORCE ROW LEVEL SECURITY;
ALTER TABLE building              ENABLE ROW LEVEL SECURITY;
ALTER TABLE building              FORCE ROW LEVEL SECURITY;
ALTER TABLE property_unit         ENABLE ROW LEVEL SECURITY;
ALTER TABLE property_unit         FORCE ROW LEVEL SECURITY;
ALTER TABLE owner_contact_unit    ENABLE ROW LEVEL SECURITY;
ALTER TABLE owner_contact_unit    FORCE ROW LEVEL SECURITY;
ALTER TABLE property_owner_binding ENABLE ROW LEVEL SECURITY;
ALTER TABLE property_owner_binding FORCE ROW LEVEL SECURITY;

-- 8. RLS Policy：同时校验 Tenant 与 Community（INV-001，未设上下文时 0 行）
CREATE POLICY owner_contact_rls ON owner_contact
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY owner_account_rls ON owner_account
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY building_rls ON building
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY property_unit_rls ON property_unit
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY owner_contact_unit_rls ON owner_contact_unit
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY property_owner_binding_rls ON property_owner_binding
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);