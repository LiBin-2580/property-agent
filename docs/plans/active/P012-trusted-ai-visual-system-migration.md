---
title: 三端可信智能运营视觉系统迁移计划
status: Active
version: 1.7.0
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-09-27
source_of_truth_for:
  - 现有 Vue 前端从 Legacy Zapier 主题迁移到可信智能运营设计系统的实施范围
  - 管理端视觉重构与现有业主端、维修端 H5 的 Legacy 清理边界
  - P012 视觉验收和回滚方式
related_documents:
  - docs/design-system.md
  - docs/coding-conventions.md
  - docs/03-product-design.md
  - docs/08-quality-spec.md
  - docs/CURRENT.md
---

# 三端可信智能运营视觉系统迁移计划

## 1. 目标与最终结果

将 `apps/web` 当前奶油白、暖黑、橙色的 Legacy Zapier 主题完整替换为 `docs/design-system.md` Active v2.0.2 的“可信智能运营（Calm Intelligence）”视觉系统。管理端落地深色导航、浅色工作区、靛蓝品牌操作色和青色 AI 语义；现有业主端、维修端 H5 清除 Legacy 色值和旧 Token，保持可用但不扩大功能，后续小程序直接复用同一语义规范。

完成后，生产前端源码不得再包含旧主题色值、旧主题 Token 或 `Inter Tight`；管理端在 `1440 × 900`、移动端在 `390 × 844` 有可复核截图，业务行为和权限边界保持不变。

## 2. 当前工作区状态

- 当前分支：`feat/trusted-ai-visual-system-v2`，从 2026-09-23 最新 `origin/main` 新建；旧视觉分支的 UI-1 迁移为提交 `696d029`。
- `apps/web/src/shared/styles/tokens.css` 与 `theme.css` 已采用可信智能运营 Token 和 Element Plus 映射；旧 Token 名暂作为指向新语义值的兼容别名，供后续页面分批迁移。
- `Inter Tight` 依赖和入口导入已移除，Web 只保留自托管 Inter 与系统中文字体。
- UI-2 已完成管理端深色运营导航、全局顶部栏、响应式侧栏、工作台信息层级与 Agent L1/L2/L3 治理卡；既有菜单权限、路由和退出逻辑保持不变。
- UI-3 已完成：首批按“基础管理”迁移内部账号页与台账导入向导，共 5 个生产页面/组件，结果见 `tasks/P012-UI-3-foundation-admin-visual.md`。
- UI-4 已完成：收费标准、账单生成、账单缴费、催缴任务和 L2 审批 5 页完成视觉与响应式迁移，结果见 `tasks/P012-UI-4-finance-operations-visual.md`。
- UI-5 已完成：小区/楼栋/房屋台账与管理端工单列表/详情 5 页完成视觉与响应式迁移，结果见 `tasks/P012-UI-5-property-workorders-visual.md`。
- UI-6 已完成：业主资料与审计 5 页完成视觉与响应式迁移，结果见 `tasks/P012-UI-6-owner-audit-visual.md`。
- UI-7 已完成：知识库、客服对话列表/详情、账单摘要和 Agent 控制 5 页完成视觉与响应式迁移，结果见 `tasks/P012-UI-7-customer-agent-visual.md`。
- 管理端 Legacy 兼容 Token 已清零；仍有 10 个业主/维修 H5/登录页面旧命名 Token 兼容引用，继续由 UI-8～UI-9 清理；全局兼容别名暂不删除。
- `docs/coding-conventions.md` 正文已经把旧 Zapier 风格标为 Legacy，没有继续推荐旧风格；修订记录和已完成 ExecPlan 中的旧方案描述属于历史证据，不删除。

## 3. 工作范围

### 3.1 包含

1. 重建全局 Design Token 与 Element Plus 映射，完整采用 Design System v2.0.2 的品牌、AI、中性、语义、间距、字号、圆角、阴影和焦点变量。
2. 删除 `Inter Tight` 依赖与加载，只保留 Inter 和系统中文字体回退。
3. 将全部 Vue 样式从旧 Token 名迁移到新语义 Token，并清理页面内硬编码颜色、字号和回退色。
4. 重构管理端 Layout 与工作台视觉层级，保留现有菜单权限、路由和交互行为。
5. 调整现有业主端、维修端 H5 壳层到新品牌基线；因两端将改为小程序，本计划不新增 H5 功能或复杂组件。
6. 新增静态视觉契约测试，阻止旧色值、旧 Token 和 `Inter Tight` 回流。
7. 生成管理端和两个移动端目标视口截图，执行自动检查和人工视觉验收。
8. 收口 Coding Conventions、CURRENT、索引、CHANGELOG 与本计划状态。

### 3.2 不包含

- 不创建业主端或维修端小程序工程，不选择小程序框架。
- 不修改 API、Java 服务、Python Runtime、数据库、状态机、权限或路由语义。
- 不新增生产依赖、在线字体、CDN、图片素材或图标库。
- 不重写页面业务逻辑，不借视觉迁移扩展业务功能。
- 不删除历史计划和修订记录中的旧视觉决策；历史记录只用于追溯，不参与当前实现。

## 4. 关键约束和权威事实来源

- `docs/design-system.md`：唯一视觉事实来源，Token 值、三端差异、Agent/Risk 语义和验收视口必须一致。
- `docs/coding-conventions.md` §4：页面不得硬编码颜色、间距、字号、阴影和圆角；全局 Token 只在 `shared/styles` 定义。
- `docs/03-product-design.md`：页面职责、状态和三端信息暴露边界保持不变。
- `docs/08-quality-spec.md`：视觉截图、可访问性和自动化门禁。
- 现有代码与测试：当前业务行为事实；本计划只改视觉，不改变通过中的行为测试。
- 旧主题关键词在 `docs/design-system.md` 的 Legacy 章节、修订记录和 completed ExecPlan 中允许保留；在生产前端和现行编码规则的推荐正文中禁止存在。

## 5. 目标目录与受影响文件

- 视觉底座：`apps/web/src/shared/styles/{tokens,theme}.css`、`apps/web/src/main.ts`、`apps/web/package.json`、`package-lock.json`。
- 三端壳层与首页：`apps/web/src/layouts/*.vue`、`apps/web/src/admin/AdminHome.vue`、现有 owner/repair 页面。
- 管理端页面样式：`apps/web/src/admin/**/*.vue`。
- 视觉契约测试：`apps/web/src/__tests__/*-visual.spec.ts` 与 `admin-layout.spec.ts`。
- 视觉证据：`evidence/P012-*.png`。
- 收口文档：`docs/coding-conventions.md`、`docs/00-index.md`、`docs/CURRENT.md`、`CHANGELOG.md`、本计划。
- UI-3～UI-9 每批最多修改 5 个生产页面/组件；配套任务 Spec、单一视觉契约测试和进度文档可随批次更新，但不得借此扩大业务范围。每批开工前创建对应 `tasks/P012-UI-*` Spec；当前 UI-3 见 `tasks/P012-UI-3-foundation-admin-visual.md`。

## 6. 里程碑与实施顺序

1. **UI-1 视觉底座**：先替换 Token、Element Plus 映射和字体依赖，保证全局主题有唯一来源。
2. **UI-2 管理端壳层**：实现深色导航、浅色工作区、清晰顶部栏和新工作台层级，补视觉契约测试。
3. **UI-3～UI-7 管理页面清理**：按领域分批迁移旧 Token 与硬编码样式，每批不超过 5 个文件。
4. **UI-8～UI-9 登录与移动端清理**：迁移登录、错误页、业主/维修 Layout 和现有 H5 页面，不扩展功能。
5. **UI-10 视觉证据**：在指定视口生成三端截图并核对溢出、焦点、主操作和状态语义。
6. **UI-11 文档收口**：更新规范残留说明、当前状态、索引、CHANGELOG、计划结果与验证证据。

## 7. 编码与实施就绪门禁

状态：`Ready`。

已确认：Design System v2.0.2 为 Active；迁移不涉及 API、权限、状态机、Migration 或 Agent 写操作；现有业务测试可作为行为不变的回归基线。

待确认假设：

1. “移除旧风格”以生产前端源码为边界；历史文档中的旧决策描述保留。
2. 管理端做完整视觉重构；现有业主/维修 H5 只做统一 Token、壳层和 Legacy 清理，正式体验由后续小程序实现。
3. 不新增图标库，本轮文字导航与 Element Plus 既有能力优先，避免为样式迁移引入依赖。

项目负责人已通过 PR #44 合入 Active 设计系统与本计划，用户于 2026-09-22/23 明确要求开始并统一到最新 main。编码就绪检查通过：只改视觉，不涉及 API、权限、状态机、Migration 或 Agent 写操作。

## 8. 变更传播规则

- 视觉值只在 `docs/design-system.md` 与 `tokens.css`/`theme.css` 映射，页面不复制色值。
- 实现中发现规范缺口，先补 Design System 或 Coding Conventions，再改代码。
- 页面业务行为冲突时停止扩大范围，记录到“发现与意外”，不以视觉任务改变产品规则。
- 达到可见交付条件后更新 CHANGELOG；进度发生变化时更新 CURRENT 和本计划。

## 9. 验证与人工验收

工作目录：仓库根目录。

自动验证：

```powershell
npm run typecheck:web
npm run lint:web
npm run test:web
npm run build:web
git diff --check
```

Legacy 回流检查（生产前端预期零命中）：

```powershell
rg -n -i "#ff4f00|#cc3f00|#fffefb|#201515|#36342e|#939084|#c5c0b1|#eceae3|Inter Tight|inter-tight|--color-primary|--color-bg|--color-surface-alt|--spacing-(xs|sm|md|lg|xl|2xl|3xl)" apps/web/src apps/web/package.json package-lock.json
```

人工验收：

- 管理端 `1440 × 900`：深色导航、浅色工作区、靛蓝主操作、青色 AI 卡片，主操作唯一且表格可读。
- 业主端 `390 × 844`：品牌一致、信息克制，不暴露内部 Agent 置信度与审批信息。
- 维修端 `390 × 844`：高对比头部、48px 主操作触控目标、地点/时间/风险/下一动作清晰。
- 三端无横向溢出，键盘焦点可见，状态不只靠颜色表达。

## 10. 风险与恢复方式

- **全局 Token 影响面大**：按底座、壳层、业务域分批验证；每批均可独立回退对应文件。
- **Element Plus 映射遗漏**：由视觉契约测试和关键页截图共同发现，不通过页面内硬编码补丁绕开。
- **旧 Token 批量替换语义偏差**：颜色文本按上下文区分 `regular` 与 `secondary`，不能只做无脑字符串替换。
- **现有未提交文档被覆盖**：修改前后持续检查 Git diff，只增量编辑相关段落。
- 本计划无数据变更，回滚只需恢复前端样式、字体依赖和文档，不涉及数据库恢复。

## 11. 进度

- [x] 2026-09-21：完成旧主题、字体、Token、Layout 和 Coding Conventions 残留审计。
- [x] 2026-09-21：创建 P012 ExecPlan 并规划任务拆分；任务级 Spec 当时未持久化，从 UI-3 起按真实批次补建。
- [x] UI-1：视觉底座与字体迁移。新 Token、Element Plus 映射和焦点样式已落地，Inter Tight 已移除；Web 类型、Lint（0 error）、119/119 测试和生产构建通过。
- [x] UI-2：管理端壳层、工作台与静态防回流测试。深色导航、详情路由父菜单高亮、移动侧栏、中文角色、权限入口、六项真实看板指标、加载失败重试、全局字体、减少动态效果和 L1/L2/L3 治理语义已落地；静态测试直接扫描生产源码、Web `package.json` 与根锁文件，阻止旧八色、Inter Tight 及 UI-2 兼容 Token 回流。Web 129/129、类型、Lint（0 error/59 个存量 warning）和生产构建通过；第四轮独立 Review 无 P1/P2，状态 Ready。
- [x] UI-3：基础管理（内部账号页 + 台账导入向导）5 个生产文件已清理旧 Token、硬编码字号和 Emoji，补标题层级、工具栏换行、响应式进度/上传区及窄屏 Dialog；业务脚本、API、权限、六阶段、轮询和幂等不变。定向 5/5、Web 134/134、类型、Lint（0 error/59 个存量 warning）和构建通过；两路独立 Review Ready，截图留 UI-10。
- [x] UI-4：收费、催缴与审批 5 页完成 Active Token、响应式 Dialog/Drawer、窄屏分配/摘要和审批键盘入口迁移；金额、权限、API、状态、If-Match 与幂等行为不变。定向 45/45、Web 140/140、类型、Lint（0 error/59 个存量 warning）和构建通过；两路独立 Review Ready，截图留 UI-10。
- [x] UI-5：物业台账与报修工单 5 页完成 Active Token、响应式 Dialog、表格/树滚动与详情信息层级迁移；台账 CRUD、工单权限/If-Match/附件/超时/Agent 决策事实不变。定向 30/30、Web 153/153、类型、Lint（0 error/2 个存量 warning）和构建通过；三路独立 Review Ready，截图留 UI-10。
- [x] UI-6：业主资料与审计 5 页完成 Active Token、响应式 Dialog/Drawer、表格/时间线和长字段处理；联系人/绑定/账号/审计行为、权限与 API 不变。定向 5/5、Web 158/158、类型、Lint 0 error、构建通过；两路独立 Review Ready，截图留 UI-10。
- [x] UI-7：客服、知识库与 Agent 控制 5 页完成 Active Token、对话状态/接管/Agent 证据、账单摘要隐私、scope控制和失败任务响应式迁移；业务脚本/API/权限/轮询/幂等不变。定向 5/5、Web 163/163、类型、Lint 0 error、构建通过；两路独立 Review Ready，截图留 UI-10。
- [ ] UI-8～UI-9：登录、错误页和现有移动 H5 清理。
- [ ] UI-10：三端截图与人工视觉验收。
- [ ] UI-11：文档、CHANGELOG、计划与 CURRENT 收口。
- [ ] 全量 Web 门禁、Legacy 零命中和最终 Review 通过。

## 12. 发现与意外

- 旧视觉并非只存在于两个全局 CSS：37 个 Vue 文件引用旧命名 Token，直接删除旧变量会造成大面积样式失效，必须分批迁移。
- `docs/coding-conventions.md` 已无“继续采用旧风格”的有效规则；命中的 Zapier/旧橙色正文是禁止条款，不能删除，否则反而失去防回流约束。
- `docs/plans/completed/P003-m2-identity-and-ledger.md` 中的旧视觉选择是当时决策记录，属于历史证据，不应篡改。
- 页面还存在少量 `#fff`、`#f5f5f5`、字号和回退色硬编码，虽不全是旧 Zapier 色值，但违反现行编码规范，本计划一并清理。
- UI-1 完成时曾有 37 个页面引用旧 Token 名，因此暂不删除兼容别名；UI-3 完成后全 Web 仍有 30 个页面命中，继续由 UI-4～UI-9 清理，最终 Legacy 零命中要求不变。
- UI-2 二审发现角色名称与 PRD 不一致、静态防回流测试只检查局部源码、无轮询却写“实时”、激活菜单缺左侧标识及全局 Reset 放在懒加载 Layout；均已按 PRD 与 Design System 修正后重新通过门禁。
- UI-2 三审发现字体 Token 未应用到原生元素、缺少 `prefers-reduced-motion` 降级及角色数组测试不足；补齐全局字体、减少动态效果规则、权限数组断言和依赖文件扫描后，第四轮 Review 无 P1/P2。
- Codex 内置浏览器运行时在本机导入受限模块失败，未生成新的视觉截图；UI-2 不以自动测试替代人工视觉结论，`1440 × 900` 与 `390 × 844` 截图继续归入 UI-10。
- P012 原计划声称 UI-1～UI-11 的任务 Spec 已存在，但 Git 历史中没有对应文件；从 UI-3 起按批次补建真实 Spec，并将文件上限明确为生产页面/组件，避免过程文档与仓库事实脱节。
- UI-3 审计发现 PRD 高层权限矩阵写“财务可查看导入结果”，而 PAGE-ADM-004 与当前路由仅允许 ROLE-001。本次视觉迁移没有裁决或固化该权限差异，后续如需调整必须走独立产品/权限变更链。
- UI-3 完成后，Legacy 兼容 Token 命中的管理端生产 Vue 从 25 个降为 20 个，全 `apps/web/src` 从 35 个降为 30 个；UI-4～UI-9 仍可按每批 5 个生产页面/组件完成清理。
- UI-4 Review 发现账单生成五列表单在 1024px 管理端内容区可能溢出，已把两列断点提升到 1279px并补精确契约；审批页固定 L2 文案改为实际 `riskLevel`，可选审批角色使用三态安全文案。
- UI-4 Review 发现的审批 `VERSION_CONFLICT` 恢复缺口已由独立 UI-4a 修复：页面使用稳定错误码识别状态/版本冲突，刷新列表并重新读取当前详情，普通错误和用户取消不额外刷新。
- UI-4 完成后，Legacy 兼容 Token 命中的管理端生产 Vue 从 20 个降为 15 个，全 `apps/web/src` 从 30 个降为 25 个。
- UI-5 完成后，Legacy 兼容 Token 命中的管理端生产 Vue 从 15 个降为 10 个，全 `apps/web/src` 从 25 个降为 20 个；五个页面脚本哈希与迁移前一致。
- UI-6 完成后，Legacy 兼容 Token 命中的管理端生产 Vue 从 10 个降为 5 个，全 `apps/web/src` 从 20 个降为 15 个；五个页面脚本哈希与迁移前一致。
- UI-7 完成后，Legacy 兼容 Token 命中的管理端生产 Vue 从 5 个降为 0 个，全 `apps/web/src` 从 15 个降为 10 个；五个页面脚本哈希与迁移前一致。

## 13. 决策日志

- 2026-09-21：采用“生产实现零 Legacy、历史记录保留”的清理边界，兼顾彻底迁移与决策可追溯性。
- 2026-09-21：管理端完整落地新风格；现有业主/维修 H5 只做去 Legacy 和统一基线，避免与即将建设的小程序重复投入。
- 2026-09-21：不新增图标、字体或 UI 依赖，以现有 Element Plus 和 CSS 能力完成迁移。
- 2026-09-23：工作台指标保持只读，不把展示卡改造成可能越权的跳转入口；业务入口继续按既有角色门禁过滤并使用原路由。

## 14. 结果与复盘

待实施完成后填写：实际变更、自动验证结果、截图路径、未解决差距和后续小程序映射建议。

## 15. 修订记录

- 2026-09-21：创建 Active v1.0.0，记录全量 Legacy 审计、实施边界、任务拆分与验收门禁。
- 2026-09-23：v1.1.0 从最新 main 重开统一视觉分支，迁移并验证 UI-1；旧视觉分支完成备份后清理。
- 2026-09-23：v1.2.0 完成 UI-2 管理端壳层、工作台、静态防回流契约及四轮 Review 修正；截图验收保留到 UI-10。
- 2026-09-23：v1.3.0 启动并完成 UI-3，明确“基础管理”五个生产文件边界，补建首个真实任务级 Spec、视觉契约与两路独立 Review。
- 2026-09-27：v1.4.0 完成 UI-4 收费、催缴与审批五页迁移，补响应式与键盘入口、行为契约和两路独立 Review；截图留 UI-10。
- 2026-09-27：v1.4.1 完成 UI-4a 审批版本冲突恢复，补稳定错误码判断、测试先行证据与独立 Review。
- 2026-09-27：v1.5.0 完成 UI-5 物业台账与报修工单五页迁移，补视觉契约、响应式处理和三路独立 Review；截图留 UI-10。
- 2026-09-27：v1.6.0 完成 UI-6 业主资料与审计五页迁移，补视觉契约、响应式处理和两路独立 Review；截图留 UI-10。
- 2026-09-27：v1.7.0 完成 UI-7 客服、知识库与 Agent 控制五页迁移，清零管理端 Legacy Token，补视觉契约、隐私/风险语义与两路独立 Review；截图留 UI-10。
