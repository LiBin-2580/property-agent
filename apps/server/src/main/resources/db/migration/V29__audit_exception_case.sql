-- P016-B02-C05：审计异常处置 Case 当前态表（D7 数据规则）。
-- forward-only：只为既有 audit_event/internal_account 增加 (tenant_id, community_id, id)
-- 唯一候选键，供 Case 的复合外键引用；不修改 V23/V28 或任何历史 Migration，不补造历史 Case。

-- 1. 双域候选键，供 Case 的复合外键引用。
--    audit_event 的 (tenant_id, community_id, id) 唯一索引由本迁移新增；
--    internal_account 的同名索引已在 V18 建立，此处直接复用，不重复创建。
CREATE UNIQUE INDEX uk_audit_event_tenant_community_id
    ON audit_event (tenant_id, community_id, id);

-- 2. 审计异常 Case 当前态（ENTITY-OPS-006 / STATE-EXC-001 / INV-019）。
--    处置历史只存在于只追加的 AuditEvent，不建 CaseHistory。
CREATE TABLE audit_exception_case (
    id                    UUID         PRIMARY KEY,
    tenant_id             UUID         NOT NULL REFERENCES tenant (id),
    community_id          UUID         NOT NULL REFERENCES community (id),
    source_audit_event_id UUID         NOT NULL,
    status                VARCHAR(16)  NOT NULL,
    assignee_actor_id     UUID,
    resolution            VARCHAR(32),
    reason                VARCHAR(500),
    created_by_actor_id   UUID         NOT NULL,
    closed_by_actor_id    UUID,
    closed_at             TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version               BIGINT       NOT NULL DEFAULT 0,

    -- 每个源事件最多一个 Case（D1）
    CONSTRAINT uk_audit_exception_case_source UNIQUE (tenant_id, community_id, source_audit_event_id),
    CONSTRAINT uk_audit_exception_case_scope UNIQUE (tenant_id, community_id, id),

    -- 复合外键：源事件、创建者、处理人、关闭者都必须属于同一 Tenant/Community（D7）
    CONSTRAINT fk_audit_exception_case_source FOREIGN KEY (tenant_id, community_id, source_audit_event_id)
        REFERENCES audit_event (tenant_id, community_id, id),
    CONSTRAINT fk_audit_exception_case_creator FOREIGN KEY (tenant_id, community_id, created_by_actor_id)
        REFERENCES internal_account (tenant_id, community_id, id),
    CONSTRAINT fk_audit_exception_case_assignee FOREIGN KEY (tenant_id, community_id, assignee_actor_id)
        REFERENCES internal_account (tenant_id, community_id, id),
    CONSTRAINT fk_audit_exception_case_closer FOREIGN KEY (tenant_id, community_id, closed_by_actor_id)
        REFERENCES internal_account (tenant_id, community_id, id),

    -- 状态与关闭字段一致性（§5）
    CONSTRAINT ck_audit_exception_case_status CHECK (status IN ('OPEN', 'IN_PROGRESS', 'CLOSED')),
    CONSTRAINT ck_audit_exception_case_resolution CHECK (
        (status = 'CLOSED' AND resolution IN ('FIXED', 'FALSE_POSITIVE'))
        OR (status <> 'CLOSED' AND resolution IS NULL)),
    CONSTRAINT ck_audit_exception_case_reason CHECK (
        (status = 'CLOSED' AND reason IS NOT NULL AND length(btrim(reason)) BETWEEN 1 AND 500)
        OR (status <> 'CLOSED' AND reason IS NULL)),
    CONSTRAINT ck_audit_exception_case_closed CHECK (
        (status = 'CLOSED' AND closed_by_actor_id IS NOT NULL AND closed_at IS NOT NULL)
        OR (status <> 'CLOSED' AND closed_by_actor_id IS NULL AND closed_at IS NULL)),
    CONSTRAINT ck_audit_exception_case_assignee CHECK (
        status <> 'IN_PROGRESS' OR assignee_actor_id IS NOT NULL),
    CONSTRAINT ck_audit_exception_case_version CHECK (version >= 0)
);

-- 3. 默认队列与处理人筛选索引（稳定排序 updatedAt DESC, id DESC）
CREATE INDEX idx_audit_exception_case_queue
    ON audit_exception_case (tenant_id, community_id, status, updated_at DESC, id DESC);
CREATE INDEX idx_audit_exception_case_assignee
    ON audit_exception_case (tenant_id, community_id, status, assignee_actor_id, updated_at DESC, id DESC);

-- 4. FORCE RLS：USING/WITH CHECK 均绑定当前可信上下文
ALTER TABLE audit_exception_case ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_exception_case FORCE ROW LEVEL SECURITY;
CREATE POLICY audit_exception_case_rls ON audit_exception_case
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 5. 最小权限：可 SELECT/INSERT/UPDATE，不可 DELETE（V1 无物理删除命令）
GRANT SELECT, INSERT, UPDATE ON audit_exception_case TO application_role;
REVOKE DELETE ON audit_exception_case FROM application_role;
