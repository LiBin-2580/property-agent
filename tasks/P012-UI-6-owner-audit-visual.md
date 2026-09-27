# 任务级 Spec：P012-UI-6 业主资料、账号与审计视觉迁移

> 状态：已完成 | 2026-09-27

## 来源

- ExecPlan：`docs/plans/active/P012-trusted-ai-visual-system-migration.md` §6、§11
- 视觉权威：`docs/design-system.md` Active v2.0.2
- 页面与流程：`PAGE-ADM-003`、`PAGE-ADM-005`、`PAGE-AUDIT-001`
- 需求与追踪：`FR-ADM-005`、`FR-ADM-006`、`FR-ADM-010`、`FR-OPS-001`～`FR-OPS-003`；对应追踪矩阵均为 `Ready`
- 质量门禁：`docs/08-quality-spec.md` §3、§6、§9、§10；视觉 Review 遵循 Design System §12

## 目标

将管理端业主联系人、房屋绑定、业主账号和审计查询页面迁移到“可信智能运营”视觉基线。只调整页面层级、Design Token、字号、间距、圆角、阴影、表格/Drawer/Dialog 窄屏表达和详情信息层级；不改变 API、路由、角色、绑定历史、主要缴费责任人、账号状态或审计对象跳转语义。

## 编码就绪

结论：`Ready`。

已确认：

- Design System v2.0.2、Product Design、Quality Spec 和 Traceability Matrix 均为 Active/Ready。
- 本批最多修改 5 个生产页面/组件；配套只新增本任务 Spec 与单一视觉契约测试。
- `PAGE-ADM-003` 当前路由允许 `ROLE-001/002/003` 读取联系人与绑定信息；联系人/绑定写入口当前 helper 只允许 `ROLE-001/002`，因此 ROLE-003 在页面上保持只读。
- `PAGE-ADM-005` 当前路由允许 `ROLE-001/002`；业主账号创建复用 API 的既有 001/002 能力，停用、启用和重置密码按钮由页面 `ROLE-001` helper 门禁。
- 绑定 API 当前没有 `If-Match` 请求头；`BindingResponse.version` 是服务端响应元数据，本批不自行增加版本条件或写入新的并发语义，继续保护绑定 ID、生效/失效日期与责任人历史。
- `PAGE-AUDIT-001` 的角色域裁剪由服务端/路由契约负责；页面继续传递业务域、操作者、对象、风险、结果、关联 ID 和时间范围筛选，并保留详情失败降级与对象路由映射。
- 目标视口为管理端 `1440 × 900`；窄屏要求表格可滚动、Dialog/Drawer 有 viewport 约束，正式截图统一留 UI-10。

已知但不在本批裁决的差异：

- Product Design 的角色矩阵与页面当前写入口细分不同，本批不扩权、不收权、不修改路由 meta。
- 审计对象类型若没有 `objectRoutes` 映射，当前页面继续显示安全提示，不新增路由或猜测跳转目标。

Blocking：无。

## 文件清单

生产页面/组件（本批唯一生产修改范围，共 5 个）：

| 文件 | 视觉操作 |
|---|---|
| `apps/web/src/admin/owner/OwnerContactPage.vue` | 联系人/绑定子模块层级、页面间距和窄屏容器 |
| `apps/web/src/admin/owner/components/ContactList.vue` | 联系人筛选、CRUD 表格、房屋标签、编辑 Dialog 和响应式表格 |
| `apps/web/src/admin/owner/components/BindingPanel.vue` | 房屋选择、绑定表格、责任人历史时间线、绑定/终止 Dialog 和响应式布局 |
| `apps/web/src/admin/owner/OwnerAccountsPage.vue` | 账号筛选、创建/停用/启用/重置操作、联系人防抖搜索、创建 Dialog 和窄屏表格 |
| `apps/web/src/admin/audit/AuditEventPage.vue` | 多维筛选、审计表格、详情 Drawer、失败降级、脱敏上下文和对象跳转 |

配套控制文件：

| 文件 | 操作 |
|---|---|
| `apps/web/src/__tests__/owner-audit-visual.spec.ts` | 新增 raw-import 静态视觉与关键行为防回归契约 |
| `docs/plans/active/P012-trusted-ai-visual-system-migration.md` | UI-6 完成后回填进度、发现和验证证据 |
| `docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md` | 达到批次完成条件后回填进度与用户可见变化 |

## 必须保持的行为

### 业主联系人（`OwnerContactPage.vue`、`ContactList.vue`）

- 页面继续组合 `ContactList` 与 `BindingPanel`，不改变路由或子模块职责。
- `listOwnerContacts` 继续按关键词、offset、limit 查询；搜索、回车、清空、分页和 loading/empty 状态不变。
- `ROLE-001/002` 继续可新建/编辑联系人；ROLE-003 继续保留读取而无写入口。
- 创建继续加载房屋选项并提交 `name`、`phone`、可选 `unitIds`；编辑继续只提交 `name`、`phone`，不声称可修改既有关联房屋。
- 联系人表格继续展示姓名、手机号、关联房屋标签；编辑 Dialog 仅调整视觉与 viewport 约束。

### 房屋绑定与责任人历史（`BindingPanel.vue`）

- `listUnits` 继续以关键词分页加载房屋；选中房屋后 `listUnitBindings` 加载有效与历史绑定，`listOwnerAccounts` 加载可绑定账号。
- `ROLE-001/002` 继续可绑定、切换/取消主要缴费责任人和终止有效绑定；ROLE-003 只读。
- `createBinding` 继续提交 `ownerAccountId`、`isPrimaryPayer`；`updateBinding` 继续用 `bindingId` 切换责任人；`terminateBinding` 继续提交 `effectiveTo` 与可选 reason，不物理删除历史。
- `primaryHistory`、`isEffective`、责任人时间线和“原责任人自动结束”确认语义不变；绑定 ID、生效/失效日期和服务端 `version` 元数据不被视觉迁移覆盖或重写。
- 绑定/终止 loading、空状态、确认框和刷新行为不变；两个 Dialog 仅增加 viewport 约束。

### 业主账号（`OwnerAccountsPage.vue`）

- `listOwnerAccounts` 继续按关键词、offset、limit 查询；联系人远程搜索继续使用 `listOwnerContacts`，300ms debounce、清理前一计时器和选中联系人自动带入手机号不变。
- 新建继续校验联系人、手机号正则和至少 8 位密码，提交 `createOwnerAccount` 的 `contactId`、`phone`、`password` 不变；联系人已有账号的防重复提示和服务端兜底不变。
- `ROLE-001` 继续可停用、启用和重置密码；停用/启用二次确认、CanceledError 静默处理、列表刷新和重置密码失败提示不变。
- 表格继续展示联系人、手机号、绑定房屋、主要缴费责任人标识和账号状态；创建 Dialog 仅调整视觉和窄屏布局。

### 审计查询（`AuditEventPage.vue`）

- `listAuditEvents` 继续传递业务域、actorType、actorId、action、objectType、objectId、riskLevel、result、correlationId、from、to、offset、limit；筛选变更重置页码并加载，重置按钮恢复默认值。
- 表格行点击继续调用 `getAuditEvent`；详情请求失败仍保留列表事件、显示安全警告并结束 loading，不把失败误显示为成功详情。
- 详情 Drawer 继续展示脱敏 context、操作者/被操作者、前后状态、结果和 correlationId；对象 ID 继续经 `buildObjectRoute` 跳转，未知类型继续提示不支持。
- 业务域枚举、actorType、风险等级和结果标签映射保持当前服务端/角色域契约；页面不新增跨域读取、修改或删除入口。
- Drawer、筛选表单、审计表格和 JSON context 在窄屏可读；详情失败、空状态和分页行为不变。

## 视觉约束

- 五个页面只使用 `tokens.css` 活动 Token；不得新增 Legacy alias、十六进制颜色、硬编码字号、非 Token 阴影/圆角或固定间距。
- 禁止模板 inline spacing（包括 `margin`、`padding`、`gap`、`width`、`height` 等）；页面私有 CSS 的间距、圆角和颜色使用 Token。
- Contact/Binding/OwnerAccounts Dialog 与 Audit Drawer 使用 `min(<基准宽度>, calc(100vw - var(--spacing-*)))` 或等价 viewport 约束；表格容器在窄屏提供可读滚动。
- 责任人、账号状态、风险/结果和失败状态必须同时有文字或组件语义，不以颜色单独表达；审计 context 继续保持脱敏，不展示堆栈或秘密。
- 正式 `1440 × 900` 截图、人工焦点/表格可读性结论和 UI-10 验收仍 Pending。

## 自动契约设计

`owner-audit-visual.spec.ts` 从五个 Vue raw source 检查：

1. Legacy alias 完整零命中（含精确 `--color-text` 边界，不误伤 `--color-text-primary` 等活动后缀），同时阻止 hex、硬编码 font/shadow/radius 和模板 inline spacing。
2. Contact/Binding 写权限与 ROLE-003 只读边界、联系人 CRUD、房屋绑定/责任人切换/终止/历史、账号创建/停用/启用/重置/防抖和密码/手机号门禁不丢失。
3. Audit 筛选 query、角色域业务枚举、详情失败回退、脱敏 context 和 `buildObjectRoute` 对象跳转接线不丢失。
4. Dialog/Drawer viewport 约束、表格滚动和历史/详情信息层级有明确静态契约；绑定 API 不被测试强行添加不存在的 If-Match。

首轮在生产页面尚未迁移时应红灯，至少记录 Legacy alias、Audit inline spacing/fallback、OwnerContact/Binding/OwnerAccounts Dialog 固定宽度和联系人/绑定表格缺少滚动容器；生产页面完成后重跑并作为本批视觉门禁之一。

## 验收标准

1. 五个生产页面中 Legacy alias、hex、硬编码 font/shadow/radius 和 inline spacing 零命中。
2. 联系人 CRUD、ROLE-003 只读、绑定/主要责任人/历史、账号创建/启停/重置/防抖/权限、Audit 筛选/详情失败/对象跳转/角色域接线契约通过。
3. Dialog/Drawer 与表格在窄屏具备 viewport 约束或滚动表达，审计 context 继续脱敏。
4. 定向测试、Web typecheck、Lint、全量测试、生产构建与 `git diff --check` 通过；失败命令必须记录并区分存量环境噪声。
5. UI-10 之前不生成或宣称管理端正式视觉截图通过。

## 验证

```powershell
npm run test -w @property-agent/web -- owner-audit-visual.spec.ts
npm run typecheck -w @property-agent/web
npm run lint -w @property-agent/web
npm run test -w @property-agent/web
npm run build -w @property-agent/web
git diff --check
```

## Never do

- 不修改上述 5 个生产页面之外的生产文件、路由、API、角色权限、状态机或审计存储语义。
- 不把 ROLE-003 的读取权限扩大为联系人/绑定写权限；不把 OwnerAccounts 的 ROLE-001 操作门禁改成全路由可操作。
- 不给当前绑定/联系人/账号接口擅自增加 If-Match 或版本写入语义；继续保留服务端返回的版本元数据。
- 不删除审计详情失败回退、context 脱敏或未知对象类型的安全提示；不通过放宽 Legacy 正则制造绿灯。
- 不把自动测试结果当作 UI-10 人工截图验收，不在本批新增依赖或图标/字体。

## 实施结果

- 5 个生产页面完成 Active Token、标题/工具栏/表格/时间线层级、响应式 Dialog/Drawer 和长字段处理；Legacy alias、hex、硬编码 font/shadow/radius/spacing 与 inline spacing 清零。
- 五页 `<script setup>` 与 UI-6 前基线哈希一致；联系人 CRUD、ROLE-003 只读、绑定与责任人历史、业主账号操作、审计角色域/筛选/详情失败/对象跳转均保持不变。
- UI-6 视觉契约 5/5；Web 全量 158/158、typecheck、Lint（0 error）、生产构建和 `git diff --check` 通过。
- 两路独立 Luna Max Review 均为 `Ready`，无 P1/P2；raw-source 测试不替代 UI-10 人工截图与真实视口验收。
