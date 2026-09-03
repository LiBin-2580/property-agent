-- =====================================================================
-- V24_3: work_item business_domain 字段
-- M8-4a：为个人待办角色域裁剪提供基础
-- =====================================================================

-- 1. 新增列
ALTER TABLE work_item ADD COLUMN business_domain VARCHAR(32);

-- 2. 旧数据回填（按 type 推断可信业务域）
UPDATE work_item SET business_domain = 'AGENT'
    WHERE type IN ('FAILED_TASK', 'AGENT_RECOVERY') AND business_domain IS NULL;
UPDATE work_item SET business_domain = 'CUSTOMER_SERVICE'
    WHERE type = 'CONVERSATION' AND business_domain IS NULL;
UPDATE work_item SET business_domain = 'WORK_ORDER'
    WHERE type IN ('WORK_ORDER_INSPECTION', 'WORK_ORDER_TIMEOUT') AND business_domain IS NULL;
UPDATE work_item SET business_domain = 'COLLECTION'
    WHERE type = 'COLLECTION' AND business_domain IS NULL;
UPDATE work_item SET business_domain = 'APPROVAL'
    WHERE type = 'APPROVAL' AND business_domain IS NULL;
UPDATE work_item SET business_domain = 'OPERATIONS'
    WHERE type = 'L3_CASE' AND business_domain IS NULL;
-- 兜底：未匹配的行
UPDATE work_item SET business_domain = 'OPERATIONS' WHERE business_domain IS NULL;

-- 3. NOT NULL 约束
ALTER TABLE work_item ALTER COLUMN business_domain SET NOT NULL;

-- 4. CHECK 约束
ALTER TABLE work_item ADD CONSTRAINT chk_work_item_business_domain
    CHECK (business_domain IN ('IDENTITY', 'PROPERTY', 'CUSTOMER_SERVICE',
        'WORK_ORDER', 'BILLING', 'COLLECTION', 'APPROVAL',
        'AGENT', 'OPERATIONS', 'SECURITY'));

-- 5. 查询索引（个人待办按角色域过滤）
CREATE INDEX idx_work_item_domain_status
    ON work_item (tenant_id, community_id, business_domain, status);
