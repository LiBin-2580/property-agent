-- =====================================================================
-- V5: 种子管理员账号（引导账号，P003-M2-1 决策 6）
-- 背景：createInternalAccount 需要已认证的 ROLE-001（经理），没有任何账号时
-- 系统无法引导（鸡生蛋死锁）。本迁移以 migration_role（BYPASSRLS）插入
-- 种子管理员，任何环境初始化后即可登录并在账号管理页创建其余账号。
-- 固定 ID 保证多环境一致；密码 Admin@2026 为本地/演示占位（Argon2id 哈希，
-- NFR-SEC-003），部署环境必须通过 resetInternalPassword 立即改密。
-- =====================================================================

INSERT INTO internal_account (
    id, tenant_id, community_id, username, display_name,
    password_hash, status, version
) VALUES (
    'aaaaaaaa-0000-0000-0000-000000000001',
    '11111111-1111-1111-1111-111111111111',
    '22222222-2222-2222-2222-222222222222',
    'seed-admin',
    '种子管理员',
    '$argon2id$v=19$m=16384,t=2,p=1$bJcISN9aQdmAUggc9/Bd1w$uDK1l9C+b6S0YUpL4eCJiEQKLyl2pk2T0rp3rs4ATRE',
    'ACTIVE',
    0
);

INSERT INTO role_assignment (id, account_id, tenant_id, role)
VALUES (
    'aaaaaaaa-0000-0000-0000-000000000002',
    'aaaaaaaa-0000-0000-0000-000000000001',
    '11111111-1111-1111-1111-111111111111',
    'ROLE-001'
);