# 任务级 Spec：P012-UI-5 物业台账与报修工单视觉迁移

> 状态：已完成 | 2026-09-27

## 来源

- ExecPlan：`docs/plans/active/P012-trusted-ai-visual-system-migration.md` §6、§11
- 视觉权威：`docs/design-system.md` Active v2.0.2
- 页面与流程：`PAGE-ADM-002`、`PAGE-WO-001`、`PAGE-WO-002`；`FLOW-004`
- 需求与追踪：`FR-ADM-003`～`FR-ADM-005`、`FR-WO-001`～`FR-WO-012`；对应追踪矩阵均为 `Ready`
- 质量门禁：`docs/08-quality-spec.md` §3、§6、§9、§10；视觉 Review 遵循 Design System §12

## 目标

将管理端小区/楼栋/房屋台账和报修工单列表、详情迁移到“可信智能运营”视觉基线。只调整页面层级、Design Token、字号、间距、圆角、阴影、窄屏表格/Dialog 和信息表达；不改变 API、路由、角色、状态机、附件、超时、If-Match 或 Agent 决策事实。

## 编码就绪

结论：`Ready`。

已确认：

- Design System v2.0.2、Product Design、Quality Spec 和 Traceability Matrix 均为 Active/Ready。
- 本批最多修改 5 个生产页面/组件；配套只新增本任务 Spec 与单一视觉契约测试。
- Community/Building/Unit 当前 API 契约没有 If-Match 请求头，本批不自行增加；工单详情的取消、驳回、预计完成、验收和超时配置更新继续使用现有 If-Match。
- 工单详情必须展示最新已落库 Agent 决策：分类、置信度、风险、L3 原因、推荐人员、推荐理由和决策/执行路径；推荐人员不得被渲染成已自动派单。
- 目标视口为管理端 `1440 × 900`；窄屏要求 Dialog、树/表格和详情内容不横向撑破，正式截图统一留 UI-10。

已知但不在本批裁决的差异：

- `PAGE-ADM-002`/当前路由允许 `ROLE-001`、`ROLE-002` 进入，但三个台账组件当前编辑 helper 仅为 `ROLE-001`；本批保留既有 helper，不裁决权限产品差异。
- Product Design 的 `PAGE-WO-001`/`PAGE-WO-002` 列出 `ROLE-004`，当前管理端路由为 `ROLE-001`、`ROLE-002`，维修人员使用独立 `/repair/*` 入口；本批不改路由或权限边界。

Blocking：无。

## 文件清单

生产页面/组件（本批唯一生产修改范围，共 5 个）：

| 文件 | 视觉操作 |
|---|---|
| `apps/web/src/admin/community/CommunityLedgerPage.vue` | 小区信息卡、编辑 Dialog、子模块层级和窄屏宽度 |
| `apps/web/src/admin/community/components/BuildingSection.vue` | 楼栋卡片/表格、空状态、编辑 Dialog、表格滚动和 Token |
| `apps/web/src/admin/community/components/UnitSection.vue` | 房屋树、搜索工具栏、编辑 Dialog、长内容换行和窄屏布局 |
| `apps/web/src/admin/workorders/WorkOrderListPage.vue` | 筛选表单、列表表格、路由详情入口、分页与窄屏表格 |
| `apps/web/src/admin/workorders/WorkOrderDetailPage.vue` | 状态/动作卡、附件、时间线、超时配置、Agent 决策字段和响应式详情 |

配套控制文件：

| 文件 | 操作 |
|---|---|
| `apps/web/src/__tests__/property-workorders-visual.spec.ts` | 新增 raw-import 静态视觉与关键行为防回归契约 |
| `docs/plans/active/P012-trusted-ai-visual-system-migration.md` | UI-5 完成后回填进度、发现和验证证据 |
| `docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md` | 达到批次完成条件后回填进度与用户可见变化 |

## 必须保持的行为

### 小区台账（`CommunityLedgerPage.vue`）

- `getCommunity` 加载、空/失败状态、`ROLE-001` 编辑入口、`openEdit` 表单回填和 `submitEdit` 更新行为不变。
- `updateCommunity` 继续使用当前 API body；当前契约没有 If-Match，本批不增加版本头或改变服务端并发语义。
- `BuildingSection`、`UnitSection` 子模块继续在同一路由中呈现。

### 楼栋（`BuildingSection.vue`）

- `listBuildings` 加载、空状态、`createBuilding`/`updateBuilding` 分支、编辑表单回填和提交 loading 不变。
- `ROLE-001` `canEdit` helper 与新建/编辑按钮门禁不变；更新请求继续使用现有 `buildingId` path 和 body，不新增 If-Match。
- 表格操作列、固定列和 Dialog 仅做 Token/响应式迁移。

### 房屋（`UnitSection.vue`）

- 首次 `listBuildings` 加载楼栋树；展开节点按 `buildingId`、`offset: 0`、`limit: 100` 懒加载房屋。
- 关键词搜索继续循环 `listUnits` 分页并按楼栋分组；清空搜索恢复树，回车/按钮搜索行为不变。
- `ROLE-001` 编辑/新建门禁、面积校验、楼栋不可编辑约束、`createUnit`/`updateUnit` body 和刷新路径不变。
- 树节点、长备注和工具栏在窄屏可读，不改变懒加载或搜索语义。

### 工单列表（`WorkOrderListPage.vue`）

- `listWorkOrders` 继续传递 status、riskLevel、buildingId、keyword、offset 和 limit；筛选、回车、查询、分页和 loading/empty 状态不变。
- 详情按钮继续跳转命名路由 `admin-workorder-detail` 并传递 `workOrderId`；不改 URL、路由 meta 或角色范围。
- 工单状态标签和风险字段继续显示当前服务端事实；表格在窄屏通过滚动/容器适配，不把表格压缩成不可读布局。

### 工单详情（`WorkOrderDetailPage.vue`）

- `getWorkOrder`、返回列表路由、状态/风险/版本/房屋/业主/预计完成时间和时间线展示不变。
- 取消、驳回、预计完成、验收和超时配置更新继续调用现有 permission helper；所有当前版本保护的写操作继续携带 `If-Match`。
- `stateConflict`、CanceledError 和普通错误分支继续保持当前刷新/提示语义，不因视觉迁移扩大权限或重试副作用。
- 附件继续支持多选图片上传（JPEG/PNG/WebP）、`uploadWorkOrderAttachments`、已上传附件 `downloadFile` 和刷新详情。
- 超时配置继续由 `canManageTimeoutSettings` 门禁，读取 `getWorkOrderTimeoutSettings`，更新 `updateWorkOrderTimeoutSettings` 并携带版本头；接单/验收超时计算和“已超时”语义不变。
- Agent 决策卡继续由 `hasAgentDecision` 控制空态；显示分类、置信度、风险、L3 原因、推荐维修人员、推荐理由、分类时间和 `decisionPath`。`decisionPath` 必须表达 L1/L2/L3/拒单/等待执行等已落库事实，不能把推荐人员或建议动作写成已执行。

## 视觉约束

- 五个页面只使用 `tokens.css` 活动 Token；不得新增 Legacy alias、十六进制颜色、硬编码字号、非 Token 阴影/圆角或固定间距。
- 禁止模板 inline spacing（包括 `margin`、`padding`、`gap`、`width`、`height` 等页面布局/控件尺寸）；页面私有 CSS 间距和圆角使用 Token。
- Community/Building/Unit Dialog 使用 `min(<基准宽度>, calc(100vw - var(--spacing-*)))`；表格或树容器在窄屏提供可读的滚动/换行表达。
- 工单详情动作、风险和 Agent 决策同时提供文案与结构化字段，不以颜色单独表达状态，不新增内部推理过程或改变建议/执行边界。
- 正式 `1440 × 900` 截图、人工焦点/表格可读性结论和 UI-10 验收仍 Pending。

## 自动契约设计

`property-workorders-visual.spec.ts` 从五个 Vue raw source 检查：

1. Legacy alias 完整零命中（含精确 `--color-text` 边界，不误伤 `--color-text-primary` 等活动后缀），同时阻止 hex、硬编码 font/shadow/radius 和模板 inline spacing。
2. Community/Building/Unit 的关键 API、handler、`ROLE-001` helper、树懒加载/搜索分页和当前 API 载荷不变；不虚构这些 CRUD 的 If-Match。
3. 工单列表筛选字段、query、命名路由和 `workOrderId` 参数不变；详情 permission helper、API、If-Match、附件上传/下载、超时配置和冲突处理入口不丢失。
4. 工单详情 Agent 字段与 `decisionPath` 真实绑定，保留“推荐≠执行”安全语义；Dialog 宽度、表格/树容器和窄屏表达有明确静态契约。

首轮在生产页面尚未迁移时应红灯，至少记录 Legacy alias 和 Unit/WorkOrderDetail inline spacing；生产页面完成后重跑并作为本批视觉门禁之一。

## 验收标准

1. 五个生产页面中 Legacy alias、hex、硬编码 font/shadow/radius 和 inline spacing 零命中。
2. 台账 CRUD、树懒加载/搜索、工单列表筛选/路由、详情权限/If-Match/附件/超时/Agent 决策行为契约通过。
3. Dialog、表格/树和工单详情在窄屏具备 viewport 约束或滚动表达；建议与执行事实没有混淆。
4. 定向测试、Web typecheck、Lint、全量测试、生产构建与 `git diff --check` 通过；失败命令必须记录并区分存量环境噪声。
5. UI-10 之前不生成或宣称管理端正式视觉截图通过。

## 验证

```powershell
npm run test -w @property-agent/web -- property-workorders-visual.spec.ts
npm run typecheck -w @property-agent/web
npm run lint -w @property-agent/web
npm run test -w @property-agent/web
npm run build -w @property-agent/web
git diff --check
```

## Never do

- 不修改上述 5 个生产页面之外的生产文件、路由、API、角色权限、状态机、金额或 Agent 决策算法。
- 不给 Community/Building/Unit 当前无 If-Match 的 API 擅自增加版本语义；不删除工单详情已有 If-Match。
- 不把推荐维修人员、分类结果或 Agent 建议渲染成已派单/已执行事实，不展示 Chain of Thought。
- 不通过删除行为断言、跳过测试或放宽 Legacy 正则制造绿灯。
- 不裁决 Product Design 与当前路由/角色差异；需要权限调整时另开产品/权限任务。
- 不把自动测试结果当作 UI-10 人工截图验收，不在本批新增依赖或图标/字体。

## 实施结果

- 5 个生产页面完成 Active Token、标题/卡片层级、响应式 Dialog、表格/树滚动与窄屏详情迁移；Legacy alias、hex、硬编码 font/shadow/radius 和 inline spacing 清零。
- 五个页面的 `<script setup>` 与 UI-5 前基线哈希一致；台账 CRUD、房屋树懒加载/分页搜索、工单筛选/路由、权限 helper、If-Match、附件、超时和状态冲突逻辑未改。
- 工单 Agent 决策继续通过 `hasAgentDecision` 与 `decisionPath` 展示已落库事实；推荐人员与理由保持建议信息，没有误报为已派单或已执行。
- 视觉契约与工单权限/决策/超时定向测试 30/30；Web 全量 153/153、typecheck、Lint（0 error/2 个 AuditEventPage 存量 warning）、生产构建和 `git diff --check` 通过。
- 三路 Luna Max 独立 Review 均为 `Ready`，无 P1/P2；正式截图和人工窄屏验收继续留 UI-10。
