-- M5-5: every tenant gets an explicit default row; overrides remain per work order.
INSERT INTO work_order_timeout_settings (id, tenant_id, community_id, work_order_id,
    acceptance_timeout_minutes, inspection_timeout_hours, updated_by)
SELECT gen_random_uuid(), t.id, c.id, NULL, 30, 24,
       COALESCE((SELECT ia.id FROM internal_account ia WHERE ia.tenant_id=t.id ORDER BY ia.created_at LIMIT 1), gen_random_uuid())
FROM tenant t JOIN community c ON c.tenant_id=t.id
WHERE NOT EXISTS (SELECT 1 FROM work_order_timeout_settings s WHERE s.tenant_id=t.id AND s.work_order_id IS NULL);
