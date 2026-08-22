-- =====================================================================
-- V13: AgentControl / WorkItem / FailedTask 三表
-- P006-M4-3：暂停控制（ENTITY-AGT-002）、人工任务（ENTITY-OPS-001）、
-- 失败任务登记（System Design §10.2）；
-- ExecPlan P006 §6 P006-M4-3、契约 AgentControlScope/AgentControlState/
-- WorkItemType/WorkItemStatus、ADR-009 RLS、全局编号纪律（P006→V12~13）
-- =====================================================================

-- 1. agent_control：暂停/接管控制记录（ENTITY-AGT-002）
CREATE TABLE agent_control (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    scope_type   VARCHAR(20)  NOT NULL,               -- AGENT/OWNER/CONVERSATION/COLLECTION
    scope_id     UUID         NOT NULL,               -- AGENT=预置 UUID，OWNER=owner_account_id，CONVERSATION=conversation_id，COLLECTION=collection_task_id
    state        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE/PAUSED
    reason       VARCHAR(500),                         -- 契约 AgentControlActionRequest maxLength 500
    operated_by  UUID         NOT NULL,
    operated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version      BIGINT       NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

COMMENT ON TABLE agent_control IS 'Agent/业主/对话/催缴的暂停/接管控制，ENTITY-AGT-002';

-- 查询索引
CREATE INDEX idx_agent_control_scope ON agent_control (tenant_id, scope_type, scope_id);

-- 部分唯一索引：同 scope 同刻唯一有效 PAUSED（防重复暂停，M8 管理端点幂等基础）
CREATE UNIQUE INDEX uq_agent_control_paused ON agent_control (tenant_id, scope_type, scope_id)
    WHERE state = 'PAUSED';

-- 2. work_item：人工任务（ENTITY-OPS-001）
CREATE TABLE work_item (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL REFERENCES tenant (id),
    community_id    UUID         NOT NULL REFERENCES community (id),
    type            VARCHAR(32)  NOT NULL,               -- CONVERSATION/WORK_ORDER_INSPECTION/COLLECTION/APPROVAL/FAILED_TASK/L3_CASE/AGENT_RECOVERY
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING', -- PENDING/IN_PROGRESS/DONE/CANCELLED
    object_id       UUID,
    summary         VARCHAR(2000),
    assigned_to_id  UUID,
    assigned_to_name VARCHAR(64),
    due_at          TIMESTAMPTZ,
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

COMMENT ON TABLE work_item IS '分配给人工的对话、工单、验收、催缴、审批或失败待办，ENTITY-OPS-001';

-- 查询索引
CREATE INDEX idx_work_item_tenant_status ON work_item (tenant_id, status);
CREATE INDEX idx_work_item_tenant_assignee ON work_item (tenant_id, assigned_to_id, status);

-- 3. failed_task：失败任务登记（System Design §10.2）
CREATE TABLE failed_task (
    id                UUID         PRIMARY KEY,
    tenant_id         UUID         NOT NULL REFERENCES tenant (id),
    community_id      UUID         NOT NULL REFERENCES community (id),
    task_id           UUID         NOT NULL,               -- 关联 agent_run.agent_run_id
    task_type         VARCHAR(64)  NOT NULL,               -- agent_run
    status            VARCHAR(20)  NOT NULL DEFAULT 'FAILED', -- FAILED/RECOVERED
    attempts          INT          NOT NULL DEFAULT 0,
    max_attempts      INT          NOT NULL DEFAULT 10,
    last_error_code   VARCHAR(64),
    last_error_message VARCHAR(1000),
    retryable         BOOLEAN      NOT NULL DEFAULT false,
    correlation_id    VARCHAR(64),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

COMMENT ON TABLE failed_task IS 'Dispatcher 失败任务登记，System Design §10.2，at-least-once 幂等';

-- 唯一约束：(tenant_id, task_id) 防 Dispatcher 重复登记同一失败
ALTER TABLE failed_task ADD CONSTRAINT uq_failed_task_task UNIQUE (tenant_id, task_id);

-- 查询索引
CREATE INDEX idx_failed_task_tenant_status ON failed_task (tenant_id, status);

-- 4. RLS 启用与强制（三表均为业务表，Policy 与既有同构）
ALTER TABLE agent_control ENABLE ROW LEVEL SECURITY;
ALTER TABLE agent_control FORCE ROW LEVEL SECURITY;

ALTER TABLE work_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE work_item FORCE ROW LEVEL SECURITY;

ALTER TABLE failed_task ENABLE ROW LEVEL SECURITY;
ALTER TABLE failed_task FORCE ROW LEVEL SECURITY;

-- 5. RLS Policy：同时校验 Tenant 与 Community（INV-001，与 V10/V11 同构）
CREATE POLICY agent_control_rls ON agent_control
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY work_item_rls ON work_item
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY failed_task_rls ON failed_task
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
