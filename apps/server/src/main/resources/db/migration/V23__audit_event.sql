-- =====================================================================
-- V23: audit_event 只追加审计表（M8-1，ENTITY-OPS-002）
-- P009-M8-1：审计事件持久化、FORCE RLS、不可变权限、查询索引
-- =====================================================================

-- 1. audit_event：只追加审计事件
CREATE TABLE audit_event (
    id                UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id         UUID         NOT NULL REFERENCES tenant (id),
    community_id      UUID         NOT NULL REFERENCES community (id),
    business_domain   VARCHAR(32)  NOT NULL,               -- IDENTITY/PROPERTY/CUSTOMER_SERVICE/WORK_ORDER/BILLING/COLLECTION/APPROVAL/AGENT/OPERATIONS/SECURITY
    occurred_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actor_type        VARCHAR(20)  NOT NULL,               -- STAFF/OWNER/AGENT/SYSTEM/WORKER
    actor_id          UUID,                                -- SYSTEM/WORKER 可能为 NULL
    actor_name        VARCHAR(200),
    subject_actor_id  UUID,                                -- 被操作人/Agent ID
    action            VARCHAR(100) NOT NULL,               -- LOGIN_FAILED/TOOL_CALL/APPROVAL_DECISION/PAUSE/TAKEOVER 等
    risk_level        VARCHAR(10),                         -- L1/L2/L3
    object_type       VARCHAR(64)  NOT NULL,               -- agent_run/work_order/bill/collection_task/approval_request/audit_event 等
    object_id         UUID         NOT NULL,
    from_state        VARCHAR(64),
    to_state          VARCHAR(64),
    result            VARCHAR(20)  NOT NULL,               -- SUCCESS/FAILURE/REJECTED
    reason            VARCHAR(1000),
    correlation_id    VARCHAR(64),                         -- 同一业务操作链
    context           JSONB,                               -- 脱敏上下文摘要（禁止消息全文/附件/凭据/Prompt）
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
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

-- 3. FORCE RLS（与 V13 同构：tenant + community 双条件）
ALTER TABLE audit_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_event FORCE ROW LEVEL SECURITY;

CREATE POLICY audit_event_rls ON audit_event
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 4. 禁止 UPDATE/DELETE（应用层通过 Repository 只暴露 insert/find；
--    此 trigger 作为数据库层兜底，防止误操作）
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
