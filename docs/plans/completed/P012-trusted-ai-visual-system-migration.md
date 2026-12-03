---
title: 三端可信智能运营视觉系统迁移计划
status: Archived
version: 1.2.2
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-11-19
source_of_truth_for:
  - 现有 Vue 前端从 Legacy Zapier 主题迁移到可信智能运营设计系统的实施范围
  - 管理端视觉重构与现有业主端、维修端 H5 的 Legacy 清理边界
  - P012 视觉验收和回滚方式
related_documents:
  - docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md
  - docs/design-system.md
  - docs/coding-conventions.md
  - docs/03-product-design.md
  - docs/08-quality-spec.md
  - docs/CURRENT.md
  - tasks/completed/P012-UI-8-login-mobile-shells.md
  - tasks/completed/P012-UI-9-owner-repair-pages.md
---

# 三端可信智能运营视觉系统迁移计划

> **归档记录（2026-11-19）**：负责人确认本计划收口并批准归档。以下遗留项按负责人决定记为延期、不计交付，未实施/未验收状态如实保留：移动端与三端最终收口范围未单独确认；UI-8/9 相关登录及业主/维修 H5 页面未实施/验收（未确认 Spec 已归档）。管理端迁移已由 P013（管理端前端迁移，见 `P013-admin-trusted-ai-frontend-migration.md`）完成并归档。未来重启上述范围须新建计划并重新确认授权。

## 1. 目标与最终结果

将 `apps/web` 当前奶油白、暖黑、橙色的 Legacy Zapier 主题完整替换为 `docs/design-system.md` Active v2.0.0 的“可信智能运营（Calm Intelligence）”视觉系统。管理端实现与验收已拆分到 `P013`；本计划继续统筹三端顺序，负责现有业主端、维修端 H5 的 Legacy 清理和最终三端收口。

完成后，生产前端源码不得再包含旧主题色值、旧主题 Token 或 `Inter Tight`；管理端在 `1440 × 900`、移动端在 `390 × 844` 有可复核截图，业务行为和权限边界保持不变。

## 2. 当前工作区状态

- 当前分支：`feat/m9-capacity-performance-delivery`；2026-09-21 检查时 HEAD 为 `653034a`。
- 工作区有 3 个与视觉计划无关的未跟踪项：`API[Spring Boot API]`、`RP`、`WEB[Vue Web 静态资源]`；必须保留且不得纳入视觉迁移提交。
- `apps/web/src/shared/styles/tokens.css` 与 `theme.css` 仍定义 `#ff4f00`、`#fffefb`、`#201515` 等 Legacy 色值。
- `apps/web/src/main.ts` 和 `apps/web/package.json` 仍加载 `Inter Tight`。
- 37 个 Vue 文件仍引用旧命名 Token；三端 Layout 仍是“骨架”样式，管理端尚未形成深色运营导航。
- `docs/coding-conventions.md` 正文已经把旧 Zapier 风格标为 Legacy，没有继续推荐旧风格；修订记录和已完成 ExecPlan 中的旧方案描述属于历史证据，不删除。

## 3. 工作范围

### 3.1 包含

1. 统筹全局 Design Token 与 Element Plus 映射；管理端所需底座由 P013 先行落地，移动端迁移完成后由本计划删除临时兼容别名并完成最终清零。
2. 删除 `Inter Tight` 依赖与加载，只保留 Inter 和系统中文字体回退。
3. 将全部 Vue 样式从旧 Token 名迁移到新语义 Token，并清理页面内硬编码颜色、字号和回退色。
4. 管理端 Layout、工作台和全部管理页面由 `docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md` 独立实施和验收，本计划只汇总其结果。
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

- 共享视觉底座：`apps/web/src/shared/styles/{tokens,theme}.css`、`apps/web/src/main.ts`、`apps/web/package.json`、`package-lock.json`；由 P013 先行迁移，P012 最终删除移动端临时兼容别名。
- 管理端：全部实现文件、测试和桌面截图由 P013 管理。
- 移动端壳层与页面：`OwnerLayout.vue`、`RepairLayout.vue`、登录/错误页、现有 owner/repair 页面仍由 P012 管理。
- 视觉契约测试：`apps/web/src/__tests__/visual-design-system.spec.ts` 与现有 Layout 测试。
- 视觉证据：`evidence/P012-*.png`。
- 收口文档：`docs/coding-conventions.md`、`docs/00-index.md`、`docs/CURRENT.md`、`CHANGELOG.md`、本计划。
- 管理端任务级 Spec 由 P013 重建并管理；P012 只保留移动端和三端收口所需 Spec，每份最多修改 5 个文件。

## 6. 里程碑与实施顺序

1. **P013 管理端先行**：由 P013 完成视觉底座、管理端壳层、工作台、全部管理页面、静态契约和 `1440 × 900` 验收；共享底座允许保留仅供未迁移移动 H5 使用的最小临时别名。
2. **UI-8～UI-9 登录与移动端清理**：原任务 Spec 已按负责人 2026-09-28 指示归档关闭；未确认、未实施、未验收。相关页面仍有迁移工作，若重启需重新确认范围并创建新 Spec。
3. **UI-10 三端清零与视觉证据**：删除 P013 临时兼容别名，执行全生产前端 Legacy 零命中，在指定视口生成三端截图并核对溢出、焦点、主操作和状态语义。
4. **UI-11 文档收口**：汇总 P013 结果，更新规范残留说明、当前状态、索引、CHANGELOG、计划结果与验证证据。

## 7. 编码与实施就绪门禁

状态：`Pending confirmation`。P013 已拆出但仍为 Review；管理端编码以 P013 的就绪门禁为准。

已确认：Design System v2.0.0 为 Active；迁移不涉及 API、权限、状态机、Migration 或 Agent 写操作；现有业务测试可作为行为不变的回归基线。

待确认假设：

1. “移除旧风格”以生产前端源码为边界；历史文档中的旧决策描述保留。
2. 管理端做完整视觉重构；现有业主/维修 H5 只做统一 Token、壳层和 Legacy 清理，正式体验由后续小程序实现。
3. 不新增图标库，本轮文字导航与 Element Plus 既有能力优先，避免为样式迁移引入依赖。

项目负责人需分别确认 P013 的管理端边界与本计划的移动端/三端收口边界；P013 完成不等于 P012 完成。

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

- 管理端 `1440 × 900`：深色导航、浅色工作区；P014 依负责人 2026-09-25 确认采用 Design System §6.1 的原型蓝局部主操作，青色 AI 语义与主操作唯一性不变，表格保持可读。业主/维修端共享靛蓝基线不受影响。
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
- [x] 2026-09-21：创建 P012 ExecPlan 与任务级 Spec，等待项目负责人确认。
- [x] 2026-09-21：将管理端实现与验收拆分为 P013 Review v0.1.0，P012 保留三端总控与最终清零责任。
- [ ] P013：视觉底座、管理端壳层、工作台、业务页面和桌面验收。
- [ ] UI-8～UI-9：原 Spec 已按负责人指示归档（未实施/未验收）；未来是否重开待确认。
- [ ] UI-10：三端截图与人工视觉验收。
- [ ] UI-11：文档、CHANGELOG、计划与 CURRENT 收口。
- [ ] 全量 Web 门禁、Legacy 零命中和最终 Review 通过。

## 12. 发现与意外

- 旧视觉并非只存在于两个全局 CSS：37 个 Vue 文件引用旧命名 Token，直接删除旧变量会造成大面积样式失效，必须分批迁移。
- 管理端与移动端共享 `tokens.css`、`theme.css` 和字体入口；P013 先行时必须暂留映射到 v2 Token 的最小移动端兼容别名，最终由 P012 删除。
- `docs/coding-conventions.md` 已无“继续采用旧风格”的有效规则；命中的 Zapier/旧橙色正文是禁止条款，不能删除，否则反而失去防回流约束。
- `docs/plans/completed/P003-m2-identity-and-ledger.md` 中的旧视觉选择是当时决策记录，属于历史证据，不应篡改。
- 页面还存在少量 `#fff`、`#f5f5f5`、字号和回退色硬编码，虽不全是旧 Zapier 色值，但违反现行编码规范，本计划一并清理。

## 13. 决策日志

- 2026-09-21：采用“生产实现零 Legacy、历史记录保留”的清理边界，兼顾彻底迁移与决策可追溯性。
- 2026-09-21：管理端完整落地新风格；现有业主/维修 H5 只做去 Legacy 和统一基线，避免与即将建设的小程序重复投入。
- 2026-09-21：不新增图标、字体或 UI 依赖，以现有 Element Plus 和 CSS 能力完成迁移。
- 2026-09-21：P012 作为三端总控，P013 独立负责管理端；共享底座先由 P013 落地，移动端兼容别名由 P012 在三端收口时删除。
- 2026-09-28：负责人指示归档 P012-UI-8 与 P012-UI-9 任务 Spec。两项此前未确认、未编码、未验收；归档仅关闭原任务条目，不代表登录/移动端迁移通过。若恢复该工作，须先重新确认边界并创建新 Spec。

## 14. 结果与复盘

待实施完成后填写：实际变更、自动验证结果、截图路径、未解决差距和后续小程序映射建议。

## 15. 修订记录

- 2026-09-21：创建 Active v1.0.0，记录全量 Legacy 审计、实施边界、任务拆分与验收门禁。
- 2026-09-21：升级 Active v1.1.0；拆出 P013 管理端执行计划，补充共享 Token 两阶段迁移和三端最终清零边界。
- 2026-09-28：升级 Active v1.2.1；记录负责人归档 UI-8/UI-9 未确认 Spec 的处置边界，保留未实施状态。
