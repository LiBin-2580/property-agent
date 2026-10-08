# 任务级 Child Spec：P016-B01-C03 批量工单分派
> 状态：已完成 | 2026-09-29

## 目标、范围与关联

- **父 Spec / Phase / Candidate：** `tasks/completed/P016-B01-work-orders.md` / Phase 5（W4）/ P014-API-22.b。
- **目标：** 保留 22.b 已确认的逐项业务规则，将超过 P95 门槛的同步批量执行改为可靠异步受理与 Worker 处理；为批量任务实现已批准的自动上限后最多 3 次人工 Retry 闭环，同步方案性能未达标的实现事实继续保留。
- **Out of Scope：** 批量改变 L1/L2/L3 风险判断、批量改写工单状态、改造通用 Worker 的全局重试策略（除非另行批准）、引入 Redis/消息代理/新生产依赖、以原型作为授权依据；不进入 P016 后续 Batch。
- **当前实现：** OpenAPI v1.1.17 与生成 Client 已同步；V25/V26 两张 FORCE RLS 批次表、异步原子登记、Worker/逐项 `REQUIRES_NEW`/审计/进度查询与 reason payload tombstone 清理、管理端批量入口及失败任务批次关联已实现。V27、FailedTask 独立计数、批次类型白名单、响应字段及前端 0/3→3/3 已实现。新 Retry 策略通过 3 次上限、第四次拒绝、并发单名额、任务类型隔离和 attempts 不变测试；Java 相关回归 62/62、并发边界专项通过，Web 143/143、typecheck/lint/build、OpenAPI lint 和生成 Client 确定性检查通过。`check:client` 因与 HEAD 比较时发现本工作区已有预期 Client 差异而非零退出；重新生成前后哈希一致。同步版 20 项实测 P95=3232ms，超过 1 秒门槛。负责人已批准 reason 生命周期及最多 3 次人工 Retry。

## Candidate 当前事实与依赖

| 核查项 | 当前事实 / 依赖 |
|---|---|
| Roadmap 前置 | B01 Phase 1–4 已完成；22.a 单笔创建/派单 UI 已实施。当前只定义 Phase 5 的 22.b，不重开已完成 Phase。 |
| 契约与 Client | `assignWorkOrder` 仍使用 `Idempotency-Key` + `If-Match`；OpenAPI v1.1.17 Active，FailedTaskResponse 增加人工计数/上限字段；生成 Client 尚未同步本次字段。 |
| Backend | 批量协调器、ROLE-001 门禁、NORMAL 风险重验、单项事务与 AuditEvent 已实现；行锁冲突映射和审计失败恢复已由集成测试验证。 |
| Database / 幂等 | V25 保留原定义；V26 forward-only Migration 已新增并通过；本次仅新增 V27 forward-only 增加 FailedTask 独立计数/上限字段及 CHECK，旧行默认 0/0；不修改 V24_2、V25、V26。 |
| 安全与事件 | Tenant/Community 取可信登录上下文；RLS 已是安全边界；AuditEvent 使用 `OperationsEvent` + BEFORE_COMMIT Listener + `AuditEventService.append` 同事务链路，不能调用会独立提交的 `appendIsolated`。 |
| 其他依赖 | 复用现有 PostgreSQL `workflow_task` / `WorkerDispatcher`，不新增 Agent Runtime、Worker 基础设施或角色，不改变 `STATE-WO-001`；使用现有生成 Client 工作流、PostgreSQL Testcontainers、Web 工单页与既有质量门禁。 |
| 人工 Retry 策略 | ADR-019 已 Active：仅 `batch_work_order_assignment` / `WORKFLOW_TASK` 可绕过 FailedTask 的自动 attempts 检查；最多 3 次/同一 FailedTask 链，计数独立且每次提交事务递增。AgentRun 和其他任务仍按原策略。 |

## 业务与安全语义

| 项目 | 已确认事实 | 待决问题、权威来源与解阻条件 |
|---|---|---|
| Actor / 权限 | 负责人确认仅 ROLE-001 可发起；单笔 `assignWorkOrder` 的 ROLE-001/002 范围不自动扩展到批量入口。仍按当前可信 Tenant/Community 校验 | 无角色待决；OpenAPI 需明确批量 operation 仅 ROLE-001 |
| 对象与状态 | 负责人确认每批 1–20 项；仅同一 Tenant/Community 下 `PENDING_ASSIGNMENT` 且风险为 `NORMAL` 的工单。每项仅使用该工单现有推荐维修人，不允许批量输入任意维修人。每项继续遵守 `STATE-WO-001`、FR-WO-005/006；L2/L3 风险不进入批量入口 | 已批准：每项 `version`、必填 `reason`、可选 `expectedCompletionAt`；服务端提交时重验状态/风险/推荐人。结构重复 ID 整批拒绝；业务不可见对象逐项以 NOT_FOUND 隐藏存在性 |
| 全成 / 部分成功 | 负责人确认逐项独立结果；一项失败后继续处理其余项；已成功项不回滚、不自动补偿 | 已批准：结构无效整批 400，业务失败逐项返回 HTTP 200 封套；结果含稳定错误码及安全说明，顺序与请求一致 |
| 冲突 / 并发 | 负责人确认每项携带自己的版本；陈旧版本只拒绝该项，不覆盖状态，也不阻止后续项。仍遵守单笔乐观锁 | 页面提交所选行当前 `WorkOrderResponse.version`；服务端逐项重验。陈旧版本使用既有 `VERSION_CONFLICT`，状态/风险/推荐人不可用使用 `STATE_CONFLICT`；均作为该项 FAILED，按输入顺序继续。不同批次竞争同一版本时由数据库乐观版本保证至多一项成功 |
| 幂等 | 负责人确认稳定批次键和逐项键；同键同载荷遵守既有重放语义，同键异载荷冲突。每项不得因为批次部分成功而重放副作用 | 已批准：独立批次/项记录，批次头 PostgreSQL 行锁排斥同键协调；运行中 409 `TASK_IN_PROGRESS`+batchId；进程中断后原键/载荷续跑；显式重试终态失败项使用新批次键和逐项键；RUNNING 不清理，COMPLETED 后保留 24 小时 |
| 事务 / 补偿 | 负责人确认每项独立事务；失败不阻断后续项；已提交项不回滚/不补偿。批量路径必须逐项复用单笔风险门禁 | 已批准：短事务登记批次/项，协调器锁头行；每项独立 Spring Proxy `REQUIRES_NEW`。成功写与单项幂等、WorkOrderEvent、AuditEvent、SUCCEEDED 同事务；已分类失败的错误、AuditEvent、FAILED 同事务。任一审计/结果写失败暂停批次并保留 PENDING |
| 错误 / 重试 | 单笔已有 ProblemResponse/409；批量失败以逐项结果呈现，批次键和逐项键在安全重试时保持稳定 | 已批准：结构错误整批 400；同键异载荷 409 `IDEMPOTENCY_CONFLICT`；同键并发执行 409 `TASK_IN_PROGRESS`+batchId；不存在/跨 Tenant 或 Community 逐项统一 `NOT_FOUND`；同载荷原键用于传输重试/恢复，终态失败新意图必须换新键 |
| 审计 | 负责人确认每项独立审计；某项审计失败时只回滚该项。沿用 WorkOrderEvent 与 append-only AuditEvent，不允许无审计成功 | 已批准：成功项与已分类失败尝试都写 AuditEvent，`correlationId=batchId`，context 仅放非敏感项标识；AuditEvent 与该项终态同事务。审计写入失败时不得标记终态并暂停恢复。现有 `assignWorkOrder` 缺 OperationsEvent 是待补实现 |
| reason 生命周期 | 现有单笔派单会持久化业务理由；批量进度不得回显 reason，Worker 和既有 Retry 必须能恢复原文 | 负责人已接受 ADR-018：WorkflowTask payload 暂存原文；不写入批次表、响应、AuditEvent context、日志、lastError 或错误文本；批次 COMPLETED 事务清除全部关联原/Retry payload。未完成批次可能无固定期限保留；既有 Assignment/Event 保留原文 |
| Agent 边界 | 负责人确认批量仅是 ROLE-001 人工入口；L3、L2 风险对象排除在请求范围外。既有 Agent 工具无批量 operation | 禁止调用 Agent 私有工具、批量批准或绕过已有单笔服务端门禁；普通风险对象逐项仍经过现有服务端校验 |
| 跨服务 / Database | 当前单笔路径由 Java `workorder` 模块公开 API 承载；批量规则不新增工单主状态 | 已新增 V25 `work_order_assignment_batch` 与 `work_order_assignment_batch_item` 两表，均 Tenant/Community `FORCE RLS`；批次键唯一，逐项键沿用现有 Tenant 范围幂等记录；当前同步实现从创建起保留 24 小时。异步方案需 forward-only Migration 放宽 `expires_at NOT NULL`，完成时设置两表同一过期时间，并把清理限定为已到期 COMPLETED 批次；Migration 编号执行时按当前最高版本核对，不能改写 V25。 |

## 契约与实现影响

- **产品文档传播：** reason 生命周期决定已记录于 Active ADR-018，并传播至 PRD、Product Design、Domain Model、System Design、OpenAPI、Quality Spec 和 Traceability Matrix；批次表/响应与 WorkflowTask payload 的边界和无固定期限保留风险明确。
- **OpenAPI / Client：** OpenAPI v1.1.17 Active 定义批量接口及 `FailedTaskResponse.manualRetryCount/manualRetryLimit`；仅批量派单最多 3 次人工 Retry，其他任务类型不变。Client 按“契约→生成”更新，随后以生成确定性检查验证。
- **Backend：** `TaskHandler.manualRetryLimit()` 默认 0，批量分派 Handler 返回 3；Worker 将该可信上限传给 FailedTask 注册。Operations 按持久化 `manual_retry_count/limit` 原子门禁及计数，禁止只按 taskType 字符串由客户端控制；保留失败任务授权、If-Match、幂等及审计。不得跨模块访问内部 Repository。
- **Frontend：** `WorkOrderListPage.vue` 承载 ROLE-001 选择、确认和按输入顺序结果视图；复用现有工单行/推荐维修人/版本信息。逐项展示成功/失败、安全错误说明及恢复状态；结构错误展示整批错误；处理中用 batchId 查询；终态业务失败的显式新尝试生成新批次/逐项键；不展示 L2/L3 延后审批或人工处理结果。`apps/web/src/admin/agent/AgentControlPage.vue` 按 `correlationId=batchId` 显示 FailedTask 与批次关联并复用现有 Retry。不得向 ROLE-002/003/004 开放批量入口。
- **Database：** `idempotency_record` 为 `(tenant_id,key)` 主键、单条 JSONB 响应，现有工单重放代码假定响应可提取工单 UUID，不能单独承载整批逐项结果。已批准独立批次头/逐项表：头存 tenant/community、batchId、key、canonical request hash、requested_by、状态和时间；项存 batchId、position、workOrderId、version、item key、状态、安全错误码/说明和时间，均不含 reason。逐项业务终态响应引用既有幂等响应。reason 仅暂存于 WorkflowTask payload，批次完成时须原子清除该批所有关联任务中的 reason。异步实现需新增 Flyway forward-only Migration，将 V25 两张表的 `expires_at` 放宽为 nullable 并验证 FORCE RLS、唯一约束、完成时设置统一过期时间和仅清理到期 COMPLETED 批次。
- **V27：** 新增 `failed_task.manual_retry_count/limit`，默认 0/0，CHECK 限制 `0<=count<=limit` 且 limit∈{0,3}；旧数据无需推算人工次数。Migration 必须验证空库升级、从 V26 增量升级、RLS 下查询/更新和约束拒绝越界。

## 已批准的异步 Worker 设计

负责人于 2026-09-29 确认本节最终设计并通过本轮 Review。设计复用现有 `workflow_task`、`WorkerDispatcher`、`WorkflowTaskApplicationService`、ADR-010 和 System Design §§7.2/8.2/10.1。

- **事务/登记：** POST 先做纯结构校验及身份/角色校验，再在一个短数据库事务中创建批次头、全部 PENDING 项和一个 `workflow_task` 任务。`WorkflowTaskApplicationService.enqueue` 依赖调用方业务事务，需确认同一 Spring 事务确实覆盖批次记录与 task insert；提交后 Worker 才可见任务。任务 payload 放 schema version、batchId 和逐项执行命令（含原始 reason）；租户/社区从 WorkflowTask 可信列还原，不接受用户控制的 Tenant/Community。原文不进入批次/项、响应、AuditEvent context、日志、lastError 或错误文本。
- **受理响应：** 新批次与 WorkflowTask 在同一事务可靠登记后返回 202 `BatchWorkOrderAssignmentResponse`（batchId、RUNNING、所有项 PENDING、`expiresAt=null`）。同键异载荷仍 409；同键已有 RUNNING 任务返回 `TASK_IN_PROGRESS`+batchId 409；已完成重放 200 最终结果。POST 受理 P95≤1 秒；GET 遵循 System Design §15.1 通用查询目标。
- **Worker 执行：** 批量 TaskHandler 位于 workflow 模块（方案 Z 解环），以现有 WorkflowTask tenant/community 上下文建立 RLS，按批次头行锁串行协调；逐项继续调用独立 `REQUIRES_NEW` 执行器，原子提交业务写、WorkOrderEvent、AuditEvent 和逐项终态。Worker at-least-once 重复投递时依赖已持久化终态项跳过，不重复副作用；批次头行锁互斥同批重复 task。GET 继续读取批次事实，不依赖 WorkflowTask 查询。
- **可靠登记检查：** 当前 TaskEnqueueService 声明“同键重复登记由调用方保证幂等”，WorkflowTask 表未证明存在唯一 businessKey 约束。需在实现前验证批次头幂等锁足以避免重复新任务；建议仅新建批次记录的唯一键竞争者插入任务，已存在批次不得再次插入任务，避免依赖未确认的 Worker 表唯一约束。
- **最终失败恢复：** Worker 达最大尝试次数后将 WorkflowTask 标为 FAILED 并登记 FailedTask。复用现有 `WORKFLOW_TASK` FailedTask 来源适配及 `POST /failed-tasks/{taskId}/retry`；沿用现有业务域授权、If-Match、幂等与审计。批次保持 RUNNING、未完成项保持 PENDING；重试创建新 WorkflowTask，保留 `correlationId=batchId` 和含 reason 的原 payload，依批次/项持久状态跳过已完成项并续跑 PENDING 项。不新增角色权限或批量专属重试 API。失败任务页按 `correlationId=batchId` 显示关联提示并提供既有 Retry 操作。因 RUNNING 不按年龄清理且无完成 SLA，任务最终失败时 payload reason 可无固定期限保留。
- **Worker 租约：** 按负责人确认保持现有 30 秒租约，不修改全局 Worker。批次头行锁 `SELECT ... FOR UPDATE NOWAIT` 作为业务单飞屏障；租约到期后重复领取若与原执行重叠，重试方不得越过头锁处理任何 item，只进入现有退避重试；原执行已提交项由 item 终态幂等保护。达到最大尝试后走 FailedTask 人工重试。TEST-WO-009 覆盖暂停超过 30 秒、重复领取、原执行完成/崩溃两种路径，断言最多一次副作用、任务最终可恢复。若运行测试证明该锁不能保证业务单飞或任务恢复，必须停止实施并重新 Review，不得自行改租约或加字段。
- **24 小时清理（语义已批准，实施门禁保留）：** 负责人于 2026-09-29 明确批准：RUNNING 批次及其项不清理；进入 COMPLETED 后统一保留 24 小时，再允许物理清理。`expires_at` 在 RUNNING 时为 null，完成事务内设为 `completed_at + 24 hours`。FailedTask Retry 可在原创建时间 24 小时后发生，因此未完成批次可能长期保留；不得按年龄删除未完成数据，验收需检查长期 FAILED/待恢复任务的积累和可观察性。
- **状态、体验及 SLA：** 批次保持 RUNNING/COMPLETED、逐项保持 PENDING/SUCCEEDED/FAILED；WorkflowTask 最终 FAILED 不改变批次状态，FailedTask 页通过 `correlationId=batchId` 提示关联并调用既有 Retry；批次页查询继续显示持久化的逐项进度。负责人确认不设置批次完成 SLA，也不因无进展时长自动失败；长期待恢复任务保留并进入运营观察。POST 受理 P95≤1 秒只衡量可靠登记响应。
- **审计/隐私/租户：** 每项成功及已分类失败仍要求 AuditEvent 与项终态同事务；审计 context 仅含非敏感项标识，不含 reason；审计写失败保持 PENDING。WorkflowTask 的任务/Retry API 快照不得暴露 payload；禁止记录 payload、reason 到应用日志、lastError 或错误文本。批次完成时与状态转换同事务，通过 `workflow.api` 的窄范围公共 `WorkflowTaskPayloadRetentionService` 按固定任务类型及 `correlationId=batchId` 清除该批所有原始及 Retry 任务 payload 中的逐项 reason；保留只含 schema version、batchId 与 `reasonScrubbed=true` 的 tombstone（墓碑标记）JSON，以便 Worker 在重投时先识别已完成批次并幂等退出。该 API 必须加入调用方现有事务，不得 `REQUIRES_NEW`。后台无 HTTP Session 时须从 WorkflowTask 可信 tenant/community 列建立上下文，FORCE RLS 不得使用全租户旁路。

## Phase 5 子阶段顺序

| 子阶段 | 顺序与工作 | 放行条件 |
|---|---|---|
| 5.1 契约与 Client | **原批次 API 已完成；Retry 字段扩展重开。** OpenAPI v1.1.17 为 FailedTaskResponse 增加 `manualRetryCount/manualRetryLimit`；重新生成 Client 并确认输出稳定 | 契约 lint、Client 生成确定性检查通过 |
| 5.2 Database 与原子受理 | **已完成。** V26 forward-only Migration 放宽两表 `expires_at`；POST 同事务登记批次/项/WorkflowTask；按可信列恢复 Worker Tenant/Community | Migration 升级与 RLS/保留边界测试通过，入队失败整笔回滚，首次请求可靠返回 202 |
| 5.3 Worker 与恢复 | 实现 V27、TaskHandler 默认 0/批量 Handler=3、失败登记、Retry 原子计数与类型隔离；同一 FailedTask 记录贯穿每次恢复和回退。自动 attempts 不得越界 | 初始自动上限失败可 Retry；3 次逐次递增并可恢复；第四次无任务/计数/审计副作用；其他任务类型仍被拒；并发最多消耗 1 个名额 |
| 5.4 Frontend | 更新生成 Client 和 `AgentControlPage.vue`：显示 `manualRetryCount/manualRetryLimit`，3/3 禁用 Retry；批量关联与原权限保持 | 页面测试、typecheck、lint、build 通过；其他任务类型不展示误导性额外次数 |
| 5.5 全量验收 | TEST-WO-009、单笔派单/角色/Tenant 回归、Migration/OpenAPI/Client、typecheck、lint、build 与必要登录态端到端验证；更新本 Spec、P016、CURRENT | 最大尝试恢复、3 次边界/竞争、审计、RLS、24 小时清理、payload 脱敏与无重复副作用均有证据；完成前不关闭 B01 |

每完成一个子阶段先核对 Git diff 和适用测试；任何契约、权限、状态机或产品规则冲突只暂停相应子项并记录 Blocker。全部子阶段验收完成前不关闭 B01、不进入下一 Batch。

## 既有已批准业务/体验决定（异步调度细节按本 Spec 更新）

下述六项中请求字段、逐项结果、幂等、审计、权限、隐私与保留语义继续有效；第 1、4 项中的同步调度/HTTP 完成响应仅为历史方案，已由上文异步执行、202 受理/GET 进度及 FailedTask 恢复规则取代。

负责人于 2026-09-28 批准本节六项决定。2026-09-29 最终确认异步 Worker 恢复设计；当前实现以本 Spec 和 Active 权威文档为准。

### API 与逐项结果

- `POST /work-orders/batch-assignments` 仅 ROLE-001；请求头 `Idempotency-Key` 是批次键，Body 含 1–20 个按提交顺序排列的 item。批次键与每个 `itemIdempotencyKey` 均≤64 字符。每项字段为 `workOrderId`、与详情 `version` 同编码的 `version`、`itemIdempotencyKey`、必填 `reason`、可选 `expectedCompletionAt`；不接受 `repairerId`。批次规范化 hash 覆盖完整请求并保留输入顺序。
- 将格式错误、0/超过 20 项、重复工单 ID、重复逐项键和键长度错误作为整批 400，在任何业务副作用前拒绝。Tenant/Community 从登录态获取，不接受客户端指定。业务性无效（状态、风险、版本、推荐人及对象可见性）逐项分类。
- 对格式合法的批次，资格/状态/版本/无可用推荐人等业务失败按项返回并继续：陈旧版本使用 `VERSION_CONFLICT`，状态/风险/推荐人失效使用 `STATE_CONFLICT`，跨 Tenant 与不存在对象均使用相同 `NOT_FOUND`。工单风险或状态在并发窗口改变时，该项失败，不创建 L2 Approval 或 L3 WorkItem。
- 新批次与 WorkflowTask 原子入队后返回 HTTP 202（RUNNING、逐项 PENDING）；同键处理中返回 409 `TASK_IN_PROGRESS` + batchId，同键异载荷 409 `IDEMPOTENCY_CONFLICT`；已完成批次重放返回 HTTP 200 与按输入顺序排列的逐项结果，部分失败仍为 200。
- 增加 `GET /work-order-assignment-batches/{batchId}`；同 Tenant/Community 的 ROLE-001 不限原发起者可读取。相同批次键已有执行者时，重复 POST 使用 PostgreSQL 行锁 `NOWAIT` 返回 409 `TASK_IN_PROGRESS` 和 `batchId`；GET 返回当前逐项进度。

| 状态对象 | 状态转换（负责人已批准） | 说明 |
|---|---|---|
| 批次记录 | `RUNNING → COMPLETED` | 只有全部 item 有终态结果时结束；进程中断保留 `RUNNING`，同键请求可恢复；不改变 WorkOrder 主状态机 |
| 批次项 | `PENDING → SUCCEEDED / FAILED` | 终态项跳过副作用并重放存储结果；业务冲突写 FAILED 后继续后续项；持久层故障导致无法可靠落结果时中止协调，保留未完成项供安全续跑 |

### 持久化、幂等与中断恢复

- 批次表字段定义：`tenant_id UUID`、`community_id UUID`、`batch_id UUID`、`idempotency_key VARCHAR(64)`、`request_hash CHAR(64)`、`requested_by UUID`、`status RUNNING|COMPLETED`、`created_at`、`completed_at NULLABLE`、`expires_at NULLABLE`；主键 `(tenant_id,batch_id)`，唯一键 `(tenant_id,idempotency_key)`。
- 项表字段定义：`tenant_id UUID`、`community_id UUID`、`batch_id UUID`、`position INTEGER`、`work_order_id UUID`、`requested_version VARCHAR`、`item_idempotency_key VARCHAR(64)`、`status PENDING|SUCCEEDED|FAILED`、`error_code NULLABLE`、`error_detail NULLABLE`、`created_at`、`completed_at NULLABLE`、`expires_at NULLABLE`；主键 `(tenant_id,batch_id,position)`，复合外键关联批次头。RUNNING 时头和项 `expires_at` 均为 NULL；完成事务设置相同的 `completed_at + 24 hours`。逐项键以现有 `idempotency_record` 的 `(tenant_id,key)` 约束防重；响应 DTO 不另存。两表 FORCE RLS 同时校验 tenant/community。需经新增 forward-only Migration 将 V25 两列放宽为 nullable，精确 SQL 类型、索引命名和清理实现交由 Migration 任务按上述契约落实。
- 收到新请求时先用短事务原子登记批次头和全部逐项记录并提交，再由协调事务以批次头 `SELECT ... FOR UPDATE NOWAIT` 独占处理权；已存在记录先比对 canonical request hash，同键异 hash 返回 409。协调器不把所有工单包进一个外层业务事务。
- 每项由独立 Spring Proxy Bean 的 `REQUIRES_NEW` 事务处理：重验 ROLE-001、Tenant/Community、状态、NORMAL 风险、推荐维修人、逐项版本；执行现有派单写入；成功时将 `WorkOrderEvent`、该项 SUCCEEDED 结果及通用 AuditEvent 一并提交。已分类拒绝/冲突不提交工单写，在独立结果事务中将安全错误、FAILED 结果及失败尝试 AuditEvent 一并提交，然后继续下一项。错误码沿用现有：格式错误 `VALIDATION_FAILED`、对象不可见/不存在 `NOT_FOUND`、陈旧版本 `VERSION_CONFLICT`、状态/风险/推荐人冲突 `STATE_CONFLICT`。审计或结果事务失败时均不得标终态，协调中止并留 PENDING 供原键恢复。
- 通用审计使用 `OperationsEvent` → `@TransactionalEventListener(BEFORE_COMMIT)` → `AuditEventService.append`，`correlationId` 关联 batchId，context 只放非敏感的 item 标识；不得调用 `appendIsolated`（REQUIRES_NEW 会破坏“审计失败只回滚本项”的原子边界）。现有单笔派单缺少 OperationsEvent 的代码事实需一并纳入实现文件清单/回归。
- 同键同 hash 且批次已完成时，重放持久化的整批响应，不重复业务副作用；进行中时由 NOWAIT 锁返回 `TASK_IN_PROGRESS`；Worker 退出后租约到期可由现有 Dispatcher 重领，已提交项结果仍在项表，恢复任务跳过已有终态项、继续未完成项。WorkflowTask 达最大尝试后按既有 FailedTask 页面关联并复用 Retry；批次仍为 RUNNING、未完成项仍为 PENDING。无独立 Agent 或补偿任务，不新增专属重试 API/角色/批次状态；批次无完成 SLA，不按时间自动失败。
- 传输层/进程恢复继续使用原批次及逐项键；用户显式再次尝试已终态失败项时创建新批次键和新逐项键。批次头键在 Tenant 内唯一；逐项键沿用现有 `(tenant_id,key)` 幂等唯一域，在 24 小时保留期内不可跨批次复用。
- 原同步实现 20 项 Testcontainers 请求耗时 1519/1779/2403/2802/3232ms，P95（5 样本最大值）3232ms，未达 System Design §15.1 的 1 秒目标；负责人确认改为异步受理。在线 POST 只负责可靠登记，验收 POST P95≤1 秒；GET 遵循 §15.1 通用查询目标，端到端批次完成时间不设 SLA。

### 六项已批准决定记录

负责人已于 2026-09-28 批准以下六项，后续实现不得偏离：

1. 使用两张持久化表及 PostgreSQL 批次头行锁排斥同键并发；执行由异步 Worker 处理，进程中断后持久化逐项状态支持续跑。
2. 增加批次 ID 进度查询；ROLE-001 在同 Tenant/Community 域内不限原发起者读取。
3. 按本 Spec 的逐项字段；结构错误/重复工单或逐项键整批拒绝，业务错误逐项返回。
4. 已处理批次 HTTP 200 部分结果；同键处理中 HTTP 409 + batchId；同键异载荷 409；对象不存在与跨 Tenant/Community 均逐项 NOT_FOUND；显式重试终态失败必须换新键。
5. RUNNING 批次与项不清理；COMPLETED 后保留 24 小时；reason 不写入批次数据和进度响应；允许 WorkflowTask payload 暂存至批次完成后清除，未完成批次可能无固定期限保留；客户端原键/原请求体用于传输级幂等重放。
6. 成功和已分类失败项均单独审计；AuditEvent 与相应逐项终态原子提交。审计写入失败不标终态并暂停恢复。

| Review 决定 | 已批准方案 | 负责人确认 |
|---|---|---|
| 异步逐项运行与恢复 | 两张 RLS 持久表；WorkflowTask 原子入队；头行 `FOR UPDATE NOWAIT`；item 独立 Proxy `REQUIRES_NEW`；中断后 Worker 重领/FailedTask Retry 续跑 | 异步恢复已批准（2026-09-29） |
| 进度读取 | `GET .../{batchId}`；ROLE-001 同 Tenant/Community 可读，不限发起者 | 已批准（2026-09-28） |
| 请求字段/错误粒度 | 每项版本、reason、可选时限和 item key；结构错误/重复 ID 整批 400，业务错误逐项返回 | 已批准（2026-09-28） |
| HTTP / 重试 | 完成批次 200；同键处理中/异载荷 409；NOT_FOUND 隐藏跨租户对象；失败项新意图使用新键 | 已批准（2026-09-28） |
| 记录保留/隐私 | RUNNING 不清理；COMPLETED 后保留 24 小时；reason 暂存 WorkflowTask payload、完成时清除；未完成任务可无固定期限保留 | 负责人接受（2026-09-29，ADR-018） |
| 失败尝试审计 | 成功及已分类失败均审计，审计与终态同事务；失败则保持 PENDING 并暂停批次 | 已批准（2026-09-28） |

原业务决定与最终异步恢复方案已传播至 PRD、Product Design、Domain Model、System Design、OpenAPI、Quality Spec 和 Traceability Matrix；产品规则已冻结，实施风险作为 TEST-WO-009 验收门禁。

## 验证与放行

- **场景解释：** 下列断言依据 Active OpenAPI v1.1.17、ADR-018/019、C03 最终 Review 和 TEST-WO-009；FailedTask 最终失败恢复、页面关联、最多 3 次人工 Retry、reason 暂存/清除与无完成 SLA 已冻结，可按 Phase 实施。
- **必测场景：** 空批次、上限边界、全成功、全失败、混合部分成功、L2/L3 或状态变化项拒绝且无审批/WorkItem 副作用、陈旧版本、重复派单竞争、重复请求、同键异载荷、进程中断/网络超时、成功和失败尝试审计、审计故障暂停、Tenant/角色拒绝、续跑、重复工单 ID 整批无副作用拒绝。
- **回归：** 单笔 WorkOrderIntegrationTest 的 L1/202/幂等/If-Match/状态冲突路径、Agent 风险门禁、WorkOrderEvent/AuditEvent、Tenant/Community 隔离；前端覆盖无数据空态、无选中/提交中禁用、查询/提交 loading、全成功/部分成功/全失败汇总、字段错误、权限错误、网络故障恢复及 success feedback。
- **验收矩阵（已冻结）：**
  - 入参：空数组、21 项、重复 WorkOrder ID/逐项键、缺字段/超过 64 字符键，均整批 400，WorkOrder/Assignment/Event/AuditEvent 无写入。
  - 角色/对象：仅 ROLE-001；ROLE-002/003/004 拒绝；同 Tenant 正常项继续；跨 Tenant 与不存在 ID 同样逐项 NOT_FOUND，不泄露对象是否存在。
  - 逐项规则：1/20 项边界；推荐维修人缺失/不可用、提交时状态或风险改变、陈旧版本分别按批准错误映射，只失败本项并处理后续项；L2/L3 竞态项不得新增 ApprovalRequest 或 WorkItem。
  - 结果：全成功、全失败、混合结果按输入顺序返回，HTTP 200 外层 COMPLETED；失败项不伪报成功，成功项不被回滚/补偿。
  - 幂等/并发：相同 batch key/hash 重放不重复副作用；同键异 hash 409；同键并发 NOWAIT 得 TASK_IN_PROGRESS + batchId，GET 显示已提交项及 PENDING 项；两个不同批次竞争同工单版本时最多一项成功，另项冲突且批次后续工单继续。
  - 恢复：注入中断于批次登记后、成功项事务提交后、失败结果保存后；释放锁后同键同请求恢复，已终态项不再执行，未处理项继续，最终快照稳定。注入 item result/audit 数据库写失败时，不产生无法识别的成功并按确认策略停止/恢复。再注入批次 COMPLETED/清理/任务成功确认之间进程崩溃，确认 reason 清理与批次终态原子回滚或原子提交；提交后收到旧/Retry task 时，Worker 从 tombstone 的 batchId 读取 COMPLETED 并无副作用退出。
  - 审计/数据：AuditEvent 与每个成功 WorkOrder/Assignment/WorkOrderEvent/item SUCCEEDED 同事务；已分类失败的安全错误、AuditEvent、item FAILED 同事务。任一审计或结果写失败则保持 PENDING 并暂停批次；批次头/项、响应、AuditEvent context、日志、错误文本不得有 reason；WorkflowTask/Retry payload 在未完成时保留 reason，完成事务经 workflow 公共 API 原子清除全部关联副本并写入最小 tombstone；成功派单继续按既有规则保存 Assignment/Event reason。验证 RUNNING 数据不清理、COMPLETED 后 24 小时边界、长期待恢复 payload 可观察、连接池占用与锁释放、POST 受理 P95≤1 秒。
- **可观察验收：** 操作者提交批次后逐项看到准确成功/失败；相同键安全恢复后相同项结果不产生第二次派单；ROLE-001 同 Tenant/Community 可查询他人发起的批次；审计日志可按 batchId 关联成功和已分类失败项；审计写入故障时页面不得声称该项终态。
- **Gap Ready：** P015 确认能力缺失且已纳入 P016 路线，可进入业务设计。
- **Design Ready：Ready。** 负责人已通过 ADR-018 确认 reason 范围、WorkflowTask/Retry 暂存、批次完成时清理及未完成任务无固定期限保留后果；FR-WO-014、INV-016、API Contract 和 Quality Spec 已同步，既有 Assignment/Event 持久行为也明确。
- **实现状态：Phase 5.5 验收完成，B01 已关闭。** 负责人确认只对批量派单开放既有 FailedTask Retry 的自动上限后恢复，最多 3 次；不改变通用策略。ADR-019、PRD、Product Design、Domain Model、System Design、OpenAPI、Quality Spec 和 Traceability 已同步。Spec Review 复审通过并保持 Coding Ready；TEST-WO-009 及 Phase 5.5 验收已完成（证据见下条）。
- **已完成实施（Phase 5.1/5.2）：** OpenAPI/生成 Client、V26 Migration、原子受理与 WorkflowTask 入队、RLS/过期时间约束；空库 Migration、入队失败整笔回滚、202 首次受理/200 完成重放/409 处理中、POST 受理性能检查均有自动化证据。Worker、payload 清理/tombstone、前端关联与轮询代码已落地，但其 Phase 验收不因此视为完成。
- **验收结果（Phase 5.5，2026-09-29）：** 补齐 `WorkOrderIntegrationTest` 五项验收用例：RLS 跨 Tenant/Community 数据库级读写隔离与接口级 404 不泄露存在性；Worker 领取后崩溃、租约过期重领后从 PENDING 项续跑；部分提交后中断恢复（成功项与失败结果均不重复写入、无第二次派单）且完成后 payload 全部 tombstone；24 小时清理边界（RUNNING 与长期 FailedTask 不清理、未到期 COMPLETED 保留、到期后由下一次登记物理删除头与项）与 V26 CHECK；L2/L3 风险竞态逐项 STATE_CONFLICT 且不产生 ApprovalRequest/WorkItem。全类 40/40 通过。真实进程端到端在一次性隔离库完成：迁移至 V27 并加载演示种子后，隔离后端接收真实会话登录提交 3 项批量派单，202 → 轮询 COMPLETED、逐项 SUCCEEDED、工单转 PENDING_ACCEPTANCE；同键重放 200 同批次；数据库断言每单仅 1 条派单记录、3 条 `correlation_id=batchId` 审计、payload 已清理且不含 reason。负责人指示不做浏览器视觉验收；隔离库、临时前端配置与验证脚本已清理，常驻演示库未写入。20 项同步 P95=3232ms 超门槛的实现事实继续保留；Phase 5.2/5.3/5.4 的入队回滚、审计故障暂停、3 次人工 Retry 边界/并发/类型隔离、行锁 TASK_IN_PROGRESS 与受理 P95 证据继续有效。
- **全量门禁结果（2026-09-29）：通过。** 首次全量 `mvnw clean verify` 发现 1 项 Modulith 结构验证失败（workorder↔workflow 模块环，`C03-BLK-MODULITH-001`）与 1 项 `MigrationTest` 迁移计数未更新（已修正为 V1~V27=31）。负责人批准方案 Z 解环后：`workorder.api` 新增 `BatchAssignmentTaskPort`（入队/清理业务端口，workflow 实现）与 `BatchAssignmentExecutionPort`（批次状态读取与续跑，workorder 实现），批量 `TaskHandler` 移入 workflow 模块并实现 `workflow.api.TaskHandler`；`BatchWorkOrderAssignmentService` 只依赖端口，不再引用 `workflow.api`。`ModulithStructureTest` 恢复通过，`WorkOrderIntegrationTest` 全类 40/40，相邻 `AgentBridgeIntegrationTest`、`FailedTaskReliabilityIntegrationTest`、`MigrationTest` 合计 40/40，全量 `clean verify` 通过（见 CURRENT 验证状态）。

## Spec Review 记录

- **历史 Spec Review（2026-09-28，确认前）：** 当时仅逐项隔离获确认，审查结论为 Gap Ready；Design/Coding Not Ready。其“其他业务规则待确认”的结论已由下方负责人确认记录取代；原记录保留为历史。
- **本轮 Spec Review（2026-09-28，同步方案，历史）：** 按假设、逻辑缝隙、文件清单、执行顺序、验收可测性和风险完成审查；负责人当时确认通过并要求执行。性能验证未达门槛，原执行授权不覆盖本次异步架构变更。
- **假设合理性：✅** 批次恢复、RLS 和事务依据 System Design §§7.2、8.2、9.1，审计原子性依据 §14 及 `OperationsEventListener` BEFORE_COMMIT 实现；本 Spec 将既有单笔错误码复用到批次逐项错误，不新增错误类型。
- **逻辑缝隙：✅** 已覆盖短事务登记、头行锁、逐项 REQUIRES_NEW、崩溃恢复、成功/失败 AuditEvent 同事务及审计故障暂停；连接池占用、锁释放和性能在本次集成测试验证。
- **文件清单：✅** OpenAPI 已定稿；实施文件包括 `packages/api-client/src/generated/*`、新增 V26/V27 Migration、`workflow.api` payload-retention 公共接口及实现、`workorder.api` 的 `BatchAssignmentTaskPort`/`BatchAssignmentExecutionPort`/`BatchAssignmentPayload`/`BatchAssignmentItemCommand`、`workflow` 模块的批量 TaskHandler 与端口适配器、`workorder` 的登记/协调/逐项事务服务、`WorkOrderListPage.vue`、`apps/web/src/admin/agent/AgentControlPage.vue` 失败任务关联提示、`TEST-WO-009` 后端集成/权限/故障注入及相关 Web 测试。按现有模块 API 边界实现，不跨模块访问内部 Repository。
- **执行顺序：✅** 负责人决定 → Active 产品/领域/System Design/Quality/Traceability 传播 → OpenAPI → 最终 Spec Review/Coding Readiness → Client → Migration/Backend → Frontend → Test；本轮已完成 OpenAPI 与文档，未改 Client 或实现。
- **验收标准：✅** 结构错误零副作用、部分结果、重复键并发、版本竞态、进程中断恢复、成功/失败审计原子性、RLS、隐私和时延均有冻结的 TEST-WO-009 断言。
- **风险识别：✅** 新表/Migration、RLS/存储保留、两连接资源、审计完整性和跨 Tenant 信息隐藏均已登记；故障注入、连接池/锁释放和 P95 是 Coding Phase 的阻塞门禁。
- **历史结论（同步方案，已停止）：** Design Ready、Coding Ready；负责人曾通过完整 Child Spec Review 并授权实施。20 项 P95 超标后，该执行授权不覆盖异步方案，本轮状态以本文“异步方案 Spec Review”及“当前放行状态”为准。
- **负责人 Review：** 2026-09-28，负责人确认 Spec Review 通过并要求直接执行。
- **Retry 规则补充 Review（2026-09-29）：** 假设合理性✅（ADR-019、Active PRD/Domain/System/OpenAPI 一致；不违反 `attempts<=max_attempts`）；逻辑缝隙✅（每次人工提交原子计数，失败回退复用同一 FailedTask，成功 RECOVERED，3/3 后关闭；并发由 version 条件更新防超额）；文件清单✅（V27、TaskHandler、WorkerDispatcher、FailedTask API/实体/Mapper/Repository/Service/DTO、生成 Client、失败任务页和集成/前端测试）；执行顺序✅（产品事实→OpenAPI→Client→Migration/Backend→Frontend→Test）；验收✅（1/3、2/3、3/3、第四次拒绝、并发、其他任务隔离及 attempts 约束均可自动验证）；风险✅（forward-only、默认 0/0、事务原子与类型白名单限制风险）。结论：Spec Review Ready、Design Ready、Coding Ready；实施与全量验收未完成。
- **最终状态：** 负责人于 2026-09-29 确认关闭 B01。批量派单专属最多 3 次独立人工 Retry 已实现并通过边界/并发/类型隔离回归；Phase 5.5 的 RLS、进程中断恢复、24 小时清理、登录态端到端均有验收证据。模块环按方案 Z 解除，Modulith 结构验证和全量 `clean verify` 通过。本 Child Spec 已归档；P015 的 C / Not Ready 保留为 Gap Review 历史分类。

## 负责人确认记录

- **2026-09-28：** 负责人确认原业务规则，并批准六项技术/体验建议。性能实测超标后，负责人进一步选择异步 Worker 作为复审方向；该选择不视为批准全部异步执行细节。
- 决定已传播至 PRD、Product Design、Domain Model、System Design、OpenAPI、Quality Spec 和 Traceability Matrix；OpenAPI 新增两个 operation，未生成 Client、未修改 Migration 或业务代码。
- 执行进度（2026-09-28）：同步版 OpenAPI/生成 Client、V25、批量 Backend/Frontend 已落地；33 项工单集成回归、Web 143/143、typecheck/lint/build、OpenAPI 校验通过。额外 20 项批量测试未达 P95≤1 秒（五次 1519/1779/2403/2802/3232ms），负责人已选择异步 Worker 方向并进入设计复审；未决项见“异步 Worker 方案提案”。
- 代码核查补充：`WorkOrderApplicationService.assignWorkOrder` 当前创建 `WorkOrderEvent`，未发布 `OperationsEvent`；`AuditEventService.append` 加 `OperationsEventListener` 的 BEFORE_COMMIT 链路可提供同事务失败回滚。批量每项审计不能只复用当前时间线事件，需在获批方案及实现中明确补齐通用 AuditEvent。
- **异步方案首轮 Spec Review（2026-09-29，历史结论；保留期 blocker 已获负责人决议）：**
  1. **假设合理性：⚠️** 复用 PostgreSQL `workflow_task`、at-least-once 投递和 Worker 重建 Tenant/Community 上下文符合 ADR-010 与 System Design §§7.2/8.2/10.1；但 TaskEnqueueService 将 businessKey 幂等交由调用方、Worker 30 秒租约且没有已确认的心跳语义，须由测试证明批次锁和任务续跑兼容。
  2. **逻辑缝隙：⚠️（首轮）。** WorkflowTask 最多 10 次失败后进入 FailedTask；提议复用现有 ROLE-001 可用的 FailedTask Retry 端点，保留 batchId correlation 和原 payload，依赖批次头锁及逐项终态续跑。须通过租约过期故障注入证明 NOWAIT 锁能阻止并发副作用和恢复可达。首轮指出创建后 24 小时清理与迟到重试冲突；负责人于 2026-09-29 已批准 RUNNING 不清理、COMPLETED 后保留 24 小时，此项不再是待决 blocker。
  3. **文件清单：⚠️** 除既有批次 API/服务和 Client 外，实施预计涉及 `workorder` 的 TaskHandler、与 `TaskEnqueueService` 的模块 API 调用、列表页 202/进度交互、OpenAPI 生成 Client、Worker/工单集成测试及故障注入；若 Review 决定暴露恢复操作，还需更新权限/审计/API/前端/测试清单。数据库是否需新字段尚未证明，不预设 Migration。
  4. **执行顺序：✅（有条件）。** 先确认并 Active 化 PRD/Domain/System Design/Quality/Traceability，再定稿 OpenAPI；Review/Coding Readiness 后才生成 Client，随后原子入队/Worker Handler 与 Backend，Frontend，最后测试。不得先改同步实现或生成 Client。
  5. **验收标准：⚠️。** TEST-WO-009 提案覆盖首次受理 P95≤1 秒、登记失败回滚、请求/任务重复、30 秒过期并发、Worker 中断、最大重试失败和 FailedTask Retry 恢复；批次完成 SLA 不设定、不作为验收门槛。清理避让未完成批次及错误提示需加可观察断言。
  6. **风险识别：⚠️。** at-least-once、30 秒租约、最多 10 次重试、审计故障、人工恢复和 24 小时清理均有拟定措施，但须经负责人 Review 并由故障注入证据验证。
  **首轮结论（已更新）：** 保留期语义当时 Blocking，已由负责人决定；异步 Spec 仍因失败任务与批次状态呈现、操作人恢复提示、完成 SLA 尚待 Review 而 Design/Coding Not Ready。
- **Spec Review 补充（2026-09-29，负责人确认保留期后）：**
  1. **假设合理性：⚠️。** 复用既有 WorkflowTask、FailedTask Retry 和 ROLE-001 权限边界符合 ADR-010 与当前 API；迁移需把 V25 的两列 `expires_at NOT NULL` 改为 nullable，且不得编辑已存在 V25。该 Schema 变更已由保留语义推导，需纳入 forward-only Migration。
  2. **逻辑缝隙：⚠️ Blocking。** 保留期冲突已解决；仍须负责人确认 Worker 最终 FAILED 时批次保持 RUNNING、GET 持续显示 PENDING、FailedTask 页面按 correlationId 关联并发起既有 Retry，以及是否不设置完成 SLA/长时间无进展提示的闭环。
  3. **文件清单：⚠️。** 已识别 OpenAPI、生成 Client、enqueue 事务、TaskHandler、forward Migration、列表页/FailedTask 关联体验与 TEST-WO-009；当前缺 FailedTask 页关联组件的准确文件路径，编码前按模块结构核验并登记。
  4. **执行顺序：✅（有条件）。** Owner Review 并将权威文档转 Active → OpenAPI 定稿 → Spec Review/Coding Readiness → Client → Migration/原子 enqueue 与 Worker Handler → Frontend → Test；符合产品事实至契约、Client、实现、验证顺序。
  5. **验收标准：⚠️。** 清理需测 RUNNING 永不按年龄删除、COMPLETED 精确 24 小时边界；故障注入需测超过 30 秒锁互斥、Worker 中断、最大重试后手工 Retry、无重复副作用、任务与批次可观察。最终失败 UI/SLA 需负责人确认后冻结。
  6. **风险识别：⚠️。** 非终态失败记录可能长期保留；需监控 FailedTask 年龄/关联 batchId，不可自动删除。租约重复领取、两连接资源、RLS 和审计原子性为实施验证门禁。
  **补充结论：** 24 小时保留语义已通过负责人确认；由于 FailedTask 最终失败后的批次状态/页面恢复提示和批次完成 SLA 仍待确认，Design Ready 与 Coding Ready 继续 Not Ready，不实施。
- **负责人决定记录（2026-09-29）：** RUNNING 批次及所有逐项记录不清理；批次转为 COMPLETED 后保留 24 小时再清理。PRD、Product Design、Domain Model、System Design、OpenAPI、Quality Spec 与 Traceability 已同步；V25 现有代码/migration 保留原事实，异步变更需新增 forward-only Migration。
- **最终负责人确认（2026-09-29）：** 确认 WorkflowTask 达最大尝试次数后批次保持 RUNNING、未完成项保持 PENDING；FailedTask 通过 correlationId=batchId 关联并复用现有 Retry，恢复时跳过终态项并续跑 PENDING；不新增权限/状态/专属重试 API；不设批次完成 SLA，不按时间自动失败；POST 受理 P95≤1 秒、GET 遵循通用查询目标。
- **负责人 reason 决定（2026-09-29）：** 接受 ADR-018 方案：WorkflowTask payload 为 Worker 和既有 Retry 暂存 reason；批次完成事务清除该 batch 原始及 Retry 任务 payload 中的原文；未完成批次可能无固定期限保留 reason；批次表/项、响应、AuditEvent context、日志、错误文本不含 reason；既有 Assignment/Event 继续保存。该决定已传播到所有 Active 权威文档。
- **最终 Spec Review（2026-09-29，reason 决策后复审；实现前结论）：** 假设合理性✅（ADR-018 澄清 reason 暂存范围并尊重既有 Assignment/Event 行为）；设计闭环✅（受理、Worker、租约重领、Retry payload 复制、完成清理及 tombstone 重投退出）；文件清单、执行顺序和验收可测性通过。结论当时为 Spec Review Ready、Design Ready、Coding Ready。实施后发现通用重试上限使最大尝试后的人工 Retry 不可达；当前实施状态及阻塞以本文 `C03-BLK-RETRY-001` 和“当前放行状态”为准。

## Blocker

| 编号 | 问题 | 影响 | 解阻条件 |
|---|---|---|---|
| C03-BLK-REASON-001 | reason 原文需要供 Worker 与现有 FailedTask Retry 使用；同步方案缺少任务载荷生命周期规则。 | **已解决（2026-09-29）：** ADR-018 已定义允许的暂存范围、完成时清理、无固定期限保留后果及不得泄漏的边界；Design/Coding 门禁已解除。 | 负责人接受 ADR-018；规则已传播至 Active 权威文档并通过 Spec Review/Coding Readiness 复审。 |
| C03-BLK-RETRY-001 | Worker 达到最大自动尝试后，FailedTask 原通用规则拒绝 Retry。 | **业务决策已解决（2026-09-29）：** 负责人批准批量派单专属最多 3 次人工 Retry，并接受用 V27 与独立计数实现。Phase 5.3/5.4 编码与 Phase 5.5 自动/手工验收仍待完成，不得把决策已确认当作实现完成。 | ADR-019、Active 文档和本 Spec 已同步；按 5.3→5.4→5.5 实现、测试和回归，确认其他任务策略未变化。 |
| C03-BLK-MODULITH-001 | 全量 `mvnw clean verify` 的 Spring Modulith 结构验证报 `Cycle detected: Slice workflow -> Slice workorder -> Slice workflow`。C03 批准的异步设计要求 workorder 通过 `workflow.api` 入队与清理 payload（System Design §7.3 已确认），而 `workflow` 既有的 `workorder.api` 依赖（`WorkOrderApprovalCoordinator`、`WorkOrderTimeoutTaskHandler`、`TimeoutScanEventListener` 等）使两模块互相依赖；Modulith 的 `verify()` 硬性要求模块依赖为有向无环图，`@ApplicationModule(allowedDependencies)` 经实验确认无法豁免（仅影响显式依赖检查，不影响环检测）。 | Phase 5.5 功能与集成验收全部通过，但 CI 阻塞门禁失败，B01 不能提交或收口；System Design §5.2「阻止模块环依赖」与 §7.3 C03 异步设计两条 Active 条款相互冲突。 | **已解决（2026-09-29，方案 Z，负责人批准）：** workorder 不再引用 workflow.api。`workorder.api` 新增 `BatchAssignmentTaskPort`（登记任务、清理 payload，由 workflow 的 `BatchAssignmentTaskPortAdapter` 实现）与 `BatchAssignmentExecutionPort`（状态查询、续跑，由 `BatchWorkOrderAssignmentService` 实现）；批量 `TaskHandler` 与适配器归 `workflow/application` 并实现/调用 `workflow.api.TaskHandler`。依赖保持 workflow → workorder.api 单向，System Design §7.3 与修订记录已同步（v1.1.9）；Modulith 与全量门禁通过。 |

### 已批准的 Reason 生命周期（ADR-018）

源码核查确认，现有 `assignWorkOrderForBatch` 成功路径会把 `reason` 写入 WorkOrderAssignment 与 WorkOrderEvent；现有 `WorkflowTaskSourceHandler.submitRetry` 会把失败 WorkflowTask 的完整 payload 复制到新任务。因此，若要求 reason 在任何持久化位置都不出现，既有派单记录行为和已确认的 FailedTask 原任务重试闭环都必须改设计，不能只改 Batch 表。

负责人于 2026-09-29 接受以下窄范围规则：

1. 已明确“reason 正文不持久化”的范围为不写入批次头/项记录、进度/结果响应、AuditEvent context、应用日志和错误文本；维持现有业务记录行为，成功派单仍按当前单笔规则写入 WorkOrderAssignment 与 WorkOrderEvent。
2. 为支持已批准的 Worker 执行与原有 FailedTask Retry，允许将每项 reason 原文暂存于 `workflow_task.payload`。payload 不由管理端查询响应返回；不得把正文复制到 FailedTask 摘要、lastError、correlationId 或日志。现有 Retry 复制原 payload，因此失败任务可恢复所需的文本会随之保留。
3. Worker 保持原子逐项处理。只在批次全部项进入终态并将批次置为 COMPLETED 的同一事务中，清空该 batch 所有关联的原始及 Retry WorkflowTask payload 中的 reason；完成后客户端按既定 24 小时规则重发原请求体时，仍只使用 request hash 和已存结果，不需要从任务 payload 恢复 reason。
4. **明确保留后果：** 因已批准 RUNNING 批次不按年龄清理、没有批次完成 SLA，且 FailedTask 可人工稍后 Retry，未完成批次的任务 payload 可能无固定期限保留 reason。当前方案没有可证明的最大保留时长。若负责人不接受该后果，就不能采用以上方案，需重新设计 Retry 为操作人重新提交 PENDING 项 reason，并修改相应 OpenAPI/界面/审计与恢复验收；不能声称现有 Retry 原样可用。

该决定覆盖此前未明确“reason 不持久化”范围的表述；只允许 WorkflowTask 暂存副本，不表示全链路无持久化。不得扩展到批次进度、日志或审计上下文。后续实现必须通过 TEST-WO-009 生命周期和脱敏断言。
