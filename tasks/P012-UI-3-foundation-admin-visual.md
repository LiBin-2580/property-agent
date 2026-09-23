# 任务级 Spec：P012-UI-3 基础管理视觉迁移

> 状态：已完成 | 2026-09-23

## 来源

- ExecPlan：`docs/plans/active/P012-trusted-ai-visual-system-migration.md` §6、§11
- 视觉权威：`docs/design-system.md` Active v2.0.2
- 页面与流程：`PAGE-ADM-001`、`PAGE-ADM-004`、`FLOW-002`
- 需求与追踪：`FR-ADM-001～003`、`FR-ADM-007～009`；追踪矩阵对应行均为 `Ready`

## 目标

把管理端“基础管理”首批页面迁移到可信智能运营视觉基线：内部账号页与台账导入向导共 5 个生产页面/组件。仅调整页面层级、Design Token、字号、间距、正式图形表达和窄屏布局；不改变账号或导入业务行为。

## 编码就绪

结论：`Ready`。

已确认：

- 关联 PRD、Product Design、Design System、Quality Spec 和追踪矩阵均为 Active/Ready。
- 本批不涉及 API、数据库、状态机、Migration、Agent、权限或幂等语义变更。
- 账号页继续沿用现有 ROLE-001 路由和行为；导入流程继续沿用现有六阶段与服务端状态。
- 目标视口为管理端 `1440 × 900`；767px 以下只要求内容不溢出和操作可达，正式截图统一留 UI-10。

已知但不在本批裁决的既有差异：

- PRD 高层权限矩阵写“财务可查看导入结果”，而 `PAGE-ADM-004` 与当前路由仅允许 ROLE-001。本批不修改或新增权限断言，等待独立权限任务处理。
- `FLOW-002` 写成功页提供审计入口，当前实现未提供。本批不借视觉迁移新增业务入口。

Blocking：无。

## 文件清单

生产页面/组件（上限 5 个）：

| 文件 | 视觉操作 |
|---|---|
| `apps/web/src/admin/accounts/AccountList.vue` | 页面标题层级、工具栏响应式、Legacy 间距 Token 迁移 |
| `apps/web/src/admin/imports/ImportWizardPage.vue` | 页面标题/批次信息、阶段容器、字号和轮询进度响应式 |
| `apps/web/src/admin/imports/components/UploadStep.vue` | 移除 Emoji 图标、Token 与上传区域响应式 |
| `apps/web/src/admin/imports/components/ConfirmStep.vue` | 摘要/警示/主操作间距与窄屏排列 |
| `apps/web/src/admin/imports/components/ErrorReportStep.vue` | 错误操作栏换行与 Token 迁移 |

配套控制文件：

| 文件 | 操作 |
|---|---|
| `apps/web/src/__tests__/foundation-admin-visual.spec.ts` | 新增静态视觉与关键行为防回归契约 |
| `docs/plans/active/P012-trusted-ai-visual-system-migration.md` | 更新 UI-3 状态、发现和验证证据 |
| `docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md` | 达到完成条件后回填进度与用户可见变化 |

## 必须保持的行为

### 内部账号

- 加载、角色/状态筛选、分页、新建、编辑、停用、启用和重置密码流程不变。
- 停用确认、密码至少 8 位、提交 loading 与现有错误提示不变。
- 角色、路由和 API 调用不变。

### 台账导入

- `.xlsx` 与单文件 10 MiB 校验、`uploading` 防重复上传不变。
- 上传或重新校验后按 2 秒轮询，离开页面清理 Timer。
- `upload / polling / invalid / ready / success / failed` 六阶段不变。
- 错误列表、错误报告下载、重新上传与重新校验并存。
- 确认使用稳定幂等键 `confirm:{batch.id}`；确认失败、loading 和整批回滚文案不变。

## 视觉约束

- 只使用 `--spacing-1/2/3/4/6`、`--font-size-h1/h2/secondary`、语义色和既有全局 Token。
- 不新增十六进制颜色、阴影、圆角、间距或字号常量；不使用 Emoji 代替正式图形。
- 页面只保留一个主要操作；状态继续由文字和 Element Plus 语义组件共同表达。
- 工具栏允许换行；长批次号和轮询进度在窄屏不得横向溢出。

## 验收标准

1. 五个生产文件中 Legacy 兼容 Token、硬编码字号/颜色和 Emoji 零命中。
2. 账号页呈现明确标题和说明；筛选、新建、表格、分页及弹窗行为不变。
3. 导入六阶段、2 秒轮询、卸载清理、上传限制、错误操作和确认幂等键受自动契约保护。
4. 定向测试、Web typecheck、Lint、全量测试、生产构建与 `git diff --check` 通过。
5. 本批不声明人工视觉验收通过；正式 `1440 × 900` 截图留 UI-10。

## 验证

```powershell
npm run test -w @property-agent/web -- foundation-admin-visual.spec.ts
npm run typecheck -w @property-agent/web
npm run lint -w @property-agent/web
npm run test -w @property-agent/web
npm run build -w @property-agent/web
git diff --check
```

## Never do

- 不修改路由、角色数组、API 调用、Phase/状态映射、轮询周期或幂等键。
- 不顺手修复 PRD/产品设计中的既有权限差异或成功页审计入口。
- 不新增生产依赖，不改后端、OpenAPI、数据库或 Agent Runtime。
- 未通过自动门禁和独立 Review 不标记 UI-3 完成。

## 实施结果

- 5 个生产页面/组件的 Legacy 兼容 Token、硬编码字号/颜色和 Emoji 已清零。
- 账号页补齐标题层级、筛选面板和窄屏排列；账号业务脚本、路由与权限未改。
- 导入向导补齐标题/批次层级、响应式进度、上传区、操作栏和两个窄屏 Dialog；六阶段、2 秒轮询、Timer 清理、上传限制、防重、错误恢复和确认幂等逻辑未改。
- 新增 `foundation-admin-visual.spec.ts`，从失败的 Legacy 基线转为 5/5 通过；Web 全量 134/134、typecheck、Lint（0 error/59 个存量 warning）、生产构建与 `git diff --check` 通过。
- 两路独立 Review 最终均为 `Ready`，无 P1/P2；正式视觉截图仍留 UI-10。
