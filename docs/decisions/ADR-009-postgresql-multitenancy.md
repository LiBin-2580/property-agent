---
title: 采用 PostgreSQL 18 与共享 Schema RLS 租户隔离
decision_id: ADR-009
status: Active
date: 2026-08-06
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/decisions/ADR-001-multitenant-foundation.md
  - docs/decisions/ADR-005-no-redis-v1.md
  - docs/decisions/ADR-011-mybatis-plus-data-access.md
---

# ADR-009 采用 PostgreSQL 18 与共享 Schema RLS 租户隔离

## 问题

V1 需要确定 PostgreSQL/MySQL、业务与 Agent Checkpoint 的物理边界，以及多租户数据如何同时由应用和数据库保护。该选择必须满足跨 Tenant 零泄露、事务与约束、Spring Session、Outbox/Worker 任务、LangGraph 崩溃恢复和两人团队可运维性。

## 最终决定

1. V1 使用 PostgreSQL 18.x，精确补丁版本在初始化时锁定并由 CI、备份和恢复测试验证；不采用 MySQL。
2. V1 使用一个 PostgreSQL 实例，创建两个逻辑数据库：`property_app` 保存 Java 业务事实，`agent_runtime` 只保存 LangGraph Checkpoint。二者使用独立连接池和运行权限。
3. `property_app` 采用共享数据库、共享 Schema；除 Tenant 自身外，所有适用业务表显式包含 `tenant_id` 和 `community_id`。
4. 租户隔离采用四层防线：可信身份建立上下文、应用查询显式带 Tenant/Community、PostgreSQL `ENABLE/FORCE ROW LEVEL SECURITY`、跨 Tenant 自动化负向测试。
5. 每个业务事务使用参数化 `set_config(..., true)` 设置事务局部 `app.tenant_id` 和 `app.community_id`。禁止使用跨事务 Session 变量，连接归还连接池前不得遗留租户上下文。
6. `application_role` 不是表 Owner、没有 `BYPASSRLS`，只拥有所需 DML 权限；`migration_role` 负责 Flyway、表、约束、索引、角色和 RLS；`agent_role` 只能访问 `agent_runtime` 的 Checkpoint 表，不能连接或读取业务库。
7. Spring Session、Outbox、后台任务、幂等记录、审计和 Agent Run 业务索引保存在 `property_app`；LangGraph Graph State 保存在 `agent_runtime`，不能替代或复制业务事实。
8. 所有适用唯一约束、外键和索引包含 Tenant/Community 维度，防止跨 Tenant 引用并保证常用租户条件命中索引。
9. 两个逻辑数据库统一备份和恢复演练，但恢复顺序以 `property_app` 为业务权威；Checkpoint 无法恢复时只能降级为人工任务，不能倒灌业务状态。

## 选择理由

- PostgreSQL 原生 RLS 能按行限制查询与写入，启用后无匹配 Policy 时默认拒绝，并可通过 `FORCE ROW LEVEL SECURITY` 避免普通 Owner 绕过。
- PostgreSQL 支持 `FOR UPDATE ... SKIP LOCKED`，可以承载 Outbox 和多 Worker 竞争领取任务。
- LangGraph 官方提供 PostgreSQL 持久化 Checkpointer，避免为 MySQL 自研 Checkpoint 或额外再部署一套 PostgreSQL。
- 一个实例、两个逻辑数据库兼顾比赛期运维成本和 Java/Python 最小权限隔离。
- MySQL 能满足普通 CRUD、事务和 `SKIP LOCKED`，但缺少 PostgreSQL 等价的原生 RLS Policy，并会增加 LangGraph Checkpoint 适配成本。

## 代价与后果

- 团队必须掌握 PostgreSQL RLS、角色、事务局部配置和执行计划，不能把它当成“换了方言的 MySQL”。
- RLS 不是应用授权替代品；复杂 Policy 可能带来性能和竞态风险，因此 Policy 应尽量只依赖当前行和事务上下文。
- MyBatis-Plus Mapper、显式 SQL、Worker、Agent Tool API 和批量导入都必须执行真实 PostgreSQL 租户隔离测试。
- 同一实例仍是单点故障；V1 用备份恢复满足目标，不宣称高可用。
- 商务客户要求独立数据库、独立密钥或地域隔离时，需要新 ADR 评审 database-per-tenant 演进方案。

## 验证条件

1. `migration_role` 从空实例创建两个数据库的结构与权限，`application_role`、`agent_role` 无越权 DDL 或跨库权限。
2. 对内部账号、业主、维修、Worker、批量导入和 Agent Tool API 执行跨 Tenant 读写负向测试，全部拒绝且记录安全审计。
3. 连接池复用、事务回滚和异常退出后不发生 Tenant 上下文串线。
4. Outbox 与任务表在多 Worker 下使用 `SKIP LOCKED` 无重复副作用，并通过崩溃重领测试。
5. LangGraph PostgreSQL Checkpointer 完成中断恢复、进程重启和 Checkpoint 保留/清理测试。
6. 同时备份并恢复 `property_app` 与 `agent_runtime`，验证业务事实不会由陈旧 Checkpoint 覆盖。

## 修订记录

- 2026-08-12：精确版本已锁定（P002-M1-1）：PostgreSQL 18.4，`property_app` 与 `agent_runtime` 双库由 `infra/compose` 编排，`FORCE RLS` 基线 V1~V3 迁移与角色（application/migration/agent）已落地（TEST-MIG-001/004 通过）。
