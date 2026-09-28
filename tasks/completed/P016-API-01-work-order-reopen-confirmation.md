# 任务级 Spec：P016-API-01 管理端工单重开确认前端接线
> 状态：已完成 | 2026-09-28
> 当前进度：实现、自动化验证及隔离环境手工验收全部完成。

## 1. 目标

在管理端工单详情中接通现有 `confirmWorkOrderReopen`，让有权客服/经理能对业主提交的未解决反馈执行“确认重开”。请求成功后刷新工单详情；发生状态/版本冲突时重新加载当前事实并提示用户。

本 Spec 只覆盖确认路径。虽然现有 API、后端和 FLOW-004 也定义了驳回重开申请，但本任务不增加驳回按钮，不发送 `approved: false`，不扩展该能力。

## 2. 当前事实

### 2.1 API 契约与 Client

- OpenAPI：`POST /work-orders/{workOrderId}/confirm-reopen`，operationId 为 `confirmWorkOrderReopen`；服务端路径前缀为 `/api/v1`。
- `x-roles` 只允许 `ROLE-001`、`ROLE-002`。
- 请求包含 path `workOrderId`、必填 `If-Match` 字符串头和 JSON body；`approved` 必填，`comment` 可选且最多 500 字符。成功响应为 HTTP 200 `WorkOrderResponse`；404、409 为 Problem Details。
- 现有生成 Client `ConfirmWorkOrderReopenData` 要求 `path.workOrderId`、`headers['If-Match']`、`body.approved`。本任务传 `approved: true`，不传 `comment`，不把版本放在 body。
- `IfMatchParam` 说明版本不匹配时返回 409 `VERSION_CONFLICT`。后端 `loadForWrite` 校验版本，数据库条件更新失败也转为版本冲突。

来源：`docs/06-api-contract.yaml` § `/work-orders/{workOrderId}/confirm-reopen` 和 `IfMatchParam`；`packages/api-client/src/generated/sdk.gen.ts` 的 `confirmWorkOrderReopen`；`packages/api-client/src/generated/types.gen.ts` 的 `ConfirmWorkOrderReopenData`。

### 2.2 后端实际行为

- `WorkOrderController.confirmReopen` 接收 `If-Match` 头及 `ConfirmWorkOrderReopenRequest`，调用 `WorkOrderApplicationService.confirmWorkOrderReopen`。
- 服务端再次强制校验 `ROLE-001`/`ROLE-002`、工单状态和 `reopenRequested`，因此前端角色判断只控制可见性，不能替代服务端授权。
- 当前实际状态条件为 `CLOSED` 或 `PENDING_INSPECTION`，且 `reopenRequested` 必须为 true。`approved=true` 时转为 `IN_PROGRESS`、记录 `REOPEN_CONFIRMED`，并返回更新后的工单响应。
- API 还支持 `approved=false`：清除申请并记录 `REOPEN_REJECTED`。这是现有能力；本任务不提供其前端入口。

来源：`apps/server/src/main/java/com/propertyagent/server/workorder/controller/WorkOrderController.java` 的 `confirmReopen`；`.../application/WorkOrderApplicationService.java` 的 `confirmWorkOrderReopen`。

### 2.3 产品与领域规则

- `FR-WO-009` 要求业主可提交满意/未解决/补充说明，未解决时触发重新打开并通知物业人员。
- `FLOW-004` 第 7 步定义：未解决反馈产生 `reopenRequested`，主状态先不变；客服/经理确认后可从待验收或已关闭进入处理中并保留前次记录；驳回会清除申请并保留时间线。
- `AC-012` 覆盖已关闭工单的未解决反馈；确认后返回处理中并保留前次完工与验收记录。
- `STATE-WO-001` 当前明确列出 `CLOSED → IN_PROGRESS` 重开转换，但未单独列出 `PENDING_INSPECTION` 的“确认重开”转换。契约、服务实现和 FLOW-004 都允许 `PENDING_INSPECTION`，这是需在 Review 中明确记录的领域规则覆盖差异；本任务不自行改状态机。
- 负责人于 2026-09-28 确认：本次前端操作仅对 `CLOSED` 开放，以 Active Domain Model 明确的状态范围为准；不因此扩大到 `PENDING_INSPECTION`，也不修改领域状态机。

来源：`docs/02-v1-prd.md` 的 FR-WO-009/AC-012；`docs/03-product-design.md` 的 FLOW-004；`docs/04-domain-model.md` 的 STATE-WO-001。

### 2.4 页面、字段与权限实现现状

- `apps/web/src/admin/workorders/WorkOrderDetailPage.vue` 通过 `getWorkOrder` 加载详情；详情含 `id`、`status`、`reopenRequested`、`timeline`、`version` 等字段。页面已保留“业主申请重开”标签，并按本 Spec 接入仅限 `CLOSED` 状态的重开确认操作。
- 当前详情页从 `useAuthStore()` 读取 `auth.user?.roles`，再传给 `workOrderPermissions.ts` 的 `canInspectWorkOrder`、`canCancelWorkOrder` 等页面级权限函数。新操作应复用该权限工具模式，不新增角色或另造权限框架。
- 现有写操作把当前 `detail.version` 放入 `headers: { 'If-Match': detail.version || '0' }`，成功后调用 `load()` 重新执行 `getWorkOrder`。当前统一冲突判定 `stateConflict()` 识别 `STATE_CONFLICT`/`VERSION_CONFLICT`；错误提示使用 `errorMessage()`。

来源：`apps/web/src/admin/workorders/WorkOrderDetailPage.vue`、`workOrderPermissions.ts`、`apps/web/src/shared/api/errors.ts`。生成的 `WorkOrderDetailResponse.version` 为可选字符串，复用页面既有的 `detail.version || '0'` 传参方式。

### 2.5 追踪与现有测试基础

- 追踪矩阵将 `FR-WO-009 → FLOW-004 → confirmWorkOrderReopen → AC-012 → TEST-WO-004` 标为 Ready。
- `docs/08-quality-spec.md` 将 `AC-012` 映射到 `TEST-WO-004` 和 `TEST-SM-004`，验收语义是重开并保留前次记录。
- `WorkOrderIntegrationTest.repairLifecycleAndManagementInspectionFollowStateMachine` 已走通 ROLE-001、`If-Match`、`approved: true` 并断言响应进入 `IN_PROGRESS`；它不是前端测试，当前片段也未直接断言前次记录仍在时间线。
- `apps/web/src/admin/workorders/workOrderPermissions.spec.ts` 已覆盖页面级权限函数，适合扩展重开按钮的角色/状态测试。
- 未发现 `WorkOrderDetailPage.vue` 的行为型组件测试。`apps/web/src/__tests__/demo-experience-improvements.spec.ts` 已有基于 Vue 源码 `?raw` 的结构契约测试，可沿用当前测试方式检查请求参数、冲突刷新及不暴露驳回入口；不新增测试依赖。

来源：`docs/traceability-matrix.md` 的 FR-WO-009 行；`docs/08-quality-spec.md` AC-012 映射；`apps/server/src/test/java/com/propertyagent/server/workorder/WorkOrderIntegrationTest.java`；上述前端 Vitest 文件。

## 3. 修改文件

| 文件 | 预期修改 |
|---|---|
| `apps/web/src/admin/workorders/WorkOrderDetailPage.vue` | 引入现有 Client 方法；增加确认处理函数、提交状态和条件渲染的“确认重开”按钮；处理成功、冲突和一般错误。负责人确认按钮仅对 `CLOSED` 开放 |
| `apps/web/src/admin/workorders/workOrderPermissions.ts` | 增加单一职责的 `canConfirmWorkOrderReopen`，使用已有状态/角色 helper 文件组织方式 |
| `apps/web/src/admin/workorders/workOrderPermissions.spec.ts` | 覆盖角色、状态、`reopenRequested` 的允许与拒绝组合 |
| `apps/web/src/__tests__/demo-experience-improvements.spec.ts` | 沿用现有源代码契约测试，断言接入现有 operation、传当前版本、成功/冲突后刷新，且不暴露驳回路径 |

不改 OpenAPI、生成 Client、Java/Python、数据库、PRD、Product Design、Domain Model、Quality Spec 或追踪矩阵。负责人已决定本任务前端仅对 `CLOSED` 开放；后端和 FLOW-004 仍支持的 `PENDING_INSPECTION` 不在本次范围，本任务不修改相关权威文档。

## 4. 用户交互

1. 详情页继续展示现有“业主申请重开”标签。
2. 仅在权限和已确认的状态条件同时满足时显示一个“确认重开”按钮。
3. 用户点击后提交一次确认请求；提交期间按钮显示加载态并禁用，避免重复点击。
4. 成功后提示“工单已重开”，重新请求详情并展示服务端返回的最新状态、申请标记和时间线。
5. 不出现“驳回重开”按钮、不询问驳回理由、不提交 `approved: false`。本任务不增加新的确认弹窗或必填 comment 流程。

## 5. 权限条件

- 按钮可见条件必须只认当前 `auth.user?.roles` 中含 `ROLE-001` 或 `ROLE-002`。
- 复用 `workOrderPermissions.ts` 的页面级函数模式；不可只依赖路由可见性，也不可新增角色。
- `ROLE-003`、`ROLE-004`、`ROLE-005`、未登录或角色为空时按钮不可见。
- 服务端仍是最终授权边界；遇到 403 使用当前通用 API 错误提示处理。

## 6. 状态条件

- 必须要求 `reopenRequested === true`；false、缺失或 null 均不显示按钮。
- 本次按钮仅在 `status === 'CLOSED'` 时显示。`PENDING_INSPECTION` 虽为契约、服务实现及 FLOW-004 支持的前置状态，但负责人确认本任务不对该状态开放前端操作；不修改状态机或相关业务文档。
- 按钮只响应已有重开申请，不允许页面自行设置 `reopenRequested` 或改写工单状态。

## 7. 请求流程

1. 检查 `detail` 存在，角色和已确认的状态/申请标记仍满足按钮条件。
2. 调用生成 Client：

   ```ts
   confirmWorkOrderReopen({
     path: { workOrderId: detail.id },
     headers: { 'If-Match': detail.version || '0' },
     body: { approved: true },
   })
   ```

3. 不传 `approved: false`，不自行生成 `comment`，不新增 API 或客户端版本字段。
4. 收到成功响应后，按本页既有写操作模式调用 `load()`，由 `getWorkOrder` 获取完整最新详情；不把 `WorkOrderResponse` 直接冒充为 `WorkOrderDetailResponse`。

## 8. 成功状态

- 展示成功提示“工单已重开”。
- 重新请求详情后，以 `getWorkOrder` 返回的数据为准；确认成功的正常结果应为 `status === 'IN_PROGRESS'`、`reopenRequested === false`，且前次完工/验收记录仍保留。
- 如果成功响应后详情重取失败，不回滚已成功的业务操作；显示现有详情加载错误，并保留页面既有错误/重试行为。

## 9. 409 / 并发冲突处理

- 复用页面现有 `stateConflict(error)` 检查 `STATE_CONFLICT`、`VERSION_CONFLICT`。
- 收到任一冲突后调用 `load()` 重新读取 `getWorkOrder`，再提示“工单状态已变化，请重试”；不自动重放 POST、不尝试猜测或覆盖新版本。
- 刷新后若 `reopenRequested` 已清除、工单状态不在负责人确认的允许集合中或当前角色无权，按钮随新详情隐藏。
- 其他 409/错误码由现有 `errorMessage(error, '操作失败')` 处理；其中 `VERSION_CONFLICT`、`STATE_CONFLICT` 的通用映射继续来自 `apps/web/src/shared/api/errors.ts`，不在页面复制一套映射。

## 10. 加载状态

- 新增操作专用 `reopenSubmitting` 状态；请求期间按钮禁用并显示加载态，防止重复提交。
- 页面初次加载和成功/冲突后的 `getWorkOrder` 继续使用现有 `loading`/`load()` 行为。
- 不将 `reopenSubmitting` 误用为详情加载状态；请求失败后必须在 `finally` 清除提交状态。

## 11. 错误状态

| 情况 | 处理 |
|---|---|
| 401 / 会话失效 | 复用 `errorMessage` 的 UNAUTHENTICATED 映射 |
| 403 | 复用 `errorMessage`，提示当前账号无权执行；按钮权限 helper 同时应隐藏正常情况下不可用的操作 |
| 404 | 复用 Problem Details 的错误码/detail/fallback；不伪报成功 |
| 409 `VERSION_CONFLICT` 或 `STATE_CONFLICT` | 重新加载详情并提示状态已变化；不自动重试 |
| 其他网络/服务错误 | 复用 `errorMessage(error, '操作失败')`；清除提交态，允许用户按最新页面状态手动重试 |
| 详情刷新失败 | 使用 `load()` 当前统一加载错误；不得用确认 POST 响应拼接伪造的完整详情 |

## 12. 验收标准

1. `ROLE-001`/`ROLE-002` 且工单状态为 `CLOSED`、`reopenRequested === true` 时，详情页显示“确认重开”；其余角色、无待确认申请和其他状态（包括 `PENDING_INSPECTION`）均隐藏。
2. 点击按钮只发出一次 `confirmWorkOrderReopen`，path 使用当前工单 ID，`If-Match` 使用当前详情版本，body 严格为 `{ approved: true }`。
3. 成功后再次调用 `getWorkOrder`，页面呈现服务端最新状态/标记/时间线；成功 toast 与按钮状态正确。
4. 并发冲突后触发详情刷新，给出变化提示，不自动重发请求；刷新失败和一般错误不显示成功提示。
5. 请求期间重复点击不能形成并行 POST；请求结束后加载态可恢复。
6. 页面不出现驳回重开操作，不发送 `approved: false`；不新增角色、API、状态转换或 Agent 操作。
7. 相关 Web 自动化测试、类型检查、Lint 通过；手工验证覆盖允许角色、隐藏角色、允许/不允许状态、成功刷新及 409 冲突。

## 13. 自动化测试

- 扩展 `workOrderPermissions.spec.ts`：仅 `ROLE-001`/`ROLE-002` 在 `CLOSED` 且 `reopenRequested=true` 时为 true；其他角色、无申请、缺失申请及其他状态（包括 `PENDING_INSPECTION`）为 false。
- 扩展 `demo-experience-improvements.spec.ts` 的 Vue `?raw` source-contract 测试，检查：导入并调用 `confirmWorkOrderReopen`；请求使用 `detail.id`、`detail.version || '0'`、`approved: true`；成功和冲突分支调用 `load()`；没有驳回按钮或 `approved: false` 写入。
- 后端 `WorkOrderIntegrationTest.repairLifecycleAndManagementInspectionFollowStateMachine` 已有 ROLE-001 成功路径，作为 API/服务现状基线；本任务不改 Java 测试或服务端授权。
- 使用仓库已配置命令验证：`npm run test:web`、`npm run typecheck:web`、`npm run lint:web`。实施前按当前 `docs/CURRENT.md` 和 System Design 确认命令仍适用。
- 本 Spec 阶段不运行测试；上述为获 Review 后实现的验收要求。

## 14. 手工验证

在隔离的本地演示/测试环境，使用已有测试角色和工单数据，不在生产环境制造请求：

1. 分别以 `ROLE-001`、`ROLE-002` 查看符合负责人确认条件且存在待确认申请的详情，检查按钮出现；使用 `ROLE-003`、`ROLE-004`、`ROLE-005` 检查按钮不出现。
2. 检查 `reopenRequested` 为 false/缺失及状态非 `CLOSED`（包括 `PENDING_INSPECTION`）的工单不显示按钮。
3. 点击“确认重开”，检查请求 URL、`If-Match`、`{approved:true}`，确认没有驳回请求；成功后检查新 GET、IN_PROGRESS、申请标记清除及时间线保留。
4. 在另一会话先改变工单版本或待确认状态，再从旧详情提交；确认收到 409 后重取详情、按钮按新状态隐藏/更新、页面提示重试，且没有重复 POST。
5. 模拟普通网络错误，确认错误提示可见、提交按钮恢复，不出现成功提示。

## 15. 明确不包含内容

- 不新增 API、Java/Python 服务端逻辑、数据库字段/Migration、生成 Client 或依赖。
- 不实现“驳回重开”按钮或 `approved:false` 请求；不新增 comment 输入。
- 不修改业务状态机、角色权限、审计规则或 Agent 工具。
- 不重做工单详情页面布局，不改已有取消、驳回工单、验收、接单、派单等操作。
- 不在本任务中处理全量工单页面 API 缺口。

## 16. Review 结论与就绪状态

**编码就绪：Ready（负责人于 2026-09-28 确认仅 CLOSED 后执行）**

已确认：API、生成 Client、Java 接线和权限均存在；正向确认重开路径已有后端测试基线；前端已有可扩展的操作权限 helper、冲突处理和详情刷新模式。

负责人决策：仅 `CLOSED` 显示操作，符合 Active Domain Model 已明确的状态转换；`PENDING_INSPECTION` 的既有后端能力不在本次前端范围。本实现及自动化验证已完成；专用隔离环境中的浏览器写链路手工验收仍待具备测试账号与数据后执行。

## 17. 实施结果

- `npm run test:web`：通过，22 个测试文件、133 个用例。
- `npm run typecheck:web`：通过。
- `npm run lint:web`：通过。
- 自动化用例覆盖角色、状态、申请标记、请求参数、成功/冲突刷新、提交加载态及不暴露驳回入口。
- 隔离环境浏览器验收于 2026-09-28 完成，详见 §18；真实浏览器写操作仅发送到克隆测试库，未改常驻演示库。

## 18. 隔离环境手工验收结果

| 检查 | 结果 |
|---|---|
| ROLE-001、ROLE-002 允许条件 | 两种角色均能查看 `CLOSED + reopenRequested=true` 详情并看到“确认重开”。 |
| ROLE-003/004/005 边界 | ROLE-003、ROLE-004 访问管理端详情被前端路由拒绝并显示无权限；ROLE-005 登录后进入业主端，访问管理端详情被重定向回业主端；均未出现重开操作。 |
| 不满足状态 | `CLOSED + reopenRequested=false` 以及 `IN_PROGRESS + reopenRequested=true` 均不显示按钮。 |
| ROLE-002 成功写入 | 点击只提交确认操作；详情刷新为 `IN_PROGRESS`、申请标记清除；`REOPEN_CONFIRMED` 事件新增，原 `COMPLETE`/`INSPECT` 事件仍保留，页面显示成功反馈。 |
| 陈旧版本冲突 | 打开详情后仅在克隆库将版本递增，再提交旧版本；收到 409、重新读取服务端版本，不自动重放，页面提示状态已变化。 |
| 服务不可达错误 | 停止隔离后端后提交，显示“操作失败”，不显示成功，按钮在请求结束后恢复可用。 |
| Phase 1 列表/详情回归 | ROLE-001 成功读取工单列表及既有筛选/分页/状态汇总；ROLE-001/002 成功读取详情和现有时间线字段。 |

**隔离与清理：** 使用 `property_app` 的一次性克隆库和不同端口运行 API/Web，造数只发生在克隆库。完成后已关闭 Playwright/测试服务并删除克隆数据库、数据库快照与临时 Vite 配置；常驻 `property_app` 未执行任何写操作。

**结论：** P016-API-01 验收通过；B01 Phase 1 的 API-32 手工门槛及 12.a/13.a 列表/详情基线回归完成。自动化测试与手工写链路证据分别记录，不相互替代。

## 修订记录

- 2026-09-28：建立 P016-API-01 Spec；负责人确认操作仅对 CLOSED 开放；完成管理端前端接线与自动化验证。
