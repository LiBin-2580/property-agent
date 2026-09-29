-- P016-B01-C03：运行中的批次不设过期时间，仅完成后保留 24 小时。
UPDATE work_order_assignment_batch
SET expires_at = NULL
WHERE status = 'RUNNING';

UPDATE work_order_assignment_batch_item item
SET expires_at = NULL
FROM work_order_assignment_batch batch
WHERE item.tenant_id = batch.tenant_id
  AND item.community_id = batch.community_id
  AND item.batch_id = batch.batch_id
  AND batch.status = 'RUNNING';

ALTER TABLE work_order_assignment_batch
    ALTER COLUMN expires_at DROP NOT NULL;

ALTER TABLE work_order_assignment_batch_item
    ALTER COLUMN expires_at DROP NOT NULL;

ALTER TABLE work_order_assignment_batch
    ADD CONSTRAINT ck_work_order_assignment_batch_expiry
    CHECK ((status = 'RUNNING' AND expires_at IS NULL)
        OR (status = 'COMPLETED' AND expires_at IS NOT NULL));
