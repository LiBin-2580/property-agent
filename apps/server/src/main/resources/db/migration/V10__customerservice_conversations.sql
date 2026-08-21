-- =====================================================================
-- V10: customerservice 对话与消息（对话 + 消息 + 意图 + 控制事件）
-- Domain Model ENTITY-CS-001（Conversation）、ENTITY-CS-002（Message）、
-- ENTITY-CS-003（Intent）；
-- FR-CS-002（业主消息/客服补录）、FR-CS-009（消息保留发送方/渠道/时间，
-- 原文不可变）、STATE-CS-001（业务状态 OPEN/WAITING_OWNER/WAITING_STAFF/
-- RESOLVED；控制状态 AGENT_ACTIVE/HUMAN_TAKEOVER，PAUSED 为 M4 AgentControl
-- 可叠加独立状态，本表不含该值）；
-- 决策 2（intent 表仅建表，不建 API/UI，M3 不写入业务数据）；
-- ADR-009 §5/§6、System Design §7.1/§7.2（FORCE RLS，application_role 无
-- BYPASSRLS）、§8.3（消息不可变记录，BEFORE UPDATE/DELETE 触发器拒绝）
-- =====================================================================

-- 1. conversation：业主与物业的对话容器（ENTITY-CS-001）
CREATE TABLE conversation (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    owner_account_id UUID     NOT NULL REFERENCES owner_account (id),
    unit_id      UUID,                                -- 涉及具体房屋诉求时关联（tenant 维度 FK，M2 风格）
    status       VARCHAR(20)  NOT NULL DEFAULT 'OPEN', -- OPEN/WAITING_OWNER/WAITING_STAFF/RESOLVED（STATE-CS-001）
    control_state VARCHAR(20) NOT NULL DEFAULT 'AGENT_ACTIVE', -- AGENT_ACTIVE/HUMAN_TAKEOVER（PAUSED 由 M4 AgentControl 承载）
    version      BIGINT       NOT NULL DEFAULT 0,     -- 乐观锁（System Design §8.1）
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_cs_conversation_tenant_community ON conversation (tenant_id, community_id);
CREATE INDEX idx_cs_conversation_owner           ON conversation (owner_account_id);
CREATE INDEX idx_cs_conversation_status          ON conversation (status);
CREATE INDEX idx_cs_conversation_control_state   ON conversation (control_state);
CREATE INDEX idx_cs_conversation_updated_at      ON conversation (updated_at);

-- 2. message：不可变原始消息（ENTITY-CS-002，FR-CS-009；System Design §8.3）
CREATE TABLE message (
    id                UUID         PRIMARY KEY,
    tenant_id         UUID         NOT NULL REFERENCES tenant (id),
    community_id      UUID         NOT NULL REFERENCES community (id),
    conversation_id   UUID         NOT NULL REFERENCES conversation (id),
    sender_type       VARCHAR(20)  NOT NULL,          -- OWNER/STAFF/AGENT/SYSTEM
    sender_id         UUID,                           -- 发送方账号 ID（AGENT/SYSTEM 可空）
    sender_name       VARCHAR(64)  NOT NULL,          -- 发送时快照（消息不可变，事后改名不回写）
    channel           VARCHAR(20)  NOT NULL,          -- OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER
    content           VARCHAR(4000) NOT NULL,         -- 契约 maxLength 4000
    attachment_ids    JSONB,                          -- M3 恒空（消息附件 M4+ 接线）
    related_object_ids JSONB,                         -- M3 恒空（工单/账单/争议/催缴关联，M4+ 接线）
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_cs_message_conversation ON message (conversation_id, created_at);

-- 消息原文不可变：数据库层拒绝 UPDATE/DELETE（FR-CS-009，System Design §8.3）
CREATE OR REPLACE FUNCTION reject_message_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'message is immutable';
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER message_immutable BEFORE UPDATE OR DELETE ON message
    FOR EACH ROW EXECUTE FUNCTION reject_message_mutation();

-- 3. intent：Agent 或人工确认的意图（ENTITY-CS-003；决策 2：仅建表，M3 不写入）
CREATE TABLE intent (
    id                 UUID         PRIMARY KEY,
    tenant_id          UUID         NOT NULL REFERENCES tenant (id),
    community_id       UUID         NOT NULL REFERENCES community (id),
    message_id         UUID         NOT NULL REFERENCES message (id),
    intent_type        VARCHAR(64)  NOT NULL,         -- 枚举 M4 细化（咨询/报修/投诉/缴费/其他）
    confidence         NUMERIC(5,4),                  -- 置信度（Agent 识别，人工确认可空）
    status             VARCHAR(32)  NOT NULL,         -- 状态枚举 M4 细化
    work_order_id      UUID,                          -- 关联业务对象（M4+ 接线）
    collection_task_id UUID,
    service_dispute_id UUID,
    created_by         VARCHAR(20)  NOT NULL,         -- AGENT/STAFF/SYSTEM
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_cs_intent_message ON intent (message_id);
CREATE INDEX idx_cs_intent_tenant_community ON intent (tenant_id, community_id);

-- 4. conversation_control_event：接管/归还历史（只追加；M3-2 不写入，M3-3 写）
CREATE TABLE conversation_control_event (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL REFERENCES tenant (id),
    community_id    UUID         NOT NULL REFERENCES community (id),
    conversation_id UUID         NOT NULL REFERENCES conversation (id),
    state_from      VARCHAR(20)  NOT NULL,            -- AGENT_ACTIVE/HUMAN_TAKEOVER（无 PAUSED）
    state_to        VARCHAR(20)  NOT NULL,
    operator_id     UUID,                             -- 操作人（内部账号）
    reason          VARCHAR(500),                     -- 接管原因（契约 TakeoverRequest maxLength 500）
    occurred_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_cs_control_event_conversation ON conversation_control_event (conversation_id);
CREATE INDEX idx_cs_control_event_tenant_community ON conversation_control_event (tenant_id, community_id);

-- 5. RLS 启用与强制（System Design §7.1/§7.2，与 V9 同构）
ALTER TABLE conversation ENABLE ROW LEVEL SECURITY;
ALTER TABLE conversation FORCE ROW LEVEL SECURITY;
ALTER TABLE message ENABLE ROW LEVEL SECURITY;
ALTER TABLE message FORCE ROW LEVEL SECURITY;
ALTER TABLE intent ENABLE ROW LEVEL SECURITY;
ALTER TABLE intent FORCE ROW LEVEL SECURITY;
ALTER TABLE conversation_control_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE conversation_control_event FORCE ROW LEVEL SECURITY;

-- 6. RLS Policy：同时校验 Tenant 与 Community（INV-001，未设上下文时 0 行）
CREATE POLICY conversation_rls ON conversation
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY message_rls ON message
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY intent_rls ON intent
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY conversation_control_event_rls ON conversation_control_event
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);