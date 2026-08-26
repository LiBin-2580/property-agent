-- =====================================================================
-- V13_1: Agent 回复消息元数据（reply_kind / follow_up_questions / sources）
-- 补丁 Migration：为 message 表新增 3 个可空字段，支持 Agent 回复的
-- kind（ANSWER/CLARIFY）、追问问题列表和结构化来源引用持久化。
--
-- 设计决策（方案 A′）：
-- - related_object_ids 明确是业务对象 ID 列表，不塞结构化来源
-- - 字段可空，历史消息不需要回填，不破坏现有数据
-- - V14 已预留给 P007，不能抢号；不修改已执行过的 V10/V13
-- =====================================================================

-- 1. message 表新增 3 个可空字段
ALTER TABLE message ADD COLUMN reply_kind VARCHAR(16);
ALTER TABLE message ADD COLUMN follow_up_questions JSONB;
ALTER TABLE message ADD COLUMN sources JSONB;

-- 2. 添加字段注释
COMMENT ON COLUMN message.reply_kind IS 'Agent 回复类型：ANSWER（回答）/ CLARIFY（追问），人工/业主消息为 null';
COMMENT ON COLUMN message.follow_up_questions IS '追问问题列表（仅 kind=CLARIFY 有业务意义），JSONB 数组';
COMMENT ON COLUMN message.sources IS '来源引用（知识条目或业务查询结果），JSONB 数组 [{reference, title, snippet}]';

-- 3. RLS 不受影响（字段级，不改变表级 Policy）
