# P009 M8 Evidence

**Date:** 2026-09-14
**Branch:** feat/m8-agent-governance-operations
**Code commit:** `1dad1c3`（M5/M6/M7 跨模块联动修复）
**Current UAT follow-up:** Review Approved（5 P1/2 P2 已关闭）；代码提交见本分支最新提交

## 最新 Runtime 专项状态

后续审查发现 `881f9dd` 仍把迁移凭据留在服务进程，且存储故障健康检查误报成功（2 P1/1 P2）。本轮修复已自动验证，独立复审已 Approved，详见 `evidence/P010-runtime-boundary-fix.md`。以下 Approved 与测试数字保留为各提交的历史记录。

## M5/M6/M7 跨模块联动审查（Approved）

审查以当前实现和可执行测试为准，旧 evidence 中“等待后续接线”的记录只作为线索。初始发现及修复如下：

1. **P1 — 审批目标类型错配：** Collection 审批原先固定写入 `collection`，导致按 `collectionTask` 失效催缴函审批时无法命中。现已显式映射 `COLLECTION_RESUME → serviceDispute`、`COLLECTION_LETTER_SEND → collectionTask`。
2. **P1 — 恢复建议孤儿状态：** `markRecoveryPending` 原先吞掉审批创建异常。现已让状态转换、版本校验和审批创建保持同事务，任一步失败整体回滚。
3. **P1 — 非批准终态未回退：** 恢复审批拒绝后原先停在 `RECOVERY_PENDING`。现由 approval 发布公开终态事件，collection 在同一事务提交前将 `REJECTED/RETURNED/WITHDRAWN/EXPIRED/INVALIDATED` 回退为 `SERVICE_RESOLVED`。
4. **P1 — 暂停边界过早解除：** 原查询漏掉 `SERVICE_RESOLVED`。现将 `OPEN/SERVICE_RESOLVED/RECOVERY_PENDING` 全部视为未关闭争议，每日扫描在创建任务前和提醒前双重检查并维持房屋级暂停。
5. **P2 — 关联工单对象边界缺失：** 创建争议现通过 workorder 公开端口验证工单属于同 Tenant、Community 和 Unit。
6. **P2 — DAY_30 弱断言：** 回归现断言真实 `collectionTask` 审批的 target/status，并验证取消账单后变为 `INVALIDATED`。
7. **复查新增缺口：** 执行器校验的 `VERSION_CONFLICT` 原先不使审批失效；批量过期先查后批量更新可能对并发中未实际更新的记录发布终态事件。现已统一状态/版本冲突失效逻辑，批量过期逐条条件更新且仅对成功更新记录发布事件；恢复执行器仅接受 `RECOVERY_PENDING`。
8. **首轮独立复审 2 P1：** `closeDisputeAndResume` 原先忽略乐观锁更新失败并继续恢复任务；每日扫描的串行双查询无法封闭并发创建争议窗口。现以 `RECOVERY_PENDING + expectedVersion` 原子条件关闭，成功后才批量恢复 `pausedReason=DISPUTE` 的任务；新增 Tenant+Unit 事务级 advisory lock，统一覆盖争议创建/关闭、每日扫描、公共提醒 claim/send 与催缴函执行。
9. **第二轮复审锁顺序 P1：** approve 原先先更新争议再更新审批，reject/return 先更新审批再由事件更新争议，可形成行锁环路。现所有人工决策先 `SELECT ... FOR UPDATE` 锁审批行并复核 `PENDING/version/expiry`；业务冲突的审批失效在外层回滚释放锁后进入 REQUIRES_NEW，过期则在已锁事务中提交 EXPIRED 后返回 409。真实 approve-vs-reject 强制交错在修复前稳定得到 PostgreSQL deadlock，修复后 approve 成功、reject 返回业务 409，审批 APPROVED、争议 CLOSED、任务 ACTIVE。
10. **第三轮复审 2 P1：** 过期 approve 原先在 expiry 检查前创建 RUNNING，因 no-rollback 与 EXPIRED 一起提交；全局审批行锁又与工单取消/驳回的“工单行 → 审批行”形成反向锁序。现先只读检查 completed replay，再校验 PENDING/version/expiry，最后创建新 RUNNING；审批行长期锁仅用于会由终态事件反写争议的 `COLLECTION_RESUME`。expired approve 回归确认 EXPIRED、争议回退且 Key 无记录；工单 cancel-vs-approve 强制交错确认取消 200、审批 409、最终 CANCELLED/INVALIDATED 且无 assignment。
11. **第四轮独立复审：** 代码 Approved，0 Blocking/P1；唯一 P2 为 CURRENT 内部旧 P009 版本和旧 Java 基线。CURRENT 修正后，独立文档复核 Approved，0 Blocking/P1/P2。最终代码提交为 `1dad1c3`。

自动验证：早期修复和前三轮复审的 P1 均由新增测试先稳定复现。最终 Approval/Collection/WorkOrder 专项 77/77，两条新增 P1 回归分别 1/1，`mvnw.cmd -q clean verify` 705/705，0 failure/error/skipped，生成最终 JAR；`git diff --check` 通过。完整门禁期间的 Spring Session/Testcontainers 清理日志和 Surefire 退出清理提示未形成测试失败，Maven 退出码为 0。

当前跨模块代码与文档结论均为 **Approved**。桌面、移动端、Chrome/Edge、真实降级、缴费承诺登记与确认已通过；P010-12 到期生产接线已自动验证，真实日期人工复核、录屏和签字仍为 Pending，P009 不归档，不进入 M9。

## 2026-09-13 桌面 UAT follow-up

- 三端桌面页面、Chrome/Edge、权限错误、真实 MiMo 失败/恢复、工单闭环与缴费承诺均通过人工页面验证；移动端、正式录屏和签字仍 Pending。
- 修复治理页固定操作列遮挡和审计筛选选择框过窄，并增加 Web source-contract 回归。
- 缴费承诺由 CUSTOMER_SERVICE 父 Run 通过 `handoff-collection` 幂等登记 COLLECTION 子 Run；Java 校验父 Run 类型、原始 conversation/message 绑定，并继续以数据库 AgentRun 类型执行工具授权与审计。
- Collection 子图使用当前原始消息作为事实来源，规范化中文/ISO 日期和金额；Java 拒绝承诺金额超过账单未缴余额。
- 真实证据：父 Run `2a88540c-bd96-42e6-896c-dccbfd421154`、子 Run `68cd6008-8527-4a6b-aa29-1df0e7fa02c3` 均 `SUCCEEDED`；PaymentPromise `dbacdb0c-89db-4599-8d3d-8021d53f3d90` 关联 `BILL-20260913-000003`，日期 `2026-10-20`、金额 `221.25`。
- 承诺当前为 `RECORDED`，账单仍为未缴且余额未改变；到期 WorkItem 尚未到触发日期，本轮只沿用既有 Worker 自动测试，不改时钟或数据库伪造人工证据。
- Runtime：pytest 128/128、ruff、mypy 通过；最终日期优先级 follow-up 专项 2/2、ruff、mypy 再次通过。
- Web：typecheck、lint（0 error/43 个存量 warning）、98/98、build 通过。
- Java：首次 `mvnw.cmd -q clean verify` 运行 710 项，其中未改动的 `WorkerFailedTaskLifecycleIntegrationTest` 两项时序断言失败；该类随即单独复跑 3/3。第二次完整 `clean verify` 710/710、0 failure/error/skipped，生成 `server-0.1.0-SNAPSHOT.jar`。清理阶段 Spring Session/Hikari 日志仍存在，但 Maven 退出码为 0。
- OpenAPI v1.1.6 有效（72 个存量 warning）；生成 Client 重生成无漂移，`check:client` 通过；`git diff --check` 通过。

## 2026-09-14 UAT follow-up Review

- 首轮结论 **Not Approved（5 P1/2 P2）**：交接/承诺绕过 conversation ControlGate；来源字段可选且请求未绑定持久化 Run；账单-房屋可错配；ToolResult `REJECTED` 未传播失败；多账单固定取首项；日期/金额多事实误选；索引/追踪传播滞后。
- 每项代码问题均先以最小回归稳定复现：人工接管原返回 200 并写入、来源错配原写入承诺、房屋错配原写入承诺、结构化拒绝原无 `last_error_code`、多账单原选择首项、单一账单到期日原被当作承诺日。
- 修复后，交接和承诺均传 conversationId 进入 ControlGate；来源与账单为必填并在幂等 claim 前绑定 Run；unitId 仅作账单一致性断言；billNo 精确匹配且歧义 fail closed；非 EXECUTED ToolResult 使 Run 失败。
- Java 受影响专项 `AgentToolE2EIntegrationTest` 30、`AgentToolContractIntegrationTest` 24、`CollectionIntegrationTest` 47，共 101/101；跨 Tenant + Worker follow-up 4/4；最终 `clean verify` 714/714，0 failure/error/skipped，JAR 生成。
- Runtime 133/133、ruff、mypy；Web 98/98、typecheck、lint（0 error/43 warning）、build；OpenAPI v1.1.6、Client、`git diff --check` 通过。
- 最终结论：**Approved，0 Blocking/P1/P2**。移动端、承诺到期人工跟进、录屏和签字不在本次 Review 关闭范围。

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
- M5/M6/M7 第三轮 follow-up `mvnw.cmd -q clean verify`: **705/705 PASS**, 0 failures, 0 errors, 0 skipped，BUILD SUCCESS（2026-09-12）；Approval/Collection/WorkOrder 专项 77/77，详见本文件的跨模块联动章节。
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

### P010-11 缴费承诺确定性确认（2026-09-14）

- 实查旧对话 `de745265-dd80-4681-80c4-4e785b12fe2b`：首条普通咨询有 Agent 回复，随后 5 条缴费承诺仅有 OWNER 消息；新普通咨询 7 秒内回复，定位为承诺工具缺少确认副作用而非前端轮询。
- `record-payment-promise` 先读取来源对话可信房屋并约束目标账单，再由 Java ToolPipeline 在同一事务写 PaymentPromise 和原对话确定性确认；模板只取可信 billNo、承诺日期和非空金额，不调用模型，也不扩大 COLLECTION 的通用 reply-message 权限。
- 回归覆盖：同租户跨房屋返回防枚举 404 且零承诺/零确认、成功新增一条确认、同幂等键不重复、确认服务 503 时承诺整体回滚、金额超限无确认、ROLE-005 详情 API 可见且对话为 WAITING_OWNER。
- 验证：CollectionIntegrationTest 49/49；Agent Tool E2E + Collection Security exit 0；完整 `npm run verify` 通过——Java 716/716、Python 130/130、Web 101/101，OpenAPI/Client、ruff、mypy、typecheck、lint（0 error/43 个存量 warning）和 build 全绿。
- 真实冒烟：使用公开 API 创建独立 SMOKE 房屋/账单，业主消息触发真实客服→财务追缴 Agent 链路；约 11 秒后详情 API 返回唯一确认，`processingState=RESULT`、`status=WAITING_OWNER`。Chrome 390×844 页面确认文本可见，证据见 [`screenshots/P010-11-payment-promise-confirmation-20260914.png`](screenshots/P010-11-payment-promise-confirmation-20260914.png)；临时财务账号已停用。
- 演示库同一房屋已有 `RECORDED` 承诺，保留其 2026-10-20 到期证据，不取消或直改数据库制造第二次页面成功。

### P010-12 缴费承诺到期生产接线（2026-09-14）

- 红灯：`CollectionIntegrationTest#dailyScan_transitionsOverduePromiseAndCreatesSingleFollowUpWorkItem` 调用真实 daily scan 后期望 `DUE`，实际仍为 `RECORDED`；源码检索确认生产无 `transitionDuePromises()` 调用。
- 修复：`CollectionDailyScanServiceImpl.handle()` 在账单提醒扫描前调用到期转换；异常直接使当前 WorkflowTask 失败并进入既有重试链，避免静默漏跟进。
- 绿灯：同一测试执行两次扫描后状态 `DUE`、followUpTaskId 非空，`promise-due:{tenantId}:{promiseId}` 仅 1 条 WorkItem。
- Review 并发红灯：daily scan 暂停在 WorkItem 创建前时，缴费可越过并先提交，扫描随后遗留 `PENDING` 待办。
- Review 并发绿灯：承诺行锁使缴费等待扫描；释放后最终承诺 `FULFILLED`、WorkItem `DONE`，并产生 `WORK_ITEM_COMPLETED` 审计。Collection 51/51、受影响 65/65。
- 完整门禁：Java 718/718、Python 130/130、Web 101/101；OpenAPI/Client、ruff、mypy、typecheck、lint（0 error/43 个存量 warning）和 build 全绿。

## Known Issues
1. Java 测试 JVM 关闭 Testcontainers 后，Spring Session 清理线程偶发输出已关闭连接日志；不计为测试失败，当前 Maven 汇总为 718/718、BUILD SUCCESS。
2. 真实 API/Agent、桌面/移动页面和 P010-01～12 自动验证均已完成；仅承诺到期真实日期人工复核、正式录屏和签字仍需验收人完成。P009 在这些人工证据完成前保持 Active，不归档。
