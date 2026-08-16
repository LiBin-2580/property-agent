-- =====================================================================
-- V3: Tenant/Community 种子表与 RLS 基础框架
-- Domain Model ENTITY-TEN-001 / ENTITY-COM-001；BR-006 单 Tenant 单 Community；
-- ADR-009 §5/§6、System Design §7.1/§7.2（FORCE RLS，application_role 无 BYPASSRLS）
-- =====================================================================

-- 1. 表结构（最小字段；业务字段随 M2 各模块扩展，不得修改本 Migration）
CREATE TABLE tenant (
    id         UUID PRIMARY KEY,
    name       VARCHAR(100) NOT NULL,
    status     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE community (
    id         UUID PRIMARY KEY,
    tenant_id  UUID         NOT NULL REFERENCES tenant (id),
    name       VARCHAR(100) NOT NULL,
    status     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 2. 约束：一个 Tenant 最多一个有效 Community（BR-006 数据库侧）
CREATE UNIQUE INDEX uq_community_one_active_per_tenant
    ON community (tenant_id) WHERE status = 'ACTIVE';

-- 3. 种子数据（V1 演示：单 Tenant 单小区；先于 RLS 启用写入）
INSERT INTO tenant (id, name, status)
VALUES ('11111111-1111-1111-1111-111111111111', '演示物业', 'ACTIVE');

INSERT INTO community (id, tenant_id, name, status)
VALUES ('22222222-2222-2222-2222-222222222222',
        '11111111-1111-1111-1111-111111111111',
        '演示小区', 'ACTIVE');

-- 4. RLS 启用与强制（Policy 只依赖行值与事务局部上下文，System Design §7.2）
ALTER TABLE tenant    ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant    FORCE ROW LEVEL SECURITY;
ALTER TABLE community ENABLE ROW LEVEL SECURITY;
ALTER TABLE community FORCE ROW LEVEL SECURITY;

-- 5. RLS Policy：无租户上下文时 0 行。custom GUC 一旦在会话/事务中 SET 过，
-- 之后"未激活"状态为空串而非 NULL（P003-M2-3 发现 10），故用 NULLIF 归一为 NULL。
CREATE POLICY tenant_rls ON tenant
    USING (id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

CREATE POLICY community_rls ON community
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND id = NULLIF(current_setting('app.community_id', true), '')::uuid);
