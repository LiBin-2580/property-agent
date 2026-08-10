-- P002-M1-1：PostgreSQL 双逻辑库初始化
-- 由 postgres 镜像 /docker-entrypoint-initdb.d 在首次初始化时执行（仅执行一次）。
-- 数据库角色（application_role / migration_role / agent_role）与 RLS 属 M1-2 Flyway 基线，不在本脚本创建。

CREATE DATABASE property_app;
CREATE DATABASE agent_runtime;
