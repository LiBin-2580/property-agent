-- =====================================================================
-- V9: knowledge 知识库（知识条目 + 发布/停用事件）
-- Domain Model ENTITY-KB-001（KnowledgeArticle）；
-- FR-CS-001（经理创建/编辑/发布/停用）、BR-008（仅 PUBLISHED 可作为
-- Agent 自动回答依据）、STATE-KB-001（DRAFT→PUBLISHED→DISABLED，
-- DISABLED 重新发布必须产生新发布事件）；
-- ADR-009 §5/§6、System Design §7.1/§7.2（FORCE RLS，application_role 无 BYPASSRLS）
-- =====================================================================

-- 1. knowledge_article：知识库条目（ENTITY-KB-001，FR-CS-001）
CREATE TABLE knowledge_article (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    title        VARCHAR(200) NOT NULL,               -- 契约 maxLength 200
    content      TEXT         NOT NULL,               -- 契约无长度上限
    category     VARCHAR(64),                         -- 契约 maxLength 64，可空
    status       VARCHAR(20)  NOT NULL DEFAULT 'DRAFT', -- DRAFT/PUBLISHED/DISABLED（STATE-KB-001）
    version      BIGINT       NOT NULL DEFAULT 0,     -- 乐观锁（契约 version，System Design §8.3）
    published_at TIMESTAMPTZ,                         -- 最近一次发布时间（编辑回 DRAFT 时清空，spec 假设 2）
    published_by UUID,                                -- 最近一次发布人
    created_by   UUID,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by   UUID,
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_kb_article_tenant_status ON knowledge_article (tenant_id, status);
CREATE INDEX idx_kb_article_community    ON knowledge_article (community_id);

-- 2. knowledge_article_event：发布/停用事件（只追加，STATE-KB-001 审计）
CREATE TABLE knowledge_article_event (
    id           UUID         PRIMARY KEY,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    community_id UUID         NOT NULL REFERENCES community (id),
    article_id   UUID         NOT NULL REFERENCES knowledge_article (id),
    action       VARCHAR(20)  NOT NULL,               -- PUBLISHED/DISABLED
    from_status  VARCHAR(20)  NOT NULL,
    to_status    VARCHAR(20)  NOT NULL,
    operated_by  UUID,
    version      INT,                                 -- 触发事件时条目的 version 值（审计回溯，非事件表乐观锁）
    note         VARCHAR(500),                        -- 契约无备注参数，恒 NULL（spec 假设 5）
    occurred_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_kb_event_article ON knowledge_article_event (article_id);

-- 3. RLS 启用与强制（System Design §7.1/§7.2）
ALTER TABLE knowledge_article       ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article       FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_event ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_event FORCE ROW LEVEL SECURITY;

-- 4. RLS Policy：同时校验 Tenant 与 Community（INV-001，未设上下文时 0 行）
CREATE POLICY knowledge_article_rls ON knowledge_article
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY knowledge_article_event_rls ON knowledge_article_event
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
