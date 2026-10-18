-- P016-B05-27.c：催缴任务来源标记（人工新建催缴任务）。
-- 既有任务全部来自每日扫描，回填 SCAN；人工创建标记 MANUAL，仅用于区分来源，
-- 不改变状态机、同账单唯一有效任务约束或 RLS。
ALTER TABLE collection_task
    ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'SCAN';

ALTER TABLE collection_task
    ADD CONSTRAINT ck_collection_task_source CHECK (source IN ('SCAN', 'MANUAL'));
