-- =====================================================================
-- V1: 数据库角色与授权基线（ADR-009 §6、System Design §7.4）
-- 说明：PostgreSQL 角色为实例级，在 property_app 创建后 agent_runtime 库亦可引用。
-- 密码为本地开发占位，生产部署必须通过安全渠道替换为强密码。
-- =====================================================================

-- 1. 创建三个运行角色（幂等：PG 18 的 CREATE ROLE 无 IF NOT EXISTS，用 DO 块）
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'migration_role') THEN
        CREATE ROLE migration_role LOGIN CREATEDB CREATEROLE BYPASSRLS PASSWORD 'mig_placeholder_2026';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'application_role') THEN
        CREATE ROLE application_role LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD 'app_placeholder_2026';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'agent_role') THEN
        CREATE ROLE agent_role LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD 'agent_placeholder_2026';
    END IF;
END
$$;

-- 2. 库级连接权限：默认收回 PUBLIC，按角色显式授予
REVOKE CONNECT ON DATABASE property_app FROM PUBLIC;
GRANT CONNECT ON DATABASE property_app TO migration_role;
GRANT CONNECT ON DATABASE property_app TO application_role;
-- agent_role 未授予 CONNECT，无法连接业务库（ADR-009 §6）

-- 3. Schema 权限（PG 18 默认 public 无 CREATE，显式收紧）
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO application_role;
GRANT USAGE, CREATE ON SCHEMA public TO migration_role;

-- 4. application_role 业务表 DML 权限（migration_role 为表 Owner，通过默认权限持续授予）
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO application_role;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO application_role;

-- 5. application_role 对已有表立即生效（幂等：仅当表存在时）
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO application_role;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO application_role;
