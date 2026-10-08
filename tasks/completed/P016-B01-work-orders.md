# 任务级 Batch Spec：P016-B01 工单查询与单笔操作
> 状态：已完成 | 2026-09-29

## 目标与依据

- **目标：** 按 P016 B01 五个既定 Phase，核实工单既有查询回归、落实已确认的统计/权限边界、接通单笔操作，并完成批量分派异步 Worker 改造及验证；不进入下一 Batch。
- **依据：** 当前分支文档：P015 v1.2.3、P016 v0.7.7、PRD v1.1.9、Product Design v1.1.12、OpenAPI v1.1.17、Quality Spec v1.4.14、Domain Model v1.1.4、System Design v1.1.9、Traceability Matrix v1.1.12、ADR-018/019；2026-09-29 reason 与人工 Retry 规则确认及 Spec Review。
- **范围：** P014-API-12.a/b、13.a/b、22.a/b、32。Phase 顺序与批次门槛遵循 P016 §3/§4/§5，不以本文重排。
- **范围边界：** 22.b 同步实现仅作为性能未达标的历史基线；异步实现按已复审的 Spec 执行。负责人批准批量派单在自动上限后最多 3 次独立人工 Retry，其他 FailedTask 策略不变。Phase 5.5 验收完成，恢复闭环与清理边界均已留证；13.b 延期且不计交付，不新增原型未授权能力，不直接访问 Agent Runtime。
- **后续 Phase 边界：** 上述“不修改”仅约束本轮 Spec 编写与 Review，不构成整个 Batch 的永久禁项。若负责人批准的 Phase 设计需要产品规则、权限、OpenAPI、Client、Schema/Migration 或稳定文档变更，必须先完成相应权威文档传播与 Review，再按“产品事实 → OpenAPI → 生成 Client → Backend → Frontend → Test”实施；不得把尚未批准的变化带入编码。

## 当前实现核查

- `P014-API-12.a`：管理端 `WorkOrderListPage.vue` 已调用生成 Client `listWorkOrders`，现有 status/risk/buildingId/keyword 与分页；统计明确区分筛选总量和当前页状态数。Java 工单列表查询存在。仅保留回归基线。
- `P014-API-12.b`：实现前列表趋势显示不可用、缺少聚合 API。C01 已定义最近 7 个上海自然日、当前 SLA 快照、缺失计时事实和失败语义，并传播至 Active 文档与 OpenAPI；Spec Review/Coding Readiness、Phase 1、Phase 2 实施及验证均完成。
- `P014-API-13.a`：管理端详情已调用 `getWorkOrder` 并消费推荐人、分类时间、理由、置信度、L3 原因和时间线。仅保留回归基线，不能把推荐人员说成已执行派单。
- `P014-API-13.b`：现有详情响应不含人员绩效、技能逐项匹配、规则版本或原始决策日志；未找到其服务端聚合/持久化事实。负责人确认当前 B01 不新增员工绩效、技能细项、规则版本/日志或 Runtime 证据字段；该 Candidate 延期且不计为已交付。P015 Not Ready 状态保留。
- `P014-API-22.a`：Phase 4 已将创建入口接入管理端工单列表、单笔派单接入工单详情。契约角色 ROLE-001/002；创建沿用 Idempotency-Key，派单沿用 Idempotency-Key + If-Match。两角色均只确认详情中已有的推荐维修人，前端省略 `repairerId`，不调用仅 ROLE-001 可读的 `/admin/accounts`。创建幂等冲突/处理中 409 已在 OpenAPI 与生成 Client 中对齐。Web 测试、typecheck、lint、build 通过；已用 ROLE-001 完成登录态只读浏览器冒烟，列表、详情及创建/派单弹窗可见；未提交副作用请求，完整创建/派单写路径 E2E 仍未验。
- `P014-API-22.b`：异步批次、Worker、payload tombstone、进度和前端关联已实现；V27、FailedTask API/Backend 计数、批次类型白名单与前端反馈已实施。人工 Retry 三次上限、第四次拒绝、并发请求最多消耗一个名额均通过专项集成验证；Java 相关回归 62/62、并发边界专项通过，Web 143/143、typecheck/lint/build、OpenAPI lint 和生成 Client 确定性检查通过。`check:client` 的 HEAD 对比因本工作区已有预期生成文件差异而返回非零，不代表生成不稳定。Phase 5.5 验收完成：RLS 跨 Tenant/Community、租约过期重领与部分提交后中断恢复、24 小时清理边界与长期 FailedTask 保留、L2/L3 风险竞态五项用例通过（`WorkOrderIntegrationTest` 全类 40/40）；真实进程登录态端到端在一次性隔离库完成（202 → COMPLETED、逐项成功、无重复派单、审计关联与 payload 清理），隔离环境已清理、常驻演示库未写入。全量 `clean verify` 曾发现 Modulith workorder↔workflow 模块环（`C03-BLK-MODULITH-001`），已按负责人批准的方案 Z 解环并通过门禁。P015 C / Not Ready 是 Gap Review 快照，不改写。
- `P014-API-32`：沿用 `tasks/completed/P016-API-01-work-order-reopen-confirmation.md`。已用克隆隔离库验收 ROLE-001/002 成功重开、旧版本 409、ROLE-003/004/005 拒绝；克隆库和临时数据已删除，常驻演示库未写入。

## Candidate 对应与就绪状态

| 子 Candidate | P015 分类 / Gap Review 状态 | Gap Ready（是否值得继续设计） | 当前能力与本次处理 | Design Ready | Coding Ready | 证据 / Blocker |
|---|---|---|---|---|---|---|
| 12.a | D / Ready | 不适用：D 项仅作回归基线 | 列表与基础筛选已接线；仅 Phase 1 回归 | 是（既有事实） | 本批不新增编码 | `WorkOrderListPage.vue`、`listWorkOrders` |
| 12.b | B / Not Ready（现状） | 是：已完成设计定义 | C01 和 Active 文档已定义最近 7 个上海自然日、当前 SLA 快照、缺失计时事实计数、整项失败不可用；“即将超时”延期 | 是：已传播且通过独立 Spec Review | 是：Phase 1 完成并通过 Coding Readiness；Phase 2 实施及验证完成 | Candidate 原 Gap Ready 状态不改写；C01 已完成 |
| 13.a | D / Ready | 不适用：D 项仅作回归基线 | 详情决策字段与时间线已呈现；仅 Phase 1 回归 | 是（既有事实） | 本批不新增编码 | `WorkOrderDetailPage.vue`、`getWorkOrder` |
| 13.b | B / Not Ready | 是：已完成当前阶段的延期决策 | [C02](completed/P016-B01-C02-work-order-decision-evidence.md) 已记录负责人决定：当前 B01 不新增证据字段；原 Candidate 保留路线并延期 | 当前 B01 范围已明确为延期；不是该 Candidate 的设计完成 | 否：延期、不计交付 | 未来重启前须重新确认业务必要性、字段白名单、权限、来源、隐私与 W7 Runtime 边界 |
| 22.a | A / Ready（仅单笔） | 是：P015 允许进入任务 Spec | Phase 4 管理端创建/派单接线已实施并验证；复用既有字段、角色、L1/L2/L3、Idempotency-Key 与 If-Match；OpenAPI 与生成 Client 已补齐创建 409 | 是：只确认详情推荐人，省略 `repairerId`；普通风险直接派单路径无可用维修人返回 409，L2/L3 仍按服务端门禁返回 202 | 是：Spec Review/Coding Readiness 已通过；Phase 4 实施和自动验证完成 | ROLE-001/002；创建必填字段、派单必填原因、201/200/202/409 反馈；不扩大角色；不调用账号列表；ROLE-001 登录态只读页面冒烟通过；未提交写请求，完整创建/派单 E2E 待补 |
| 22.b | C / Not Ready（P015 Gap 快照保留） | 异步执行、reason 生命周期及人工 Retry 上限已确认 | ADR-018/019 与 Active 文档已冻结 payload 规则及最多 3 次批次专属人工 Retry | Spec Review/Coding Readiness 复审通过 | Phase 5.1–5.5 实施与验收完成（RLS、中断恢复、清理、登录态端到端）；B01 于 2026-09-29 关闭 |
| 32 | D / Ready（代码、自动化及隔离手验已完成） | 不适用：沿用已存在任务 | Phase 1 手验已记录并归档 | 是 | 实现及 Phase 1 验收完成 | 隔离库已删除，常驻演示库未改动 |

## Phase 与放行条件

下表保持 P016 B01 原顺序。Phase 1–4 已完成，其中 22.a 已按 Spec 实施并通过自动验证。C03 的异步/保留/reason 和最多 3 次独立人工 Retry 规则已获确认；Phase 5.1–5.4 实施完成，三次上限、第四次拒绝、并发单名额及任务类型隔离通过回归；Phase 5.5 验收完成（RLS、真实进程中断恢复、24 小时物理清理、登录态端到端）。模块环按方案 Z 解除后 Modulith 结构验证与全量门禁通过。B01 已于 2026-09-29 关闭；B02 是路线图的下一批，须按独立流程启动。

| Phase | 子项及行内顺序 | 本批处理与 Spec 链接 | 前置依赖 | 进入下一 Phase 的门槛 |
|---|---|---|---|---|
| 1 既有闭环与查询基线（W1） | 32 → 12.a → 13.a | 32 继续用原任务；12.a/13.a 只核列表/详情、分页、角色域、状态数字与真实字段回归 | API-32 测试账号/工单数据；已有列表/详情实现 | 2026-09-28 在克隆隔离 DB 完成重开成功、陈旧版本 409 和角色手验；12.a/13.a 回归通过并留档。不得写入常驻演示库 |
| 2 工单统计查询（W2） | 12.b | [C01 SLA/趋势统计](completed/P016-B01-C01-work-order-sla-statistics.md) 独立定义 | Phase 1 完成；C01 Spec Review、Active 文档传播及 Coding Readiness 通过 | 按最近 7 个上海自然日统计 `createdAt`；SLA 当前快照只计三类活动状态，复用 FR-WO-011 阈值；缺失必要计时事实排除并计 incomplete；完整聚合失败为 unavailable；角色、Tenant、空日均可测试；不含“即将超时” |
| 3 决策证据范围处置（W2；Runtime 后续条件 W7） | 13.b | [C02 决策证据与人员数据](completed/P016-B01-C02-work-order-decision-evidence.md)：按负责人决定在当前 B01 延期，不新增字段、不计交付 | Phase 2 完成；已记录延期决定，不将 13.a 既有字段认作 13.b 交付 | 2026-09-28 已关闭本 Batch Phase 门槛；Candidate 仍未交付。未来重启须新 Spec Review；Runtime 仍按 W7 |
| 4 单笔普通写（W3） | 22.a | 本主 Spec 作为单笔 UI 接线的任务 Spec；只复用现有字段、角色、L1/L2/L3 语义、Idempotency-Key 和 If-Match。创建必填字段：`unitId`、`description`、`contactPhone`；派单必填 `reason`。派单目标只确认详情已有推荐维修人，请求省略 `repairerId`，不提供任意维修人员选择器 | Phase 3 已放行；B03 已有房屋/楼栋读取基线 04.a D；创建 409 OpenAPI→Client 已同步 | 已实施：创建成功 201 后打开工单详情；同一创建意图重试复用 key/载荷；派单 200/202 分别反馈直接派单/进入审批或人工处理；普通风险无可用推荐维修人或版本/状态冲突 409 刷新详情且不自动重试；无角色扩展。Web 141/141、typecheck、lint、build、OpenAPI 和 Client 一致性检查通过；ROLE-001 登录态只读冒烟验证到列表、详情和创建/派单弹窗；未提交写请求。趋势接口在旧后端进程上返回 400，需在最新后端复验；完整写路径浏览器验收未完成 |
| 5 批量写（W4） | 22.b | [C03 批量分派](P016-B01-C03-batch-work-order-assignment.md) 独立定义 | OpenAPI v1.1.17、ADR-018/019 和 Active 文档一致；C03 Spec Review/Coding Readiness 复审通过 | Phase 5.1–5.5 实施与验收完成（2026-09-29）：批量语义、人工 Retry 边界/并发/类型隔离、RLS、中断恢复、24 小时清理与登录态端到端均已留证；按方案 Z 解除模块环后 Modulith 与全量 `clean verify` 通过。B01 已关闭 |

## 共同影响面

| 方面 | 既有事实 | 本 Spec 计划 / 未决 |
|---|---|---|
| 修改模块和文件 | 已修改契约：`docs/03-product-design.md`、`docs/06-api-contract.yaml`、`docs/08-quality-spec.md`、`docs/traceability-matrix.md`、`packages/api-client/src/generated/*`。Phase 4 前端：`apps/web/src/admin/workorders/WorkOrderListPage.vue`（创建入口）、`WorkOrderDetailPage.vue`（单笔派单入口）、必要的同域组件/状态；只有现有权限 helper 不足时才改 `workOrderPermissions.ts` 与测试；新增 `apps/web/src/__tests__/work-order-admin-operations.spec.ts`。Backend 与 Migration 仅在实现核查发现与现有事实不一致时暂停并重审，不预期修改 | 前端实施限定上述单笔能力；不新增角色、字段、状态或数据表；若需要超出清单的后端/Schema/跨模块变化则停项并更新 Spec |
| OpenAPI 与生成 Client | 既有 `listWorkOrders`、`getWorkOrder`、`getWorkOrderTimeoutSettings`、`getWorkOrderStatistics`、`createWorkOrder`、`assignWorkOrder`、`confirmWorkOrderReopen`；新增 `batchAssignWorkOrders`、`getWorkOrderAssignmentBatch` 和 FailedTask 人工重试计数字段 | OpenAPI v1.1.17 Active；Client 已按契约生成，仍需执行 `check:client` |
| Backend | `workorder` 模块含列表、详情、创建、单笔派单、超时配置/扫描；`WorkOrderIntegrationTest`、`TimeoutIntegrationTest` 有现存测试 | 仅按 Review 后确认范围实现；跨模块或 Runtime 不预设。每新增读写行为必须补相应契约/集成测试 |
| Frontend | 列表/详情复用生成 Client；Phase 4 已接入创建表单和单笔派单；详情保留当前页统计/SLA及超时设置展示 | 22.a 已覆盖表单校验、loading/disabled、创建错误和幂等重试、派单 200/202/409 反馈；不调用账号列表，不发送 `repairerId`；ROLE-001 登录态只读冒烟已通过；完整写操作浏览器 E2E 待隔离数据环境 |
| Database / Migration | 已有 WorkOrder、WorkOrderAssignment、WorkOrderEvent、WorkOrderTimeoutSettings 和超时任务/WorkItem 事实；已有 Migration 至 V24.4 | C01 使用既有数据、不增加 Schema；C03 Child Spec 已提出两张带 FORCE RLS 的批次/逐项进度表及恢复方案供负责人 Review，未获批准前不冻结 Migration、不编码 |
| 权限与 Tenant | OpenAPI 管理端工单列表/详情/创建/派单角色为 ROLE-001/002；维修端 ROLE-004 仅通过个人维修页面/API 操作指派给本人的工单；Product Design v1.1.10 定义推荐人确认与批量范围 | 不以新 UI 扩大角色；12.b 管理端聚合仅 ROLE-001/002；13.b 当前 B01 延期；批量入口仅 ROLE-001，限同 Tenant/Community；所有端点按可信域过滤 |
| 状态机 | `STATE-WO-001`；普通风险且维修人员可用的单笔派单从 PENDING_ASSIGNMENT → PENDING_ACCEPTANCE；L3 转人工 WorkItem、其他非普通风险创建 L2 Approval 并返回 202，派单请求本身不直接转换工单状态 | 22.b 新增仅用于协调的 `STATE-WO-BATCH-001`（RUNNING/COMPLETED、PENDING/SUCCEEDED/FAILED），不改变 WorkOrder 状态机；L2/L3 仍不得从批量入口触发 |
| 错误状态 | 现有契约有统一 ProblemResponse；派单有 409，其他并发写依现有 If-Match 规则 | 批量结构错误整批 400；业务/版本/状态失败用 HTTP 200 的逐项 ProblemDetails；同键处理中 409 `TASK_IN_PROGRESS`+batchId，同键异载荷 409 `IDEMPOTENCY_CONFLICT`；跨 Tenant/不存在统一 NOT_FOUND |
| 并发 / 幂等 | 单笔创建使用 Idempotency-Key；单笔派单使用 Idempotency-Key + If-Match；陈旧版本不覆盖现状，409 后需刷新重决策 | 批次头 PostgreSQL `FOR UPDATE NOWAIT` 防同键并行；同键/同 hash 恢复并跳过终态；显式重试终态失败使用新键；逐项 `REQUIRES_NEW`，逐项版本冲突隔离 |
| 审计 | 工单时间线 WorkOrderEvent、通用 append-only AuditEvent 写入 API/BEFORE_COMMIT 监听器均存在；实际 `assignWorkOrder` 当前只写 WorkOrderEvent，没有发布 OperationsEvent | 批量成功及已分类失败均写独立 AuditEvent，与逐项终态同事务、`correlationId=batchId`；审计不可用不落终态并暂停。实现需补 OperationsEvent 链路，不得将时间线当作 AuditEvent |

## 测试、验收与回归

- **已有回归基线：** `WorkOrderIntegrationTest` 覆盖创建、查询/角色与状态写路径、L1 幂等等；`TimeoutIntegrationTest` 覆盖超时任务、默认/覆盖阈值、时限冲突、角色与 Tenant 约束。既有用例是线索，不代表新统计/新 UI 已验证。
- **前端基线：** `WorkOrderListPage.vue` 和 `WorkOrderDetailPage.vue` 使用 Client；`workOrderPermissions.spec.ts` 覆盖既有操作可见边界。未来变更需补列表统计范围、筛选/分页一致性、错误态、创建/派单的权限及冲突刷新。
- **C01 必测：** 最近 7 个 `Asia/Shanghai` 自然日（含今天）边界、升序 7 桶/空日补 0、筛选不影响趋势、`asOf` SLA 当前快照、待接单/处理中/待验收的 FR-WO-011 阈值、终态排除、缺 `assigned_at`/`expected_completion_at`/`completed_at` 时只计 incomplete、Agent 暂停不暂停计时、ROLE-001/002 与 ROLE-004 拒绝、跨 Tenant、合法空值与失败 unavailable；响应不含“即将超时”。
- **C02 处理：** 当前 B01 不新增字段，不执行字段级功能测试；延期决定不得计作 Candidate 完成。若未来重启，再按本 Child Spec 补齐来源、隐私、角色和契约测试。
- **22.a 验证结果：** 权限 helper 覆盖 ROLE-001/002 正向及 ROLE-003/004、错误状态负向；表单字段校验按 `WorkOrderCreateRequest`，手机号匹配 OpenAPI；相同创建意图保留幂等键与载荷，成功打开详情；派单必填 `reason`，只显示并确认详情已有推荐维修人、请求体不含 `repairerId`，If-Match/幂等头沿用当前详情版本；200/202 文案区分直接派单与进入审批/人工处理，409 刷新详情、不自动重试；测试涵盖加载/禁用/失败/成功源契约。2026-09-28 使用仓库 ROLE-001 演示账号登录，`/auth/internal/me`、列表、详情和创建/派单弹窗可见；为避免写入常驻演示数据，没有提交创建/派单请求。趋势接口返回 400；8080 Java 进程于当前控制器 class 编译前启动，运行时结论不代表当前 class，须在最新后端进程复验。创建成功及派单响应的浏览器端到端分支仍未验证。
- **C03 必测：** 全成功、全失败、混合部分成功、重复请求、同键异载荷、单项版本冲突、请求超时后安全重试、Tenant/权限拒绝、逐项审计/结果关联、并发交错及失败恢复；精确断言服从 C03 批量语义。
- **Phase 1 人工验收：** 2026-09-28 在克隆数据库与临时测试端口完成 API-32 真实角色、成功重开、并发 409；ROLE-001/002 可用，ROLE-003/004/005 被拒；12.a 列表和 13.a 详情/字段回归通过。临时环境清理完成，证据见已归档 API-32 任务。
- **验收格式：** 每项均以测试数据/角色 → 页面操作或请求 → 可观察 UI/API/数据库结果记录；Owner 手验与自动测试分开报告。
- **回归范围：** 工单列表、详情、角色权限、派单 L1/L2/L3 路径、时间线、重开现状、超时 Worker/WorkItem、Tenant 隔离、生成 Client/OpenAPI 校验以及受影响 Web typecheck/lint/build（命令按当前 System Design/Quality Spec）。

## Child Spec 与 Blocker

| Child Spec / 已有任务 | 对应子项 | 待决事项 / 解阻条件 |
|---|---|---|
| [P016-B01-C01 SLA 与趋势统计](P016-B01-C01-work-order-sla-statistics.md) | 12.b | 业务定义 blocker 已解决；Spec Review/Coding Readiness 通过；Phase 1、Phase 2 已完成 |
| [P016-B01-C02 决策证据与人员数据](P016-B01-C02-work-order-decision-evidence.md) | 13.b | 当前 B01 延期处置已记录并关闭 Phase 3；Candidate 不计交付。未来重启需重新审必要性、白名单、权限、来源/脱敏；Runtime 按 W7，禁止前端直连 |
| [P016-B01-C03 批量分派](P016-B01-C03-batch-work-order-assignment.md) | 22.b | ADR-018/019 已解决 reason 与 Retry 规则；Phase 5.1–5.5 实施与验收完成，Child Spec 随 B01 归档 |
| [P016-API-01 重开确认](completed/P016-API-01-work-order-reopen-confirmation.md) | 32 | 已在临时克隆隔离库完成成功、409 并发和 ROLE-001/002/003/004/005 可见性验收；环境已清理，常驻演示库未改动 |

**当前 Blocker：** 无未决 Blocker。`C03-BLK-MODULITH-001` 已按负责人批准的方案 Z 解决：`workorder.api` 声明 `BatchAssignmentTaskPort`（入队/清理，workflow 实现）与 `BatchAssignmentExecutionPort`（状态/续跑，workorder 实现），批量 TaskHandler 归 workflow 模块；依赖保持 workflow → workorder.api 单向，System Design §7.3 已同步（v1.1.9），Modulith 与全量门禁通过。产品规则无未决 Blocker；ADR-018 已确认 reason 在 WorkflowTask payload 暂存、批次完成后清除，未完成任务可无固定期限保留；日志/错误/响应不泄露 payload 与全部 Retry 副本的原子清理已由 Phase 5.5 用例验证。

## Review 与进度

- **22.a Spec Review（2026-09-28，决策落实后复核）：Ready。** ROLE-001/002 均仅确认详情中已有推荐维修人；省略 `repairerId`，不读取仅 ROLE-001 可访问的账号列表。普通风险直接派单无可用维修人按 409 展示冲突、刷新详情且不自动重试；L2/L3 仍由服务端分流并按 202 呈现。创建 409 已补 OpenAPI 与生成 Client，响应码及后端 `IDEMPOTENCY_CONFLICT`、`TASK_IN_PROGRESS` 一致。
- **22.a Coding Readiness：Ready。** 相关稳定文档均 Active；权限、状态机、请求字段及成功/冲突结果都有权威定义，质量与追踪映射已更新，Spec 文件清单、测试和回归范围明确，无 22.a Blocking。仅 Phase 4 放行；不向 Phase 5 放行。
- **Spec Review（2026-09-28）：** 主 Spec 的拆分与边界审查通过；C01 子项另行通过 Spec Review 与 Coding Readiness。主 Spec 其他子项不因此放行。
- **假设合理性：✅** 已确认统计和权限规则有负责人决定及 Product Design/OpenAPI 依据；未确认业务规则都保留为 Blocker。
- **逻辑缝隙：✅** C03 最终失败映射、操作者恢复交互及无完成 SLA 已由负责人确认并在 Active 文档中冻结；30 秒租约和单飞能力作为实施验证门禁。
- **文件清单：⚠️（异步方案待确认）** 22.a 列出预期前端组件、权限与页面测试；C03 新增 TaskHandler、原子 enqueue、进度/重试交互与 Worker 故障测试提案；是否新增恢复入口及 Migration 需待 Review，不预设路径或 Schema。
- **执行顺序：✅** Phase 1–5 顺序与 P016 一致；API-32 门槛已完成；Phase 2 按产品事实 → OpenAPI → Client → Backend → Frontend → Test 实施。
- **验收标准：完成（Phase 5.5，2026-09-29）。** 22.a 自动验收结果沿前文记录；C03 的主要部分成功、幂等冲突、行锁处理中、失败审计原子性/续跑、结构拒绝、RLS 跨租户/社区、租约过期与部分提交后中断恢复、24 小时清理边界与长期 FailedTask 保留、L2/L3 风险竞态均有测试；真实进程登录态端到端通过。20 项 P95 超标作为同步实现基线与异步改造依据保留。负责人 2026-09-29 指示不做浏览器视觉验收。
- **风险识别：实施验证门禁已关闭。** 同步 P95 超标由异步受理解决；Worker 30 秒租约、未完成批次无固定期限保留与长期 FailedTask 观察、RLS 与清理边界均已由边界/故障注入测试验证。22.a 浏览器写操作验收与统计接口最新后端复验为负责人接受的既有遗留。
- **Candidate 结论：** 12.a/13.a 回归通过；13.b 当前 Batch 延期且不计交付；12.b C01 Phase 2 已完成；Phase 3 延期处置记录完成；22.a Phase 4 自动验证完成、登录态只读冒烟通过；22.b Phase 5.1–5.5 实施与验收完成；API-32 手验完成。负责人于 2026-09-29 确认关闭 B01；不改变 13.b 延期结论。
- **负责人对本轮建议的确认：** 已接受；对未列为已确认的查询范围、批量参数等不作推定。
- Phase 2 当前改动：新增统计 API/查询 DTO 与工单列表统计展示，生成 API Client；无数据库 Migration。Clock 固定时刻下 `WorkOrderIntegrationTest` 全类 29/29（含统计专项），统计专项单独复跑 2/2；Web 23 个测试文件 136/136、typecheck、lint、build 通过；OpenAPI 通过（71 条既有 warning）。生成 Client 重复生成前后 4 个文件 SHA-256 一致，临时暂存生成文件后 `npm run check:client` 通过并已撤销暂存。
- C01 Phase 2 已完成并归档。B01 Phase 3（13.b 延期处置）已于 2026-09-28 记录并关闭；13.b Candidate 未交付。负责人已接受 22.a 建议，Product Design、OpenAPI、生成 Client、Quality Spec、Traceability Matrix 已同步；22.a Spec Review/Coding Readiness Ready，Phase 4 实施和自动验证完成。已补 ROLE-001 登录态只读冒烟，管理端列表/详情和创建/派单弹窗可见；未提交写请求，完整 E2E 仍待补。趋势接口 400 发生于启动早于当前控制器编译的 8080 进程，需新进程复验。22.b 同步实现 20 项 Testcontainers P95=3232ms 超过 1 秒；异步 Phase 5.1–5.4 已完成并通过已列专项回归。`C03-BLK-RETRY-001` 决策与实现门槛均已关闭。
- 2026-09-29：完成 B01 Phase 5.5 功能验收。`WorkOrderIntegrationTest` 新增 RLS 跨 Tenant/Community（数据库级读写 + 接口级 404 隐藏）、租约过期重领、部分提交后中断恢复（无重复副作用与 payload tombstone）、24 小时清理边界与长期 FailedTask 保留、L2/L3 风险竞态五项用例，全类 40/40 通过；真实进程登录态端到端在一次性隔离库完成（202 → 轮询 COMPLETED、逐项 SUCCEEDED、工单转 PENDING_ACCEPTANCE、同键重放 200、每单 1 条派单记录、3 条审计关联、payload 已清理），隔离库与临时服务已清理，常驻演示库未写入。负责人指示不做浏览器视觉验收；`MigrationTest` 迁移计数修复为 V1~V27（31）。全量门禁发现 `C03-BLK-MODULITH-001` 模块环后，负责人批准方案 Z：`workorder.api` 声明任务平台端口、批量 TaskHandler 归入 workflow，依赖恢复单向并同步 System Design §7.3；Modulith 与全量 `clean verify` 通过。B01 于 2026-09-29 经负责人确认关闭。
- 2026-09-29：负责人确认关闭 B01。主 Spec 与 C03 Child Spec 按 `tasks/README.md` 更新完成状态并归档至 `tasks/completed/`；P016 与 CURRENT 标记 B01 完成，路线图下一批为 B02，本次不自动启动。
