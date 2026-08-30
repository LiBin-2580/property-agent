-- =============================================================
-- V22: 为已有 Tenant 种子首次 collection_daily_scan 任务
-- =============================================================
-- 仅在存在 tenant 记录时插入种子任务；
-- business_key 格式与 CollectionDailyScanServiceImpl.scheduleNextScan() 一致；
-- payload 格式与 handler.handle() 期望一致（JSONB）；
-- available_at 设为当前时间，首次运行后 handler 会自行登记下一次 09:00 任务。
-- 此为数据种子，不修改表结构。

INSERT INTO workflow_task (id, tenant_id, community_id, type, payload, business_key)
SELECT
    '33333333-3333-3333-3333-333333333333',
    '11111111-1111-1111-1111-111111111111',
    '22222222-2222-2222-2222-222222222222',
    'collection_daily_scan',
    '{"tenantId":"11111111-1111-1111-1111-111111111111","communityId":"22222222-2222-2222-2222-222222222222"}'::jsonb,
    'collection_daily_scan:11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222'
WHERE EXISTS (SELECT 1 FROM tenant WHERE id = '11111111-1111-1111-1111-111111111111');
