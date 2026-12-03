---
title: M8 Agent 治理、审计与运营看板落地计划
plan_id: P009
status: Active
version: 1.3.14
owner: 纵向业务负责人
reviewers:
  - 项目负责人
created_at: 2026-08-31
last_updated: 2026-09-14
scope:
  - AgentControl 全范围暂停与恢复
  - 失败任务接管、重试与降级展示
  - WorkItem 个人待办与统一任务查询
  - AuditEvent 只追加审计及权限查询
  - 管理工作台运营摘要
  - PAGE-AGT-002、PAGE-AUDIT-001、PAGE-HOME-001、PAGE-OWN-001 状态完善
  - TEST-E2E-001 黄金场景与 TEST-UAT-001 人工脚本
  - Migration V23～V24
out_of_scope:
  - 新增第四个业务 Agent 或修改 L1/L2/L3 风险等级
  - M7 催缴业务本体和 PAGE-COL-001/PAGE-OWN-003 主体实现
  - 性能压测、容量数据集与恢复演练（M9）
  - 通用 BI、规则引擎、消息队列或操作系统级推送
governing_document: docs/09-delivery-plan.md（M8 里程碑）
---

# M8 Agent 治理、审计与运营看板落地计划

本 ExecPlan 是持续维护的活文档。执行过程中必须维护进度、发现与意外、决策日志、结果与复盘和修订记录。

## 1. 目标与最终结果

本计划落实 Delivery Plan 的 M8，覆盖 `US-008`、`US-009`、`US-010`。完成后应得到以下可观察结果：

1. 有权限人员可以按业务范围暂停和恢复客服、维修、财务追缴 Agent，以及指定业主、对话和催缴范围；暂停期间相关 Agent 写工具均被拒绝，恢复记录原因、操作者与时间。
2. Agent/Worker 最终失败不会静默丢弃。人工可以查看上下文、接管失败任务，或在目标状态仍有效时提交一次幂等重试；重复操作不产生重复副作用。
3. 内部用户可查看分配给自己的对话、工单、验收、催缴、审批和失败任务待办，并跳转到真实业务对象。
4. 审计记录以只追加方式保存，可按时间、对象、人员/Agent、风险等级和结果查询，并从业务对象追溯 Agent 决策、工具调用、审批和人工操作。
5. 管理工作台展示经过明确口径定义的待办、超时工单、欠费、待审批、服务争议和 Agent 暂停摘要，不展示未经验证的商业收益。
6. `US-010` 黄金场景可以在管理端、维修端和业主端完整观察，关联对象可互相跳转，自动与人工动作共享 correlationId。

## 2. 当前工作区状态

2026-09-12 最新状态：Runtime 专项修复已独立复审 Approved。M5/M6/M7 跨模块联动第四轮代码复审 Approved（0 Blocking/P1）；唯一 CURRENT 文档 P2 已修正并经独立文档复核 Approved（0 Blocking/P1/P2）。代码 `1dad1c3`，Java 705/705。人工 UAT、录屏和签字仍 Pending。

- 分支：`feat/m8-agent-governance-operations`。
- Worktree：`.worktrees/m8`。
- M7 已完成并合入 main（PR #33），P008 已归档 `docs/plans/completed/`。
- M8 已同步 `origin/main@6fb527f`（merge commit `82fb3e5`）。
- V23 AuditEvent Migration 已实现：`audit_event` 表、FORCE RLS、`application_role` 最小权限（SELECT/INSERT，REVOKE UPDATE/DELETE）、append-only trigger、不可变约束。
- M8-1 已实现并验证：AuditEvent 原子插入（ON CONFLICT DO NOTHING）、规范化哈希（canonical Jackson JSON + SHA-256）、ToolPipeline 审计闭环（SUCCESS/REJECTED/FAILURE，每调用最多一条）、HTTP 边界验证与 Idempotency-Key 进入 Pipeline、可信 businessDomain（`trustedBusinessDomain` 映射 agentType→domain）、TenantContext 作用域隔离、FailedTaskService/WorkItemService 显式 businessDomain。
- 当前验证基线：Java 693/693、Python 113/113、前端 95/95；M8-7 核心 86/86、完整专项 249/249。
- 当前前端：PAGE-AGT-002、PAGE-HOME-001、PAGE-AUDIT-001 与 PAGE-OWN-001 均已实现并通过自动验证；剩余为人工浏览器 UAT。
- M8-2 已完成并通过独立 Review（commit 6065652）。API Contract v1.1.2（M8-3a 契约冻结）。
- M8-3a 已完成：失败任务契约与编码就绪，文档/OpenAPI/Client 更新，不写 Migration/Controller/Service。
- M8-3b 已完成：V24_2 Migration 与 FailedTask 实体增强（V24_2 迁移、实体字段扩展、Repository 5 方法、ON CONFLICT 注册、MigrationTest 与专项测试覆盖、Java 编译通过）。
- M8-3c 已完成：两类失败来源公开端口（SPI 接口、AgentRun/WorkflowTask 适配器、失败登记接线、Modulith 验证通过）。
- M8-3d 已完成：列表查询与角色域授权（FailedTaskQueryService、FailedTaskController、SecurityConfig）。
- M8-3e 已完成：人工接管（FailedTaskTakeoverService、FailedTaskConflictException、审计、Controller POST /{taskId}/takeover）。
- M8-3f 已完成：安全重试与结果回写（FailedTaskRetryService、FailedTaskRetryResultServiceImpl、审计、Controller POST /{taskId}/retry 202）。
- M8-3g 已完成：测试覆盖（FailedTaskControllerIntegrationTest 14 tests、FailedTaskLifecycleIntegrationTest 22 tests）。
- M8-4a 已完成：契约与数据准备（V24_3 work_item business_domain、Dashboard nullable+unavailableMetrics、TaskResponse 扩展、TaskQueryPort SPI、OpenAPI 有效）。
- M8-4b 已完成并通过独立 Review：个人待办列表支持 ROLE-004 本人范围与多角色并集，list/count 同口径；WorkItemControllerIntegrationTest 13/13。
- M8-4c 已完成并通过独立 Review：三类 TaskQueryPort、状态/version 规范化、ROLE-004/005 对象级授权、多角色并集及跨 Tenant/Community 404。
- M8-4d 已完成并通过独立 Review：六项 Dashboard Contributor、角色域裁剪、金额 Decimal 字符串、事务入口 RLS GUC 和六项显式失败降级；DashboardAndTaskIntegrationTest 25/25、DashboardRlsFailureTest 1/1。
- M8-5a 已完成并通过独立 Review：审计查询后端（SQL 域谓词、稳定分页、GET /audit-events + GET /audit-events/{eventId}）。
- M8-5b 已完成并通过独立 Review：ROLE-004 actor/subject 对象级授权、SECURITY 特殊规则、多角色并集、JSON context 与 UUID 边界；AuditEventQueryIntegrationTest 26/26。
- M8-6a 已完成并通过独立 Review：PAGE-AGT-002 角色/scope 按钮、冲突刷新、失败任务详情。
- M8-6b 已完成并通过独立 Review：PAGE-AUDIT-001 筛选、分页、详情错误与类型化对象跳转。
- M8-6c 已完成并通过独立 Review：PAGE-HOME-001 + PAGE-OWN-001；Owner 摘要 API、V24.4 未读标记及并发保护已验证。
- M8-7 已完成并通过独立 Review：三入口安全矩阵、FailedTask 可靠性、状态机和 Mock Gateway 十步黄金场景；代码 `f5f94b2`。
- M8-8 文档已完成既有独立 Review：总 evidence 已同步，TEST-UAT-001 已补齐页面、十步黄金场景、真实 MiMo/降级和证据记录；P010-01/03 follow-up 最终复审 Approved，当前代码连续两轮客服 UAT 已通过。
- P010 八项问题首轮由 `e71b628` 收口；独立 Review 发现的最小权限、注销失败、列表 N+1 和文档一致性问题已由 `881f9dd` 及后续文档提交修复，代码与文档 follow-up 复审均 Approved。完整 Java 693/693、Python 113/113、Web 95/95。
- M5/M6/M7 跨模块联动修复代码 `1dad1c3` 已通过第四轮独立复审：`COLLECTION_RESUME` 决策统一“审批行 → Unit/争议”锁序，其他审批保持“目标对象 → 审批”；新 RUNNING 仅在 PENDING/version/expiry 通过后创建；两组强制交错无 deadlock/500。Java 705/705。CURRENT 文档一致性 P2 修正后独立复核 Approved。
- M8-4～M8-7 独立 Review 已通过；桌面页面、Chrome/Edge、缴费承诺登记、真实降级和移动端均已验收；P010-09/10 修复复测通过。到期跟进、录屏和签字仍待验收。P009 保持 Active，不进入 M9。
- M8-3 最终生产链路复审已通过：幂等重放/冲突先校验业务域；Worker 仅在最终 FAILED 登记/回写；AgentRun attempts 与 CANCELLED 回写正确；租约过期迟到成功受条件更新保护。代码 `149127e`，三轮独立复审最终 Approved，Java 680/680。

## 3. 工作范围

### 3.1 包含

- `agentbridge`：AgentControl 管理命令、对象归属校验、暂停门禁、列表和安全审计。
- `operations`：AuditEvent、FailedTask、WorkItem 查询、Dashboard projection/query、统一 Task 查询协调。
- `workflow`、`agentbridge`、`importjob`：通过公开 API 为重试和统一任务详情提供类型安全端口，不允许 operations 直查其他模块表。
- `identity`、`customerservice`、`workorder`、`billing`、`collection`、`approval`：发布最小、脱敏、版本化 OperationsEvent 或实现只读贡献端口。
- `apps/web`：PAGE-AGT-002、PAGE-AUDIT-001、PAGE-HOME-001 和 PAGE-OWN-001 的 M8 状态完善。
- `docs/06-api-contract.yaml`、生成 Client、测试、Evidence、CURRENT/CHANGELOG 和人工验收脚本。

### 3.2 明确不包含

- 不改变 M5/M7 已确认的工单、审批、催缴状态机。
- 不新增财务或维修写工具。
- 不引入 Kafka/RabbitMQ/Redis、通用事件总线或外部 BI。
- 不在 M8 实施性能优化；M8 只建立可测查询，性能基准属于 M9。

## 4. 明确不包含内容

若实现过程中发现需要修改 Active PRD、风险等级、财务审批角色或黄金场景业务顺序，必须停止编码，先按文档传播规则提出变更，不得在 P009 内自行决定。

## 5. 关键约束和权威事实来源

- PRD：`US-008~010`、`FR-AGT-005~010`、`FR-OPS-001~006`、`AC-003/023/024/027`。
- Product Design：`PAGE-AGT-002`、`PAGE-AUDIT-001`、`PAGE-HOME-001`、`PAGE-OWN-001`、`FLOW-007/008`。
- Domain Model：`ENTITY-AGT-002`、`ENTITY-OPS-001/002`、`INV-001/007/009/011`、审计字段要求。
- System Design：operations 只通过已提交事件/公开端口构建投影，不反向控制业务状态机；禁止跨模块 Repository 和表直查。
- API Contract：`agent-controls`、`failed-tasks`、`work-items`、`dashboard`、`audit`、`tasks`。
- Quality Spec：`TEST-AGT-001`、`TEST-REL-001~003`、`TEST-SEC-006~008`、`TEST-SM-009`、`TEST-E2E-001`、`TEST-UAT-001`。
- Migration：P009 已确认占用 V23～V24。

### 5.1 不变量

1. 人工、Worker、Agent Tool 使用相同状态机、权限、幂等和审计门禁。
2. 暂停/接管不删除业务任务、AgentRun、WorkItem 或 AuditEvent。
3. AuditEvent 只追加，普通业务角色没有更新和删除入口。
4. operations 不直接更新工单、账单、审批、催缴或 AgentRun 状态；重试必须调用来源模块公开命令。
5. 所有对象 ID 先绑定 Tenant/Community，再校验角色和业务范围；跨 Tenant 不存在与无权限统一 404。
6. 看板和审计只保存最小脱敏信息，不复制付款凭据、附件内容、消息全文、模型原始 Prompt 或密钥。

## 6. 受影响文件与模块关系

```text
identity/customerservice/workorder/billing/collection/approval/agentbridge/workflow
        │  OperationsEvent / DashboardMetricContributor / TaskQueryPort
        ▼
operations.api
        ▼
operations.application → operations.repository → audit_event / projection tables
        ▼
operations.controller → generated api-client → admin/owner pages
```

- 业务模块可依赖 `operations.api` 发布脱敏事件或实现贡献端口。
- `operations` 不引用业务模块 application/repository/dto，不通过 SQL JOIN 其他模块业务表。
- AgentControl 表由 `agentbridge` 所有；operations 仅消费其公开摘要或事件。
- workflow_task、agent_run、import_batch 的重试与详情由各自模块公开端口提供，M8 不复制状态机。

## 7. 里程碑与实施顺序

### M8-0：编码就绪与契约激活

- 关闭 §8 的 Blocking，确认 API、权限、状态机、审计目录和看板口径。
- API Contract 升级到下一版本并重新生成 Client。
- P009 从 Draft → Review → Active；未 Active 前禁止执行 M8-1 以后核心实现。
- 记录 M7 最终合并基线和 P009 Migration 区间。

验证：OpenAPI、Client drift、文档交叉引用、编码就绪清单全部通过。

### M8-1：V23 AuditEvent 与 Operations 基础

- 新建 `audit_event`：Tenant/Community、actorType/id/name、action、riskLevel、objectType/id、from/to、result、reason、correlationId、context JSONB、occurredAt。
- FORCE RLS、复合 Tenant 约束、不可变权限、查询索引；禁止 UPDATE/DELETE 的应用入口。
- 定义版本化、脱敏的 `OperationsEvent`，接入登录安全、导入、关键业务状态、Agent 决策/工具、审批、暂停/恢复、失败接管/重试。
- 审计写入失败策略必须明确：安全与财务关键操作采用同事务 BEFORE_COMMIT；仅展示投影可 AFTER_COMMIT 重试。

验证：MigrationTest、AuditIntegrationTest、append-only 负向、RLS/Tenant B、安全字段脱敏。

### M8-2：AgentControl 全范围管理

- 实现列表、暂停、恢复；按 scopeType 校验目标真实存在且属于当前 Tenant。
- AGENT 使用 `AgentScopeConstants`；OWNER/CONVERSATION/COLLECTION 使用来源模块公开查询端口。
- ROLE-001/002/003 多角色权限取并集；暂停与恢复均记录原因和 AuditEvent。
- 幂等、版本冲突、连续请求上下文隔离、暂停期间 Tool 写拒绝。

验证：AgentControlIntegrationTest、并发暂停/恢复、三类 Agent 和三类对象范围、跨 Tenant 404。

### M8-3：失败任务、人工接管与安全重试

M8-3 拆分为 M8-3a～M8-3g 七个阶段，严格按顺序执行。

#### M8-3a：失败任务契约与编码就绪

- 文档-only 阶段：拆分 M8-3 为 M8-3a～M8-3g，记录范围、验证和停止门禁。
- 清理 P009 §2 旧状态，记录 M8-2 已完成、Java 492/492、API v1.1.2、M8-3a 进行中。
- 冻结 Migration 为 V24_2__failed_task_lifecycle.sql（不修改历史 Migration，不占用 V25）。
- 校准 FailedTaskResponse、FailedTaskStatus、FailedTaskSourceType、FailedTaskRetryResponse。
- 新增 FailedTaskConflictProblem：三类 409（VERSION_CONFLICT / STATE_CONFLICT / IDEMPOTENCY_CONFLICT）均返回 current FailedTaskResponse，前端可用 current 直接刷新，不需要猜错误子类型。
- 冻结来源 SPI：
  - `operations.api.FailedTaskSourceHandler`（由 agentbridge 和 workflow 分别实现）：`sourceType()`、`findSource(...)`、`submitRetry(...)`
  - `operations.api.FailedTaskRetryResultService`（结果回写端口）：`recovered(failedTaskId, retryTaskId, ...)`、`failed(failedTaskId, retryTaskId, errorCode, errorMessage, ...)`
  - 约束：operations 只依赖自己的 API/SPI，不引用 agentbridge/workflow 的 application/repository/domain/DTO；businessDomain 由来源实现计算；回写必须校验 failedTaskId + retryTaskId + 状态为 RETRY_SUBMITTED；重复或过期回调不得覆盖当前状态
- 冻结 business key：takeover = failed-task:takeover:{failedTaskId}；retry = failed-task:retry:{failedTaskId}:v{expectedVersion}。
- 明确状态机、角色域、404/403/409、幂等和审计规则。
- OpenAPI 升级到 v1.1.2，重新生成 api-client。
- 更新 Domain/Product Design/Quality/Traceability/P009/CURRENT，仅传播实际变化。

验证：`npm run check:openapi`、`npm run check:client`、`npm run typecheck:web`、`git diff --check` 全部 exit 0。
停止门禁：契约冻结后方可开始 M8-3b；不得在 M8-3a 写任何 Migration、Controller 或 Service。

#### M8-3b：V24_2 Migration 与 FailedTask 实体增强

- 实现 V24_2__failed_task_lifecycle.sql：
  - `task_id` RENAME COLUMN → `source_id`（不长期并存）
  - 新增 `source_type`、`business_domain`、`takeover_by`、`takeover_at`、`takeover_work_item_id`、`retry_task_id`、`version`
  - 旧数据回填：`source_type = 'AGENT_RUN'`、`business_domain = 'AGENT'`、`version = 0`
  - 删除旧唯一约束 `uq_failed_task_task`，改为 `UNIQUE(tenant_id, community_id, source_type, source_id)`
  - CHECK 约束：`source_type IN (AGENT_RUN, WORKFLOW_TASK)`、`status IN (FAILED, TAKEN_OVER, RETRY_SUBMITTED, RECOVERED)`、`business_domain IN` 已确认10个域、`attempts >= 0`、`max_attempts >= 1`、`attempts <= max_attempts`、`version >= 0`
  - 状态字段一致性 CHECK：TAKEN_OVER 必须有 takeover_by/takeover_at/takeover_work_item_id；RETRY_SUBMITTED/RECOVERED 必须有 retry_task_id；FAILED 可保留历史 retry_task_id；takeover_work_item_id 非空时唯一
  - RLS Policy 同时包含 USING 和 WITH CHECK，Tenant 和 Community 均校验
  - 不可删除：application_role 不提供 DELETE、数据库 trigger 阻止 DELETE、测试清理使用 TRUNCATE
  - 索引：`(tenant_id, community_id, status, updated_at DESC, id DESC)` 和 `(tenant_id, community_id, retryable, updated_at DESC, id DESC)`
- MigrationTest：空库升级、从 V24_1 增量升级、数据回填、约束与 RLS。

验证：MigrationTest 全绿、Java clean verify 不退化。
停止门禁：列类型与契约枚举一一对应后方可开始 M8-3c。Flyway forward-only，不验证"可逆"。

#### M8-3c：FailedTask 实体、Repository 与查询服务

- FailedTask 实体增加新列映射（sourceType、sourceId、businessDomain、takeoverBy 等）。
- FailedTaskRepository 增加 findById、findBySource、countByStatus 方法。
- FailedTaskQueryService 实现分页列表（按 retryable/status 过滤）和详情查询。
- 角色域裁剪：ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION。

验证：查询集成测试（分页、过滤、角色域裁剪、跨 Tenant 404）。
停止门禁：查询层测试全绿后方可开始 M8-3d。

#### M8-3d：takeover 命令与 WorkItem 原子创建

- FailedTaskTakeoverCommand：校验状态=FAILED、If-Match 版本、角色域权限。
- 原子创建 FAILED_TASK WorkItem（takeoverWorkItemId），更新 failed_task 状态为 TAKEN_OVER。
- Idempotency-Key 幂等：同 Key 同载荷返回首次结果；同 Key 不同载荷 409。
- 三类 409（VERSION_CONFLICT / STATE_CONFLICT / IDEMPOTENCY_CONFLICT）均返回 FailedTaskConflictProblem（current=最新 FailedTaskResponse），前端可用 current 直接刷新。
- AuditEvent 记录 FAILED_TASK_TAKEN_OVER。

验证：失败→接管、重复请求幂等、版本冲突409、状态冲突409、角色域越权403、跨 Tenant 404。
停止门禁：takeover 测试全绿后方可开始 M8-3e。

#### M8-3e：retry 命令与来源模块调用

- FailedTaskRetryCommand：校验状态=FAILED/TAKEN_OVER、retryable=true、If-Match 版本。
- 调用 `FailedTaskSourceHandler.submitRetry(...)`（由 agentbridge/workflow 实现），不直查来源表。
- 成功：状态→RETRY_SUBMITTED，记录 retryTaskId。
- 来源模块返回失败：409 STATE_CONFLICT（返回 FailedTaskConflictProblem），不修改旧失败记录。
- Idempotency-Key + stable business key（failed-task:retry:{failedTaskId}:v{expectedVersion}）。
- AuditEvent 记录 FAILED_TASK_RETRY_SUBMITTED。

验证：失败→重试、接管→重试、不可重试400、来源状态变化409、重复请求幂等、版本冲突409。
停止门禁：retry 测试全绿后方可开始 M8-3f。

#### M8-3f：RETRY_SUBMITTED→RECOVERED/FAILED 回退与来源回写

- 实现 `FailedTaskRetryResultService`（`operations.api`）接口：`recovered(failedTaskId, retryTaskId, ...)` / `failed(failedTaskId, retryTaskId, errorCode, errorMessage, ...)`。
- 回写必须校验 failedTaskId + retryTaskId + 状态为 RETRY_SUBMITTED；重复或过期回调不得覆盖当前状态。
- `recovered`：状态→RECOVERED。`failed`：状态→FAILED（attempts 增加、更新 lastErrorCode/lastErrorMessage、保留 retryTaskId/correlationId 审计链）。
- 达到 maxAttempts 或业务状态已无效后 retryable=false。
- businessDomain 由来源实现计算。
- AuditEvent 记录 FAILED_TASK_RECOVERED / FAILED_TASK_RETRY_FAILED。

验证：重试成功→RECOVERED、重试失败→FAILED、retryable 变为 false、审计链完整。
停止门禁：回退路径测试全绿后方可开始 M8-3g。

#### M8-3g：Controller 接线、集成测试与文档收口

- FailedTaskController：list（GET /failed-tasks）、takeover（POST /failed-tasks/{taskId}/takeover）、retry（POST /failed-tasks/{taskId}/retry）。
- MockMvc 集成测试：全路径覆盖（成功、400、403、404、409 STATE/VERSION/IDEMPOTENCY、跨 Tenant、角色域）。
- 更新 P009 进度、CURRENT、Evidence。

验证：Java clean verify 不退化、API check 全绿、前端 typecheck 全绿。
停止门禁：M8-3 全量验证通过后方可提交 Review。

### M8-4：个人待办、统一任务详情与运营摘要

- 完成 WorkItem 分页与本人/角色可见性；只返回最小对象摘要和跳转引用。
- `getTask` 通过来源模块 TaskQueryPort 协调 import/workflow/agent run，不以跨表 JOIN 实现。
- Dashboard 使用 projection 或贡献端口，按确认口径统计 pendingWorkItems、overdueWorkOrders、pendingApprovals、activeDisputes、pausedAgents、arrearsSummary。
- 看板查询失败降级为明确不可用，不伪造 0。

验证：角色组合、分页 total、一致快照、无权对象、金额 Decimal、空态与部分贡献失败。

### M8-5：审计查询和业务追溯

- 实现 list/get AuditEvent；过滤时间、对象、actor、Agent、riskLevel、result。
- ROLE-001 可查询 Tenant 全部；其他角色按 M8-0 决策的业务域范围裁剪，多角色并集。
- 业务对象详情通过 correlationId 和 object references 跳转，不返回敏感 payload。

验证：查询组合、分页、排序稳定、字段级授权、跨 Tenant、不存在/无权统一 404、不可修改/删除。

### M8-6：管理端与业主端页面

- PAGE-AGT-002：Agent/Owner/Conversation/Collection 控制、失败任务三态、接管/重试和冲突刷新。
- PAGE-AUDIT-001：筛选、列表、详情抽屉、对象跳转和字段脱敏。
- PAGE-HOME-001：个人待办、运营摘要和授权导航。
- PAGE-OWN-001：消息、报修、账单和 Agent 状态摘要；不得暴露内部审计或失败细节。
- 全部页面覆盖加载、空、错误、403、404、409、处理中、暂停/接管状态。

验证：Vitest 生产逻辑导入测试、typecheck/lint/build、生成 Client 使用检查。

### M8-7：安全矩阵与黄金场景

- 完成 TEST-SEC-006/007/008：人工、后台任务、Agent Tool 三入口越权矩阵。
- 完成 TEST-AGT-001、TEST-REL-001/002/003、TEST-SM-009 回归。
- TEST-E2E-001 以 Mock Gateway 跑通 `US-010` 全 10 步，验证关联 ID、暂停/恢复、审批、维修、承诺和审计。
- 真实 MiMo 黄金场景保留为人工 UAT，不在自动测试中写入密钥。

### M8-8：Evidence、文档和人工验收

- 更新 API Contract、Agent Spec（仅实现状态/Prompt 变化时）、Quality/Traceability（仅事实变化时）、P009、CURRENT、00-index、CHANGELOG。
- 生成 `evidence/P009-M8-evidence.md` 和 TEST-UAT-001 脚本。
- 项目负责人执行或授权真实浏览器黄金场景验收；验收前 P009 不归档。

## 8. 实施就绪门禁

编码就绪：**Ready**（BLK-P009-001~006 全部关闭）。

### Blocking

| 编号 | 问题 | 决策 | 状态 |
|---|---|---|---|
| BLK-P009-001 | AgentControl 只有按 controlId 暂停/恢复，但没有创建/upsert 控制项的契约；新 Owner/Conversation/Collection 无 controlId | pause 改为 `POST /agent-controls/pause`（scopeType+scopeId 幂等 upsert）；resume 改为 `POST /agent-controls/resume`（scopeType+scopeId + If-Match）。AgentControl 冻结为单 scope 单当前行：`UNIQUE(tenant_id, community_id, scope_type, scope_id)` 全量唯一约束，状态 ACTIVE↔PAUSED，历史只由 AuditEvent 保存。V23 改为全量唯一约束。 | Closed：项目负责人 2026-08-31 确认 |
| BLK-P009-002 | AgentControlResponse 有 version，但写端点无 If-Match/Idempotency-Key | pause 使用 Idempotency-Key；resume 使用 If-Match；409 返回最新状态。takeover 也补 Idempotency-Key + If-Match。 | Closed：项目负责人 2026-08-31 确认 |
| BLK-P009-003 | FailedTaskResponse 复用 TaskState，但现有表状态为 FAILED/RECOVERED，无法表达 TAKEN_OVER/RETRY_SUBMITTED | 新建 FailedTaskStatus（FAILED/TAKEN_OVER/RETRY_SUBMITTED/RECOVERED，含 RETRY→FAILED 回退）；FailedTaskResponse 增加 businessDomain/sourceType/sourceId/takeoverWorkItemId/retryTaskId/version/updatedAt；retry 202 返回 FailedTaskRetryResponse。 | Closed：项目负责人 2026-08-31 确认 |
| BLK-P009-004 | “其他角色仅本人业务范围”缺精确对象域规则 | ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION（不含 APPROVAL）；ROLE-004 subjectActorId=本人范围内的 WORK_ORDER；审批事件域按目标对象归属。 | Closed：项目负责人 2026-08-31 确认 |
| BLK-P009-005 | Dashboard 指标是 Tenant 总量还是个人可处理量未冻结 | pendingWorkItems 按本人可处理；其他指标按角色可见业务域的 Tenant 汇总；金额使用 Decimal 字符串；查询失败降级为明确不可用。 | Closed：项目负责人 2026-08-31 确认 |
| BLK-P009-006 | M7 尚未完成页面、证据、人工验收并合入基线 | 项目负责人允许 stacked branch 提前开发；M8 最终 PR 前必须同步包含 M7 的最新 main，并重新执行全量验证。 | Closed for implementation：项目负责人 2026-08-31 确认 |

### Assumption

1. AuditEvent `context` 只存引用与脱敏摘要，单条 JSONB 上限由实现测试确定但不得存消息全文、附件内容、凭据或 Prompt。
2. Dashboard 使用实时轻量投影/贡献端口，不在 V1 引入物化视图刷新任务；若 500 户数据实测不达标，M9 再补索引或投影表。
3. WorkItem 的完成/取消操作继续由真实业务页面完成；M8 不提供绕过业务状态机的通用“完成待办”按钮。

### 达到 Ready 的条件

- [x] 项目负责人确认 BLK-P009-001～005（2026-08-31 确认）。
- [x] M8 stacked 分支同步方式确定（2026-08-31 确认：merge origin/main 后重新验证）。
- [x] API Contract v1.0.9、Domain/Design 受影响事实传播完成，生成 Client 无 drift。
- [x] P009 独立 Review 通过并转 Active。

## 9. 变更传播规则

- 权限或状态变化：PRD/Domain → Product Design → API → Quality/Traceability → P009 → Code。
- API 变化：先改 `docs/06-api-contract.yaml`，再生成 Client，最后实现。
- 表结构只通过 V23/V24 追加 Migration，不修改已经执行的 V13/V18 等历史脚本；当前分支尚未合并前的 M7 V21/V22 由 P008 自行收口。
- 进度只在真实验证后更新 P009/CURRENT；CHANGELOG 只记录达到交付条件的用户可见变化。

## 10. 验证与人工验收

自动门禁：

```text
apps/server/mvnw.cmd clean verify
uv run ruff check .
uv run mypy src
uv run pytest -W error::RuntimeWarning
npm run typecheck:web
npm run lint:web
npm run test:web
npm run build:web
npm run check:openapi
npm run check:client
git diff --check
```

必须补充：ModulithStructureTest、MigrationTest、M8 Integration/Security tests、TEST-E2E-001。最终需连续两次 Java `clean verify` 成功，并记录真实数字和退出码。

人工验收：按 PRD §13 `US-010` 全 10 步，覆盖 Chrome/Edge 冻结版本、三端跳转、403/404/409、暂停/恢复、失败接管和审计追溯。

## 11. 风险、幂等与恢复

- AgentControl 并发：唯一有效 PAUSED + version；重复暂停返回同一有效控制项。
- FailedTask 重试：稳定 retry key；来源状态变化时 409，不修改旧失败记录。
- AuditEvent：只追加；写入失败不得产生“业务成功但关键审计缺失”的不可识别状态。
- Projection：消费者幂等，以 eventId/businessKey 防重；重放不重复计数。
- E2E：固定虚构 Tenant 数据，失败后可整库重建，不依赖测试顺序。

## 12. 进度

- [x] 2026-08-31：创建独立 M8 worktree/branch，完成权威文档和实现基线审计。
- [x] 2026-08-31：创建 P009 Draft，暂定 Migration V23～V24，登记六项 Blocking。
- [x] 2026-08-31：M8-0 — 形成解决方案并提交 Review（API v1.0.9：pause/resume 改 scopeType+scopeId，FailedTaskStatus 四态，角色域规则，看板口径，文档传播），3 轮 Review follow-up 完成（权限模型修正、FailedTask RETRY→FAILED、AuditActorType、businessDomain 角色裁剪）。
- [x] 2026-08-31：项目负责人确认 M8-0 方案并允许 stacked implementation，BLK-P009-001～006 全部关闭，P009 转 Active v1.0.0。
- [x] 2026-09-01：M8-1 初版实现 V23 AuditEvent/Operations 基础并完成首轮 Review；CHECK/最小权限、OperationsEvent 事务幂等、失败审计独立事务及首批业务接线待 follow-up。
- [x] 2026-09-01：按项目负责人要求合入 `origin/main`（20b6417）及最新 stacked M7（9a845df）；解决 `docs/00-index.md`、`docs/CURRENT.md` 冲突。合并后验证通过：Java 347/347、Python 88/88、前端 65/65、OpenAPI/Client/静态检查全绿。
- [x] 2026-09-01：M7 PR #33 已合入 main；M8 执行 `git merge origin/main` 同步（commit 1ea5f5e），冲突仅 `docs/CURRENT.md` 已解决。合并后验证：Java 361/361、Python 88/88、前端 73/73、OpenAPI/Client 全绿。
- [x] 2026-09-01：M8-1 Review follow-up round 1 完成——V23 CHECK/最小权限/context 安全、OperationsEvent 类型安全、AuditEventService 重构（append/appendIsolated + REQUIRES_NEW + RLS GUCs）、OperationsEventListener（BEFORE_COMMIT）、幂等重放（DuplicateKeyException）、首批业务接线（LOGIN_SUCCEEDED/FAILED appendIsolated、TOOL_CALL SUCCESS/REJECTED、APPROVAL_DECISION 四态、FAILED_TASK_REGISTERED、WORK_ITEM_CREATED 幂等）、23 项审计集成测试。Java 361/361 全绿。
- [x] 2026-09-01：M8-1 Review follow-up round 2——event_hash 幂等冲突检测、ApplicationEventPublisher 事务事件发布、ToolPipeline 真实 @Transactional、context 递归安全、业务域映射、Approval L2。Java 361/361。
- [x] 2026-09-02：M8-1 Review follow-up round 3 完成——ON CONFLICT(id) DO NOTHING 幂等（无 SAVEPOINT）、event_hash 全业务字段覆盖（canonical Jackson JSON + SHA-256）、ToolPipeline 统一异常出口（SUCCESS/REJECTED/FAILURE，每次最多一条审计）、HTTP Validation 与 Idempotency-Key 进入 Pipeline（precondition 可选参数）、TenantContext 作用域隔离与恢复、可信 businessDomain（trustedBusinessDomain 映射 agentType→domain）、FailedTaskService 接口显式 businessDomain（无默认重载）、WorkItemService 共享类型显式 domain（L3_CASE/APPROVAL/FAILED_TASK）、application_role 最小权限（SELECT/INSERT allowed, UPDATE/DELETE SQLState 42501）、append-only trigger 兜底（superuser UPDATE/DELETE SQLState P0001）。Java 401/401。
- [x] 2026-09-02：M8-1d 独立全量验证完成——Java clean verify 连续两次 401/401（0 failure, 0 error, 0 skipped）、13 项专项 Java 测试全绿、Python ruff/mypy/pytest 89/89 全绿、前端 typecheck/lint(0 errors, 41 warnings)/test 73/build 全绿、OpenAPI 71 warnings、client drift 0、git diff --check 0。证据见 `evidence/P009-M8-1-evidence.md`。等待项目负责人 Review。
- [x] 2026-09-02：M8-2 Review Blocking 已修复——删除客户端 Tenant/Community Header，改用 TenantContext.current()；权限校验移入 Service 层；真实目标校验（OwnerAccountQueryService/ConversationContextQueryService/CollectionControlQueryService）；DTO 使用 ScopeType 枚举 + @Valid；pause 幂等改用 idempotency_record + AgentControlPauseIdempotencyService（类型安全序列化）；原子 INSERT ON CONFLICT DO NOTHING；V24_1 删除 business_key 列；MockMvc + SecurityMockMvcRequestPostProcessor 真实 HTTP 测试 26 项。Java 427/427。等独立 Review 已 Approved。
- [x] 2026-09-03：M8 链路断点修复（开发分支 `fix/m8-agent-link-breakpoints`，方案 A 已确认；其中断点 1-3 与主线 ab75af9 独立修复同一问题，合并时以"发送方语义 + PAUSED 双级检查"为准汇合）——① MessageSendService 登记条件按发送方语义改为"业主（OWNER）或客服补录（STAFF 且 channel≠OWNER_WEB）"，对齐 AI Agent Spec §6.3（客服补录触发为主线补充项）；② 对话级 PAUSED 双级检查：发布侧 ConversationAutomationGate 端口预拦（主线架构）+ AgentRunRegistrationListener 监听侧拦截（与 processing_state=PROCESSING 置位原子完成，本分支补充）；③ RuntimeClient 默认端口 8000→8081 + application.yml 新增 `app.agent-runtime.url`（`.env.example` 补 AGENT_RUNTIME_URL/JAVA_TOOL_API_BASE_URL/AGENT_RUNTIME_DATABASE_URL）；④ registry.py 四个 M4 工具路径 `/internal/tools/`→`/internal/agent-tools/` 对齐 Java Controller 与契约；⑤-⑧ 冒烟修复 payload 422、checkpoint 连接、main.py 依赖注入与 list_run_metadata 自死锁、reply-message 双层幂等解耦；另补 Agent Runtime IDE 直跑支持（自动加载 .env）。本地三服务真实网关手工冒烟全链路打通。
- [x] 2026-09-03：M8-3a 失败任务契约与编码就绪——拆分 M8-3 为 M8-3a～M8-3g；清理 P009 §2 状态（M8-2 已完成、Java 492/492、API v1.1.2）；冻结 Migration 为 V24_2__failed_task_lifecycle.sql；校准 FailedTaskResponse/Status/SourceType/RetryResponse；新增 FailedTaskConflictProblem（VERSION_CONFLICT 返回 current FailedTaskResponse）；冻结来源 SPI（AGENT_RUN/WORKFLOW_TASK 仅通过公开端口）；冻结 business key（takeover: failed-task:takeover:{failedTaskId}、retry: failed-task:retry:{failedTaskId}:v{expectedVersion}）；明确状态机、角色域、404/403/409、幂等和审计规则；OpenAPI v1.1.2、Client 重新生成。check:openapi/check:client/typecheck:web/git diff --check 全部 exit 0。不写 Migration/Controller/Service。
- [x] 2026-09-03：M8-3a Review follow-up——API v1.1.2 元数据四处统一（x-doc.version/info.version/description/last_updated）；三类 409 统一返回 FailedTaskConflictProblem（current 为必填，前端无需猜子类型）；V24_2 完整冻结（task_id→source_id RENAME、旧数据回填、CHECK 约束、状态一致性、RLS USING+WITH CHECK、不可删除 trigger、索引、Flyway forward-only 验证）；来源 SPI 接口冻结（FailedTaskSourceHandler + FailedTaskRetryResultService，operations 只依赖自己的 API/SPI）；Domain Model v1.0.4/System Design v1.0.3/Product Design v1.0.4/Traceability v1.0.8 文档传播。契约冻结实现完成，Review follow-up 中；M8-3b 未开始。
- [x] 2026-09-03：M8-3b V24_2 Migration 与 FailedTask 实体增强——V24_2__failed_task_lifecycle.sql（task_id→source_id RENAME、source_type/business_domain/takeover_by/takeover_at/takeover_work_item_id/retry_task_id/version 新增列、旧数据回填 AGENT_RUN/AGENT/0、uq_failed_task_source 唯一约束替换 uq_failed_task_task、8 项 CHECK 约束含状态一致性、不可删除 trigger、RLS USING+WITH CHECK、双查询索引）；FailedTask 实体增强（sourceId/sourceType/businessDomain/takeover/retry/version 字段、TAKEN_OVER/RETRY_SUBMITTED 状态常量、SOURCE_TYPE 常量）；调用方更新（FailedTaskRepository/Impl/Service taskId→sourceId）；MigrationTest 覆盖（空库升级 26/26、V24_2 增量升级含回填与约束验证、状态一致性约束测试、列/索引/触发器断言）。Java compile clean（JDK 17）。
- [x] 2026-09-03：M8-3c 两类失败来源公开端口——operations.api SPI（FailedTaskSourceHandler/SourceSnapshot/RetrySubmission/FailedTaskRetryCommand/FailedTaskRetryResultService）；AgentRunSourceHandler（agentbridge，查询 AgentRun、创建新 QUEUED AgentRun 重试、稳定 registration key）；WorkflowTaskSourceHandler（workflow，查询 WorkflowTask、创建新 PENDING WorkflowTask 重试、稳定 business key）；FailedTaskService 接口 sourceType 参数化；AgentRunDispatcher 和 WorkerDispatcher 失败登记接线（AGENT_RUN/WORKFLOW_TASK 来源类型、可信 businessDomain）；ModulithStructureTest 通过（无 operations↔agentbridge/workflow 循环依赖）。Java compile clean。
- [x] 2026-09-03：M8-3d 列表查询与角色域授权——FailedTaskQueryService（ROLE-001 全域、ROLE-002 CUSTOMER_SERVICE、ROLE-003 BILLING/COLLECTION，多角色并集，list+count 共用过滤条件）、FailedTaskController（GET /failed-tasks offset/limit/retryable）、FailedTaskResponse/FailedTaskPage DTO、SecurityConfig 路由（ROLE-001/002/003）。Java compile clean。
- [x] 2026-09-03：M8-3e 人工接管——FailedTaskTakeoverService（角色域校验、Idempotency-Key 幂等重放、If-Match 版本校验、FAILED 状态校验、原子 createWorkItemIfAbsent + takeoverWithVersion、审计 FAILED_TASK_TAKEN_OVER with context Map）；FailedTaskConflictException（VERSION/STATE/IDEMPOTENCY 三类 409 统一 current 快照）；FailedTaskExceptionHandler（ProblemDetail + current）；Controller POST /{taskId}/takeover（Idempotency-Key + If-Match 必填）。Repository.takeoverWithVersion（版本+状态双重条件 UPDATE）。Java compile clean。
- [x] 2026-09-03：M8-3f 安全重试与结果回写——FailedTaskRetryService（12 步：角色域、If-Match、FAILED/TAKEN_OVER 状态、retryable、attempts < maxAttempts、来源 handler 路由、来源存在且可重试、submitRetry 创建新任务、RETRY_SUBMITTED 转换、审计 FAILED_TASK_RETRY_SUBMITTED）；FailedTaskRetryResultServiceImpl（recovered：RETRY_SUBMITTED→RECOVERED 条件更新；failed：RETRY_SUBMITTED→FAILED + attempts+1 + retryable 条件降级；审计 FAILED_TASK_RECOVERED/RETRY_FAILED）；Controller POST /{taskId}/retry 202 FailedTaskRetryResponse；Repository retryWithVersion（FAILED/TAKEN_OVER→RETRY_SUBMITTED + retryTaskId）、writeRecovered/writeFailed（RETRY_SUBMITTED 条件 + retryTaskId 匹配）。Java compile clean。
- [x] 2026-09-03：M8-3g 最终测试——FailedTaskControllerIntegrationTest（MockMvc + 真实 PostgreSQL + 真实认证，14 tests：列表空态/分页/过滤、角色域裁剪 ROLE-001 全域/ROLE-002 CS/ROLE-003 BILLING+COLLECTION/ROLE-004 拒绝/多角色并集、Tenant 隔离、接管成功/STATE_CONFLICT/VERSION_CONFLICT/幂等重放/域越权 403/不存在 404）；FailedTaskLifecycleIntegrationTest（22 tests：ON CONFLICT 并发注册、四态合法/非法转换、版本冲突、DELETE trigger）。Java compile clean。
- [x] 2026-09-03：M8-4a 契约与数据准备——V24_3__work_item_business_domain.sql（新增列、按 type 回填、CHECK 约束、查询索引）；WorkItem 实体 businessDomain 字段；WorkItemServiceImpl 写入 businessDomain；DashboardSummary nullable fields + unavailableMetrics array（metric/code/message）；TaskResponse 扩展（sourceType/sourceId/correlationId/version）；Dashboard x-roles 增加 ROLE-004；TaskQueryPort + TaskSnapshot SPI（operations.api）；MigrationTest 27/27。OpenAPI valid。Java compile clean。
- [x] 2026-09-03：M8-4b 个人待办列表——WorkItemQueryService（ROLE-001 全域、ROLE-002 CUSTOMER_SERVICE、ROLE-003 BILLING/COLLECTION、ROLE-004 WORK_ORDER+assignedToId=me、多角色并集、list+count 共用过滤条件、默认排序 dueAt ASC NULLS LAST + createdAt DESC + id DESC）；WorkItemController GET /my-work-items（offset/limit/status）；WorkItemBrief+WorkItemPage DTO；SecurityConfig ROLE-001/002/003/004 路由；WorkItemControllerIntegrationTest 11 tests（空列表、分页、status 过滤、四角色域裁剪、多角色并集、Tenant 隔离、最小字段）。Java compile clean。
- [x] 2026-09-03：M8-4c 统一任务详情——AgentRunTaskQueryPort（agentbridge，查询 AgentRun、脱敏 lastError、终态 finishedAt）；WorkflowTaskQueryPort（workflow，查询 WorkflowTask、脱敏）；ImportBatchTaskQueryPort（importjob，查询 ImportBatch、resultSummary=totalRows、confirmedAt=finishedAt）；TaskQueryService（List<TaskQueryPort> 注入、按 sourceType 路由、fallback 遍历所有端口）；TaskController GET /tasks/{taskId}；TaskDetailResponse DTO（fromSnapshot 映射）；SecurityConfig /api/v1/tasks ROLE-001/002/003/004。Java compile clean。
- [x] 2026-09-03：M8-4d Dashboard 及失败降级——DashboardMetricContributor/DashboardContext/DashboardMetricResult SPI（operations.api）；DashboardQueryService（List<DashboardMetricContributor> 注入、按 metricKey 路由、try-catch 每个贡献者失败不影响其他、收集 unavailableMetrics）；DashboardSummaryResponse DTO（nullable 指标 + unavailableMetrics array）；DashboardController GET /dashboard/summary；PendingWorkItemsContributor（operations，countMyWorkItems PENDING）；PausedAgentsContributor（agentbridge，查询 agent_control PAUSED 列表）；SecurityConfig /api/v1/dashboard ROLE-001/002/003/004。Java compile clean。
- [x] 2026-09-05：M8-4 独立 Review 通过——修复 ROLE-004 多角色待办越权、补齐六项 Dashboard Contributor 与角色域裁剪、统一 Task 状态/version、通过 WorkOrderQueryPort 实现 ROLE-004/005 对象级授权、补充跨 Tenant/Community 与真实 Dashboard 行为测试；RLS GUC 初始化失败时六项指标均为 null 并写入 `RLS_CONTEXT_ERROR`；Client 重新生成。专项 77/77，Java clean verify 609/609，OpenAPI/Client/typecheck/diff 全绿。代码 `64443ea`。
- [x] 2026-09-03：M8-5a 审计查询后端——AuditEventRepository overloaded list/count（from/to Instant 时间范围参数、稳定排序 occurred_at DESC + id DESC、list+count 共用 buildFilter 条件构造器）；AuditEventQueryService（list 含全部过滤参数、getEvent 404）；AuditEventController GET /audit-events（12 query params: offset/limit/businessDomain/actorType/actorId/action/objectType/objectId/result/riskLevel/correlationId/from/to）+ GET /audit-events/{eventId}；AuditEventResponse（fromEntity 映射18字段、context 脱敏摘要）+ AuditEventPage DTO；SecurityConfig GET-only /api/v1/audit-events ROLE-001/002/003/004。Java compile clean。
- [x] 2026-09-03：M8-5b 审计权限与业务追溯——AuditEventQueryService 角色域裁剪（ROLE-001 全域、ROLE-002 CUSTOMER_SERVICE、ROLE-003 BILLING/COLLECTION、ROLE-004 WORK_ORDER、多角色并集）；SECURITY 特殊规则（ROLE-001 可查 Tenant 全部安全审计、其他角色只可查 actorId=本人）；invalid businessDomain 返回空结果不扩大权限；getEvent 域访问校验 + cross-tenant 404；AuditEventQueryIntegrationTest 14 tests（四角色矩阵、SECURITY 特殊规则、invalid domain、tenant 隔离、详情、cross-tenant 404、域越权 404、时间范围过滤）。Java compile clean。
- [x] 2026-09-05：M8-5 独立 Review 通过——角色域与 ROLE-004 actor/subject 归属约束下推 SQL，list/count 同谓词；修复管理员 SECURITY 详情、非管理员默认 SECURITY 列表、全局 actorId 过滤、UUID HTTP 边界与 context JSON 对象契约；AuditEventQueryIntegrationTest 26/26，专项 75/75，Java clean verify 621/621，OpenAPI/Client/typecheck/diff 全绿。代码 `7042db3`。
- [x] 2026-09-03：M8-6a PAGE-AGT-002——AgentControlPage.vue 两个 Tab：Controls Tab（listAgentControls 分页、scopeType 过滤、暂停对话框含 scopeType/scopeId/reason + Idempotency-Key、恢复对话框含 If-Match 版本、状态标签 ACTIVE/PAUSED、操作者和时间）；Failed Tasks Tab（listFailedTasks 分页、retryable 过滤、状态标签四色、来源/类型/业务域/尝试次数/错误码/错误信息列、接管按钮 FAILED only + Idempotency-Key + If-Match、重试按钮 FAILED/TAKEN_OVER+retryable + Idempotency-Key + If-Match、不可操作显示"-"）；使用生成 Client 类型安全调用；loading/empty 状态。vue-tsc --noEmit pass、eslint 0 errors。
- [x] 2026-09-03：M8-6b PAGE-AUDIT-001——AuditEventPage.vue（11 个筛选条件：businessDomain/actorType/action/riskLevel/result/correlationId/objectType/objectId/from/to + 重置按钮；el-table 分页列表含时间/业务域/操作者类型/操作者名称/动作/风险等级/对象类型/结果/关联 ID 列；el-drawer 详情抽屉含 el-descriptions 全字段展示；对象跳转链接（conversation/work_order/agent_control/failed_task/work_item 路由映射）；context JSON 脱敏展示；路由 /admin/audit-events ROLE-001/002/003/004；AdminLayout 导航菜单入口）。vue-tsc pass、eslint 0 errors。
- [x] 2026-09-03：M8-6c PAGE-HOME-001 + PAGE-OWN-001——AdminHome.vue（getDashboardSummary 集成、6 项指标卡片：pendingWorkItems/overdueWorkOrders/pendingApprovals/activeDisputes/pausedAgents/arrearsSummary、不可用指标 el-alert 提示、13 个授权导航入口含 ROLE 过滤）；OwnerHome.vue（房屋摘要、账单/报修/消息状态卡片含图标、不暴露内部失败任务/审计/模型错误/Prompt）。vue-tsc pass、eslint 0 errors。
- [x] 2026-09-05：M8-6 独立 Review 通过——修复 AgentControl 角色/scope 按钮与 409 current 刷新、Audit 对象跳转、Owner 欠费/进行中报修/未读消息摘要；新增 Owner Query Port 聚合、V24.4 未读标记与乐观并发保护；API v1.1.3。专项 38/38、Java 631/631、前端 92/92、OpenAPI/Client/typecheck/lint/build/diff 全绿。代码 `41d2996`。
- [x] 2026-09-03：M8-7a 安全矩阵——FailedTaskSecurityIntegrationTest 11 tests（TEST-SEC-006：跨 Tenant takeover/retry/getEvent 与随机 UUID 响应逐字段一致；TEST-AGT-001：角色域 ROLE-002/003 越权 403；TEST-REL-002：STATE_CONFLICT/VERSION_CONFLICT/403 拒绝路径无 WorkItem 副作用；TEST-SM-010：TAKEN_OVER 不可再次 takeover、RECOVERED 不可 takeover；连续 A→B→A 请求无上下文泄漏）。Java compile clean。
- [x] 2026-09-04：M8-8 Evidence 与 UAT——P009-M8-evidence.md 与 TEST-UAT-001-manual-acceptance.md 已创建；后续 M8-4 独立 Review 修复已将 Java 更新为 609/609、M8 范围专项 166/166。等待其余独立 Review 和人工 UAT。
- [x] 2026-09-05：M8-1 项目负责人 Review 补记通过（evidence/P009-M8-1-evidence.md §16）——在 main `d7dc9e3` 基线（含 M8-3/M8-5/M8-6 演进后实现）逐项代码核对：V23 append-only trigger 与 REVOKE、appendIsolated REQUIRES_NEW + RLS GUCs、event_hash 17 字段 canonical + SHA-256、ToolPipeline 统一审计出口、可信业务域全部与原证据声明一致；专项测试复跑 63/63 全绿（AuditIntegrationTest 34、并发 2、ToolPipelineAuditIntegrationTest 15、MigrationTest 12）。无 Blocking。
- [x] 2026-09-05：M8-3 失败任务生命周期独立 Review 通过（evidence/P009-M8-3-review.md）——17 项核对矩阵全部一致：V24_2 四态约束与状态字段一致性 CHECK、RLS 双向校验、幂等 claim（过期才可重 claim、COMPLETED 24h 不可覆盖）、重试 12 步链路与同事务回滚（无幽灵重试任务）、接管 WorkItem 幂等、结果回写四重条件防过期覆盖、角色域授权与跨租户 404、审计接线；专项测试复跑 57/57 全绿（Controller 25、Lifecycle 20、Security 12）。两条非 Blocking 意见（崩溃残留 RUNNING 依赖 TTL 回收、来源状态竞态极窄窗口）转入技术债跟踪。
- [x] 2026-09-05：M8-7 安全矩阵独立 Review 通过（evidence/P009-M8-7-review.md）——契约覆盖矩阵核对：TEST-SEC-006 跨租户响应指纹逐字段一致（takeover/retry/getEvent 三入口）、TEST-AGT-001 角色域默认拒绝不扩大、TEST-REL-002 三拒绝路径以 WorkItem 数据库计数验证无副作用、TEST-SM-010 非法转换负向 + Quality Spec 三类负向用例齐备、A→B→A 上下文泄漏检测、SecurityConfig 把门与契约一致；FailedTaskSecurityIntegrationTest 12/12 + SecurityIsolationIntegrationTest 15/15 全绿。无 Blocking。
- [x] 2026-09-06：M8-7 独立 Review 通过——TEST-SEC-006/007/008 三入口矩阵、TEST-REL-001/002/003、TEST-SM-009/010、TEST-E2E-001 十步 Mock Gateway 黄金场景完成；真实 Tool Pipeline correlationId 跨 WORK_ORDER/COLLECTION 传播。核心 86/86、完整专项 249/249、Java 670/670、API v1.1.4、前端与契约门禁全绿。代码 `f5f94b2`。**M8 全部八阶段独立 Review 完成。**
- [x] 2026-09-06：M8-8 文档独立 Review 通过——总 evidence 同步到 M8-7；TEST-UAT-001 修正 V24.4/验收人并补齐数据前置、业主摘要、US-010 十步、真实 MiMo/降级、浏览器和证据清单。人工 UAT 尚未执行，P009 保持 Active。
- [x] 2026-09-07：M8-8 真实 API/Agent UAT 链路完成——修复 Runtime payload 双重编码、生产装配、checkpoint 生命周期/恢复、模型选择、工具路由与嵌套幂等、报修上下文及审批版本/空原因；真实模型客服回复、普通/高风险报修、维修审批、争议暂停与恢复审批通过。代码 `c6c89ea`；Java 671/671、Runtime 91/91、Web 92/92。浏览器人工 UAT 与录屏仍待执行，P009 保持 Active。
- [x] 2026-09-08：M8-3 独立 Review follow-up——修复真实 Dispatcher 的 FAILED 登记、retryable/businessDomain 映射、重试回写事务性、重试 Run 去重、来源竞争 409、幂等冲突 current 快照和完整来源唯一键回查；专项 64/64、Java 673/673。P009 保持 Active，等待浏览器人工 UAT 与录屏。
- [x] 2026-09-08：M8-3 最终独立 Review follow-up——修复幂等 replay/conflict 业务域授权、Workflow RETRY_WAIT 提前登记、AgentRun attempts 少计、CANCELLED 卡 RETRY_SUBMITTED 和租约过期迟到成功竞态；新增 7 项真实 Dispatcher/权限/竞态测试。三轮独立复审最终 Approved；代码 `149127e`，Java 680/680。
- [x] 2026-09-10：P010-01/03 真实连续客服 UAT 补充通过——同一虚构业主对话完成两轮物业费咨询；两轮均走 `query-context → knowledge-search → reply-message`，AgentRun `SUCCEEDED`，第二轮正确使用上一轮“物业费”上下文。对应修复为 MiMo thinking disabled、咨询先检索、历史指代检索补全和中文整句知识匹配回退。P009 仍等待其余浏览器页面、权限、移动端、兼容性、缴费承诺和录屏验收。
- [x] 2026-09-10：P010 UAT follow-up 经三轮独立 Review 最终 Approved（0 Blocking/P1/P2）；确定性咨询路由、共用 L3 安全清单、回答禁重试、检索 hard-negative/并列降级、UTF-16 及候选/正文边界均通过专项验证。同一对话两轮客服 UAT 通过（对话 `6d2d2f0b-da39-4585-9817-f5b7ac7a8c47`，AgentRun `ec213328-ec3d-4a13-9391-43dd19336e6e`、`fc7d3c86-172e-4127-ab5e-604e634aa41b`）；当时完整 Java 被 3 项 Worker 测试阻塞。
- [x] 2026-09-12：P010 八项问题自动收口——代码 `e71b628`；Java 692/692、Python 111/111、Web 95/95，OpenAPI/Client/typecheck/lint/build 通过；此前 Worker 失败未复现。人工 UAT、兼容性、缴费承诺、录屏和签字保持 Pending。
- [x] 2026-09-12：P010 独立 Review follow-up——代码 `881f9dd` 修复 Checkpoint 角色隔离、注销失败 Session 恢复风险、OwnerAccount 列表 N+1；同步修正 M9/M10 顺序、UAT 前置证据、P010 编号、P009 过时状态和 evidence SHA 历史。代码与文档复审均 Approved（0 Blocking/P1/P2）；Java 693/693、Python 113/113、Web 95/95。
- [x] 2026-09-12：M5/M6/M7 跨模块联动审查与修复——关闭审批目标类型错配、恢复审批孤儿状态/非批准终态、目标版本竞争不失效、`SERVICE_RESOLVED` 提前催缴、关联工单越界和 DAY_30 弱断言；Collection 40/40、审批+Collection 52/52、联合专项 37/37、Java clean verify 698/698。实现与文档等待独立复审，P009 仍 Active。
- [x] 2026-09-12：M5/M6/M7 首轮独立复审 2 P1 修复——恢复批准改为状态+版本条件更新，更新失败不恢复催缴；新增 Tenant+Unit 事务级 advisory lock，覆盖争议创建/关闭、每日扫描、公共提醒发送与催缴函执行；新增真实审批版本竞争、双事务强制交错和两类发送出口负向测试。针对性 44/44、Java clean verify 702/702；等待再次独立复审。
- [x] 2026-09-12：M5/M6/M7 第二轮复审锁顺序 P1 修复——审批 Repository 增加行锁读取；approve/reject/return/withdraw 在执行器或终态事件前统一锁定并复核状态、version、expiry；冲突失效改为事务回滚后 REQUIRES_NEW，避免自锁；过期使用专用 no-rollback 异常保持 EXPIRED。approve-vs-reject 强制交错从稳定 deadlock 转为通过；专项 57/57、Java clean verify 703/703；等待第三轮独立复审。
- [x] 2026-09-12：M5/M6/M7 第三轮复审 2 P1 修复——completed replay 查询与 RUNNING claim 拆分，expiry 校验先于新 claim；`FOR UPDATE` 仅对 `COLLECTION_RESUME` 决策持有，工单审批恢复目标对象优先锁序；新增 expired approve 无幂等残留及 WORK_ORDER_ASSIGNMENT cancel-vs-approve 强制交错。专项 77/77、Java clean verify 705/705；等待第四轮独立复审。
- [x] 2026-09-12：M5/M6/M7 第四轮独立复审——代码 Approved（0 Blocking/P1，唯一 P2 为 CURRENT 旧版本/旧基线）；修正 CURRENT 后独立文档复核 Approved（0 Blocking/P1/P2）。代码提交 `1dad1c3`，Java 705/705；跨模块联动审查关闭，P009 继续等待人工 UAT。

## 13. 发现与意外

1. API Contract 已定义 M8 读取/动作端点，但 AgentControl 缺少新建控制项的可达入口；现有 V13 表没有预置 Owner/Conversation/Collection control row。
2. FailedTask 数据库状态、OpenAPI TaskState 和接管/重试业务语义不一致，必须先修契约，不能在 Controller 内硬映射。
3. WorkItem、FailedTask 和 AgentControl 基础表已存在，M8 应增量强化，不应重建或复制。
4. operations 按 System Design 不能反向控制业务状态机，也不能为看板直接跨模块 JOIN 表；必须使用公开端口或幂等投影。
5. 项目负责人允许 stacked implementation；M8-1～M8-8 可在 M7 合并前提前实施；最终 PR 前必须 merge origin/main 并全量验证。
6. 2026-09-01 首次同步时 `origin/main` 尚未包含 M7，因此先合入 main 的 M5 merge commit，再合入最新 M7 stacked 分支；PR #33 合入 main 后仍须再次 merge main，以纳入最终 merge commit和可能的后续修复。
7. 合并后首次统一验证使用了系统默认 Java 8，修正为 JDK 17 后 Java 全绿；随后一次 Windows Redocly 子进程触发 libuv 断言，单独重跑 OpenAPI/Client 均 exit 0。该问题属于本机工具进程偶发，不改变代码验证结果。
8. M8-1 Review follow-up：V23 需要 `ON DELETE CASCADE` 以支持测试清理（SecurityIsolationIntegrationTest TRUNCATE + DELETE），但 `audit_event_immutable` trigger 阻止任何 DELETE 包括 CASCADE。解决方案：测试 cleanup 中先 TRUNCATE audit_event（TRUNCATE 不触发 DELETE trigger），再 DELETE community。
9. M8-1 Review follow-up：`appendIsolated`（REQUIRES_NEW）需要在新事务内手动设置 RLS GUCs（`app.tenant_id`/`app.community_id`），因为 TenantSqlInterceptor 只为原始事务设置。
10. M8-1 Review follow-up：`AuditEventServiceImpl` 自注入获取代理需用 `@Autowired ApplicationContext` + field injection（非构造器注入），避免 Spring 循环依赖。
11. M8-1 Review follow-up：`correlation_id` VARCHAR(64) 限制需要截断 businessKey（部分 businessKey 超过 64 字符）。
12. M8-1 Review follow-up：项目使用 Jackson 3.x（`tools.jackson.databind.ObjectMapper`），非 Jackson 2.x（`com.fasterxml.jackson`）。
13. 2026-09-03 链路审查发现：`MessageSendService` 登记条件用 `!"OWNER_WEB".equals(channel)` 把业主消息（发送方 OWNER）排除，与 AI Agent Spec §6.3"业主提交新消息即触发"矛盾；根因是 M4 接线时把"渠道"误当"发送方"概念，P006 假设 4 只定义了客服补录口径。修复按发送方语义判定（方案 A）。
14. 2026-09-03 链路审查发现：`RuntimeClient` 默认 `agent-runtime.url=localhost:8000` 与 `AGENT_RUNTIME_PORT=8081` 不一致，且配置缺席；registry.py 四个 M4 工具（query-context/knowledge-search/reply-message/create-work-item）仍用旧前缀 `/internal/tools/`，M5/M7 工具已正确。
15. 2026-09-03 实现细节：`conversation.control_state` 不含 PAUSED（V13 注释，PAUSED 为 AgentControl 叠加状态，存 `agent_control` 表），且 customerservice 依赖 agentbridge 会反转单向依赖方向；故 PAUSED 检查与 processing_state 置位放入 `AgentRunRegistrationListener`（agentbridge），并复用 `ConversationProcessingStateUpdater`（V12 注释"processing_state 由 agentbridge 更新"口径）。

## 14. 决策日志

- 2026-08-31：M8 分支从 M7 `df7d57d` 创建，避免在 M7 分支混入 M8 规划；合并顺序固定为 M7 → M8。
- 2026-08-31：P009 使用 Draft，未关闭 Blocking 前不写核心代码。
- 2026-08-31：V23 确认为 Audit/Operations 基础，V24 为约束与投影补充；Migration 编号已确认占用。
- 2026-08-31：项目负责人确认 M8 可在 M7 合并前通过 stacked branch 提前实施；合并方式为 `git merge origin/main`，不改写共享历史；冲突解决后必须重新跑全部门禁；M8 PR 不得早于 M7 合并。

## 15. 结果与复盘

M8-0 完成标准已达成：高风险契约和权限决策全部确认（BLK-P009-001~006 Closed）、P009 Active、API v1.0.9、文档传播完成。

M8-1 已完成：V23 Migration、AuditEvent 原子插入与规范化哈希、ToolPipeline 审计闭环、HTTP 边界验证、可信 businessDomain、application_role 最小权限、append-only trigger。Java 401/401。

M8-2 已完成并通过独立 Review（2026-09-03，commit 58d1056）：V24 Migration、AgentControlManagementService（pause/resume/list）、AgentControlController、真实目标校验、类型安全幂等（AgentControlPauseIdempotencyService + idempotency_record）、安全矩阵（跨 Tenant、角色写权限、上下文隔离）、同 key 并发测试（真实 PostgreSQL、对称线程）。Java 492/492、Python 89/89、前端 73/73。API Contract v1.1.1。

M8-3a～M8-3g 已实现：V24_2、失败任务查询、接管、幂等重试、来源回写、角色域与跨 Tenant 安全测试均已接线；最终生产链路复审修复见提交 `149127e`，三轮独立复审 Approved，Java 680/680。

M8-4a～M8-4d 已实现并于 2026-09-05 通过独立 Review：个人待办、统一 Task、六项 Dashboard、RLS 明确降级与生成 Client 全部验证通过。代码 `64443ea`。

M8-5 已于 2026-09-05 通过独立 Review：审计列表/详情权限、ROLE-004 对象级归属、SECURITY 特殊规则、SQL 分页计数、JSON context 与 UUID 边界均已验证。代码 `7042db3`；Java 621/621。

M8-6 已于 2026-09-05 通过独立 Review：治理、审计、管理首页和业主首页完成；Owner 状态摘要及未读并发保护已验证。代码 `41d2996`；Java 631/631，前端 92/92，API v1.1.3。

M8 链路四断点修复（2026-09-03，开发分支 `fix/m8-agent-link-breakpoints`）已完成：原始四断点（业主触发登记、端口 8081、M4 工具路径、API Key 澄清）与手工冒烟新发现四断点（RuntimeClient payload 422、CheckpointManager 连接 GC、main.py 依赖注入缺失、list_run_metadata 自死锁、reply-message 双层幂等冲突）全部修复。`npm run verify` 全绿（Java 494/494、Python 89/89），本地三服务真实网关手工冒烟全链路打通（业主消息 → agent_run → 投递 8081 → 图执行 → query-context/reply-message 工具 EXECUTED → Agent 回复落库 → WAITING_OWNER）。详见 §12 进度 2026-09-03 条目、§13 发现 13~15 与 evidence/P009-M8-link-fix-evidence.md。

M8-7 已于 2026-09-06 通过独立 Review：安全矩阵、FailedTask 可靠性、审批/失败任务状态机和十步 Mock Gateway 黄金场景完成。代码 `f5f94b2`；专项 249/249，Java 670/670，API v1.1.4。

M8-8 文档已通过既有独立 Review；P010 首轮代码 `e71b628` 及 follow-up `881f9dd` 已完成，P010-01/03 当前代码连续两轮真实客服 UAT 已通过。完整门禁 Java 693/693、Python 113/113、Web 95/95。Chrome/Edge 页面、移动布局、权限错误、真实降级、录屏、缴费承诺和签字仍待人工执行；P009 暂不归档。

2026-09-13 已完成管理/业主/维修三端桌面页面、Chrome/Edge、权限错误、真实 MiMo 降级恢复及缴费承诺登记 UAT。UAT follow-up 增加安全父子 Agent Run 交接、催缴原始消息 grounding、金额/日期规范化、余额上限校验，并修复治理/审计表格显示问题。最终 PaymentPromise 正确关联账单且父子 Run 均成功；Java 二次完整门禁 710/710、Runtime 128/128、Web 98/98、OpenAPI/Client 通过。移动端、承诺到期人工跟进、正式录屏和签字仍 Pending，P009 保持 Active。

2026-09-14 UAT follow-up Review 首轮发现 5 P1/2 P2：交接/承诺未传 conversationId 给 ControlGate、承诺来源未绑定持久化 Run 且来源字段退化为可选、账单与房屋可错配、结构化 Tool 拒绝会误标 Run 成功、多账单固定取首项，以及多日期/金额消歧和文档版本漂移。现已全部关闭；Java 受影响专项 101/101、最终完整 714/714，Runtime 133/133，Web 98/98，OpenAPI/Client/typecheck/lint/build 与 diff 检查通过。Review 结论 Approved。

2026-09-14 移动端人工 UAT 已执行：Chrome/Edge 390×844 覆盖三角色登录与 14 个关键页面；业主端、维修端及管理端表格独立滚动通过。管理端固定 220px 侧栏无折叠入口、审计详情固定 560px 抽屉裁切，登记 P010-09/10，移动端总体未通过；到期人工跟进、录屏与签字仍 Pending。

2026-09-14 P010-09/10 已完成修复复测：管理端移动侧栏默认离屏并可打开/关闭/跳转后收起；审计抽屉按视口限宽。Chrome/Edge 390×844 各 5/5，桌面布局回归通过；Web 101/101、typecheck、lint、build 全绿。移动端 UAT 转为通过，到期人工跟进、录屏与签字仍 Pending。

2026-09-14 P010-11 已完成：确认旧缴费承诺缺少回复是后端副作用缺口；`record-payment-promise` 先以来源对话可信房屋约束账单，再同事务写承诺与确定性确认，跨房屋/失败整体回滚且幂等不重复。ROLE-005 详情 API 可见；完整门禁 Java 716/716、Python 130/130、Web 101/101。未破坏演示库既有有效承诺来伪造第二次页面成功。

2026-09-14 P010-12 已完成：补齐承诺到期转换到生产 `collection_daily_scan` 的接线；Review follow-up 以承诺行锁关闭与缴费并发 P1，缴清后关联 WorkItem 自动 `DONE` 并写审计。Collection 51/51、受影响 65/65、完整门禁 Java 718/718、Python 130/130、Web 101/101。真实日期人工复核、正式录屏和签字仍 Pending。

## 16. 修订记录

- 2026-08-31：创建 Draft v0.1.0，完成编码就绪审计、阶段拆分、Migration 预留和 Blocking 登记。
- 2026-08-31：Review follow-up 轮 1 — API 版本统一、FailedTask 写操作加固、审计契约增强、AgentControl 全量唯一约束。
- 2026-08-31：Review follow-up 轮 2 — 文档传播（Domain/Product Design/Quality/Traceability）、STATE-FT-001 完整路径、SECURITY 域规则。
- 2026-08-31：Review follow-up 轮 3 — FailedTask RETRY→FAILED 回退路径、ENTITY-OPS-003、TEST-SM-010、AuditActorType、ROLE-003 修正。
- 2026-08-31：Review follow-up 轮 4（最终）— businessDomain 角色裁剪、审批事件域映射、权限模型最终修正。
- 2026-08-31：项目负责人确认 M8-0 方案并允许 stacked implementation；BLK-P009-001~006 全部 Closed；P009 Review → Active v1.0.0；编码就绪 Ready。
- 2026-09-02：M8-1 全部实现完成（M8-1a/b/c/d），独立全量验证通过（Java 401/401、Python 89/89、前端 73/73）；P009 升级为 v1.1.0；等待项目负责人 Review。
- 2026-09-02：M8-2 Review Blocking 修复——安全上下文从 TenantContext.current() 获取、权限移入 Service、真实目标校验、类型安全幂等、MockMvc 真实 HTTP 测试、V24_1 迁移。Java 427/427。等独立 Review 已 Approved。
- 2026-09-03：M8-3a 失败任务契约与编码就绪（v1.2.0）——拆分 M8-3 为 M8-3a～M8-3g；新增 FailedTaskConflictProblem；OpenAPI v1.1.2；冻结 Migration V24_2、来源 SPI、business key；文档传播完成。仅文档/OpenAPI/Client 变更，不写 Migration/Controller/Service。
- 2026-09-03：M8-3a Review follow-up（v1.2.0 不升版）——API v1.1.2 元数据统一（info.version/description）；三类 409 统一返回 FailedTaskConflictProblem；V24_2 完整冻结（RENAME COLUMN、旧数据回填、CHECK/状态一致性/RLS USING+WITH CHECK/不可删除 trigger/索引）；来源 SPI 接口冻结（FailedTaskSourceHandler + FailedTaskRetryResultService）；Domain Model v1.0.4/System Design v1.0.3/Product Design v1.0.4/Traceability v1.0.8 文档传播。
- 2026-09-03：M8-3b V24_2 Migration 与 FailedTask 实体增强（v1.2.0 不升版）——V24_2 迁移实现、FailedTask 实体字段扩展、调用方更新、MigrationTest 覆盖。Java compile clean。
- 2026-09-05：M8-4 最终独立 Review 通过（v1.2.1）——代码 `64443ea`；专项 77/77、Java 609/609、OpenAPI/Client/typecheck/diff 全绿。
- 2026-09-05：M8-5 最终独立 Review 通过（v1.2.2）——代码 `7042db3`；查询 26/26、专项 75/75、Java 621/621、OpenAPI/Client/typecheck/diff 全绿。
- 2026-09-05：M8-6 最终独立 Review 通过（v1.2.3）——代码 `41d2996`；专项 38/38、Java 631/631、前端 92/92、API v1.1.3，全门禁通过。
- 2026-09-06：M8-7 与 M8-8 文档复审（v1.2.4）——M8-7 代码 `f5f94b2`，专项 249/249、Java 670/670、API v1.1.4；M8-8 evidence/UAT 脚本补齐。人工 UAT 待执行，P009 保持 Active。
- 2026-09-07：M8-8 真实 API/Agent UAT（v1.2.5）——代码 `c6c89ea`；关键业务链路通过，最终回归 Java 671/671、Runtime 91/91、Web 92/92；浏览器人工 UAT 未完成，P009 保持 Active。
- 2026-09-08：M8-3 最终生产链路复审（v1.2.6）——代码 `149127e`；关闭幂等授权、Workflow 最终失败、attempts、CANCELLED 和迟到成功竞态；三轮独立复审最终 Approved；Java 680/680。人工 UAT 未完成，P009 保持 Active。
- 2026-09-10：P010 客服连续 UAT 与 follow-up Review 修复（v1.2.9）——当前代码同一对话连续两轮真实 UAT 通过；三轮 follow-up Review 共关闭 4 P1/3 P2 并最终 Approved，专项自动验证通过；完整 Java 被 3 项范围外 Worker 测试阻塞，M8 其余页面 UAT/录屏/缴费承诺待执行；P009 保持 Active。
- 2026-09-12：P010 自动收口（v1.3.0）——代码 `e71b628` 完成工单验收、业主绑定、退出和本地启动配置，复核知识来源与新建工单；Java 692/692、Python 111/111、Web 95/95，OpenAPI/Client/typecheck/lint/build 通过。人工浏览器 UAT、兼容性、缴费承诺、录屏和签字待执行；P009 保持 Active，不进入 M9。
- 2026-09-12：P010 独立 Review follow-up（v1.3.1）——代码 `881f9dd` 与文档修订关闭 3 P1/4 P2 及 evidence 历史错配，代码/文档复审均 Approved；Java 693/693、Python 113/113、Web 95/95；仅人工 UAT 仍 Pending。
- 2026-09-12：v1.3.2 记录 Runtime 专项凭据/就绪修复，追加独立复审门禁；人工 UAT 保持 Pending。
- 2026-09-12：v1.3.3 记录 M5/M6/M7 跨模块联动审查修复与 Java 698/698 证据；等待独立复审，人工 UAT 保持 Pending。
- 2026-09-12：v1.3.4 记录首轮独立复审 2 P1 的条件关闭/事务锁修复及 Java 702/702 证据；等待再次独立复审，人工 UAT 保持 Pending。
- 2026-09-12：v1.3.5 记录第二轮复审锁顺序 P1、审批行锁和回滚后失效修复及 Java 703/703；等待第三轮独立复审，人工 UAT 保持 Pending。
- 2026-09-12：v1.3.6 记录第三轮复审 2 P1 的幂等 claim 顺序与选择性审批行锁修复及 Java 705/705；等待第四轮独立复审，人工 UAT 保持 Pending。
- 2026-09-12：v1.3.7 记录第四轮代码复审 Approved 与 CURRENT 修正后文档复核 Approved；代码 `1dad1c3`，人工 UAT 保持 Pending。
- 2026-09-13：v1.3.8 记录三端桌面浏览器、Chrome/Edge、权限错误、降级恢复和缴费承诺人工 UAT；补充 UAT follow-up 修复与真实父子 Agent Run/PaymentPromise 证据。移动端、录屏、签字仍 Pending。
- 2026-09-14：v1.3.9 记录 UAT follow-up Review 5 P1/2 P2 全部关闭及 Java 714/714、Runtime 133/133、Web 98/98 最终门禁；结论 Approved，人工遗留项不变。
- 2026-09-14：v1.3.10 记录 Chrome/Edge 390×844 移动端 UAT；业主/维修端通过，管理端发现不可折叠侧栏与固定宽审计抽屉（P010-09/10），等待修复复测。
- 2026-09-14：v1.3.11 记录 P010-09/10 修复与 Chrome/Edge 390×844、1440×900 桌面回归；移动端 UAT 通过。
- 2026-09-14：v1.3.12 记录 P010-11 缴费承诺确定性确认、原子回滚、幂等及完整门禁；P009 仍待承诺到期跟进、录屏与签字。
- 2026-09-14：v1.3.13 记录 P010-12 缴费承诺到期生产 daily scan 接线、WorkItem 防重和 Java 717/717；真实日期人工复核仍 Pending。
- 2026-09-14：v1.3.14 记录 P010-12 Review 并发 P1 关闭、WorkItem 自动完成/审计和 Java 718/718。
