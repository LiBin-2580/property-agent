# 任务级 Spec：P012-UI-4 收费、催缴与审批视觉迁移

> 状态：已完成 | 2026-09-27

## 来源

- ExecPlan：`docs/plans/active/P012-trusted-ai-visual-system-migration.md` §6、§11
- 视觉权威：`docs/design-system.md` Active v2.0.2
- 页面与流程：`PAGE-BILL-001`～`PAGE-BILL-003`、`PAGE-COL-001`、`PAGE-AGT-001`；`FLOW-005`～`FLOW-007`
- 需求与追踪：`FR-BILL-001`～`FR-BILL-014`、`FR-COL-001`～`FR-COL-011`、`FR-AGT-001`～`FR-AGT-005`；对应追踪矩阵均为 `Ready`
- 质量门禁：`docs/08-quality-spec.md` §3、§6、§9、§10；视觉 Review 遵循 Design System §12

## 目标

将管理端财务运营闭环的收费标准、账单生成、账单缴费、催缴任务和 L2 审批页面迁移到“可信智能运营”视觉基线。只调整页面层级、Design Token、字号、间距、阴影、窄屏布局和键盘入口；不改变 API、金额计算、权限、状态机、审计或幂等语义。

## 编码就绪

结论：`Ready`。

已确认：

- Design System v2.0.2、Product Design、Quality Spec 和 Traceability Matrix 均为 Active/Ready。
- 本批最多修改 5 个生产页面；配套只新增本任务 Spec 与单一视觉契约测试。
- 账单预览、异常项禁止确认、缴费分配、账单取消、催缴详情和审批终态门禁均已有实现事实，测试只做防回归保护。
- 目标视口为管理端 `1440 × 900`；窄屏只要求不溢出、控件可达和 Dialog/Drawer 有 viewport 约束，正式截图统一留 UI-10。

已知但不在本批裁决的差异：

- Product Design 页面目录中的财务/管理员角色说明与部分现有路由、按钮 helper 的细粒度差异，本批不修改、不新增权限断言，也不把视觉迁移当作权限变更链。
- `PAGE-AGT-001` 在 Product Design 中只列 `ROLE-001`、`ROLE-003`；当前路由 meta 允许 `ROLE-001`、`ROLE-002`、`ROLE-003` 进入审批页，`ROLE-002` 可进入并查看“我的” Tab。这是既有路由/权限差异，本批只保留当前页面行为，不裁决或固化权限变更。
- 页面现有业务文案、状态枚举和 API 错误处理以当前代码与 Active 文档共同为事实；发现冲突时记录并交由项目负责人另行决策。

Blocking：无。

## 文件清单

生产页面/组件（本批唯一生产修改范围，共 5 个）：

| 文件 | 视觉操作 |
|---|---|
| `apps/web/src/admin/billing/ChargeStandardPage.vue` | 页面标题、工具栏、表格层级、560px Dialog 的窄屏宽度约束与 Token 迁移 |
| `apps/web/src/admin/billing/BillGenerationPage.vue` | 预览摘要、异常状态、表单操作区、三列摘要窄屏单列与 Token 迁移 |
| `apps/web/src/admin/billing/BillsPage.vue` | 账单/详情/缴费/更正层级、硬编码阴影清理、640px Drawer 与 680/480px Dialog 响应式、分配表单窄屏单列 |
| `apps/web/src/admin/collection/CollectionTasksPage.vue` | 催缴任务与欠费清单工具栏、长 ID、700px Drawer 响应式和详情层级 |
| `apps/web/src/admin/agent/ApprovalQueuePage.vue` | 审批卡片、风险信息、终态操作和 Tab/Enter/Space 键盘打开入口 |

配套控制文件：

| 文件 | 操作 |
|---|---|
| `apps/web/src/__tests__/finance-admin-visual.spec.ts` | 新增 raw-import 静态视觉与关键行为防回归契约 |
| `docs/plans/active/P012-trusted-ai-visual-system-migration.md` | UI-4 完成后回填进度、发现和验证证据 |
| `docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md` | 达到批次完成条件后回填进度与用户可见变化 |

## 必须保持的行为

### 收费标准（`ChargeStandardPage.vue`）

- `listChargeStandards` 的筛选、分页、加载态和错误反馈不变。
- `ROLE-003` 编辑、`ROLE-001` 停用的现有 helper 与按钮门禁不变；保存和停用继续携带 `If-Match` 版本条件。
- 新建/编辑表单校验、生效期间重叠提醒、停用二次确认和刷新行为不变。

### 账单生成（`BillGenerationPage.vue`）

- 房屋分页加载、费用类型和账期选择、`previewBills` 预览请求不变。
- 预览不落正式账；`errorCount > 0` 时确认按钮继续禁用，`confirmGenerate` 继续 fail closed。
- 正式生成继续调用 `generateBills` 并携带 `Idempotency-Key`；loading、成功和错误反馈不变。
- 三列摘要只在窄屏改为单列，不改变统计字段和异常行表达。

### 账单与缴费（`BillsPage.vue`）

- 账单筛选、详情读取、缴费登记、更正/冲销和取消操作及错误刷新行为不变。
- `ROLE-003` 财务操作门禁、账单取消的 `If-Match` 与 `Idempotency-Key` 不变；已有财务记录的取消规则由服务端继续裁决。
- 金额统一通过 cents 转换、分配合计、余额和重复账单校验；分配不合法时禁止提交，提交载荷继续使用 `moneyForSubmission`。
- 详情 Drawer、缴费 Dialog、更正 Dialog 仅增加 viewport 约束；分配行窄屏单列，不改变字段或校验。

### 催缴管理（`CollectionTasksPage.vue`）

- `listCollectionTasks`、`listArrears`、`getCollectionTask` 查询参数、分页和状态映射不变。
- 任务详情继续展示提醒、缴费承诺和服务争议；长任务/账单 ID 不得撑破窄屏。
- 工具栏允许换行，700px Drawer 仅增加 viewport 宽度约束，不改变查询或状态语义。

### L2 审批队列（`ApprovalQueuePage.vue`）

- 待审批/全部/我的 Tab、分页、详情读取和维修人员加载 API 不变。
- `canApproveApproval`、`canWithdrawApproval` helper 与当前角色输入不变；审批操作继续携带 `If-Match`，批准继续使用稳定 `Idempotency-Key`。
- `terminal` 状态继续禁止审批操作；当前实现仅在错误信息包含“状态”时刷新列表并重新打开详情，不执行旧动作。由 `If-Match` 导致的 `VERSION_CONFLICT` 当前不会自动刷新，这是既有恢复缺口，另开任务处理，本批不扩大范围或宣称已覆盖全部 409。
- 审批卡片支持 Tab 聚焦，并以 Enter/Space 打开详情；风险等级、对象快照、预计副作用和操作者信息保持可见。

## 视觉约束

- 五个页面只使用 `tokens.css` 中的活动 Token（如 `--spacing-1/2/3/4/6/8`、`--font-size-body/secondary/h1/h2`、语义色、`--shadow-*`）；不得新增十六进制颜色、Legacy alias、硬编码字号或非 Token 阴影。
- 页面私有 CSS 的间距声明使用活动 Token；允许 `margin: 0` 等 reset，不允许把固定 px/rem 间距写入页面样式或模板 inline style。
- Dialog/Drawer 宽度使用 `min(<基准宽度>, calc(100vw - var(--spacing-*)))`，避免 390px/窄桌面横向溢出。
- 主操作、警告、危险和 L2 等待状态继续同时提供文字/组件语义，不用颜色单独表达。
- 正式截图、人工焦点/触控目标和 `1440 × 900` 视觉结论不在 UI-4 提前宣称，统一留 UI-10。

## 自动契约设计

`finance-admin-visual.spec.ts` 从 Vue raw source 检查：

1. Legacy alias 完整零命中，特别是精确拦截 `--color-text`，不误伤活动的 `--color-text-primary`、`--color-text-regular`、`--color-text-secondary` 等后缀；同时阻止 hex、硬编码 font、非 Token `box-shadow` 和模板 inline spacing。
2. 五页仍保留关键 API/handler、现有 `ROLE-*` helper、`If-Match`、`Idempotency-Key`、预览异常门禁、金额分配校验、当前“状态”错误分支刷新和审批终态门禁；不把该分支扩大解释为 `VERSION_CONFLICT` 自动恢复。
3. 560/640/700px Drawer/Dialog 具备 viewport 宽度约束；账单生成摘要和缴费分配在窄屏有单列表达；审批卡提供 Tab/Enter/Space 入口。

首轮在生产页面尚未迁移时应红灯，记录 Legacy alias、Bills 硬编码阴影和缺少窄屏/键盘表达的证据；生产页面完成后重跑并作为本批视觉门禁之一。

## 验收标准

1. 五个生产页面中 Legacy alias、硬编码 hex/font/shadow/inline spacing 零命中。
2. 收费标准、账单生成、账单缴费、催缴查询和 L2 审批的关键 API、权限 helper、状态/版本/幂等和金额校验契约通过。
3. Dialog/Drawer、摘要卡、缴费分配和审批卡的窄屏/键盘静态表达通过；不声明人工截图验收。
4. 定向测试、Web typecheck、Lint、全量测试、生产构建与 `git diff --check` 通过；失败命令必须记录并区分存量环境噪声。
5. UI-10 之前不生成或宣称管理端正式视觉截图通过。

## 验证

```powershell
npm run test -w @property-agent/web -- finance-admin-visual.spec.ts
npm run typecheck -w @property-agent/web
npm run lint -w @property-agent/web
npm run test -w @property-agent/web
npm run build -w @property-agent/web
git diff --check
```

## Never do

- 不修改上述 5 个生产页面之外的生产文件、路由、API、角色权限、状态机、金额算法或后端。
- 不通过删除行为断言、跳过测试或放宽 Legacy 正则来制造绿灯。
- 不裁决 Product Design/路由已有权限差异；需要权限调整时另开产品/权限任务。
- 不把当前“状态”错误分支刷新描述扩大为所有 409；`VERSION_CONFLICT` 自动刷新缺口保留给独立恢复任务。
- 不把自动测试结果当作 UI-10 人工截图验收，不在本批新增依赖或图标/字体。

## 实施结果

- 5 个生产页面完成 Active Token、信息层级和响应式迁移；Legacy alias、硬编码颜色/字号/阴影和 inline spacing 均已清零。
- 财务与催缴 4 页的 `<script setup>` 与 UI-4 前基线一致；审批页只新增中文显示映射、动态风险/审批角色文案和键盘可达辅助函数，原审批 API、权限 helper、If-Match、幂等和冲突逻辑保持不变。
- 账单生成在 `1279px` 以下进入两列、`767px` 以下进入单列；560/680/480px Dialog 与 640/700px Drawer 均增加 viewport 约束；缴费分配在窄屏改为单列。
- 新增 `finance-admin-visual.spec.ts`，视觉与关键行为契约 6/6；连同 billing/collection/approval 逻辑定向测试共 45/45，通过 Web 全量 140/140、typecheck、Lint（0 error/59 个存量 warning）、生产构建和 `git diff --check`。
- 两路独立 Review 发现并修复账单生成窄桌面溢出、审批风险等级硬编码与测试假绿问题；最终均为 `Ready`，无 P1/P2。
- 已知恢复缺口：审批 `VERSION_CONFLICT` 当前不会自动刷新列表/详情；该行为在 UI-4 前已存在，超出纯视觉授权，需另开恢复任务。状态冲突的既有刷新行为保持不变。
- UI-10 截图验收继续保持 Pending，未以静态测试或构建结果替代人工视觉结论。
