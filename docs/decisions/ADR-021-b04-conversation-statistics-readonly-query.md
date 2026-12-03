---
title: B04 07.b 会话统计专用只读组合查询边界
status: Active
version: 1.0.0
owner: 项目负责人
reviewers:
  - 项目负责人
last_updated: 2026-10-07
last_reviewed: 2026-10-07
source_of_truth_for:
  - P016-B04 07.b 会话列表 PAUSED/keyword 过滤与统计的只读跨模块查询边界
related_documents:
  - docs/05-system-design.md
  - docs/coding-conventions.md
  - docs/traceability-matrix.md
  - docs/plans/completed/P016-B04-07b-conversation-statistics.md
  - tasks/P016-B04-07b-conversation-statistics.md
---

# ADR-021：B04 07.b 会话统计专用只读组合查询边界

## 状态

Active。项目负责人于 2026-10-07 批准本 ADR 推荐方案。该决定只批准架构边界，不代表 07.b Coding Ready 或 Phase 2 编码授权。

## 问题

07.b 的完整统计和列表筛选必须在数据库侧按一致谓词组合 Conversation/Message、AgentControl PAUSED、Owner 联系人和 Property Unit 名称等事实。现有公开查询服务提供逐 scope 查询或完整 ID 列表，无法把全量筛选谓词下推至同一统计查询；使用无界 Java ID 物化、逐会话 N+1 或先分页再过滤均不满足要求。System Design §5.2 与编码约定 §2.2 当前禁止模块间直接访问内部持久化实现，因此须明确该特定查询的所有权和边界。

## 背景与约束

- `customerservice` 拥有会话统计与列表过滤的查询编排；`conversation`/`message` 之外的事实表仍归各自业务模块所有。
- 所有读必须保留可信 Tenant/Community 条件与 PostgreSQL FORCE RLS 隔离。
- 统计、列表过滤及 `agentPaused` 计算须保持同一只读 `REPEATABLE_READ` 事务、DataSource 和数据库快照；不得通过 `REQUIRES_NEW`、第二连接或远程调用拆开。
- 07.b 的产品/API 语义、测试负载和其他 Coding Readiness 门槛不由本 ADR 改变。

## 可选方案

### 方案 A：批准 07.b 专用只读组合 Mapper（已选）

- 优点：可在数据库内用集合谓词完成全量 pause/keyword 过滤与聚合，避免无界 ID 传输和 N+1，并保留同快照查询。
- 缺点：为既有模块边界增加一个明确、局部的例外；对被引用的跨模块持久事实形成只读 Schema 依赖。
- 风险：若例外未严格限定，可能被复制到其他模块或扩成跨模块写入。

### 方案 B：仅通过模块公开 Application Service 查询

- 优点：完全保持既有模块封装。
- 缺点：现有逐项/ID 列表服务不能表达并下推 07.b 所需的全量集合谓词；新增的服务协议或编排方案尚无实现前证据。
- 风险：可能退化为无界 Java 物化、N+1 或列表分页与统计口径不一致。

### 方案 C：新增模块发布的数据库 View/Function 或读模型

- 优点：可以把持久化读取边界显式化并由事实归属模块维护。
- 缺点：需要进一步设计发布契约、所有权和数据库迁移，超出当前已批准的最小只读例外。
- 风险：在未 Review 的情况下新增 View/Function、索引或 Migration 会把未验证的设计固化。

## 最终决定

批准方案 A，仅用于 P016-B04 07.b 的会话列表 PAUSED/keyword 过滤、`agentPaused` 事实计算及统计聚合：

1. 查询归 `customerservice` 模块所有，并放在专用、参数化、只读 Mapper 中；仅组合读取 `conversation`、`message`、`agent_control`、Owner 联系人/账号和 Property Unit 所需的最小事实。事实表及其写路径仍归原模块所有。
2. 使用 `EXISTS` 等集合谓词在数据库内过滤/聚合；不通过跨模块 Repository、Mapper API、领域对象或 DTO 访问其他模块，不向 Java 物化无界 ID/实体集合，不使用 N+1，也不先分页再过滤。
3. 每条 SQL 显式绑定可信 Tenant/Community，并依赖现有 FORCE RLS 作第二层裁剪；SQL 必须参数化，不得拼接用户 keyword 或动态 SQL 片段。
4. 统计、列表筛选及暂停标记按 Child Spec 约定共享同一只读 `REPEATABLE_READ` 事务、DataSource 和数据库快照。事务隔离、RLS 上下文注入、唯一 `asOf` 锚定及查询计划仍须在 Coding Readiness 前提供证据并 Review。
5. 本决定不授权任何跨模块写入，不授权对其它 Candidate 使用同类例外，也不预批准 Migration、索引、View/Function、数据库角色/权限变更或生产依赖。若实现证据要求上述变更，先登记设计并取得独立 Review 与负责人决策。

## 选择理由

该方案是在不增加现有 API 语义、不搬运全量 ID、不破坏快照一致性的前提下，能直接表达 07.b 全量集合查询的最窄范围。由 `customerservice` 拥有查询结果和查询代码；源模块继续拥有数据与写入。例外受到 Candidate、读操作、专用 Mapper、事实范围、RLS 和事务约束共同限制。

## 代价与后果

- System Design §5.2 与 `coding-conventions.md` §2.2 需明确记录该限定例外。
- `customerservice` 的查询会依赖指定来源表的只读字段。来源 Schema、RLS Policy 或索引调整如果影响查询，须联合 Review 07.b 并保持该 ADR 的隔离边界。
- 本 ADR 不使 07.b 达到 Coding Ready。精确 pause/keyword SQL、测试负载上的 EXPLAIN、事务/RLS/`asOf` 证据、B04 正式 Review、Phase 1 负责人验收及完整 Coding Readiness 仍须完成；之后仍需 Phase 2 单独编码授权。

## 影响范围

- `docs/05-system-design.md` §5.2：批准 P016-B04 07.b 窄范围只读组合查询例外。
- `docs/coding-conventions.md` §2.2：编码依赖规则引用本 ADR。
- 07.b Child Spec、ExecPlan、Traceability、Roadmap、CURRENT 与索引更新其当前状态和剩余门槛。
- 不修改 PRD、Product Design、Domain Model、OpenAPI、业务代码、Migration、测试或 `CHANGELOG.md`。

## 验证与复审条件

- Coding Readiness Review 检查 SQL 仅包含本 ADR 允许的只读事实和谓词，显式 Tenant/Community 条件、FORCE RLS、同一快照及无无界物化/N+1。
- 在负责人确认的 TEST-PERF-001 合成基准上提交精确查询形状与 EXPLAIN；不以 planner cost 单值替代隔离和查询计划审查。
- 若要扩展 Candidate、操作类型、数据源、写权限或新增 Schema/索引/View/Function，须重新决策；不得以本 ADR 推定批准。
