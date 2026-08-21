-- =====================================================================
-- V12: agentbridge Agent Run 登记载体与对话处理状态
-- P006-M4-1a：建立 agent_run 表（Agent Run 登记载体）与
-- conversation.processing_state 列；
-- ExecPlan P006 §6 P006-M4-1a、契约 AgentRunState、
-- System Design §10.1 Outbox/租约/at-least-once；
-- ADR-009 RLS、全局编号纪律（P006→V12~13）
-- =====================================================================

-- 1. agent_run：Agent Run 登记载体（Outbox 模式）
CREATE TABLE agent_run (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    community_id     UUID         NOT NULL REFERENCES community (id),
    agent_run_id     UUID         NOT NULL,               -- 稳定幂等标识
    agent_type       VARCHAR(32)  NOT NULL,               -- CUSTOMER_SERVICE/WORK_ORDER/COLLECTION/ORCHESTRATOR
    status           VARCHAR(32)  NOT NULL DEFAULT 'QUEUED', -- QUEUED/RUNNING/WAITING_APPROVAL/WAITING_HUMAN/SUCCEEDED/FAILED/CANCELLED
    payload_version  VARCHAR(32)  NOT NULL,               -- 载荷版本（如 "agent-run-v1"）
    payload          JSONB        NOT NULL,               -- 载荷内容（conversationId/messageId 等）
    registration_key VARCHAR(200) NOT NULL,               -- 业务去重键（conversation:{id}:message:{id}）
    correlation_id   VARCHAR(64),                         -- 关联 ID
    attempts         INT          NOT NULL DEFAULT 0,     -- 投递尝试次数（M4-1b Dispatcher 用）
    lease_until      TIMESTAMPTZ,                         -- Dispatcher 租约（M4-1b 用，本步仅建列）
    last_error       VARCHAR(1000),                       -- 最后错误信息
    version          BIGINT       NOT NULL DEFAULT 0,     -- 乐观锁
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

COMMENT ON TABLE agent_run IS 'Agent Run 登记载体，Outbox 模式，System Design §10';

-- 唯一约束
CREATE UNIQUE INDEX uq_agent_run_id ON agent_run (agent_run_id);
CREATE UNIQUE INDEX uq_agent_run_registration ON agent_run (tenant_id, agent_type, registration_key);

-- 查询索引
CREATE INDEX idx_agent_run_tenant_status ON agent_run (tenant_id, status);
CREATE INDEX idx_agent_run_tenant_created ON agent_run (tenant_id, created_at);

-- 2. conversation 表新增 processing_state 列
ALTER TABLE conversation ADD COLUMN processing_state VARCHAR(20) NOT NULL DEFAULT 'RESULT';

COMMENT ON COLUMN conversation.processing_state IS 'Agent 处理状态：PROCESSING/RESULT/WAITING_HUMAN/DEGRADED/FAILED，M4 起由 agentbridge 更新';

-- 3. RLS 启用与强制（System Design §7.1/§7.2，与 V10 同构）
ALTER TABLE agent_run ENABLE ROW LEVEL SECURITY;
ALTER TABLE agent_run FORCE ROW LEVEL SECURITY;

-- 4. RLS Policy：同时校验 Tenant 与 Community（INV-001，未设上下文时 0 行）
CREATE POLICY agent_run_rls ON agent_run
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
