-- =====================================================================
-- V23: audit_event 只追加审计表（M8-1，ENTITY-OPS-002）
-- P009-M8-1：审计事件持久化、FORCE RLS、不可变权限、查询索引
-- M8-1 Review follow-up：CHECK 约束、最小权限、context 安全
-- =====================================================================

-- 1. audit_event：只追加审计事件
CREATE TABLE audit_event (
    id                UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         UUID         NOT NULL REFERENCES tenant (id),
    community_id      UUID         NOT NULL REFERENCES community (id),
    business_domain   VARCHAR(32)  NOT NULL,
    occurred_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actor_type        VARCHAR(20)  NOT NULL,
    actor_id          UUID,
    actor_name        VARCHAR(200),
    subject_actor_id  UUID,
    action            VARCHAR(100) NOT NULL,
    risk_level        VARCHAR(10),
    object_type       VARCHAR(64)  NOT NULL,
    object_id         UUID         NOT NULL,
    from_state        VARCHAR(64),
    to_state          VARCHAR(64),
    result            VARCHAR(20)  NOT NULL,
    reason            VARCHAR(1000),
    correlation_id    VARCHAR(64),
    context           JSONB        NOT NULL DEFAULT '{}'::jsonb,
    event_hash        VARCHAR(64)  NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    -- CHECK 约束：枚举值白名单
    CONSTRAINT chk_audit_business_domain CHECK (business_domain IN (
        'IDENTITY', 'PROPERTY', 'CUSTOMER_SERVICE', 'WORK_ORDER',
        'BILLING', 'COLLECTION', 'APPROVAL', 'AGENT', 'OPERATIONS', 'SECURITY'
    )),
    CONSTRAINT chk_audit_actor_type CHECK (actor_type IN (
        'STAFF', 'OWNER', 'AGENT', 'SYSTEM', 'WORKER'
    )),
    CONSTRAINT chk_audit_risk_level CHECK (risk_level IS NULL OR risk_level IN (
        'L1', 'L2', 'L3'
    )),
    CONSTRAINT chk_audit_result CHECK (result IN (
        'SUCCESS', 'FAILURE', 'REJECTED'
    )),
    -- context 必须是 JSON 对象，不超过 16 KiB
    CONSTRAINT chk_audit_context_type CHECK (jsonb_typeof(context) = 'object'),
    CONSTRAINT chk_audit_context_size CHECK (octet_length(context::text) <= 16384),
    CONSTRAINT chk_audit_event_hash CHECK (event_hash ~ '^[a-f0-9]{64}$')
);

COMMENT ON TABLE audit_event IS '只追加审计事件（ENTITY-OPS-002），普通业务角色无 UPDATE/DELETE 入口';

-- 2. 查询索引
CREATE INDEX idx_audit_event_tenant_time ON audit_event (tenant_id, occurred_at DESC);
CREATE INDEX idx_audit_event_tenant_domain ON audit_event (tenant_id, business_domain, occurred_at DESC);
CREATE INDEX idx_audit_event_tenant_actor ON audit_event (tenant_id, actor_type, actor_id, occurred_at DESC);
CREATE INDEX idx_audit_event_tenant_object ON audit_event (tenant_id, object_type, object_id);
CREATE INDEX idx_audit_event_correlation ON audit_event (tenant_id, correlation_id)
    WHERE correlation_id IS NOT NULL;
CREATE INDEX idx_audit_event_tenant_action ON audit_event (tenant_id, action, occurred_at DESC);
CREATE UNIQUE INDEX idx_audit_event_id_hash ON audit_event (id, event_hash);

-- 3. FORCE RLS（tenant + community 双条件 + WITH CHECK）
ALTER TABLE audit_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_event FORCE ROW LEVEL SECURITY;

CREATE POLICY audit_event_rls ON audit_event
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
           AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 4. 禁止 UPDATE/DELETE（应用层通过 Repository 只暴露 insert/find；
--    此 trigger 作为数据库层兜底，防止误操作，包括 superuser/migration_role）
CREATE OR REPLACE FUNCTION audit_event_immutable()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'audit_event is append-only; UPDATE and DELETE are not allowed';
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_event_no_update
    BEFORE UPDATE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_event_immutable();

CREATE TRIGGER trg_audit_event_no_delete
    BEFORE DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_event_immutable();

-- 5. application_role 最小权限：只允许 SELECT 和 INSERT
REVOKE UPDATE, DELETE ON audit_event FROM application_role;
GRANT SELECT, INSERT ON audit_event TO application_role;
