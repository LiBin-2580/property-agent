-- =====================================================================
-- V52: P018 Phase 2 知识缺口闭环关联（knowledge_curation_job_gap +
-- knowledge_article_version.source_gap_id）
--
-- 权威依据：
--   docs/plans/active/P018-phase2-workbench-spec.md §4（Q10 / Q13）
--   docs/decisions/ADR-009-postgresql-multitenancy.md（#8 双域前缀 + FORCE RLS）
--
-- forward-only；零存量数据改写。
-- =====================================================================

-- 1. GAP_TO_FAQ 作业 ↔ 缺口多对多关联表（双域复合主键/外键 + FORCE RLS）
CREATE TABLE knowledge_curation_job_gap (
    tenant_id       UUID        NOT NULL REFERENCES tenant (id),
    community_id    UUID        NOT NULL REFERENCES community (id),
    curation_job_id UUID        NOT NULL,
    gap_id          UUID        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, community_id, curation_job_id, gap_id),
    CONSTRAINT fk_kb_curation_job_gap_job
        FOREIGN KEY (tenant_id, community_id, curation_job_id)
        REFERENCES knowledge_curation_job (tenant_id, community_id, id),
    CONSTRAINT fk_kb_curation_job_gap_gap
        FOREIGN KEY (tenant_id, community_id, gap_id)
        REFERENCES knowledge_gap (tenant_id, community_id, id)
);

CREATE INDEX idx_kb_curation_job_gap_gap
    ON knowledge_curation_job_gap (tenant_id, community_id, gap_id);

ALTER TABLE knowledge_curation_job_gap ENABLE ROW LEVEL SECURITY;
ALTER TABLE knowledge_curation_job_gap FORCE ROW LEVEL SECURITY;

CREATE POLICY kb_curation_job_gap_rls ON knowledge_curation_job_gap
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
       AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid);

-- 2. 手工缺口转草稿持久关联（跨刷新保留，发布同事务自动将 OPEN 缺口置 RESOLVED）
ALTER TABLE knowledge_article_version
    ADD COLUMN source_gap_id UUID;

ALTER TABLE knowledge_article_version
    ADD CONSTRAINT fk_kb_version_source_gap_domain
        FOREIGN KEY (tenant_id, community_id, source_gap_id)
        REFERENCES knowledge_gap (tenant_id, community_id, id);

CREATE INDEX idx_kb_version_source_gap
    ON knowledge_article_version (tenant_id, community_id, source_gap_id)
    WHERE source_gap_id IS NOT NULL;
