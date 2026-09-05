-- =====================================================================
-- V24_2: FailedTask 生命周期字段扩展
-- M8-3b：来源类型、接管、重试、版本控制
-- 契约来源：P009 M8-3a §7 M8-3b，docs/04-domain-model.md §5 STATE-FT-001
-- Flyway forward-only，不提供 rollback 脚本
-- =====================================================================

-- 1. 字段迁移：task_id → source_id（不长期并存）
ALTER TABLE failed_task RENAME COLUMN task_id TO source_id;

-- 2. 新增列（均为 NULLABLE，由回填和 CHECK 约束逐步收紧）
ALTER TABLE failed_task ADD COLUMN source_type VARCHAR(32);
ALTER TABLE failed_task ADD COLUMN business_domain VARCHAR(32);
ALTER TABLE failed_task ADD COLUMN takeover_by UUID;
ALTER TABLE failed_task ADD COLUMN takeover_at TIMESTAMPTZ;
ALTER TABLE failed_task ADD COLUMN takeover_work_item_id UUID;
ALTER TABLE failed_task ADD COLUMN retry_task_id UUID;
ALTER TABLE failed_task ADD COLUMN version BIGINT;

-- 3. 旧数据回填（V13 时代所有行均为 AGENT_RUN 来源、AGENT 域）
UPDATE failed_task SET source_type = 'AGENT_RUN' WHERE source_type IS NULL;
UPDATE failed_task SET business_domain = 'AGENT' WHERE business_domain IS NULL;
UPDATE failed_task SET version = 0 WHERE version IS NULL;

-- 4. NOT NULL 约束（回填后安全添加）
ALTER TABLE failed_task ALTER COLUMN source_type SET NOT NULL;
ALTER TABLE failed_task ALTER COLUMN business_domain SET NOT NULL;
ALTER TABLE failed_task ALTER COLUMN version SET NOT NULL;
ALTER TABLE failed_task ALTER COLUMN version SET DEFAULT 0;

-- 5. 删除旧唯一约束，替换为来源唯一约束
ALTER TABLE failed_task DROP CONSTRAINT uq_failed_task_task;
ALTER TABLE failed_task ADD CONSTRAINT uq_failed_task_source
    UNIQUE (tenant_id, community_id, source_type, source_id);

-- 6. CHECK 约束
ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_source_type
    CHECK (source_type IN ('AGENT_RUN', 'WORKFLOW_TASK'));

ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_status
    CHECK (status IN ('FAILED', 'TAKEN_OVER', 'RETRY_SUBMITTED', 'RECOVERED'));

ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_business_domain
    CHECK (business_domain IN ('IDENTITY', 'PROPERTY', 'CUSTOMER_SERVICE',
        'WORK_ORDER', 'BILLING', 'COLLECTION', 'APPROVAL',
        'AGENT', 'OPERATIONS', 'SECURITY'));

ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_attempts_non_negative
    CHECK (attempts >= 0);

ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_max_attempts_positive
    CHECK (max_attempts >= 1);

ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_attempts_within_max
    CHECK (attempts <= max_attempts);

ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_version_non_negative
    CHECK (version >= 0);

-- 7. 状态字段一致性 CHECK
-- TAKEN_OVER 必须有 takeover_by/takeover_at/takeover_work_item_id
-- RETRY_SUBMITTED/RECOVERED 必须有 retry_task_id
-- FAILED 无额外要求（可保留历史 retry_task_id）
ALTER TABLE failed_task ADD CONSTRAINT chk_failed_task_status_consistency
    CHECK (
        CASE WHEN status = 'TAKEN_OVER' THEN
            takeover_by IS NOT NULL
            AND takeover_at IS NOT NULL
            AND takeover_work_item_id IS NOT NULL
            ELSE TRUE
        END
        AND
        CASE WHEN status IN ('RETRY_SUBMITTED', 'RECOVERED') THEN
            retry_task_id IS NOT NULL
            ELSE TRUE
        END
    );

-- 8. takeover_work_item_id 唯一约束（非空时唯一）
CREATE UNIQUE INDEX uq_failed_task_takeover_work_item
    ON failed_task (takeover_work_item_id)
    WHERE takeover_work_item_id IS NOT NULL;

-- 9. 不可删除 trigger（application_role 无 DELETE 权限，trigger 兜底所有角色）
CREATE OR REPLACE FUNCTION failed_task_no_delete()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'failed_task is append-only; DELETE is not allowed'
        USING ERRCODE = 'P0001';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_failed_task_no_delete
    BEFORE DELETE ON failed_task
    FOR EACH ROW
    EXECUTE FUNCTION failed_task_no_delete();

-- 10. RLS Policy 替换（USING + WITH CHECK，同时校验 Tenant 和 Community）
DROP POLICY IF EXISTS failed_task_rls ON failed_task;

CREATE POLICY failed_task_rls ON failed_task
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 11. 查询索引（替换 V13 旧索引，覆盖列表查询排序）
DROP INDEX IF EXISTS idx_failed_task_tenant_status;

CREATE INDEX idx_failed_task_status_list
    ON failed_task (tenant_id, community_id, status, updated_at DESC, id DESC);

CREATE INDEX idx_failed_task_retryable_list
    ON failed_task (tenant_id, community_id, retryable, updated_at DESC, id DESC);
