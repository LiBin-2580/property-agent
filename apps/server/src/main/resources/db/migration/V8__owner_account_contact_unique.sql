-- =====================================================================
-- V8: owner_account 联系人唯一（决策 8 彻底强制）
-- Domain Model INV-015：一个业主联系人最多一个业主账号（含停用账号）；
-- PRD FR-ADM-006（v1.0.2）；契约 createOwnerAccount 409 CONTACT_ACCOUNT_EXISTS（v1.0.2）。
-- 兜底 M2-5a 应用层校验（方案 B）的并发窗口：数据库唯一索引拒绝
-- 同一 (tenant_id, contact_id) 的重复账号，含停用账号（全状态）。
-- =====================================================================

CREATE UNIQUE INDEX uq_owner_account_contact_tenant
    ON owner_account (tenant_id, contact_id);

-- 若本 Migration 因存量重复数据失败，人工排查：
--   SELECT tenant_id, contact_id, COUNT(*) FROM owner_account
--     GROUP BY tenant_id, contact_id HAVING COUNT(*) > 1;
-- 由项目负责人决定保留哪个账号、停用哪个后清理重试（INV-015 联系人与账号 1:1，
-- 停用代替删除语义下不得直接 DELETE）。
