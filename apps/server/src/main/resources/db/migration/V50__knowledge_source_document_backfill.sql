-- P018 Ticket 04：V30 导入来源 1:N 单一归口补做回填。
-- V49 13.3 只回填了 V49 执行时已存在的 knowledge_article_source 行；
-- V49 之后、本票切换完成前仍可能有历史导入写入旧表，这里补齐新表与链接。
-- 全部语句幂等，重复执行不会产生重复来源或链接。
--
-- forward-only 与部署顺序：先执行 V50 回填，再发布只写新表的应用版本。
-- 回滚只回退应用代码（旧表不恢复写入、新表保留）；本迁移不删除任何旧表数据。
-- extracted_text 保持 NULL：V30 历史行没有可独立核验的安全解析正文，
-- 存量页仍可通过 ENRICH_LEGACY 读取知识页正文补全；COMPILE_IMPORT 仅面向
-- 切换后带 extracted_text 的新来源，避免用可能被人工编辑过的正文伪装原文。

INSERT INTO knowledge_source_document (
    id, tenant_id, community_id, import_claim_token, source_format, file_sha256,
    file_size_bytes, object_key, extracted_text, imported_by, imported_at,
    original_expires_at, cleanup_status, cleanup_attempts, cleanup_next_attempt_at,
    created_at, updated_at)
SELECT s.id, s.tenant_id, s.community_id, s.import_claim_token, s.source_format, s.file_sha256,
       s.file_size_bytes, s.object_key, NULL, s.imported_by, s.imported_at,
       s.original_expires_at, s.cleanup_status, s.cleanup_attempts, s.cleanup_next_attempt_at,
       s.created_at, s.updated_at
  FROM knowledge_article_source s
 WHERE NOT EXISTS (
       SELECT 1
         FROM knowledge_source_document d
        WHERE d.tenant_id = s.tenant_id
          AND d.community_id = s.community_id
          AND d.id = s.id)
ON CONFLICT DO NOTHING;

INSERT INTO knowledge_article_source_link (
    tenant_id, community_id, source_document_id, article_id, locator_hint, created_at)
SELECT s.tenant_id, s.community_id, s.id, s.article_id, NULL, s.imported_at
  FROM knowledge_article_source s
  JOIN knowledge_source_document d
    ON d.tenant_id = s.tenant_id
   AND d.community_id = s.community_id
   AND d.id = s.id
 WHERE NOT EXISTS (
       SELECT 1
         FROM knowledge_article_source_link l
        WHERE l.tenant_id = s.tenant_id
          AND l.community_id = s.community_id
          AND l.source_document_id = s.id
          AND l.article_id = s.article_id)
ON CONFLICT DO NOTHING;

-- 冻结口径：旧表不再写入，90 天清理与成功重放可见性仅以新表为权威。
COMMENT ON TABLE knowledge_article_source IS
    'V30 历史 1:1 导入来源表，P018 V49 起冻结只读；V50 已补齐 V49 后历史行，写入与 90 天清理单一归口 knowledge_source_document。';
