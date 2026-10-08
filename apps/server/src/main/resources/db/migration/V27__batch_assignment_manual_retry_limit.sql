-- P016-B01-C03 / ADR-019：仅批量派单可使用独立的人工 Retry 额度。
-- 既有任务统一回填为 0/0，不放宽自动 attempts 与 max_attempts 约束。
ALTER TABLE failed_task
    ADD COLUMN manual_retry_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN manual_retry_limit INTEGER NOT NULL DEFAULT 0;

ALTER TABLE failed_task
    ADD CONSTRAINT chk_failed_task_manual_retry_count
        CHECK (manual_retry_count >= 0 AND manual_retry_count <= manual_retry_limit),
    ADD CONSTRAINT chk_failed_task_manual_retry_limit
        CHECK (manual_retry_limit IN (0, 3));
