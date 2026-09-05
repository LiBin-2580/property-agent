-- V24_4: 业主首页摘要 - 对话未读标记
-- has_unread_for_owner: 客服/Agent 发送消息时置 true，业主查看时置 false
ALTER TABLE conversation ADD COLUMN has_unread_for_owner BOOLEAN NOT NULL DEFAULT false;
CREATE INDEX idx_conversation_owner_unread ON conversation(tenant_id, owner_account_id, has_unread_for_owner) WHERE has_unread_for_owner = true;
