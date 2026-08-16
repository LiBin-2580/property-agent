-- =====================================================================
-- V4: identity 内部账号与角色分配
-- Domain Model ENTITY-IDN-001（InternalAccount）/ ENTITY-IDN-003（RoleAssignment）；
-- FR-ADM-001/002；BR-005（停用撤销会话）；INV-001（同时校验 Tenant/Community）；
-- ADR-009 §5/§6、System Design §7.1/§7.2（FORCE RLS，application_role 无 BYPASSRLS）
-- =====================================================================

-- 1. internal_account：内部账号（管理端/维修端共用，可分配 ROLE-001~004）
CREATE TABLE internal_account (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL REFERENCES tenant (id),
    community_id  UUID         NOT NULL REFERENCES community (id),
    username      VARCHAR(64)  NOT NULL,
    display_name  VARCHAR(64)  NOT NULL,
    phone         VARCHAR(20),
    password_hash VARCHAR(255) NOT NULL,               -- Argon2id（NFR-SEC-003，禁止明文）
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE/DISABLED（BR-005，停用代替删除）
    version       BIGINT       NOT NULL DEFAULT 0,     -- 乐观锁（System Design §8.3）
    created_by    UUID,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by    UUID,
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- username 在 Tenant 内唯一（ENTITY-IDN-001 登录标识）
CREATE UNIQUE INDEX uq_internal_account_username_tenant
    ON internal_account (tenant_id, username);

-- 2. role_assignment：账号-角色时态分配（ENTITY-IDN-003，不以兼岗隐式扩权）
-- tenant_id 为冗余列：RLS Policy 只依赖行值与事务局部上下文（V3 原则），
-- 避免 Policy 内 JOIN 依赖；值恒等于所属账号的 tenant_id
CREATE TABLE role_assignment (
    id             UUID         PRIMARY KEY,
    account_id     UUID         NOT NULL REFERENCES internal_account (id),
    tenant_id      UUID         NOT NULL REFERENCES tenant (id),
    role           VARCHAR(20)  NOT NULL,              -- V1 五角色枚举（应用层校验限 ROLE-001~004）
    effective_from TIMESTAMPTZ  NOT NULL DEFAULT now(),
    effective_to   TIMESTAMPTZ                         -- NULL = 当前有效
);

-- 同一账号同一角色同时最多一个有效分配（ENTITY-IDN-003 时态语义）
CREATE UNIQUE INDEX uq_role_assignment_account_active
    ON role_assignment (account_id, role) WHERE effective_to IS NULL;

-- 查询索引：按账号查角色、按角色/有效状态查账号
CREATE INDEX idx_role_assignment_account ON role_assignment (account_id);
CREATE INDEX idx_role_assignment_role    ON role_assignment (role, effective_to);

-- 3. RLS 启用与强制（System Design §7.1/§7.2）
ALTER TABLE internal_account ENABLE ROW LEVEL SECURITY;
ALTER TABLE internal_account FORCE ROW LEVEL SECURITY;
ALTER TABLE role_assignment ENABLE ROW LEVEL SECURITY;
ALTER TABLE role_assignment FORCE ROW LEVEL SECURITY;

-- 4. RLS Policy：同时校验 Tenant 与 Community（INV-001，未设上下文时 0 行）
CREATE POLICY internal_account_rls ON internal_account
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY role_assignment_rls ON role_assignment
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
