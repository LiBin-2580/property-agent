# P009 M8 Evidence

**Date:** 2026-09-10
**Branch:** feat/m8-agent-governance-operations
**HEAD:** 本轮 UAT 修复提交（以 Git HEAD 为准）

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
- `check:client`, `typecheck:web`, `lint:web`, `test:web`（92/92）、`build:web`: **PASS**。

## Runtime and Live UAT Integration

- Runtime pytest: **91/91 PASS**.
- DeepSeek OpenAI-compatible gateway via local proxy: real model call **PASS**.
- Customer Service chain: AgentRun `SUCCEEDED`; `query-context`、`knowledge-search`、`reply-message` all `EXECUTED`.
- Normal repair: real Agent Tool created a `NORMAL / PENDING_ASSIGNMENT` work order.
- High-risk repair: gas-leak safety rule produced `L3_RISK` work order and pending `L3_CASE`; no automatic high-risk execution.
- Work-order approval: unauthorized role rejected; approved assignment advanced to `PENDING_ACCEPTANCE` with an `ASSIGNED` record.
- Collection dispute: `OPEN -> SERVICE_RESOLVED -> RECOVERY_PENDING -> CLOSED`; collection task `ACTIVE -> PAUSED -> ACTIVE`.
- Recovery guard: suggestion before `SERVICE_RESOLVED` returned `409 STATE_CONFLICT`; ROLE-001 approval rejected, ROLE-003 approval succeeded.
- UAT data used fictional local-only objects. The initial dispute fixture omitted `relatedWorkOrderId`; setup backfilled only that association, while every business-state transition used real APIs/events.

## OpenAPI
- `npm run check:openapi`: **PASS** (valid, 72 warnings)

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

## Known Issues
1. Java 测试 JVM 关闭 Testcontainers 后，Spring Session 清理线程偶发输出已关闭连接日志；不计为测试失败，最终 Maven 汇总为 680/680、BUILD SUCCESS。
2. 真实 API/Agent 黄金链路已执行；P010-01/03 当前代码同一业主连续两轮客服对话于 2026-09-10 通过（对话 `6d2d2f0b-da39-4585-9817-f5b7ac7a8c47`，两轮均 `query-context → knowledge-search → reply-message`，AgentRun `SUCCEEDED`，无 `failed_task`）。后续 follow-up Review 修复确定性路由、共用 L3 清单、回答禁重试和检索安全边界，三轮独立复审最终 Approved。UAT 期间另修复 HTTPX 误读 Windows 系统代理导致本机 Java 502（未显式代理时 `trust_env=false`）。Chrome/Edge 其他页面、权限错误、移动布局、缴费承诺和录屏仍需验收人手工完成。P009 在完整浏览器 UAT 完成前保持 Active，不归档。
