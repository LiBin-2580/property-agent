---
title: 管理端可信智能运营前端迁移计划
plan_id: P013
status: Archived
version: 1.14.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-09-21
last_updated: 2026-09-25
scope:
  - 管理端视觉底座、Layout、工作台和全部业务页面迁移
  - 管理端 Legacy 防回流测试与 1440 × 900 视觉验收
out_of_scope:
  - 业主端与维修端 H5 页面迁移
  - API、权限、状态机、数据库与 Agent 行为变更
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P012-trusted-ai-visual-system-migration.md
  - docs/design-system.md
  - docs/coding-conventions.md
  - docs/03-product-design.md
  - docs/08-quality-spec.md
  - docs/CURRENT.md
---

# 完成管理端可信智能运营前端迁移

> 编号说明（2026-11-19 文档清洗补记）：本计划的 P013 编号后被 `docs/plans/completed/P013-owner-repair-miniapp.md`（业主端与维修端微信小程序）复用。`docs/00-index.md` 与 `docs/CURRENT.md` 中的"P013"均指小程序计划；本归档计划以完整文件名区分，`plan_id` 与正文历史内容保持不变。

本 ExecPlan 从 P012 中拆出项目负责人负责的管理端前端工作。P012 继续作为三端视觉迁移总控，P013 只负责管理端实现和验收；业主端、维修端 H5 清理以及三端最终 Legacy 清零仍由 P012 收口。

本 ExecPlan 是持续维护的活文档。执行过程中必须维护进度、发现与意外、决策日志、结果与复盘和修订记录。

## 1. 目标与最终结果

把 `apps/web` 管理端从奶油白、暖黑、橙色的 Legacy Zapier 主题迁移为 Design System v2.0.1 定义的“可信智能运营（Calm Intelligence）”视觉：深色导航、浅色工作区、靛蓝品牌操作、青色 AI 语义和可辨认的 L1/L2/L3 风险状态。

完成后应得到以下可观察结果：

1. `/admin` 下 18 个现有路由继续按原权限工作，菜单、请求、表单、轮询和业务状态行为不变。
2. `AdminLayout.vue` 和 `AdminHome.vue` 形成 AI 运营驾驶舱，不再是白色骨架或入口宫格。
3. `apps/web/src/admin/**/*.vue` 共 26 个管理端 Vue 文件完成新 Token 迁移，不再引用旧色值、旧命名 Token或页面级视觉魔法值。
4. 管理端在 `1440 × 900` 下无横向溢出；主操作、表格、表单、Agent 建议、审批和风险状态层级清晰。
5. 静态视觉契约能够阻止管理端 Legacy 值重新进入生产源码；现有 Web 行为回归、类型、Lint 和构建全部通过。

## 2. 当前工作区状态

- 当前分支：`feat/m9-capacity-performance-delivery`；P013-UI-1 从提交 `cdaed9c` 开始执行。
- 工作区有 3 个与本计划无关的未跟踪项：`API[Spring Boot API]`、`RP`、`WEB[Vue Web 静态资源]`；执行 P013 时必须保留，不得修改、删除或纳入提交。
- P012 已完成视觉审计并创建 UI-1～UI-9 的本地任务级 Spec，但三端范围耦合，不利于明确管理端负责人、提交边界和验收结论。
- `apps/web/src/admin/` 现有 26 个 Vue 文件，连同 `apps/web/src/layouts/AdminLayout.vue` 共 27 个文件命中旧色值、旧 Token 或相关硬编码样式。
- `tokens.css`、`theme.css` 和字体入口仍使用 `#ff4f00`、`#fffefb`、`#201515` 与 `Inter Tight`；全局视觉底座尚未迁移。
- P013-0 于 2026-09-21 重跑当前分支基线：Web 119/119、typecheck、build 全部通过；Lint 为 0 error、59 个既有 warning。
- P013-UI-1 已落地 v2 Token、Element Plus 映射和字体迁移；旧主题色值与 `Inter Tight` 在共享源码、依赖、锁文件和构建产物中零命中。
- P013-UI-2 已完成管理端壳层、工作台和静态契约；Web 123/123、typecheck/build 通过，1440 × 900 与 390 × 844 浏览器检查通过。
- P013-UI-3 已完成账号、Agent 控制、审批、审计和催缴五个治理运营页面迁移；Web 124/124、typecheck/build 通过，Lint 0 error/59 个既有 warning。
- P013-UI-4 已完成账单生成、账单列表、收费标准、知识库和工单列表迁移；Web 125/125、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- P013-UI-5 已完成小区台账、楼栋/单元、导入向导和上传步骤迁移；Web 126/126、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- P013-UI-6 已完成导入确认/错误、业主账号、联系人和绑定面板迁移；Web 127/127、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- P013-UI-7 已完成联系人、客服会话、账单摘要和工单详情迁移；Web 128/128、typecheck/build 通过，Lint 0 error/57 个既有 warning；真实 API 页面截图留待 P013-7 最终验收。
- P013-7 壳层滚动修复已完成；侧栏、工作区内容和 Header 采用独立滚动容器，Web 129/129、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- 2026-09-25 本地真实 API 验收补充：完成工作台、工单密集列表、Agent 控制/失败任务三张 1440 × 900 截图；工作台与审批队列数字不一致的问题已由 P013-8a/b 修复，计数复用队列角色可见范围并标注“当前账号待审批”。完整门禁通过：Web 130/130、Java 736/736、Python 130/130；typecheck/build、OpenAPI/Client、一致性和 diff check 通过；Lint 0 error/55 warning。初次 Token 抽查发现危险标签文字/浅红底对比度 4.12:1，后续已在 v1.13.0 修正；修色后认证态截图、逐页视觉复核和最终签收仍待完成。

## 3. 工作范围

### 3.1 包含

1. 建立 Design System v2.0.0 的全局 Token 和 Element Plus 映射，移除 `Inter Tight`。
2. 为仍待 P012 迁移的业主/维修 H5 提供受控的临时兼容层，避免管理端先行迁移导致其他端样式失效。
3. 重构管理端壳层、导航、顶部上下文区和工作台视觉层级。
4. 按治理、收费、台账导入、业主管理、客服工单五组迁移全部管理端页面。
5. 新增管理端视觉静态契约，覆盖旧色值、旧 Token、新增硬编码视觉值和 `Inter Tight` 回流。
6. 对管理端关键页面执行 `1440 × 900` 截图和人工视觉验收。
7. 记录自动验证、人工验收、剩余兼容层与 P012 后续清理交接。

### 3.2 与 P012 的边界

- P013 拥有：管理端源码、管理端 Layout、管理端专用测试，以及管理端启用 v2 视觉所必需的共享 Token/主题/字体改动。
- P012 保留：`OwnerLayout.vue`、`RepairLayout.vue`、`apps/web/src/owner/`、`apps/web/src/repair/`、登录/错误页、移动端截图和三端最终 Legacy 清零。
- P013 不得宣称“全站迁移完成”；P013 完成只表示管理端完成。
- P013 为避免破坏尚未迁移页面而保留的旧命名别名，必须标注分阶段删除责任；旧别名只能映射到 v2 语义 Token，不得保留旧十六进制色值。管理端引用由 P013-UI-2～7 删除，移动端引用由 P012-UI-8/UI-9 删除，P012 最终验收删除别名块。

## 4. 明确不包含内容

- 不修改业主端、维修端、登录页和无权限页的模板或页面样式。
- 不新增、删除或重命名管理端路由、菜单、业务字段、操作入口和首页业务指标。
- 不修改 API Client、Java、Python Runtime、数据库、Migration、权限、状态机或 Agent 工具行为。
- 不新增生产依赖、图标库、在线字体、CDN、图片素材或模拟生产数据。
- 不借视觉重构修复无关业务 Bug；发现后记录到“发现与意外”，另开任务处理。
- 不在 P013 中删除移动端仍使用的临时兼容别名，也不把兼容别名长期化。

## 5. 关键约束和权威事实来源

- `docs/design-system.md`：视觉唯一事实来源；使用 §3 Token、§6.1 管理端布局、§7 组件、§8 Agent/Risk、§10 可访问性、§11～§12 实施与 Review 门禁。
- `docs/03-product-design.md`：管理端导航、页面职责、角色可见性、通用页面状态和 Agent 页面展示边界；视觉迁移不得改变这些事实。
- `docs/coding-conventions.md` §4：全局样式只进入 `shared/styles`；业务页面不得硬编码颜色、阴影、间距、字号、圆角和动效。
- `docs/08-quality-spec.md` §3、§14、§16、§18：现有行为回归、管理端 `1440 × 900` 截图、页面状态和人工验收要求。
- `docs/plans/completed/P012-trusted-ai-visual-system-migration.md`：三端总体顺序、移动端后续工作和最终 Legacy 清零责任。
- 现有源码与测试：当前实现事实；模板脚本、API 调用、权限判断和状态处理默认不改。

本任务是纯视觉和布局迁移，不新增业务需求编号；`docs/traceability-matrix.md` 无需修改。若实施中需要改变页面动作、信息可见范围或状态入口，立即停止 P013，先按产品文档链评审。

## 6. 受影响文件与模块关系

| 修改入口 | 主要文件 | 修改内容 | 独立验收 |
|---|---|---|---|
| 视觉底座 | `apps/web/src/shared/styles/tokens.css`、`theme.css`、`main.ts`、`apps/web/package.json`、`package-lock.json` | v2 Token、Element Plus 映射、字体与临时兼容层 | 构建通过；旧十六进制色值与 `Inter Tight` 零命中 |
| 管理端壳层 | `apps/web/src/layouts/AdminLayout.vue`、`apps/web/src/admin/AdminHome.vue` | 深色导航、浅色工作区、顶部上下文和运营摘要 | 路由/退出/移动抽屉测试通过；`1440 × 900` 无溢出 |
| 治理运营 | `accounts/AccountList.vue`、`agent/AgentControlPage.vue`、`agent/ApprovalQueuePage.vue`、`audit/AuditEventPage.vue`、`collection/CollectionTasksPage.vue` | 筛选、表格、审计详情、审批与风险层级 | 权限和操作行为不变；状态不只靠颜色 |
| 收费与知识 | `billing/*.vue`、`knowledge/KnowledgeBasePage.vue`、`workorders/WorkOrderListPage.vue` | 金额、工具栏、表格、表单与摘要层级 | 表单验证、列表操作和金额可读性不变 |
| 台账与导入入口 | `community/**/*.vue`、`imports/ImportWizardPage.vue`、`imports/components/UploadStep.vue` | 楼栋/单元层级、上传与步骤容器 | 展开、上传和导入步骤行为不变 |
| 导入结果与业主管理 | `imports/components/{ConfirmStep,ErrorReportStep}.vue`、`owner/OwnerAccountsPage.vue`、`owner/OwnerContactPage.vue`、`owner/components/BindingPanel.vue` | 确认、错误、绑定和联系人状态 | 错误/成功语义准确，绑定权限不变 |
| 客服与工单详情 | `owner/components/ContactList.vue`、`customerservice/**/*.vue`、`workorders/WorkOrderDetailPage.vue` | 消息、账单摘要、AI 建议、决策与执行事实 | 轮询、脱敏、L1/L2/L3 和决策事实不退化 |
| 防回流与证据 | `apps/web/src/__tests__/admin-layout.spec.ts`、新建 `visual-design-system.spec.ts`、`evidence/screenshots/P013-admin-*.png` | 行为回归、源码静态扫描和截图 | 自动门禁全绿；人工记录完整 |

以下文件默认不改：`apps/web/src/router/index.ts`、各 `*.ts` 权限/业务逻辑文件和 API Client。若测试迫使修改它们，说明任务已越过纯视觉边界，必须先 Review。

## 7. 里程碑与实施顺序

### P013-0：确认边界并重建任务级 Spec

1. 项目负责人确认本计划 §3.2 的临时兼容层策略和 §4 的不包含内容。
2. 以现有 `tasks/P012-UI-1-*` 至 `P012-UI-7-*` 为素材，创建 `tasks/P013-UI-1-*` 至 `P013-UI-7-*`；每份列出端类型、目标视口、主要 Token、页面状态、Agent/Risk 语义和 Legacy 共存策略。
3. 将新 Spec 状态从“待确认”改为“待执行”后，方可进入代码修改。
4. 运行 `npm run test:web`、`npm run typecheck:web`、`npm run lint:web`、`npm run build:web`，记录实际基线。

预期结果：执行边界、文件所有权和基线明确，移动端不会被管理端先行迁移误伤。

### P013-1：视觉底座与字体

1. 在 `tokens.css` 落地 Design System §3～§4 的品牌、AI、中性、业务语义、间距、字号、圆角、阴影、字体和动效 Token。
2. 在 `theme.css` 把 Element Plus 主色、语义色、背景、文本、边框、圆角和阴影映射到 Token，不复制第二套品牌事实。
3. 删除 `Inter Tight` 导入和依赖，只保留 Inter 与系统中文字体回退。
4. 为未迁移移动端保留最小旧命名别名，全部指向新 Token，并附 `P012` 删除条件；禁止保留旧十六进制值。

独立验证：`npm run typecheck:web`、`npm run build:web`、旧色值/字体静态扫描。

### P013-2：管理端壳层、工作台与静态契约

1. 保留 `AdminLayout.vue` 的角色过滤、路由、退出和移动抽屉逻辑，只重构语义结构与样式。
2. 将 `AdminHome.vue` 按“运营摘要 → 核心指标 → 业务动态/审批”组织，不新增指标或假数据。
3. 扩展 `admin-layout.spec.ts`，新增 `visual-design-system.spec.ts`，让管理端旧色值、旧 Token、`Inter Tight` 和页面级视觉硬编码回流时测试失败。

独立验证：管理端导航行为测试、全量 Web 测试、`1440 × 900` 首页截图。

### P013-3：治理运营页面

迁移账号、Agent 控制、审批、审计和催缴五页。重点核对筛选区、表格、审计 JSON、暂停/接管、审批有效期和 L1/L2/L3 表达；不修改权限和事件处理。

独立验证：相关权限/审计测试与全量 Web 测试通过，五页 Legacy 零命中。

### P013-4：收费、知识库与工单列表

迁移账单生成、账单列表、收费标准、知识库和工单列表。金额与主状态使用高对比主信息，辅助说明使用次级色；表格和普通卡片以边框分层，不堆阴影。

独立验证：表单校验和列表行为不变，五页 Legacy 零命中。

### P013-5：台账、导入与业主管理

先迁移台账、楼栋/单元、导入向导和上传步骤，再迁移确认/错误、业主账号、联系人和绑定面板。错误色只表示真实错误，普通强调使用品牌色。

独立验证：展开、上传、确认、错误和绑定流程不变，十页 Legacy 零命中。

### P013-6：客服与工单详情

迁移联系人列表、会话列表/详情、账单摘要和工单详情。AI 建议使用 AI 青色语义，建议与已执行事实分区；工单决策严格保留 Product Design 对 L1/L2/L3 和“等待执行”的现有判定。

独立验证：会话轮询、人工接管横幅、账单脱敏、工单决策与演示体验测试全部通过。

### P013-7：管理端验收与交接

1. 运行 §10 全部门禁和管理端 Legacy 扫描。
2. 使用真实组件与脱敏/虚构 demo 数据，在 `1440 × 900` 截取工作台、典型密集列表、Agent/L2 审批或工单详情三类证据。
3. 人工核对页面状态、焦点、主操作、对比度、Agent 建议/执行事实和 L1/L2/L3 文案。
4. 更新 P013 结果、`docs/CURRENT.md`、`CHANGELOG.md`；向 P012 明确剩余移动端兼容别名和删除清单。

预期结果：可以独立声明“管理端迁移完成”，但不宣称三端或全站迁移完成。

## 8. 实施就绪门禁

编码就绪：`Ready`。

已确认：

- `docs/design-system.md`、`docs/03-product-design.md`、`docs/coding-conventions.md`、`docs/08-quality-spec.md` 均为 Active。
- 本计划不改变 API、权限、状态机、数据库或 Agent 写操作，相关高风险设计不需要新增决策。
- 管理端页面、角色、状态和现有自动回归均有权威来源。
- 复杂任务已创建独立 ExecPlan，工作范围、顺序、验证和恢复方式明确。

Blocking：无业务或架构 Blocking。

已确认 Assumption：

1. P013 允许在共享 `tokens.css` 中暂留最小旧命名别名，以保护尚未由 P012 迁移的移动 H5；别名只映射新 Token，不保留旧色值。
2. 管理端路由、菜单信息架构、首页指标和业务字段保持不变。
3. 不新增图标、字体或 UI 依赖，以 Element Plus 现有能力和 CSS 完成迁移。

Ready 证据：

1. 项目负责人于 2026-09-21 明确要求完成 P013-0，确认以上三项 Assumption。
2. P013-UI-1～P013-UI-7 均已创建，每份最多 5 个文件，并列明端类型、视口、Token、页面状态、Agent/Risk 和 Legacy 共存策略；UI-1～UI-7 均已完成并归档，下一阶段为 P013-7 最终验收。
3. 当前分支基线已通过：Web 119/119；typecheck、build exit 0；Lint exit 0，记录 59 个既有 warning 作为后续不得新增的基线。

## 9. 变更传播规则

- 视觉值只在 `docs/design-system.md` 与 `tokens.css`/`theme.css` 映射；页面只引用语义 Token。
- 发现视觉规范缺口时，先提议修改 Design System 或 Coding Conventions，不在页面临时发明新色值。
- 发现页面动作、字段可见性、状态入口或权限需要变化时，停止 P013 并走 Product Design → 相关权威文档 → Plan 的传播链。
- 纯视觉迁移不修改 Traceability Matrix；代码完成并达到用户可见交付条件后才更新 CHANGELOG。
- P013 进度变化同步本计划和 `docs/CURRENT.md`；三端总进度由 P012 汇总。

## 10. 验证与人工验收

工作目录：仓库根目录。

每个里程碑至少运行：

```powershell
npm run test:web
npm run typecheck:web
npm run lint:web
```

最终完整门禁：

```powershell
npm run test:web
npm run typecheck:web
npm run lint:web
npm run build:web
git diff --check
```

管理端禁止项扫描，预期零命中；共享样式中的 P012 临时别名按明确白名单单独审查，不计入管理端完成度：

```powershell
rg -n -i "#[0-9a-f]{3,8}|rgba?\(|Inter Tight|inter-tight|--color-primary|--color-bg|--color-surface-alt|--spacing-(xs|sm|md|lg|xl|2xl|3xl)" apps/web/src/admin apps/web/src/layouts/AdminLayout.vue
```

人工验收至少覆盖：

- 工作台：深色导航、浅色工作区、当前导航、运营摘要和唯一主操作。
- 密集列表/表单：表头、筛选、金额、错误、空状态、加载状态和无权限状态可读。
- Agent/审批/工单：AI 建议与执行事实分区；L1 自动执行、L2 等待审批、L3 人工处理同时显示等级和中文含义。
- 可访问性：Tab 焦点可见；状态不只靠颜色；普通正文和关键数据对比清晰。
- 视口：Chrome 和 Edge 在 `1440 × 900` 无横向溢出或关键操作遮挡。

证据写入 `evidence/screenshots/P013-admin-*.png` 和 P013 验收记录；截图只使用虚构或脱敏数据。

## 11. 风险、幂等与恢复

- **共享 Token 影响三端**：先添加 v2 Token 和临时别名，再迁移管理端；每步运行移动端现有回归，避免未改页面失效。
- **临时别名变永久债务**：别名必须带 P012 删除条件，并在 P013 结果中列出；P012 三端收口时零别名验收。
- **批量替换语义错误**：禁止无脑字符串替换；正文 `regular`、辅助 `secondary`、AI `ai-*`、品牌操作 `brand-*` 按上下文逐页判断。
- **视觉改动误伤行为**：默认不改 `<script>`；若模板结构调整影响测试选择器或事件，先补行为回归再修改。
- **全量改动难以回退**：按 P013-1～P013-7 分批提交；每批只回退本批文件，不使用 `git reset --hard` 或覆盖用户改动。
- 本计划无数据和 API 变更，可安全重复运行静态检查与测试；回滚不需要数据库恢复。

## 12. 进度

- [x] 2026-09-21：从 P012 审计中识别管理端范围、27 个 Legacy 命中文件和共享 Token 跨端风险。
- [x] 2026-09-21：创建 P013 Review v0.1.0，明确管理端所有权、实施顺序和 P012 边界。
- [x] 2026-09-21：P013-0 完成；负责人确认三项边界，P013-UI-1～P013-UI-7 均转为“待执行”；Web 119/119、typecheck/build 通过、Lint 0 error/59 warning。
- [x] 2026-09-21：P013-1 完成；v2 Token、Element Plus 映射、Inter 字体基线和分阶段临时别名落地；Web 119/119、typecheck/build 通过、Lint 0 error/59 warning，旧色值与 `Inter Tight` 零命中。
- [x] 2026-09-21：P013-2 完成；管理端深色导航/浅色工作区、运营工作台、键盘入口和 Legacy 防回流契约落地；Web 123/123、typecheck/build 通过，Lint 0 error/59 个既有 warning，浏览器 1440 × 900 与 390 × 844 检查通过。
- [x] 2026-09-21：P013-3 完成；账号、Agent 控制、审批、审计和催缴五页完成 Token 迁移、状态中文层级和内联视觉值清理；Web 124/124、typecheck/build 通过，Lint 0 error/59 个既有 warning。
- [x] 2026-09-21：P013-4 完成；账单生成、账单列表、收费标准、知识库和工单列表完成 Token 迁移、状态/金额层级和内联视觉值清理；Web 125/125、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- [x] 2026-09-21：P013-5 完成；小区台账、楼栋/单元、导入向导和上传步骤完成 Token 迁移、容器层级和内联视觉值清理；Web 126/126、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- [x] 2026-09-21：P013-6 完成；导入确认/错误、业主账号、联系人和绑定面板完成 Token 迁移、状态层级和内联视觉值清理；Web 127/127、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- [x] 2026-09-21：P013-UI-7 完成；联系人、客服会话、账单摘要和工单详情完成 AI 建议/执行事实分区、Token 迁移和内联视觉值清理；Web 128/128、typecheck/build 通过，Lint 0 error/57 个既有 warning。
- [x] P013-8a/b（2026-09-25）：完成待审批可见范围文档传播、后端统计与工作台标题修正；同账号 Dashboard 数字与审批队列 total 一致，ROLE-001 不计不可见财务审批，多角色并集和无审批读取角色零计数通过回归。验证：`npm run verify` 全绿（Java 736/736、Python 130/130，OpenAPI/Client/前端门禁通过），补充 Web 全量 130/130 与 `git diff --check`；Lint 0 error/55 warning。任务 Spec 与验证证据归档见 `tasks/completed/`、`evidence/`。
- [x] P013-7（2026-09-25）：危险色已修正为 `#B42332`，浅危险底/白底对比度为 5.88:1/6.51:1；正文、次级、成功、警告 Token 组合量化通过；源码已复核 L1/L2/L3 中文文案与建议/执行事实分区。Web 130/130、typecheck/build 通过，Lint 0 error/55 warning。负责人接受既有真实 API 三类截图、焦点/溢出检查、对比度量化和文案复核结果，并豁免修色后认证态重复截图及逐页复验。任务 Spec 与验收证据见 `tasks/completed/P013-7-admin-acceptance-handoff.md`、`evidence/P013-7-evidence.md`。

## 13. 发现与意外

- 管理端不是孤立工程：`tokens.css`、`theme.css` 和字体入口由三端共享，直接执行 P012 UI-1 的“删除全部旧别名”会在移动端页面迁移前造成样式失效。
- 管理端 26 个 Vue 文件及 `AdminLayout.vue` 均命中 Legacy 或相关硬编码，不能只换 Layout 和首页就宣称完成；P013-UI-2 清理壳层和首页，P013-UI-3 清理治理运营五页，P013-UI-4 清理收费/知识库/工单列表五页，P013-UI-5 清理台账与导入五页，P013-UI-6 清理导入结果与业主管理五页，剩余客服/工单详情由 UI-7 收口。
- 现有 P012 本地任务级 Spec 已提供合理的五文件分组，可复用内容，但来源、兼容策略和验收结论必须改为 P013，避免两个计划同时声称拥有同一管理端代码。
- 视觉变更无需新增 FR 或修改追踪矩阵，但一旦改变页面行为或信息可见范围，就不再属于 P013 的纯视觉范围。
- P013-0 当前基线已不是 CURRENT 中的历史 102 项，而是 21 个测试文件、119 个测试全部通过；Lint 现有 59 个 warning，主要集中在 `WorkOrderDetailPage.vue` 的单行模板格式，P013 触及对应文件时可在不改行为的前提下收口，但不得新增 warning。
- UI-1 执行时确认：管理端 UI-2～7 在迁移前同样依赖旧变量名，因此兼容别名需要短暂覆盖所有未迁页面；代码已明确 P013 先清管理端引用、P012 后清移动端引用，别名本身不含任何 Legacy 色值。

## 14. 决策日志

- 2026-09-21：P012 保留三端总控，P013 独立负责管理端实现，避免负责人、提交和验收边界混乱。
- 2026-09-21：共享视觉底座采用“v2 Token 先落地 + 移动端最小临时别名 + P012 最终删除”的两阶段迁移，防止管理端先行破坏其他端。
- 2026-09-21：P013 不改路由、菜单、首页指标和业务逻辑；任何此类需要另走需求变更。2026-09-25 经负责人批准 P013-8a/b，仅为修正待审批指标可见范围与标题新增任务级例外，不改变其他指标、队列权限或审批写操作。
- 2026-09-21：项目负责人通过“完成 P013-0”的明确指令确认临时兼容层、业务行为不变和不新增依赖三项假设；P013 转为 Active/Ready。
- 2026-09-21：P013-UI-1 采用分阶段兼容策略：P013-UI-2～7 删除管理端旧变量引用，P012-UI-8/UI-9 删除移动端引用，P012 最终删除别名块。
- 2026-09-21：P013-UI-2 保留现有菜单、权限、路由、退出和看板字段，仅重排视觉层级；新增入口键盘可操作性和管理端视觉静态契约，不引入业务数据或依赖。
- 2026-09-25：负责人确认 `pendingApprovals` 仅统计当前账号在 `scope=pending` 审批队列中可见的条目，并将工作台指标标为“当前账号待审批”；汇总不可扩大角色可见范围。对应文档传播与后端复用队列过滤的实现拆分为 P013-8a/b。
- 2026-09-25：按已确认决策完成 P013-8a/b；Dashboard 复用审批列表同源角色范围，管理首页标题标为“当前账号待审批”，覆盖单角色、多角色、不可见财务审批及无审批读取角色。未改变审批队列权限或审批写操作。
- 2026-09-21：P013-UI-3 只调整治理运营页面视觉 Token、状态中文层级和可访问焦点，不改 API、权限、枚举、状态机和业务字段；审计 JSON 统一使用 `surface-soft`。
- 2026-09-21：P013-UI-4 仅调整收费/知识库/工单列表视觉 Token、金额与状态层级和内联样式；保留所有字段、请求、表单校验、分页与操作行为。
- 2026-09-21：P013-UI-5 仅调整台账与导入视觉 Token、容器层级、上传图形和表单布局；保留展开、筛选、上传协议和导入请求行为。
- 2026-09-21：P013-UI-6 仅调整导入结果与业主管理视觉 Token、状态层级和内联样式；保留字段、脱敏、权限、props/emit 和请求行为。
- 2026-09-21：P013-UI-7 仅调整客服与工单详情视觉 Token、AI 建议/执行事实分区和内联样式；保留轮询、人工接管、账单脱敏、决策判定和时间线行为。
- 2026-09-22：P013-7 修复管理端壳层滚动隔离；锁定视口高度，侧栏和右侧内容独立滚动，保留菜单、路由、权限和页面请求逻辑。
- 2026-09-25：升级 Active v1.11.0；本地真实 API 下补齐工作台、工单列表、Agent 控制页 1440 × 900 截图；记录焦点环、横向溢出、审批数量不一致与危险标签对比度问题。
- 2026-09-25：升级 Active v1.12.0；完成 P013-8a/b Spec、文档、后端计数、工作台指标文案及回归验证；审批摘要已与当前账号待审批队列一致，最终对比度、风险文案复核和负责人签收仍待完成。
- 2026-09-25：升级 Active v1.13.0；修正危险语义色并量化 WCAG 对比度，完成 Web 130/130、typecheck、Lint 与 build 复核及 L1/L2/L3/Agent 事实源码核查。
- 2026-09-25：升级 Archived v1.14.0；负责人验收通过 P013-7，接受既有三类真实 API 页面证据并豁免修色后认证态重复截图与逐页复验，管理端迁移归档。

## 15. 结果与复盘

P013-UI-1～UI-7 与 P013-8a/b 已完成；P013-7 完成危险色修正和代表性 Token 对比度量化，复核 L1/L2/L3 文案及 Agent 建议/执行事实分区。Web 130/130、typecheck/build 通过，Lint 0 error/55 warnings。2026-09-25，负责人接受既有真实 API 三类页面截图及视觉检查结果，并明确豁免修色后认证态重复截图和逐页复验。P013 管理端迁移验收通过并归档；P012 移动端迁移和三端最终 Legacy 清零仍在 P012 范围内。

## 16. 修订记录

- 2026-09-21：创建 Review v0.1.0；从 P012 拆出管理端视觉底座、27 个管理端 Vue/Layout 文件、静态契约和桌面验收范围。
- 2026-09-21：升级 Active v1.0.0；完成 P013-0 的边界确认、7 份任务级 Spec 和 Web 基线验证，编码就绪结论改为 Ready。
- 2026-09-21：升级 Active v1.1.0；完成 P013-UI-1 视觉底座、Element Plus 映射和字体迁移，记录旧变量别名的 P013/P012 分阶段删除责任。
- 2026-09-21：升级 Active v1.2.0；完成 P013-UI-2 管理端壳层、工作台与静态契约，记录桌面/移动浏览器验收和真实 API 未启动的验证边界。
- 2026-09-21：升级 Active v1.3.0；完成 P013-UI-3 治理运营页面迁移，新增五页 Legacy/内联视觉静态约束，下一步为 P013-UI-4。
- 2026-09-21：升级 Active v1.4.0；完成 P013-UI-4 收费/知识库/工单列表迁移，视觉静态契约覆盖范围扩展至 17 个管理页面，下一步为 P013-UI-5。
- 2026-09-21：升级 Active v1.5.0；完成 P013-UI-5 台账/导入入口迁移，视觉静态契约覆盖范围扩展至 22 个管理页面，下一步为 P013-UI-6。
- 2026-09-21：升级 Active v1.6.0；完成 P013-UI-6 导入结果/业主管理迁移，视觉静态契约覆盖范围扩展至 27 个管理页面，下一步为 P013-UI-7。
- 2026-09-21：升级 Active v1.7.0；完成 P013-UI-7 客服/工单详情迁移，视觉静态契约覆盖范围扩展至 32 个管理页面，下一步为 P013-7 最终验收与 P012 交接。
- 2026-09-21：升级 Active v1.8.0；启动 P013-7 最终验收，自动门禁和管理端 Legacy 扫描通过，真实 API 截图、人工验收与 P012 交接待完成。
- 2026-09-22：升级 Active v1.9.0；完成 P013-7 管理端独立滚动修复，Web 门禁升至 129/129，下一步继续完成真实 API 截图和人工验收。
- 2026-09-25：升级 Active v1.10.0；补齐三类本地真实 API 截图和门禁复核，记录审批数字差异及人工签收遗留项。
