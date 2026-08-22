-- =====================================================================
-- V12_1: agent_run 基础设施表移除 RLS（Dispatcher 跨租户领取需求）
-- M4-1a 按 FORCE RLS 建表（V12）→ M4-1b Dispatcher 需跨租户领取
-- QUEUED/RUNNING 行，application_role 无 BYPASSRLS 不可绕过 →
-- 参照 workflow_task 基设施表先例（P003-M2-3 发现 4）移除 RLS →
-- System Design §7.3 边界由列必填 + 应用层显式 tenant 过滤保证
-- （coding-conventions §2.6 双保险）；
-- V12 已共享（origin/feat/m4-agent-runtime），按只前进纪律不修改，
-- 以 V12_1 增量修正（Flyway checksum 约束：改已执行文件会导致
-- 所有已应用环境启动失败 Migration checksum mismatch）
-- =====================================================================

-- 移除 RLS（与 workflow_task 同待遇）
ALTER TABLE agent_run NO FORCE ROW LEVEL SECURITY;
ALTER TABLE agent_run DISABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS agent_run_rls ON agent_run;
