-- P002-M1-1：PostgreSQL 双逻辑库初始化
-- 由 postgres 镜像 /docker-entrypoint-initdb.d 在首次初始化时执行（仅执行一次）。
-- migration_role 是 property_app / agent_runtime 的库 Owner（ADR-009 §6：负责 Flyway、
-- 表、约束、索引、角色和 RLS 变更），因此在初始化时创建并授权；
-- 三角色与 RLS Policy 的幂等重建由 M1-2 Flyway 基线（V1__create_roles_and_grants.sql）负责。

-- 1. 创建运行角色（幂等；V1 migration 也会幂等重建，这里先行创建以便设置库 Owner）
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

CREATE DATABASE property_app;
CREATE DATABASE agent_runtime;

-- 2. 库 Owner 交给 migration_role（需在角色创建后执行）
ALTER DATABASE property_app OWNER TO migration_role;
ALTER DATABASE agent_runtime OWNER TO migration_role;

-- 3. 首次启动即收紧库级连接；Checkpoint 表及 DML 授权由 Runtime 启动期
-- migration_role setup 完成，agent_role 始终不获得 Schema CREATE。
REVOKE CONNECT ON DATABASE property_app FROM PUBLIC;
GRANT CONNECT ON DATABASE property_app TO migration_role, application_role;
REVOKE CONNECT ON DATABASE agent_runtime FROM PUBLIC;
GRANT CONNECT ON DATABASE agent_runtime TO migration_role, agent_role;
