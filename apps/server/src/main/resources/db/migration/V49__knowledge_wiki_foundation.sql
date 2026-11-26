-- =====================================================================
-- V49: P018 LLM Wiki 底座（知识页 / 不可变内容修订版 / 章节 / 受众 / 链接 /
-- 来源引用 / V30 1:N 来源文档 / 外发开关 / 策展作业 / 知识缺口）
--
-- 权威依据：
--   docs/plans/active/P018-llm-wiki-knowledge-spec.md §4.1 / §4.2 / §4.3 / §8.2
--   docs/decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md
--   docs/decisions/ADR-009-postgresql-multitenancy.md（#8 双域前缀）
--
-- forward-only：不修改 V9 / V30 / V48 等历史 Migration。
-- 本迁移只做确定性回填（零 LLM 调用、零外部 IO）。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 0. knowledge_article 扩展列（知识页身份与运营元数据）
-- ---------------------------------------------------------------------
ALTER TABLE knowledge_article ADD COLUMN slug                VARCHAR(128);
ALTER TABLE knowledge_article ADD COLUMN page_type           VARCHAR(20);
ALTER TABLE knowledge_article ADD COLUMN owner_id            UUID;
ALTER TABLE knowledge_article ADD COLUMN review_due_at       TIMESTAMPTZ;
ALTER TABLE knowledge_article ADD COLUMN published_version_id UUID;

-- 存量 slug：确定性生成 page-<uuid 前 12 位十六进制>（§4.1 兼容 slug 生成规则）；
-- 同一 (tenant, community) 前缀碰撞时追加确定性序号后缀，保证唯一。
WITH base AS (
    SELECT id,
           'page-' || left(replace(id::text, '-', ''), 12) AS base_slug,
           row_number() OVER (
               PARTITION BY tenant_id, community_id, left(replace(id::text, '-', ''), 12)
               ORDER BY id) AS rn
      FROM knowledge_article
)
UPDATE knowledge_article a
   SET slug = CASE WHEN b.rn = 1 THEN b.base_slug ELSE b.base_slug || '-' || b.rn END
  FROM base b
 WHERE a.id = b.id
   AND a.slug IS NULL;

ALTER TABLE knowledge_article ALTER COLUMN slug SET NOT NULL;

-- ---------------------------------------------------------------------
-- 1. knowledge_curation_job：LLM 编译/策展作业（ENTITY-KB-006）
--    90 秒可续约租约；整作业原子落库，任一分块失败整作业 FAILED。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_curation_job (
    id                     UUID         PRIMARY KEY,
    tenant_id              UUID         NOT NULL REFERENCES tenant (id),
    community_id           UUID         NOT NULL REFERENCES community (id),
    idem_key               VARCHAR(128) NOT NULL,
    job_type               VARCHAR(20)  NOT NULL,
    status                 VARCHAR(20)  NOT NULL DEFAULT 'QUEUED',
    source_type            VARCHAR(32),
    source_id              UUID,
    model_id               VARCHAR(64),
    model_config_revision  BIGINT,
    prompt_version         VARCHAR(64),
    proposal_summary_json  JSONB        NOT NULL DEFAULT '{}'::jsonb,
    error_code             VARCHAR(64),
    claim_token            UUID,
    claim_expires_at       TIMESTAMPTZ,
    created_by             UUID         NOT NULL,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    started_at             TIMESTAMPTZ,
    finished_at            TIMESTAMPTZ,
    CONSTRAINT uq_kb_curation_job_idem UNIQUE (tenant_id, community_id, idem_key),
    CONSTRAINT uq_kb_curation_job_scope_id UNIQUE (tenant_id, community_id, id),
    CONSTRAINT ck_kb_curation_job_type CHECK (job_type IN (
        'COMPILE_IMPORT', 'COMPILE_TEXT', 'ENRICH_LEGACY', 'GAP_TO_FAQ', 'REORGANIZE', 'REFRESH_DIFF')),
    CONSTRAINT ck_kb_curation_job_status CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED'))
);

CREATE INDEX idx_kb_curation_job_claim
    ON knowledge_curation_job (tenant_id, community_id, created_at)
    WHERE status = 'QUEUED';

-- ---------------------------------------------------------------------
-- 2. knowledge_article_version：不可变内容修订版（ENTITY-KB-004）
--    version_no 是修订版序号（revisionNo），与 knowledge_article.version
--    这个乐观锁版本（Lock Version）语义完全不同。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_article_version (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    community_id     UUID         NOT NULL REFERENCES community (id),
    article_id       UUID         NOT NULL,
    version_no       INT          NOT NULL,
    title            VARCHAR(200) NOT NULL,
    summary          VARCHAR(300),
    aliases          TEXT[]       NOT NULL DEFAULT '{}',
    category         VARCHAR(64),
    content_md       TEXT         NOT NULL,
    headings_json    JSONB        NOT NULL DEFAULT '[]'::jsonb,
    content_hash     VARCHAR(64)  NOT NULL,
    status           VARCHAR(20)  NOT NULL,
    source_kind      VARCHAR(20)  NOT NULL,
    parent_version_id UUID,
    curation_job_id  UUID,
    reviewed_by      UUID,
    reviewed_at      TIMESTAMPTZ,
    published_by     UUID,
    published_at     TIMESTAMPTZ,
    reject_reason    VARCHAR(300),
    created_by       UUID,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_kb_version_article_domain
        FOREIGN KEY (tenant_id, community_id, article_id)
        REFERENCES knowledge_article (tenant_id, community_id, id),
    CONSTRAINT fk_kb_version_parent_domain
        FOREIGN KEY (tenant_id, community_id, parent_version_id)
        REFERENCES knowledge_article_version (tenant_id, community_id, id),
    CONSTRAINT fk_kb_version_curation_job
        FOREIGN KEY (tenant_id, community_id, curation_job_id)
        REFERENCES knowledge_curation_job (tenant_id, community_id, id),
    CONSTRAINT uq_kb_version_article_no UNIQUE (tenant_id, community_id, article_id, version_no),
    -- I4 目标：knowledge_article.published_version_id 复合外键
    CONSTRAINT uq_kb_version_article_id UNIQUE (tenant_id, community_id, article_id, id),
    -- knowledge_section / knowledge_citation 复合外键目标
    CONSTRAINT uq_kb_version_scope_id UNIQUE (tenant_id, community_id, id),
    CONSTRAINT ck_kb_version_no_positive CHECK (version_no > 0),
    CONSTRAINT ck_kb_version_status CHECK (status IN ('DRAFT', 'IN_REVIEW', 'PUBLISHED', 'SUPERSEDED', 'REJECTED')),
    CONSTRAINT ck_kb_version_source_kind CHECK (source_kind IN ('MANUAL', 'IMPORT', 'LLM_DRAFT', 'ROLLBACK')),
    -- LLM 草稿只允许停留在待审/已拒/已发布状态，不允许回落到 DRAFT 绕过审核。
    CONSTRAINT ck_kb_version_llm_not_draft CHECK (source_kind <> 'LLM_DRAFT' OR status <> 'DRAFT')
);

-- I1：每页至多 1 个 PUBLISHED 修订版。
CREATE UNIQUE INDEX uq_kb_version_single_published
    ON knowledge_article_version (tenant_id, community_id, article_id)
    WHERE status = 'PUBLISHED';

-- I2：每页至多 1 个活跃工作修订版（DRAFT / IN_REVIEW）。
CREATE UNIQUE INDEX uq_kb_version_single_working
    ON knowledge_article_version (tenant_id, community_id, article_id)
    WHERE status IN ('DRAFT', 'IN_REVIEW');

CREATE INDEX idx_kb_version_article
    ON knowledge_article_version (tenant_id, community_id, article_id, version_no DESC);

-- ---------------------------------------------------------------------
-- 3. knowledge_section：最小检索、引用与核验单元（ENTITY-KB-005）
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_section (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL REFERENCES tenant (id),
    community_id  UUID         NOT NULL REFERENCES community (id),
    version_id    UUID         NOT NULL,
    ordinal       INT          NOT NULL,
    heading       VARCHAR(300),
    heading_path  TEXT[]       NOT NULL DEFAULT '{}',
    anchor        VARCHAR(160) NOT NULL,
    content       TEXT         NOT NULL,
    char_count    INT          NOT NULL,
    content_hash  VARCHAR(64)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_kb_section_version_domain
        FOREIGN KEY (tenant_id, community_id, version_id)
        REFERENCES knowledge_article_version (tenant_id, community_id, id),
    CONSTRAINT uq_kb_section_version_anchor UNIQUE (tenant_id, community_id, version_id, anchor),
    CONSTRAINT uq_kb_section_version_ordinal UNIQUE (tenant_id, community_id, version_id, ordinal),
    -- knowledge_citation 复合外键目标
    CONSTRAINT uq_kb_section_version_id UNIQUE (tenant_id, community_id, version_id, id),
    CONSTRAINT ck_kb_section_ordinal_positive CHECK (ordinal > 0),
    CONSTRAINT ck_kb_section_char_count_non_negative CHECK (char_count >= 0)
);

-- ---------------------------------------------------------------------
-- 4. knowledge_citation：来源引用与落地核验
--    source_archived 不落库，读取时由 knowledge_source_document.cleanup_status
--    派生（单一事实源）。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_citation (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL REFERENCES tenant (id),
    community_id    UUID         NOT NULL REFERENCES community (id),
    version_id      UUID         NOT NULL,
    section_id      UUID,
    source_type     VARCHAR(32)  NOT NULL,
    source_ref_id   UUID,
    source_ref_text TEXT,
    locator         VARCHAR(300),
    quote           TEXT         NOT NULL,
    verified        BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_kb_citation_version_domain
        FOREIGN KEY (tenant_id, community_id, version_id)
        REFERENCES knowledge_article_version (tenant_id, community_id, id),
    -- section_id 为空时 MATCH SIMPLE 不校验；非空时必须属于同一修订版同一双域。
    CONSTRAINT fk_kb_citation_section_domain
        FOREIGN KEY (tenant_id, community_id, version_id, section_id)
        REFERENCES knowledge_section (tenant_id, community_id, version_id, id),
    CONSTRAINT ck_kb_citation_source_type CHECK (source_type IN (
        'IMPORT_DOCUMENT', 'ARTICLE', 'POLICY_REF', 'CONVERSATION_REDACTED'))
);

CREATE INDEX idx_kb_citation_version
    ON knowledge_citation (tenant_id, community_id, version_id);

-- ---------------------------------------------------------------------
-- 5. knowledge_article_audience：页面受众与角色白名单
--    STAFF 之外的受众不允许配置 allowed_roles；STAFF 且 NULL/空数组时
--    仅 ROLE-001（经理）可见，绝不默认暴露给 ROLE-002/003。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_article_audience (
    tenant_id     UUID        NOT NULL REFERENCES tenant (id),
    community_id  UUID        NOT NULL REFERENCES community (id),
    article_id    UUID        NOT NULL,
    audience      VARCHAR(20) NOT NULL,
    allowed_roles TEXT[],
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, community_id, article_id, audience),
    CONSTRAINT fk_kb_audience_article_domain
        FOREIGN KEY (tenant_id, community_id, article_id)
        REFERENCES knowledge_article (tenant_id, community_id, id),
    CONSTRAINT ck_kb_audience_type CHECK (audience IN ('OWNER', 'STAFF', 'REPAIR', 'COLLECTION')),
    CONSTRAINT ck_kb_audience_roles_scope CHECK (audience = 'STAFF' OR allowed_roles IS NULL),
    CONSTRAINT ck_kb_audience_roles_known CHECK (
        allowed_roles IS NULL
        OR allowed_roles <@ ARRAY['ROLE-001', 'ROLE-002', 'ROLE-003']::text[])
);

CREATE INDEX idx_kb_audience_lookup
    ON knowledge_article_audience (tenant_id, community_id, audience);

-- ---------------------------------------------------------------------
-- 6. knowledge_link：页面关系（含 PROPOSED → ACTIVE 提案生命周期）
--    方向锁定：SUPERSEDES 为“新页 from → 被替代旧页 to”；
--    PREREQUISITE 为“当前页 from → 前置背景页 to”。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_link (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    community_id     UUID         NOT NULL REFERENCES community (id),
    from_article_id  UUID         NOT NULL,
    to_article_id    UUID         NOT NULL,
    relation         VARCHAR(20)  NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    curation_job_id  UUID,
    label            VARCHAR(200),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_kb_link_from_domain
        FOREIGN KEY (tenant_id, community_id, from_article_id)
        REFERENCES knowledge_article (tenant_id, community_id, id),
    CONSTRAINT fk_kb_link_to_domain
        FOREIGN KEY (tenant_id, community_id, to_article_id)
        REFERENCES knowledge_article (tenant_id, community_id, id),
    CONSTRAINT fk_kb_link_curation_job
        FOREIGN KEY (tenant_id, community_id, curation_job_id)
        REFERENCES knowledge_curation_job (tenant_id, community_id, id),
    CONSTRAINT uq_kb_link_relation
        UNIQUE (tenant_id, community_id, from_article_id, to_article_id, relation),
    CONSTRAINT ck_kb_link_relation CHECK (relation IN ('RELATED', 'PREREQUISITE', 'SUPERSEDES', 'SEE_ALSO')),
    CONSTRAINT ck_kb_link_status CHECK (status IN ('PROPOSED', 'ACTIVE', 'REJECTED')),
    CONSTRAINT ck_kb_link_not_self CHECK (from_article_id <> to_article_id)
);

CREATE INDEX idx_kb_link_to
    ON knowledge_link (tenant_id, community_id, to_article_id, relation)
    WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------------
-- 7. knowledge_source_document：1 份导入/原始文本（V30 单一清理权威）
--    extracted_text 仅存 V30 安全解析校验后的纯文本；90 天清理删除 MinIO
--    原件的同一事务内置 NULL（引用永久保留 source_ref_text/locator/quote）。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_source_document (
    id                     UUID         PRIMARY KEY,
    tenant_id              UUID         NOT NULL REFERENCES tenant (id),
    community_id           UUID         NOT NULL REFERENCES community (id),
    import_claim_token     UUID,
    source_format          VARCHAR(10)  NOT NULL,
    file_sha256            VARCHAR(64),
    file_size_bytes        BIGINT,
    object_key             TEXT,
    extracted_text         TEXT,
    imported_by            UUID         NOT NULL,
    imported_at            TIMESTAMPTZ  NOT NULL,
    original_expires_at    TIMESTAMPTZ,
    cleanup_status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    cleanup_attempts       INT          NOT NULL DEFAULT 0,
    cleanup_next_attempt_at TIMESTAMPTZ,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_kb_source_document_scope_id UNIQUE (tenant_id, community_id, id),
    CONSTRAINT ck_kb_source_document_format CHECK (source_format IN ('pdf', 'docx', 'text')),
    CONSTRAINT ck_kb_source_document_file_fields CHECK (
        source_format = 'text'
        OR (import_claim_token IS NOT NULL
            AND file_sha256 IS NOT NULL
            AND file_size_bytes IS NOT NULL
            AND object_key IS NOT NULL
            AND original_expires_at IS NOT NULL)),
    CONSTRAINT ck_kb_source_document_cleanup CHECK (cleanup_status IN ('PENDING', 'DELETED', 'NOT_APPLICABLE')),
    CONSTRAINT ck_kb_source_document_text_cleanup CHECK (
        source_format <> 'text' OR cleanup_status = 'NOT_APPLICABLE'),
    CONSTRAINT ck_kb_source_document_bounded_text CHECK (
        extracted_text IS NULL OR char_length(extracted_text) <= 100000),
    CONSTRAINT ck_kb_source_document_attempts CHECK (cleanup_attempts >= 0)
);

-- 90 天原件清理扫描（DocumentImportMaintenanceService 单一归口）。
CREATE INDEX idx_kb_source_document_cleanup
    ON knowledge_source_document (original_expires_at)
    WHERE cleanup_status = 'PENDING';

-- ---------------------------------------------------------------------
-- 8. knowledge_article_source_link：来源文档 ↔ 知识页（1:N）
--    替代 V30 knowledge_article_source 的 UNIQUE(article_id) 1:1 语义。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_article_source_link (
    tenant_id          UUID        NOT NULL REFERENCES tenant (id),
    community_id       UUID        NOT NULL REFERENCES community (id),
    source_document_id UUID        NOT NULL,
    article_id         UUID        NOT NULL,
    locator_hint       VARCHAR(300),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, community_id, source_document_id, article_id),
    CONSTRAINT fk_kb_source_link_document_domain
        FOREIGN KEY (tenant_id, community_id, source_document_id)
        REFERENCES knowledge_source_document (tenant_id, community_id, id),
    CONSTRAINT fk_kb_source_link_article_domain
        FOREIGN KEY (tenant_id, community_id, article_id)
        REFERENCES knowledge_article (tenant_id, community_id, id)
);

CREATE INDEX idx_kb_source_link_article
    ON knowledge_article_source_link (tenant_id, community_id, article_id);

-- V30 旧表冻结口径：新代码与 90 天清理以 knowledge_source_document 为唯一权威；
-- 在 Phase 1 Ticket 04 完成调用方切换前，历史导入入口仍会写本表（不双写新表），
-- 因此 Ticket 04 必须为 V49 之后新增的历史行补做 1:N 回填。本表不再新增业务逻辑。
COMMENT ON TABLE knowledge_article_source IS
    'V30 历史 1:1 导入来源表，P018 V49 起冻结只读；写入与 90 天清理单一归口 knowledge_source_document。';

-- ---------------------------------------------------------------------
-- 9. knowledge_outbound_setting：小区级外发安全开关（默认全部关闭）
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_outbound_setting (
    tenant_id                      UUID        NOT NULL REFERENCES tenant (id),
    community_id                   UUID        NOT NULL REFERENCES community (id),
    curation_outbound_enabled      BOOLEAN     NOT NULL DEFAULT FALSE,
    internal_wiki_outbound_enabled BOOLEAN     NOT NULL DEFAULT FALSE,
    version                        BIGINT      NOT NULL DEFAULT 0,
    updated_by                     UUID,
    updated_at                     TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, community_id)
);

INSERT INTO knowledge_outbound_setting (tenant_id, community_id)
SELECT tenant_id, id FROM community
ON CONFLICT (tenant_id, community_id) DO NOTHING;

-- ---------------------------------------------------------------------
-- 10. knowledge_gap + knowledge_gap_occurrence：未命中问题闭环
--     occurrence 的唯一键保证并发交错重试下 occurrence_count 精确加 1。
-- ---------------------------------------------------------------------
CREATE TABLE knowledge_gap (
    id                     UUID         PRIMARY KEY,
    tenant_id              UUID         NOT NULL REFERENCES tenant (id),
    community_id           UUID         NOT NULL REFERENCES community (id),
    audience               VARCHAR(20)  NOT NULL,
    fingerprint            VARCHAR(64)  NOT NULL,
    sample_question_redacted TEXT,
    agent_type             VARCHAR(40),
    occurrence_count       INT          NOT NULL DEFAULT 0,
    last_seen_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    status                 VARCHAR(20)  NOT NULL DEFAULT 'OPEN',
    resolved_article_id    UUID,
    archived_at            TIMESTAMPTZ,
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_kb_gap_fingerprint UNIQUE (tenant_id, community_id, audience, fingerprint),
    CONSTRAINT uq_kb_gap_scope_id UNIQUE (tenant_id, community_id, id),
    CONSTRAINT fk_kb_gap_resolved_article
        FOREIGN KEY (tenant_id, community_id, resolved_article_id)
        REFERENCES knowledge_article (tenant_id, community_id, id),
    CONSTRAINT ck_kb_gap_audience CHECK (audience IN ('OWNER', 'STAFF', 'REPAIR', 'COLLECTION')),
    CONSTRAINT ck_kb_gap_status CHECK (status IN ('OPEN', 'RESOLVED', 'IGNORED', 'ARCHIVED')),
    CONSTRAINT ck_kb_gap_occurrence_non_negative CHECK (occurrence_count >= 0)
);

CREATE INDEX idx_kb_gap_open
    ON knowledge_gap (tenant_id, community_id, last_seen_at)
    WHERE status = 'OPEN';

CREATE TABLE knowledge_gap_occurrence (
    id            UUID        PRIMARY KEY,
    tenant_id     UUID        NOT NULL REFERENCES tenant (id),
    community_id  UUID        NOT NULL REFERENCES community (id),
    gap_id        UUID        NOT NULL,
    agent_run_id  UUID        NOT NULL,
    occurred_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_kb_gap_occurrence_run UNIQUE (tenant_id, community_id, agent_run_id),
    CONSTRAINT fk_kb_gap_occurrence_gap
        FOREIGN KEY (tenant_id, community_id, gap_id)
        REFERENCES knowledge_gap (tenant_id, community_id, id)
);

-- ---------------------------------------------------------------------
-- 11. knowledge_article 表级不变量与索引
-- ---------------------------------------------------------------------
ALTER TABLE knowledge_article
    ADD CONSTRAINT uq_kb_article_slug UNIQUE (tenant_id, community_id, slug),
    ADD CONSTRAINT ck_kb_article_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'DISABLED')),
    ADD CONSTRAINT ck_kb_article_page_type CHECK (
        page_type IS NULL OR page_type IN ('FAQ', 'POLICY', 'SOP', 'TROUBLESHOOTING', 'GLOSSARY'));

CREATE INDEX idx_kb_article_page_type
    ON knowledge_article (tenant_id, community_id, page_type);

-- ---------------------------------------------------------------------
-- 12. 确定性存量回填（§4.3，100% 确定性，零 LLM 调用）
-- ---------------------------------------------------------------------
-- 12.1 每篇存量知识页生成 version_no = 1 的修订版。
INSERT INTO knowledge_article_version (
    id, tenant_id, community_id, article_id, version_no, title, summary, aliases, category,
    content_md, headings_json, content_hash, status, source_kind,
    published_by, published_at, created_by, created_at)
SELECT gen_random_uuid(),
       a.tenant_id,
       a.community_id,
       a.id,
       1,
       a.title,
       CASE WHEN a.status = 'PUBLISHED'
            THEN NULLIF(btrim(left(a.content, 120)), '')
            ELSE NULL END,
       '{}',
       a.category,
       a.content,
       '[]'::jsonb,
       encode(sha256(convert_to(a.content, 'UTF8')), 'hex'),
       CASE a.status
           WHEN 'PUBLISHED' THEN 'PUBLISHED'
           WHEN 'DRAFT' THEN 'DRAFT'
           ELSE 'SUPERSEDED'
       END,
       'MANUAL',
       a.published_by,
       a.published_at,
       a.created_by,
       a.created_at
  FROM knowledge_article a;

-- 12.2 已发布页的 published_version_id 指向回填修订版（I3 前置数据）。
UPDATE knowledge_article a
   SET published_version_id = v.id
  FROM knowledge_article_version v
 WHERE v.tenant_id = a.tenant_id
   AND v.community_id = a.community_id
   AND v.article_id = a.id
   AND v.version_no = 1
   AND a.status = 'PUBLISHED';

-- ---------------------------------------------------------------------
-- 13. 确定性章节切分器（回填专用，与 Java SectionSplitter 规则一致）
--     规则见 §4.3：
--       * H1/H2/H3 标题行开启新章节，heading_path 记录祖先标题；
--       * 无标题纯文本按空行段落聚合为连续 <= 800 字子块；
--       * anchor 为确定性序号锚（sec-1, sec-2, ...），同修订版唯一；
--       * headings_json 按文档顺序记录 H2 标题。
--     char_count 使用字符（code point）长度，content_hash 为 UTF-8 SHA-256。
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION kb_split_revision_sections(
    p_tenant_id uuid, p_community_id uuid, p_version_id uuid, p_content text)
RETURNS integer
LANGUAGE plpgsql
AS $$
DECLARE
    v_content      text;
    v_lines        text[];
    v_count        int;
    v_i            int;
    v_line         text;
    v_heading_mode boolean := false;
    v_level        int;
    v_title        text;
    v_stack_lvl    int[] := '{}';
    v_stack_txt    text[] := '{}';
    v_ord          int := 0;
    v_body         text[] := '{}';
    v_text         text;
    v_headings     text[] := '{}';
    v_cur_heading  text;
    v_cur_path     text[];
    v_cur_open     boolean := false;
    v_para         text;
    v_buf          text := '';
BEGIN
    v_content := replace(replace(coalesce(p_content, ''), E'\r\n', E'\n'), E'\r', E'\n');
    v_lines := string_to_array(v_content, E'\n');
    v_count := coalesce(array_length(v_lines, 1), 0);

    FOR v_i IN 1..v_count LOOP
        IF v_lines[v_i] ~ '^#{1,3}[ \t]+[^# \t]' THEN
            v_heading_mode := true;
            EXIT;
        END IF;
    END LOOP;

    IF NOT v_heading_mode THEN
        -- 无标题纯文本：按空行分段，再贪心聚合为 <= 800 字符子块
        -- （使用 regexp 分段，避免逐行拼装的空行歧义）。
        FOR v_para IN
            SELECT btrim(block, E' \t\r\n')
              FROM regexp_split_to_table(v_content, E'\n[ \t]*\n') AS block
             WHERE btrim(block, E' \t\r\n') <> ''
        LOOP
            IF v_buf = '' THEN
                v_buf := v_para;
            ELSIF char_length(v_buf) + 2 + char_length(v_para) <= 800 THEN
                v_buf := v_buf || E'\n\n' || v_para;
            ELSE
                v_ord := v_ord + 1;
                INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal,
                                               heading, heading_path, anchor, content, char_count, content_hash)
                VALUES (gen_random_uuid(), p_tenant_id, p_community_id, p_version_id, v_ord,
                        NULL, '{}', 'sec-' || v_ord, v_buf, char_length(v_buf),
                        encode(sha256(convert_to(v_buf, 'UTF8')), 'hex'));
                v_buf := v_para;
            END IF;
        END LOOP;
        IF v_buf <> '' THEN
            v_ord := v_ord + 1;
            INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal,
                                           heading, heading_path, anchor, content, char_count, content_hash)
            VALUES (gen_random_uuid(), p_tenant_id, p_community_id, p_version_id, v_ord,
                    NULL, '{}', 'sec-' || v_ord, v_buf, char_length(v_buf),
                    encode(sha256(convert_to(v_buf, 'UTF8')), 'hex'));
        END IF;
        UPDATE knowledge_article_version SET headings_json = '[]'::jsonb WHERE id = p_version_id;
        RETURN v_ord;
    END IF;

    -- 标题模式。
    FOR v_i IN 1..v_count LOOP
        v_line := v_lines[v_i];
        IF v_line ~ '^#{1,3}[ \t]+[^# \t]' THEN
            -- flush 当前章节
            IF v_cur_open THEN
                v_text := btrim(array_to_string(v_body, E'\n'), E' \t\r\n');
                IF v_text <> '' THEN
                    v_ord := v_ord + 1;
                    INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal,
                                                   heading, heading_path, anchor, content, char_count, content_hash)
                    VALUES (gen_random_uuid(), p_tenant_id, p_community_id, p_version_id, v_ord,
                            v_cur_heading, coalesce(v_cur_path, '{}'), 'sec-' || v_ord, v_text,
                            char_length(v_text), encode(sha256(convert_to(v_text, 'UTF8')), 'hex'));
                END IF;
            END IF;
            v_body := '{}';

            v_level := char_length(substring(v_line from '^#+'));
            -- VARCHAR(300) 上限：超长标题截断，与 Java SectionSplitter 保持一致。
            v_title := left(btrim(regexp_replace(
                           regexp_replace(v_line, '^#{1,3}[ \t]+', ''),
                           '[ \t]*#+[ \t]*$', ''), E' \t\r\n'), 300);
            IF v_level = 2 THEN
                v_headings := v_headings || v_title;
            END IF;
            WHILE coalesce(array_length(v_stack_lvl, 1), 0) >= v_level LOOP
                v_stack_lvl := v_stack_lvl[1:array_length(v_stack_lvl, 1) - 1];
                v_stack_txt := v_stack_txt[1:array_length(v_stack_txt, 1) - 1];
            END LOOP;
            v_stack_lvl := v_stack_lvl || v_level;
            v_stack_txt := v_stack_txt || v_title;

            v_cur_heading := v_title;
            v_cur_path := v_stack_txt;
            v_cur_open := true;
            v_body := ARRAY[v_line];
        ELSIF v_cur_open THEN
            v_body := v_body || v_line;
        ELSIF btrim(v_line, E' \t\r\n') <> '' THEN
            -- 首个标题前的导言：作为无标题章节开启。
            v_cur_heading := NULL;
            v_cur_path := '{}';
            v_cur_open := true;
            v_body := ARRAY[v_line];
        END IF;
    END LOOP;

    IF v_cur_open THEN
        v_text := btrim(array_to_string(v_body, E'\n'), E' \t\r\n');
        IF v_text <> '' THEN
            v_ord := v_ord + 1;
            INSERT INTO knowledge_section (id, tenant_id, community_id, version_id, ordinal,
                                           heading, heading_path, anchor, content, char_count, content_hash)
            VALUES (gen_random_uuid(), p_tenant_id, p_community_id, p_version_id, v_ord,
                    v_cur_heading, coalesce(v_cur_path, '{}'), 'sec-' || v_ord, v_text,
                    char_length(v_text), encode(sha256(convert_to(v_text, 'UTF8')), 'hex'));
        END IF;
    END IF;

    UPDATE knowledge_article_version
       SET headings_json = to_jsonb(v_headings)
     WHERE id = p_version_id;
    RETURN v_ord;
END;
$$;

-- 13.1 为全部回填修订版生成确定性章节。
DO $$
DECLARE
    r record;
BEGIN
    FOR r IN SELECT tenant_id, community_id, id, content_md FROM knowledge_article_version LOOP
        PERFORM kb_split_revision_sections(r.tenant_id, r.community_id, r.id, r.content_md);
    END LOOP;
END;
$$;

-- 13.2 默认受众回填：原 PUBLISHED → OWNER；原 DRAFT/DISABLED → STAFF 且
--      allowed_roles = NULL（仅 ROLE-001 可见，绝不默认暴露给业主）。
INSERT INTO knowledge_article_audience (tenant_id, community_id, article_id, audience, allowed_roles)
SELECT tenant_id, community_id, id,
       CASE WHEN status = 'PUBLISHED' THEN 'OWNER' ELSE 'STAFF' END,
       NULL
  FROM knowledge_article;

-- 13.3 存量导入来源回填到 1:N 新表（复用 V30 来源主键，保持可追溯）。
INSERT INTO knowledge_source_document (
    id, tenant_id, community_id, import_claim_token, source_format, file_sha256,
    file_size_bytes, object_key, extracted_text, imported_by, imported_at,
    original_expires_at, cleanup_status, cleanup_attempts, cleanup_next_attempt_at,
    created_at, updated_at)
SELECT s.id, s.tenant_id, s.community_id, s.import_claim_token, s.source_format, s.file_sha256,
       s.file_size_bytes, s.object_key, NULL, s.imported_by, s.imported_at,
       s.original_expires_at, s.cleanup_status, s.cleanup_attempts, s.cleanup_next_attempt_at,
       s.created_at, s.updated_at
  FROM knowledge_article_source s;

INSERT INTO knowledge_article_source_link (
    tenant_id, community_id, source_document_id, article_id, locator_hint, created_at)
SELECT s.tenant_id, s.community_id, s.id, s.article_id, NULL, s.imported_at
  FROM knowledge_article_source s;

-- 13.4 回填完成后施加 I3/I4：此时已发布页均持有指向本页 PUBLISHED 修订版的外键。
-- I3：页面发布态一致（published_version_id 必指向 PUBLISHED 修订版，由 I5/I6 固定顺序保证）。
ALTER TABLE knowledge_article
    ADD CONSTRAINT ck_kb_article_publish_state CHECK (
        (status = 'PUBLISHED') = (published_version_id IS NOT NULL));

-- I4：published_version_id 必须属于本页本域（MATCH SIMPLE：NULL 时不校验）。
ALTER TABLE knowledge_article
    ADD CONSTRAINT fk_kb_article_published_version
        FOREIGN KEY (tenant_id, community_id, id, published_version_id)
        REFERENCES knowledge_article_version (tenant_id, community_id, article_id, id);

-- ---------------------------------------------------------------------
-- 14. I7：已发布/已替代修订版不可变（BEFORE UPDATE 触发器）
--     仅允许 PUBLISHED → SUPERSEDED 状态跃迁；内容列一律禁止修改。
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION kb_version_guard_immutable()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.status IN ('PUBLISHED', 'SUPERSEDED') THEN
        IF NEW.status IS DISTINCT FROM OLD.status
           AND NOT (OLD.status = 'PUBLISHED' AND NEW.status = 'SUPERSEDED') THEN
            RAISE EXCEPTION
                'knowledge_article_version % 不可从 % 跃迁到 %',
                OLD.id, OLD.status, NEW.status
                USING ERRCODE = 'check_violation';
        END IF;
        IF NEW.title IS DISTINCT FROM OLD.title
           OR NEW.summary IS DISTINCT FROM OLD.summary
           OR NEW.aliases IS DISTINCT FROM OLD.aliases
           OR NEW.category IS DISTINCT FROM OLD.category
           OR NEW.content_md IS DISTINCT FROM OLD.content_md
           OR NEW.headings_json IS DISTINCT FROM OLD.headings_json
           OR NEW.content_hash IS DISTINCT FROM OLD.content_hash THEN
            RAISE EXCEPTION
                'knowledge_article_version % 为 % 状态，内容列不可修改',
                OLD.id, OLD.status
                USING ERRCODE = 'check_violation';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_kb_version_immutable
    BEFORE UPDATE ON knowledge_article_version
    FOR EACH ROW
    EXECUTE FUNCTION kb_version_guard_immutable();

-- I7 补强：已发布/已替代修订版不可被应用角色物理删除（防止删除后重放伪造内容）。
-- 迁移/运维角色（owner）不受此触发器限制，测试夹具与灾备清理仍可执行。
CREATE OR REPLACE FUNCTION kb_version_guard_delete()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.status IN ('PUBLISHED', 'SUPERSEDED') THEN
        RAISE EXCEPTION
            'knowledge_article_version % 为 % 状态，不可删除',
            OLD.id, OLD.status
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
END;
$$;

CREATE TRIGGER trg_kb_version_no_delete
    BEFORE DELETE ON knowledge_article_version
    FOR EACH ROW
    WHEN (current_user = 'application_role')
    EXECUTE FUNCTION kb_version_guard_delete();

-- ---------------------------------------------------------------------
-- 15. FORCE RLS 与双域 Policy（ADR-009 §5/§6，未设置上下文时 0 行）
-- ---------------------------------------------------------------------
ALTER TABLE knowledge_curation_job        ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_curation_job        FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_version     ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_version     FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_section             ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_section             FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_citation            ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_citation            FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_audience    ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_audience    FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_link                ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_link                FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_source_document     ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_source_document     FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_source_link ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_article_source_link FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_outbound_setting    ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_outbound_setting    FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_gap                 ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_gap                 FORCE ROW LEVEL SECURITY;
ALTER TABLE knowledge_gap_occurrence      ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_gap_occurrence      FORCE ROW LEVEL SECURITY;

CREATE POLICY kb_curation_job_rls ON knowledge_curation_job
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_version_rls ON knowledge_article_version
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_section_rls ON knowledge_section
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_citation_rls ON knowledge_citation
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_audience_rls ON knowledge_article_audience
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_link_rls ON knowledge_link
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_source_document_rls ON knowledge_source_document
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_source_link_rls ON knowledge_article_source_link
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_outbound_setting_rls ON knowledge_outbound_setting
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_gap_rls ON knowledge_gap
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

CREATE POLICY kb_gap_occurrence_rls ON knowledge_gap_occurrence
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- ---------------------------------------------------------------------
-- 16. 函数权限收紧：确定性回填函数与触发器函数不对外开放
-- ---------------------------------------------------------------------
REVOKE ALL ON FUNCTION kb_split_revision_sections(uuid, uuid, uuid, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION kb_version_guard_immutable() FROM PUBLIC;
REVOKE ALL ON FUNCTION kb_version_guard_delete() FROM PUBLIC;
