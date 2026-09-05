-- =====================================================================
-- V24: AgentControl 全量唯一约束与 CHECK 约束
-- M8-2a：单 scope 单当前行模型，替换 V13 部分唯一索引 uq_agent_control_paused
-- =====================================================================

-- 1. 清理旧数据：每个 scope 只保留最新一行（按 updated_at DESC, id DESC）
--    Migration 必须可在包含 ACTIVE+PAUSED 重复旧数据的数据库上成功。
DELETE FROM agent_control a
WHERE a.id NOT IN (
    SELECT DISTINCT ON (tenant_id, community_id, scope_type, scope_id) id
    FROM agent_control
    ORDER BY tenant_id, community_id, scope_type, scope_id,
             updated_at DESC, id DESC
);

-- 2. 删除 V13 部分唯一索引
DROP INDEX IF EXISTS uq_agent_control_paused;

-- 3. 删除 V13 查询索引（由新复合索引替代）
DROP INDEX IF EXISTS idx_agent_control_scope;

-- 4. 全量唯一约束：单 scope 单当前行
ALTER TABLE agent_control
    ADD CONSTRAINT uq_agent_control_scope
    UNIQUE (tenant_id, community_id, scope_type, scope_id);

-- 5. CHECK 约束
ALTER TABLE agent_control
    ADD CONSTRAINT chk_agent_control_scope_type
    CHECK (scope_type IN ('AGENT', 'OWNER', 'CONVERSATION', 'COLLECTION'));

ALTER TABLE agent_control
    ADD CONSTRAINT chk_agent_control_state
    CHECK (state IN ('ACTIVE', 'PAUSED'));

ALTER TABLE agent_control
    ADD CONSTRAINT chk_agent_control_reason
    CHECK (reason IS NULL OR length(reason) BETWEEN 1 AND 500);

ALTER TABLE agent_control
    ADD CONSTRAINT chk_agent_control_version
    CHECK (version >= 0);

-- 6. RLS Policy 增加 WITH CHECK（INSERT/UPDATE 时也校验 Tenant/Community 一致性）
DROP POLICY IF EXISTS agent_control_rls ON agent_control;

CREATE POLICY agent_control_rls ON agent_control
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 7. 列表稳定排序索引
CREATE INDEX idx_agent_control_list
    ON agent_control (tenant_id, community_id, scope_type, updated_at DESC, id DESC);

-- 8. business_key 列用于 pause 幂等（agent-control:pause 命名空间）
ALTER TABLE agent_control
    ADD COLUMN IF NOT EXISTS business_key VARCHAR(200);

CREATE UNIQUE INDEX IF NOT EXISTS uq_agent_control_business_key
    ON agent_control (tenant_id, business_key)
    WHERE business_key IS NOT NULL;
