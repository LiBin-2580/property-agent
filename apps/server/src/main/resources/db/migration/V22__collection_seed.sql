-- =============================================================
-- V22: 为所有已有 Tenant/Community 初始化首次 collection_daily_scan 任务
-- =============================================================
-- business_key 格式与 CollectionDailyScanServiceImpl.scheduleNextScan() 一致；
-- payload 格式与 handler.handle() 期望一致（JSONB）；
-- available_at 设为当前时间，首次运行后 handler 会自行登记下一次 09:00 任务。
-- 此为数据种子，不修改表结构。

INSERT INTO workflow_task (id, tenant_id, community_id, type, payload, business_key)
SELECT
    gen_random_uuid(),
    t.id,
    c.id,
    'collection_daily_scan',
    jsonb_build_object('tenantId', t.id::text, 'communityId', c.id::text),
    'collection_daily_scan:' || t.id::text || ':' || c.id::text || ':' || CURRENT_DATE
FROM tenant t
JOIN community c ON c.tenant_id = t.id
WHERE NOT EXISTS (
    SELECT 1 FROM workflow_task wt
    WHERE wt.type = 'collection_daily_scan'
      AND wt.tenant_id = t.id
      AND wt.community_id = c.id
);
