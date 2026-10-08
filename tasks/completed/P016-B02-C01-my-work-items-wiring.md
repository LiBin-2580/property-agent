# 任务级 Child Spec：P016-B02-C01 本人工作项接线
> 状态：Archived（2026-10-04 按 `tasks/README.md` 归档；负责人 2026-09-30 确认通过功能与视觉验收） | 2026-10-04

## 目标、范围与关联

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](../P016-B02-identity-and-operations-audit.md) / Phase 1 第一项（W0）/ P014-API-01.b、FR-OPS-004。
- **目标：** 在现有管理工作台展示当前内部用户可处理的 WorkItem 列表，复用 `GET /my-work-items` 和生成 Client `listMyWorkItems`。
- **范围：** 只读接线；展示服务端既有分页和 `WorkItemBrief` 字段；覆盖 Loading/Empty/Error；不增加任何状态变更。
- **Out of Scope：** Dashboard 指标改造、WorkItem 完成/接管/重试、创建新 WorkItem、跨角色聚合、过滤其他用户、增加 API 字段/状态/路由。
- **当前证据：** OpenAPI `listMyWorkItems`；`WorkItemController`/`WorkItemQueryService`；Client `packages/api-client/src/generated/sdk.gen.ts`；首页 `apps/web/src/admin/AdminHome.vue` 当前只调用 `getDashboardSummary`；服务端角色及 Tenant 测试见 `WorkItemControllerIntegrationTest`、`WorkItemPostgreSQLIntegrationTest`。

## 业务与安全语义

| 项目 | 已确认事实或不适用 | 待决问题、解阻条件 |
|---|---|---|
| Actor、角色、Tenant 与数据权限 | 内部用户 ROLE-001～004；当前操作者和可信 Tenant/Community 由服务端解析。可见范围（负责人 2026-09-30 确认）：ROLE-001 全域；ROLE-002 CUSTOMER_SERVICE；ROLE-003 BILLING/COLLECTION；ROLE-004 WORK_ORDER；多角色取可见域并集。V1 不提供逐条个人指派（WorkItem 写入侧 `assignedToId` 全为 `null`），统一不按 `assignedToId` 过滤 | **C01-BLK-001 已解决（2026-09-30）：** 负责人选择“角色可见范围”语义（方案 B）并确认 ROLE-004 不再按个人指派过滤；PRD FR-OPS-004、Product Design PAGE-HOME-001、Quality Spec（TEST-OPS-002）与 Traceability 已同步，`WorkItemQueryService` 已统一为可见域并集。页面文案保留“我的待办”，语义为“当前账号可处理的待办” |
| 状态 / 写操作 | 只读分页；WorkItem 状态沿用现有枚举 | 本 Spec 不增加状态转换及完成动作；路由/跳转不得扩展未经确认的写操作 |
| 分页 / 部分结果 | OpenAPI 已有 offset/limit/status；返回总数与条目 | 仅提交现有分页参数；若分页展示需要额外产品决策，先停在显示范围，不增业务筛选 |
| 幂等 / 事务 / 并发 | GET，无写副作用；不适用 | N/A |
| 错误 / 空态 | 页面通用状态要求明确 Loading、空、系统失败和无权限 | 失败时不伪造 0 条成功数据；保持错误反馈并允许用户显式重载 |
| 审计 / Agent 边界 | 读取既有 WorkItem；无新业务审计或 Agent 行为 | 不调用 Agent 私有工具，不发写请求 |

## 契约与实现影响

- **PRD / Design / Domain：** FR-OPS-004、PAGE-HOME-001、ENTITY-OPS-001；不改业务事实。若需新增任务操作或字段，另行提案并传播 Active 文档。
- **OpenAPI / Client：** 无契约变化；必须使用已生成 `listMyWorkItems`，禁止手写请求。
- **Backend / Database：** `WorkItemQueryService` 按确认语义统一为可见域并集（删除个人过滤与两查询合并）；无 OpenAPI、Migration 或权限模型变化。不新增 Migration。
- **Frontend 文件：** `apps/web/src/admin/AdminHome.vue`（新增“我的待办”面板）；新增 `apps/web/src/__tests__/admin-home-work-items.spec.ts`。

## 验证、验收与放行

- 正例：ROLE-001、002、003、004 登录后，工作台呈现 API 返回的可见事项，条目和 total/分页一致。
- 负例（已按 2026-09-30 决策冻结）：ROLE-001 全域；ROLE-002 仅客服域；ROLE-003 仅计费与催缴域；ROLE-004 仅工单域；多角色并集且不因 `assignedToId` 变化；跨 Tenant/Community 不泄漏。`WorkItemControllerIntegrationTest` 已按该语义更新并通过。
- 页面状态：加载时不可重复触发；合法空列表显示空态；API 错误显示错误并可显式重载；未授权/会话过期按公共错误处理。
- 验收观察：登录给定角色 → 打开工作台 → 比对请求参数、页面条目和后端测试夹具 → 确认无任何写请求。
- 回归：`WorkItemControllerIntegrationTest`、`WorkItemPostgreSQLIntegrationTest`、Dashboard 页面/统计测试、Web 测试、typecheck/lint/build、生成 Client 校验。
- **Gap Ready：是（P015 A）。Design Ready：是（2026-09-30 负责人确认角色可见范围语义并同步权威文档）。Coding Ready：是；实施与自动验证已完成。** 服务端不再按 `assignedToId` 过滤，前端只做只读接线，不存在用 UI 掩盖服务端越域的问题。
- **实施结果（2026-09-30）：**
  - 服务端 `WorkItemQueryService` 统一为“可见域并集”：ROLE-001 全域；ROLE-002/003/004 分别取客服域、计费与催缴域、工单域，多角色并集，均不按 `assignedToId` 过滤；删除原两查询合并与个人过滤分支。`WorkItemControllerIntegrationTest` 更新为 `list_role004_seesWorkOrderDomain`、`list_role002and004_csAndWorkOrderDomains`、`list_role003and004_billingCollectionAndWorkOrderDomains`，全类 13/13 通过。
  - 管理端 `AdminHome.vue` 新增“我的待办”面板：复用生成 Client `listMyWorkItems`（offset/limit/status），展示摘要、类型、状态与时间，覆盖加载、空态、查询失败（含重试）与加载更多；不引入任何写请求。新增 `admin-home-work-items.spec.ts` 三条源码断言（生成 Client 调用与分页/状态参数、文案与状态分支、只读无写操作）。
  - 门禁：Web `test:web` 30 文件 181/181、`typecheck:web`、`lint:web`、`build:web` 通过；Java 相关集成测试通过，全量 `clean verify` 结果见 CURRENT。
- **作者 Review（复核）：Ready。** 证据链：FR-OPS-004（v1.1.10）、PAGE-HOME-001（v1.1.13）、Quality TEST-OPS-002、Traceability FR-OPS-004 行；`WorkItemQueryService` 可见域并集实现；`AdminHome.vue` 与新增前端测试。负责人已接受功能与自动化验收；视觉验收完成后方可归档。

## 负责人验收记录（2026-09-30）

- 负责人接受 C01 的角色可见范围规则、服务端/前端行为及已记录的自动化验证结果。
- **负责人于 2026-09-30 确认 C01 通过视觉验收**；交付提交 `95cd108`（服务端可见域并集 + 管理端“我的待办”面板；Java 全量 758/758、Web 181/181）。C02 已获授权进入实施。
- 已归档（2026-10-04）：按 `tasks/README.md` 移入 `tasks/completed/`；归档随 B02 收口流程执行。
