-- P016 B05 27.d-S1：系统催缴通知专用会话来源与可信审批来源。
--
-- conversation.source 区分普通业主/客服会话与系统催缴通知会话；系统通知会话
-- 按 (tenant, community, owner, unit) 唯一，允许 RESOLVED 后重激活而不新增行。
-- approval_request.requester_type 持久化 D30 发起来源，供审批执行器判断是否
-- 允许 AUTO_CREATE；历史数据均为扫描/系统来源，默认 SYSTEM。

ALTER TABLE conversation
    ADD COLUMN source VARCHAR(32) NOT NULL DEFAULT 'LEGACY',
    ADD COLUMN source_batch_id UUID,
    ADD COLUMN source_item_id UUID,
    ADD COLUMN source_approval_id UUID;

ALTER TABLE conversation
    ADD CONSTRAINT ck_conversation_source
        CHECK (source IN ('LEGACY', 'OWNER', 'STAFF', 'COLLECTION_REMINDER')),
    ADD CONSTRAINT ck_collection_conversation_unit
        CHECK (source <> 'COLLECTION_REMINDER' OR unit_id IS NOT NULL),
    ADD CONSTRAINT ck_conversation_source_origin
        CHECK (
            (source IN ('LEGACY', 'OWNER', 'STAFF')
                AND source_batch_id IS NULL AND source_item_id IS NULL AND source_approval_id IS NULL)
            OR (source = 'COLLECTION_REMINDER'
                AND ((source_batch_id IS NOT NULL AND source_item_id IS NOT NULL AND source_approval_id IS NULL)
                  OR (source_batch_id IS NULL AND source_item_id IS NULL AND source_approval_id IS NOT NULL)))
        );

-- 每个 Tenant/Community/Owner/Unit 最多一个系统催缴通知会话。
CREATE UNIQUE INDEX uq_collection_notice_conversation
    ON conversation (tenant_id, community_id, owner_account_id, unit_id)
    WHERE source = 'COLLECTION_REMINDER';

CREATE INDEX idx_conversation_source
    ON conversation (tenant_id, community_id, source, updated_at DESC);

-- D30 执行器按审批 ID 回查批次项来源；仅索引有审批的行。
CREATE INDEX idx_collection_reminder_batch_item_approval
    ON collection_reminder_batch_item (tenant_id, community_id, approval_id)
    WHERE approval_id IS NOT NULL;

ALTER TABLE approval_request
    ADD COLUMN requester_type VARCHAR(16) NOT NULL DEFAULT 'SYSTEM';

ALTER TABLE approval_request
    ADD CONSTRAINT ck_approval_request_requester_type
        CHECK (requester_type IN ('STAFF', 'AGENT', 'SYSTEM'));
