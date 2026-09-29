# 任务级 Child Spec：P016-B01-C01 工单 SLA 与趋势统计
> 状态：已完成 | 2026-09-28

## 1. 目标、依据与范围

- **父 Spec / Phase / Candidate：** `tasks/completed/P016-B01-work-orders.md` / Phase 2（W2）/ P014-API-12.b。
- **目标：** 在工单列表提供可核验的七日新建趋势和当前 SLA 快照；缺少计时事实或查询失败不得冒充超时为零。
- **依据：** Active PRD v1.1.2（FR-WO-011/013、BR-027、AC-033/036）、Product Design v1.1.4（PAGE-WO-001）、System Design v1.1.1（§8.1）、OpenAPI v1.1.10（getWorkOrderStatistics）、Quality Spec v1.4.4（TEST-WO-007）、Traceability Matrix v1.1.2。领域状态复用 Active Domain Model `STATE-WO-001`，本功能不改状态机。
- **范围：** 一个只读聚合 API；管理端工单列表展示最近 7 个上海自然日的创建数量、当前超时数、计时事实不完整数，并处理 loading、合法零值与 unavailable 状态。
- **Out of Scope：** “即将超时”；历史 SLA 曲线；员工绩效/技能评分；可配置日期窗口/时区；列表筛选联动；导出；Agent/Runtime；新写操作；数据库 Schema/Migration。

## 2. Candidate 对应与当前实现状态

| 项 | 事实/状态 |
|---|---|
| P015 / P014 | `12.b` 为 B / Not Ready：现状缺少每日趋势和工单 SLA 聚合；此 Gap 状态不因本 Spec 改写为现有能力。 |
| 当前前端 | `WorkOrderListPage.vue` 已接生成 Client 的 `listWorkOrders`；趋势区域目前明确显示不可用，没有统计 Client 调用。 |
| 当前后端 | 已有 `WorkOrderQueryServiceImpl`、`WorkOrderQueryPortImpl`、`OverdueWorkOrdersContributor`、`WorkOrderRepository` 与 timeout settings/超时 Worker；未发现该 Candidate 的聚合 operation。`OverdueWorkOrdersContributor` 的阈值计算是 SLA 现状依据。 |
| 数据事实 | 使用既有 WorkOrder 创建时间/状态/完成时间、当前有效派单的 `assigned_at`、工单预计完成时间和现有 timeout settings。没有已确认的统计快照表；本 Spec 不新增表字段。 |
| Candidate Design | Ready：业务口径、数据缺失、错误粒度、API 响应及测试边界均已在 Active 文档闭环。 |
| Candidate Coding | Ready：Batch Phase 1 的 API-32 隔离手工验收及 12.a/13.a 回归已完成；本 Child Spec 六维 Review 与 Coding Readiness 通过。 |

## 3. Actor、业务口径和响应语义

### 3.1 权限与数据范围

- Actor：物业经理/管理员 `ROLE-001`、客服 `ROLE-002`。
- `ROLE-003/004/005`、未登录身份不得读取；ROLE-004 继续使用个人维修端，不接触跨维修人员统计。
- Tenant/Community 范围只能从服务端可信认证上下文取得，并对每个数据源执行现有应用授权与 RLS 边界；忽略客户端传入的任何租户标识（本 API 无租户参数）。

### 3.2 每日创建趋势

- 固定为最近 7 个 `Asia/Shanghai` 自然日，首尾均含，结束日为今天；API 响应日期按 `YYYY-MM-DD`。
- 按工单 `createdAt` 转换至 `Asia/Shanghai` 后分桶，按日期升序固定返回 7 桶；无工单的日期返回 `count: 0`。
- 不接受 start/end、时区或列表筛选参数；趋势不受列表 status/risk/building/keyword 筛选影响。

### 3.3 当前 SLA 快照

- 在一次请求中固定 `asOf`，所有阈值比较使用该时刻；不是历史趋势或每日快照。
- 只判断当前 `PENDING_ACCEPTANCE`、`IN_PROGRESS`、`PENDING_INSPECTION`。终态（包括 CLOSED/CANCELLED/REJECTED）及其他状态不计超时，也不计不完整。
- 待接单：沿用 `OverdueWorkOrdersContributor` 认可的当前有效派单 `assigned_at` 与单工单/租户默认待接单阈值（缺省 30 分钟）；达到/超过截止时刻计 overdue。
- 处理中：沿用 FR-WO-011 的有效 `expected_completion_at`；`expected_completion_at <= asOf` 计 overdue。
- 待验收：沿用工单 `completed_at` 与单工单/租户默认待验收阈值（缺省 24 小时）；达到/超过截止时刻计 overdue。
- 必要时间事实缺失时不推算、不套默认时间、不计入 overdue；分别计入 `incompleteTimeFactCount`：待接单缺有效派单/`assigned_at`，处理中缺 `expected_completion_at`，待验收缺 `completed_at`。不完整是数据质量计数，不新增工单业务状态。
- Agent pause 或人工接管不暂停 SLA；有效预计完成时间/现有阈值变更按请求时可见的当前事实计算，不追溯重建历史曲线。

### 3.4 API / 页面响应

- `GET /api/v1/work-orders/statistics`，operationId `getWorkOrderStatistics`，无 query 参数，`x-roles: [ROLE-001, ROLE-002]`。
- 成功 `200 WorkOrderStatistics` 必须含：固定 `timeZone=Asia/Shanghai`、含首尾日期、严格 7 项升序 `dailyCreatedTrend`、`slaSnapshot.asOf`、非负 `overdueCount` 和 `incompleteTimeFactCount`。响应不含“即将超时”。
- 整个统计聚合任一必需数据源失败时，API 返回既有 Problem Details 500，页面将统计区整体标为不可用；不返回部分拼接数据或 0。合法的 7 个空日返回七个 0。
- 页面只显示服务端返回的统计，不从当前分页或本地列表自行聚合；保留列表筛选、分页和权限行为。失败时列表仍可独立使用。

## 4. 实现影响与限制

| 方面 | 计划/约束 |
|---|---|
| OpenAPI / Client | 已新增 `getWorkOrderStatistics` 与 `WorkOrderStatistics` schema，契约版本 v1.1.10；实施顺序先校验 OpenAPI、生成 `packages/api-client/src/generated/sdk.gen.ts` 与 `types.gen.ts`。 |
| Frontend | `apps/web/src/admin/workorders/WorkOrderListPage.vue`；新增 `apps/web/src/__tests__/work-order-statistics.spec.ts`。调用生成 Client `getWorkOrderStatistics`，不得手写 fetch/axios 绕过 Client。加载/失败状态不阻塞列表。 |
| Backend | `WorkOrderController.java`（GET 端点）、`WorkOrderApplicationService.java`（角色上下文/可注入 `Clock`/`asOf`/事务）、`WorkOrderRepository.java`（Tenant/Community 显式 SQL）、`WorkOrderDtos.java`（响应 records）、`PropertyAgentServerApplication.java`（系统 UTC Clock Bean）；在现有 `WorkOrderIntegrationTest.java` 增加统计集成测试，不另造测试启动夹具。不新增跨模块接口；授权沿 `/api/v1/work-orders/**` 既有 ROLE-001/002 matcher。 |
| Database | 不新增 Migration/Schema/索引；以 WorkOrder、当前有效 Assignment、timeout settings 既有事实查询。若发现任一指标不能从已持久化事实准确计算，停下并报告 Schema/产品事实 Blocker，不降级猜测。 |
| 权限 | Controller/API 与 Repository 双重遵循现有角色、Tenant/Community、RLS 边界；前端隐藏不作为安全控制。 |
| 状态机 | 不新增状态/转换；按当前状态分类。仅统计 FR-WO-013 列明的三种活动状态。 |
| 错误状态 | 401/403/Problem Details 复用全局处理；统计聚合内部错误整体 500/unavailable；空统计是合法 200，日期桶 count 为 0。 |
| 并发 | 只读，无 If-Match、幂等键、重试写或行锁副作用；一次请求固定 `asOf`，按数据库当前可见事实计算。若代码需要写缓存/物化视图，须另行 Review。 |
| 审计 | 不产生业务写入或新审计事件；访问沿用既有 API 安全日志/关联 ID 机制，不记录不必要的业主敏感字段。 |
| Agent | 不调用 Agent Runtime、模型或工具；不使用 Agent 解释统计结果。 |

## 5. Phase、测试和验收

- **所属 Batch Phase：** B01 Phase 2；Phase 1（API-32 隔离手验、12.a/13.a 回归）已于 2026-09-28 通过。Phase 2 顺序为 OpenAPI 校验 → 生成 Client → Backend → Frontend → Test。
- **编码小步：** 2.1 OpenAPI + 生成 Client（最多 3 个生成文件）；2.2 Controller/Application Service/Repository/DTO、系统 Clock Bean 与现有后端集成测试（最多 6 个文件；注入时钟是固定时刻测试的必要依赖）；2.3 列表页 + Web 测试（2 个文件）。每小步结束检查 diff；验证按质量门禁累计执行。
- **自动化 TEST-WO-007：** 固定时钟验证 7 日窗口/上海日期边界/升序/空日补 0/筛选独立；3 种活动状态阈值边界；终态排除；缺失各自 SLA 时间事实仅增 incomplete；ROLE-001/002 允许、ROLE-004 及其他角色拒绝；跨 Tenant；查询异常 500 而非 200 零值；API 响应无 soonOverdue；Web loading/empty/error/成功渲染且不依赖当前分页。
- **回归：** `WorkOrderIntegrationTest`、`TimeoutIntegrationTest`、现有 Dashboard 超时贡献者测试、工单分页/筛选、RLS/Tenant/角色、OpenAPI 3.1 校验和 Client 生成差异检查；Web 相关测试、typecheck、lint、必要 build。验证命令以当前 Active Quality/System Design 为准。
- **验收：** ROLE-001/002 获得恰好 7 个上海日桶，跨 UTC 午夜的创建时间落在正确本地日期，且切换列表筛选不改变趋势；超时只等于符合 FR-WO-011 且已过阈值的三类当前活动工单；终态和缺失时间事实均排除，后者单独计数；合法空日显示 0，查询失败显示不可用而非 0；ROLE-004 无权访问；不存在“即将超时”字段或 UI。
- **回归检查：** 工单列表现有筛选/排序/分页、详情、ROLE-004 个人维修页、超时 Worker 与 timeout settings、Dashboard 既有 overdue 指标、Tenant/RLS 和通用错误反馈均不回归。

## 6. Blocker 与放行

- C01 原业务定义 Blocker：**已解决**，依据 PRD/Product Design/System Design/OpenAPI/Quality/Traceability 当前 Active 版本及本 Spec 的精确断言。
- Schema 可计算性：当前静态核查发现既有 WorkOrder/Assignment/timeout facts；实施中若与 DB 事实不符，立即停项，不私增 Schema。
- B01 执行前置：API-32 隔离手工验收及 12.a/13.a Phase 1 回归已完成，证据记录于归档任务 `tasks/completed/P016-API-01-work-order-reopen-confirmation.md`。
- **Design Ready：Ready。**
- **Coding Ready：Ready。** 无未解决需求、契约、权限、Schema 或 Phase 前置 blocker。

## 7. Review 记录

- 2026-09-28：原始 Review 发现时间窗口、缺失时间事实和失败粒度未定义，判 Design/Coding Not Ready。
- 2026-09-28：按负责人“解决两个卡住的地方”的授权，采用与 FR-WO-011、System Design §8.1、既有 `OverdueWorkOrdersContributor` 一致的固定七日上海窗口、当前 SLA 快照、缺失计时事实分项计数、整项查询失败语义；传播到 Active 文档、API 与测试矩阵。
- **Spec Review（2026-09-28，Codex 受负责人委托）：** 假设合理性 ✅ 与 PRD FR-WO-011/013、BR-027、System Design §8.1、既有 `OverdueWorkOrdersContributor` 一致；逻辑缝隙 ✅ 时间窗/终态/缺失事实/空值/失败/筛选/权限均有精确语义；文件清单 ✅ OpenAPI、生成 Client、Controller/Service/Repository/DTO、Web 页面与前后端测试均列明；执行顺序 ✅ 契约→Client→Backend→Frontend→Test，Phase 1 已完成；验收标准 ✅ 有 API、状态和失败的可观察断言；风险 ✅ 若现有事实不足，快速停止且禁止隐式 Schema 变化。结论：通过，无必须修改项。
- **Coding Readiness（2026-09-28）：Ready。** PRD/Product Design/Domain/API/Quality/Traceability 均 Active 且映射完整；Phase 1 门槛已验收；无 Blocking。按当前 Spec 开始 B01 Phase 2。

## 8. Phase 2 实施记录

- OpenAPI v1.1.10 已校验通过；生成 Client 后重复生成，`index.ts`、`sdk.gen.ts`、`types.gen.ts`、`client.gen.ts` 四个文件 SHA-256 均保持不变。工作区尚有未提交的契约/生成差异，故普通 HEAD 对比会显示差异；确认原 Index 为空后临时暂存生成文件执行 `npm run check:client` 通过，随后已撤销暂存。
- Backend 已新增只读 `GET /work-orders/statistics`，使用服务端 Tenant/Community 上下文、固定单次 `asOf`、`Asia/Shanghai` 七日分桶、既有 SLA 阈值与缺失事实统计；整体只读 `REPEATABLE_READ`，未新增 Schema/Migration。系统时钟从 Clock Bean 注入，便于固定时刻测试。
- 在 `WorkOrderIntegrationTest` 添加集成覆盖：上海凌晨跨 UTC 日期、七日顺序与空日补零、租户隔离、三种活动状态阈值前/后、终态排除、缺失计时事实、ROLE-001/002 放行与 ROLE-003/004/业主/未登录拒绝、查询错误 500。固定时刻统计专项 2/2 通过；Clock 注入后全类回归 29/29 通过。
- Frontend 已独立调用生成 Client，列表筛选不影响统计请求；展示七日新增趋势、当前超时和计时事实不完整数；统计失败只置统计区域 unavailable，不阻断工单列表。Web 23 个测试文件 136/136，typecheck、lint、build 通过。
- **Phase 2 结果：** 实现及规定门禁均通过；最终 `git diff --check` 与文档链接核对通过。C01 Phase 2 已关闭；不自动进入 Phase 3。
- C01 / P014-API-12.b 在 B01 Phase 2 完成；无数据库变化。P016 B01 后续 Phase 未在本轮启动。
