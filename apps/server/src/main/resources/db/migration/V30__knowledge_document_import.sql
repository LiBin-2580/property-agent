-- P016-B04-21.b：知识文档文件导入持久基线（System Design §11.3 v1.1.32 定稿）。
-- forward-only：两张新表 + knowledge_article 双域候选键；不修改 V9 或任何历史 Migration。
-- M2 才实现导入业务；本迁移只建表/约束/索引/RLS（Entity KB-002/KB-003）。

-- 1. knowledge_article 双域候选键，供来源表复合外键引用（修正②，V29 先例）。
--    id 为全局唯一主键，该候选键对存量数据天然成立。
ALTER TABLE knowledge_article
    ADD CONSTRAINT uq_kb_article_tenant_community_id UNIQUE (tenant_id, community_id, id);

-- 2. 处理凭据表（ENTITY-KB-003）：本入口专用幂等（claim/24h 重放/异载荷冲突）、
--    处理状态与失败对象补偿；不与通用 idempotency_record 共用（无 community_id、无法承载未补偿豁免）。
CREATE TABLE knowledge_import_credential (
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    idem_key         VARCHAR(128) NOT NULL,              -- 91 字符命名空间化派生键（importKnowledgeDocument:v1: + SHA-256 hex64）
    community_id     UUID         NOT NULL REFERENCES community (id),
    actor_id         UUID         NOT NULL,              -- 导入人（可信 actor）
    request_hash     VARCHAR(64)  NOT NULL,              -- 规范化载荷指纹：文件 SHA-256 + 格式 + 大小 + 规范化标题/分类
    status           VARCHAR(20)  NOT NULL,              -- PROCESSING/COMPLETED/FAILED
    object_key       VARCHAR(200),                       -- 预分配随机对象键（knowledge-import/{tenantId}/{communityId}/{randomUUID}）
    object_pending   BOOLEAN      NOT NULL DEFAULT FALSE, -- 保守语义：true=可能有对象待清理；true 期间不可重 claim/不可物理清理
    claim_token      UUID,                                -- 完成/对账/补偿条件更新凭证
    claim_expires_at TIMESTAMPTZ,                         -- claim + 60 秒（大于 15 秒总预算）
    pending_since    TIMESTAMPTZ,                         -- 首次置 object_pending=true 的时间（补偿 120 秒宽限期门控）
    response         JSONB,                               -- 首次响应快照（成功/失败/中断 IMPORT_INTERRUPTED；安全字段白名单，不含文件名/正文）
    expires_at       TIMESTAMPTZ NOT NULL,                -- 重放窗口：创建/重 claim 时重置 24 小时（D20）
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, idem_key),
    CONSTRAINT ck_kb_import_credential_status CHECK (status IN ('PROCESSING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_kb_import_credential_pending CHECK (object_pending = FALSE OR status <> 'COMPLETED')
);

-- 对账扫描：过期 PROCESSING 行（转 FAILED + 中断快照）。
CREATE INDEX idx_kb_import_cred_reconcile
    ON knowledge_import_credential (claim_expires_at)
    WHERE status = 'PROCESSING';

-- 补偿扫描：待清理对象（先删后解除；解除须 status='FAILED' AND 宽限期）。
CREATE INDEX idx_kb_import_cred_pending
    ON knowledge_import_credential (pending_since)
    WHERE status = 'FAILED' AND object_pending = TRUE;

-- 凭据物理清理：24h 过期且无待补偿。
CREATE INDEX idx_kb_import_cred_expires
    ON knowledge_import_credential (expires_at)
    WHERE status IN ('COMPLETED', 'FAILED') AND object_pending = FALSE;

-- 3. 成功来源表（ENTITY-KB-002）：永久保留的非正文来源元数据；原件自 DRAFT 创建起保留 90 天。
CREATE TABLE knowledge_article_source (
    id                     UUID         PRIMARY KEY,
    tenant_id              UUID         NOT NULL REFERENCES tenant (id),
    community_id           UUID         NOT NULL REFERENCES community (id),
    article_id             UUID         NOT NULL,
    import_claim_token     UUID         NOT NULL,        -- 成功处理代次标识；凭据行 24h 清理后仍可追溯，无外键
    source_format          VARCHAR(10)  NOT NULL,        -- pdf/docx
    file_sha256            VARCHAR(64)  NOT NULL,
    file_size_bytes        BIGINT       NOT NULL,
    object_key             VARCHAR(200) NOT NULL,        -- 原件键；90 天删除后保留作元数据
    imported_by            UUID         NOT NULL,
    imported_at            TIMESTAMPTZ  NOT NULL,        -- = DRAFT 创建时间（90 天起点）
    original_expires_at    TIMESTAMPTZ  NOT NULL,        -- imported_at + 90 天
    cleanup_status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING', -- PENDING/DELETED
    cleanup_attempts       INT          NOT NULL DEFAULT 0,
    cleanup_next_attempt_at TIMESTAMPTZ,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- 同域强制：Article 与 Source 同 Tenant/Community（复合外键引用第 1 步候选键）
    CONSTRAINT fk_kb_source_article_domain
        FOREIGN KEY (tenant_id, community_id, article_id)
        REFERENCES knowledge_article (tenant_id, community_id, id),
    -- 一篇 Article 至多一个导入来源（1:1）
    CONSTRAINT uk_kb_source_article UNIQUE (article_id),
    CONSTRAINT ck_kb_source_format CHECK (source_format IN ('pdf', 'docx')),
    CONSTRAINT ck_kb_source_cleanup CHECK (cleanup_status IN ('PENDING', 'DELETED'))
);

-- 90 天原件清理扫描。
CREATE INDEX idx_kb_source_cleanup
    ON knowledge_article_source (original_expires_at)
    WHERE cleanup_status = 'PENDING';

-- 4. FORCE RLS 与双域 Policy（System Design §7.1/§7.2，未设上下文 0 行）。
ALTER TABLE knowledge_import_credential ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_import_credential FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_source    ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_source    FORCE ROW LEVEL SECURITY;

CREATE POLICY kb_import_credential_rls ON knowledge_import_credential
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_article_source_rls ON knowledge_article_source
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);
