-- P018 Ticket 05：策展作业受理幂等与请求快照。
-- V49 的 knowledge_curation_job 只有 idem_key；受理需要区分「同键同载荷重放」
-- 与「同键异载荷 409」，并保留 ENRICH_LEGACY 的 articleIds 供审计与运维追溯。
-- forward-only；不修改 V49 既有列。
--
-- 部署顺序：先执行 V51，再发布受理/Worker 代码。新增列均可空或带默认值，
-- 旧作业行保持 request_hash=NULL、request_json={}；应用对历史 NULL 哈希
-- 拒绝按幂等重放（要求新幂等键），避免无法校验载荷时误重放。
-- 回滚只回退应用代码；新增列/索引保留，V49 既有数据不受影响。

ALTER TABLE knowledge_curation_job
    ADD COLUMN request_hash VARCHAR(64),
    ADD COLUMN request_json JSONB NOT NULL DEFAULT '{}'::jsonb;

-- 日额度统计与按小区排队查询。
CREATE INDEX idx_kb_curation_job_daily
    ON knowledge_curation_job (tenant_id, community_id, created_at);
