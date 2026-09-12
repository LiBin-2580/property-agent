# P009 M8 Evidence

**Date:** 2026-09-12
**Branch:** feat/m8-agent-governance-operations
**HEAD:** `881f9dd`（P010 独立 Review follow-up 代码；文档为后续独立提交）

## 最新 Runtime 专项状态

后续审查发现 `881f9dd` 仍把迁移凭据留在服务进程，且存储故障健康检查误报成功（2 P1/1 P2）。本轮修复已自动验证，独立复审已 Approved，详见 `evidence/P010-runtime-boundary-fix.md`。以下 Approved 与测试数字保留为各提交的历史记录。

## Java Backend

### Compilation
- `mvnw clean compile test-compile -DskipTests`: **PASS** (0 errors)

### Migration Tests (Testcontainers)
| Test Class | Tests | Pass | Fail | Error |
|---|---|---|---|---|
| MigrationTest | 12 | 12 | 0 | 0 |
| FailedTaskLifecycleIntegrationTest | 20 | 20 | 0 | 0 |
| **Subtotal** | **32** | **32** | **0** | **0** |

### Audit Tests (Testcontainers)
| Test Class | Tests | Pass | Fail | Error |
|---|---|---|---|---|
| AuditIntegrationTest | 34 | 34 | 0 | 0 |
| AuditEventConcurrencyIntegrationTest | 2 | 2 | 0 | 0 |
| AuditEventQueryIntegrationTest | 26 | 26 | 0 | 0 |
| **Subtotal** | **62** | **62** | **0** | **0** |

### WorkItem Tests (Testcontainers)
| Test Class | Tests | Pass | Fail | Error |
|---|---|---|---|---|
| WorkItemPostgreSQLIntegrationTest | 4 | 4 | 0 | 0 |
| WorkItemServiceTest | 3 | 3 | 0 | 0 |
| **Subtotal** | **7** | **7** | **0** | **0** |

### Modulith Structure
| Test Class | Tests | Pass | Fail | Error |
|---|---|---|---|---|
| ModulithStructureTest | 1 | 1 | 0 | 0 |
| **Subtotal** | **1** | **1** | **0** | **0** |

### Operations and Dashboard Integration Tests
| Test Class | Tests | Pass | Fail | Error |
|---|---|---|---|---|
| WorkItemControllerIntegrationTest | 13 | 13 | 0 | 0 |
| FailedTaskControllerIntegrationTest | 25 | 25 | 0 | 0 |
| FailedTaskSecurityIntegrationTest | 12 | 12 | 0 | 0 |
| DashboardAndTaskIntegrationTest | 25 | 25 | 0 | 0 |
| DashboardRlsFailureTest | 1 | 1 | 0 | 0 |
| **Subtotal** | **76** | **76** | **0** | **0** |

### Verified Totals
- Pre-M8-7 scope classes listed above: **188/188 PASS**.
- `mvnw.cmd clean verify`: **680/680 PASS**, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS（2026-09-08）。
- `mvnw.cmd -q clean verify`: **692/692 PASS**, 0 failures, 0 errors, 0 skipped（2026-09-12）；此前 3 项 Worker 失败未复现。
- Review follow-up `mvnw.cmd -q clean verify`: **693/693 PASS**, 0 failures, 0 errors, 0 skipped（2026-09-12）。
- P010 工单验收、业主绑定与 Modulith 专项：**37/37 PASS**。
- M8-4 final Review subset: **77/77 PASS**.
- M8-5 final Review subset: **75/75 PASS**.
- M8-6 final Review subset: **38/38 PASS**.
- M8-7 core classes: **86/86 PASS**.
- M8-7 complete Review subset: **249/249 PASS**.

## Frontend

### TypeCheck
- `npm run typecheck:web`: **PASS** (0 errors)

### Lint
- `npm run lint:web`: **PASS** (0 errors, 43 warnings — all pre-existing)

### Complete Web Gate
- `check:client`, `typecheck:web`, `lint:web`, `test:web`（95/95）、`build:web`: **PASS**。
- P010 工单权限、退出与新建工单专项：**9/9 PASS**。

## Runtime and Live UAT Integration

- Runtime pytest: **113/113 PASS**；ruff、mypy **PASS**。
- DeepSeek OpenAI-compatible gateway via local proxy: real model call **PASS**.
- Customer Service chain: AgentRun `SUCCEEDED`; `query-context`、`knowledge-search`、`reply-message` all `EXECUTED`.
- Normal repair: real Agent Tool created a `NORMAL / PENDING_ASSIGNMENT` work order.
- High-risk repair: gas-leak safety rule produced `L3_RISK` work order and pending `L3_CASE`; no automatic high-risk execution.
- Work-order approval: unauthorized role rejected; approved assignment advanced to `PENDING_ACCEPTANCE` with an `ASSIGNED` record.
- Collection dispute: `OPEN -> SERVICE_RESOLVED -> RECOVERY_PENDING -> CLOSED`; collection task `ACTIVE -> PAUSED -> ACTIVE`.
- Recovery guard: suggestion before `SERVICE_RESOLVED` returned `409 STATE_CONFLICT`; ROLE-001 approval rejected, ROLE-003 approval succeeded.
- UAT data used fictional local-only objects. The initial dispute fixture omitted `relatedWorkOrderId`; setup backfilled only that association, while every business-state transition used real APIs/events.

## OpenAPI
- `CI=1 npm run check:openapi`: **PASS**（valid，72 个存量 warning；`CI=1` 仅关闭 Redocly 版本联网检查）

## M8 Deliverables Summary

### M8-3 Follow-up: Production FailedTask Wiring (2026-09-08)
- Runtime 以 200/FAILED 终态返回时登记 FailedTask；按可信 Agent 类型映射 businessDomain，并在 attempts 未达上限时标记 retryable。
- Workflow 仅在来源真实进入最终 FAILED 后登记或回写 FailedTask；RETRY_WAIT 保持自动重试，不提前开放人工处理。
- 来源终态、FailedTask 登记和重试结果回写在同一事务中完成；回写失败回滚来源终态，交由下一轮 poll 重试。
- 重试任务再失败只回写原 FailedTask，不新建第二条 FailedTask。
- retry/takeover 在幂等 claim/replay/conflict 前重新校验业务域权限；授权后的 IDEMPOTENCY_CONFLICT 统一返回带 current 的 FailedTaskConflictProblem。
- AgentRun 投递后以内存同步的真实 attempts 登记；达到 maxAttempts 时 retryable=false。
- 重试 AgentRun CANCELLED 回退 FAILED 并强制 retryable=false；Worker 迟到成功仅在 markSucceeded 条件更新成功时才可回写 RECOVERED。
- `findBySourceId` 以 tenant/community/sourceType/sourceId 完整唯一键回查。
- 新增真实 Dispatcher 回归：AgentBridgeIntegrationTest 10、FailedTaskReliabilityIntegrationTest 17、WorkerFailedTaskLifecycleIntegrationTest 3；竞态测试覆盖租约过期双 Worker 与迟到成功。
- 独立 Review：三轮复审，先后关闭迟到成功 P1 与测试敏感度 P2，最终 **Approved**。
- 验证：针对性 29/29 + 修正后 Worker 3/3、Java `clean verify` 680/680 PASS；Client/typecheck/lint/Web 92/92/build PASS；OpenAPI 有效（Redocly Windows 退出时出现既有 libuv 断言）。代码 `149127e`。

### M8-3: Failed Task Full Chain (commits 72c10de ~ dafb3d8)
- V24_2 migration: RENAME, new columns, backfill, constraints, trigger, RLS, indexes
- FailedTask entity: 12 new fields, 4 status constants, 2 source type constants
- FailedTaskStatus/SourceType enums
- Repository: findById, findBySourceId, registerIdempotent, list/count, updateStatusWithVersion, takeoverWithVersion, retryWithVersion, writeRecovered, writeFailed
- Service: FailedTaskServiceImpl (ON CONFLICT registration), FailedTaskQueryService, FailedTaskTakeoverService, FailedTaskRetryService, FailedTaskRetryResultServiceImpl
- Controller: GET /failed-tasks, POST /takeover, POST /retry (202)
- SPI: FailedTaskSourceHandler, SourceSnapshot, RetrySubmission, FailedTaskRetryCommand, FailedTaskRetryResultService
- Adapters: AgentRunSourceHandler, WorkflowTaskSourceHandler
- Tests: FailedTaskLifecycleIntegrationTest (20), FailedTaskControllerIntegrationTest (16), FailedTaskSecurityIntegrationTest (12)

### M8-4: Personal Tasks, Task Detail, Dashboard (commits 167429c ~ 64443ea)
- V24_3 migration: work_item business_domain column
- TaskQueryPort SPI: AgentRunTaskQueryPort, WorkflowTaskQueryPort, ImportBatchTaskQueryPort；状态/version 规范化并校验 Tenant/Community。
- TaskQueryService + TaskController GET /tasks/{taskId}；ROLE-004 按 assignedRepairerId、ROLE-005 按有效房屋绑定、多角色并集授权。
- WorkItemQueryService + WorkItemController GET /my-work-items；ROLE-004 本人范围与多角色并集，列表和 total 同口径。
- Dashboard 六项 Contributor：pendingWorkItems、overdueWorkOrders、pendingApprovals、activeDisputes、pausedAgents、arrearsSummary。
- DashboardQueryService 在事务入口注入 RLS GUC；失败时六项返回 null，并在 unavailableMetrics 写入六项 RLS_CONTEXT_ERROR，不伪造 0。
- DashboardAndTaskIntegrationTest 25/25、DashboardRlsFailureTest 1/1、WorkItemControllerIntegrationTest 13/13。
- Independent Review: **Approved**（2026-09-05）。

### M8-5: Audit Query & Authorization (commits 35ae65e ~ 7042db3)
- AuditEventQueryService: SQL-level role-domain predicates, ROLE-004 ownership, SECURITY rules and multi-role union
- AuditEventController: GET /audit-events, GET /audit-events/{eventId}
- AuditEventResponse: JSON object context; actorId UUID boundary validation
- AuditEventQueryIntegrationTest: 26 tests
- Independent Review: **Approved** (2026-09-05); see `evidence/P009-M8-5-evidence.md`

### M8-6: Frontend Pages (commits 4003a39 ~ 41d2996)
- PAGE-AGT-002: AgentControlPage.vue (Controls + Failed Tasks tabs)
- PAGE-AUDIT-001: AuditEventPage.vue (filters, detail drawer, navigation)
- PAGE-HOME-001: AdminHome.vue (dashboard metrics, navigation)
- PAGE-OWN-001: OwnerHome.vue (overdue bills, active work orders, unread messages)
- Owner dashboard summary API, V24.4 unread marker and concurrency-safe read clearing
- Independent Review: **Approved** (2026-09-05); see `evidence/P009-M8-6-evidence.md`

### M8-7: Security Matrix & Golden Scenario (commits dafb3d8 ~ f5f94b2)
- TEST-SEC-006/007/008: human, Worker HMAC and Agent Tool authorization matrices
- TEST-REL-001/002/003: idempotency, failed-task lifecycle, no-side-effect rejection and correlationId audit chain
- TEST-SM-009/010: approval and FailedTask state machines
- TEST-E2E-001: Mock Gateway ten-step golden scenario using real HTTP and Tool Pipeline paths
- Independent Review: **Approved** (2026-09-06); see `evidence/P009-M8-7-evidence.md`

### P010 Automated UAT Closeout (`e71b628`, 2026-09-12)

- P010-02：管理端工单详情接入 `PENDING_INSPECTION → CLOSED/IN_PROGRESS`，覆盖 ROLE-001/002、ROLE-003 拒绝、409 状态冲突和重复操作无额外事件。
- P010-04：OwnerAccountResponse 列表/详情返回当前真实绑定；集成测试验证其他业主和跨 Tenant 房屋不泄露。
- P010-05：回复来源保持真实 articleId/title/snippet 数据链，自动测试通过；人工页面展开确认待执行。
- P010-06：管理端/维修端增加退出；首轮实现成功后清理状态并返回登录页，失败时也清理本地状态。该失败语义经后续独立 Review 判定有旧 Session 恢复风险，已由 `881f9dd` 取代，见下一节。
- P010-07：业主新建工单入口及提交可靠性自动测试通过；人工入口检查待执行。
- P010-08：首轮修正 `.env.example`、JDK 17、Windows TEMP、Docker `--pull never` 和 Redocly 排障；但 Runtime 默认连接仍为 migration_role，且 agent_role 权限未就绪。该缺口由后续独立 Review 发现并由 `881f9dd` 修复，见下一节。
- 本节是自动化证据，不替代 TEST-UAT-001 人工浏览器结论。

### P010 Independent Review Follow-up (`881f9dd`, 2026-09-12)

- 数据库身份：migration_role 仅在启动期执行 Checkpoint DDL/授权；活跃 Runtime 数据库连接为 agent_role。实查 agent_role Checkpoint DML=true、Schema CREATE=false、连接 property_app 被拒绝。
- 注销：成功路径失效 Session、清本地状态并回登录页；失败路径保留认证状态并提示重试，不触发旧 Session 自动恢复。
- OwnerAccount：列表整页批量查询绑定和房屋名称；单元测试验证批量查询一次，集成测试继续覆盖真实数据与跨 Tenant 隔离。
- 完整门禁：Java 693/693、Python 113/113、Web 95/95；服务健康检查全部 UP。
- 代码 follow-up 独立复审：**Approved**，0 Blocking/P1/P2。
- 文档 follow-up 独立复审：**Approved**，0 Blocking/P1/P2；首轮 SHA 历史与当前结论已分离。

## Known Issues
1. Java 测试 JVM 关闭 Testcontainers 后，Spring Session 清理线程偶发输出已关闭连接日志；不计为测试失败，当前 Maven 汇总为 693/693、BUILD SUCCESS。
2. 真实 API/Agent 黄金链路已执行；P010-01/03 当前代码同一业主连续两轮客服对话于 2026-09-10 通过（对话 `6d2d2f0b-da39-4585-9817-f5b7ac7a8c47`，两轮均 `query-context → knowledge-search → reply-message`，AgentRun `SUCCEEDED`，无 `failed_task`）。八项问题的代码与自动验证均已完成，但 Chrome/Edge 页面、权限错误、移动布局、缴费承诺、真实降级、录屏和签字仍需验收人手工完成。P009 在完整浏览器 UAT 完成前保持 Active，不归档。
