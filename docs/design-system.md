---
title: 物业 Agent V1 设计系统（视觉基线）
status: Active
version: 1.1.0
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-09-20
last_reviewed: 2026-09-20
source_of_truth_for:
  - V1 前端视觉基线（色彩、字体、间距、圆角、组件样式）
  - 设计 token 与 Element Plus 主题变量的映射
related_documents:
  - docs/00-index.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/05-system-design.md
  - docs/09-delivery-plan.md
  - docs/coding-conventions.md
---

# 物业 Agent V1 设计系统

## 1. 文档目的与范围

本文档定义 V1 前端的视觉基线：色彩、字体、间距、圆角与 Element Plus 组件主题的落地规则。视觉基线的落地实现是 `apps/web/src/shared/styles/tokens.css`（设计 token，单一事实来源）与 `apps/web/src/shared/styles/theme.css`（Element Plus 主题覆盖层）。

本文档不改变任何业务含义：它只约束展示细节，不定义页面结构、交互流程、状态或 API。涉及产品行为的展示性假设需按 `docs/02-v1-prd.md` 与 `docs/03-product-design.md` 的确认流程处理。

风格定位：**暖色自动化平台**。以 Zapier 的视觉语言为灵感——奶油底色、边框优先、橙色作为唯一强调色、Inter 字体体系。契合本项目"物业 Agent 自动化"的叙事：自动化让物业服务更轻松，视觉有温度而非冷峻。

## 2. 来源与许可

- 视觉参考：`VoltAgent/awesome-design-md`（npm 包 `getdesign`，**MIT 许可**，© VoltAgent contributors）中的 Zapier 产品系统描述。该集合明确声明为品牌**美学参考（inspiration）**，不是所引用品牌的官方资产。
- 使用边界：
  - 允许：色值、间距、圆角、排版规则等风格事实的借鉴与改编；
  - 禁止：引入 Zapier 品牌资产（logo、文案、插画、截图）；
  - 禁止：引入商业字体（Degular Display、GT Alpina）及其替代品未经许可的变体。
- 字体：Inter 与 Inter Tight 均为 SIL OFL 1.1 开源许可，通过 `@fontsource/inter`、`@fontsource/inter-tight` 自托管打包，不依赖外部 CDN（比赛与演示环境可能离线）。

## 3. 设计 token（tokens.css）

Token 命名遵循既有前缀约定（`--color-*`、`--spacing-*`、`--radius-*`、`--font-size-*`），全部定义在 `apps/web/src/shared/styles/tokens.css` 的 `:root`。

### 3.1 颜色

| Token | 值 | 用途 |
|---|---|---|
| `--color-primary` | `#ff4f00` | 主操作按钮、激活态、焦点 |
| `--color-primary-dark` | `#cc3f00` | 主色按压/深色变体 |
| `--color-success` / `--color-warning` / `--color-danger` | `#16a34a` / `#d97706` / `#dc2626` | 语义色（沿用 EP 默认语义，与橙色主色区分） |
| `--color-text` | `#201515` | 标题、主文本（暖黑，不用纯黑） |
| `--color-text-secondary` | `#36342e` | 次级文本、正文 |
| `--color-text-muted` | `#939084` | 弱化文本、占位、时间戳 |
| `--color-border` | `#c5c0b1` | 结构边框（沙色，不用冷灰） |
| `--color-border-strong` | `#36342e` | 强调分隔 |
| `--color-bg` | `#fffefb` | 页面背景（奶油色，不用纯白） |
| `--color-surface` | `#fffefb` | 卡片、容器表面 |
| `--color-surface-alt` | `#eceae3` | 次级表面、轻按钮底 |

### 3.2 间距

8px 基数体系：`4 / 8 / 16 / 24 / 32 / 40 / 48`（`--spacing-xs` 至 `--spacing-3xl`）。

### 3.3 圆角

| Token | 值 | 用途 |
|---|---|---|
| `--radius-sm` | `4px` | 按钮、标签、小元素 |
| `--radius-md` | `5px` | 卡片、容器 |
| `--radius-lg` | `8px` | 大卡片、大按钮 |
| `--radius-xl` | `20px` | 胶囊形元素（标签筛选，不用于主按钮） |

### 3.4 字号

`12 / 14 / 16 / 20 / 24 / 32`（`--font-size-sm` 至 `--font-size-display`）。管理端功能层级以 14–16px 为主；display 层级仅用于登录页等品牌展示场景。

### 3.5 字体族

- `--font-family-base`：Inter + 系统中文回退（PingFang SC / Microsoft YaHei）；
- `--font-family-display`：Inter Tight（标题压缩感）回退 Inter。

## 4. Element Plus 主题覆盖（theme.css）

`apps/web/src/shared/styles/theme.css` 在 `element-plus/dist/index.css` 之后引入，通过 `--el-*` 变量完成主题化，不使用 SCSS 重编译，不 fork 组件源码。

| 设计 token | Element Plus 变量 |
|---|---|
| `--color-primary`（及 light-3/5/7/8/9、dark-2 派生色） | `--el-color-primary*` |
| `--color-bg` | `--el-bg-color`、`--el-bg-color-page`、`--el-bg-color-overlay`、`--el-fill-color-blank` |
| `--color-surface-alt` | `--el-fill-color*`（浅填充层） |
| `--color-border` | `--el-border-color*`（light/lighter/extra-light 逐级提亮） |
| `--color-text` 三档 | `--el-text-color-primary/regular/secondary/placeholder/disabled` |
| `--radius-sm` | `--el-border-radius-base`、`--el-border-radius-small` |
| `--radius-xl` | `--el-border-radius-round` |
| `--font-family-base` | `--el-font-family` |
| 边框优先（卡片） | `--el-card-border-color`、`--el-card-box-shadow`（以 1px 边框替代阴影） |

派生色计算：橙色系 light/dark 由 `#ff4f00` 与白/黑按 EP 比例混合，值固化在 theme.css，不依赖 `color-mix`（兼容旧浏览器）。

## 5. 组件样式约定

- **按钮**：主操作一律 `type="primary"`（橙）；危险操作 `type="danger"`（红）；次要操作用默认/plain。大间距 CTA（20px 24px）仅用于登录页等品牌场景，管理端用 EP 默认内边距。
- **卡片**：默认无阴影、1px 沙色边框；hover 边框加深一档（`--color-border-strong`）。
- **表单**：输入框边框沙色，hover 加深，focus 变橙色（EP 默认 focus 色即 primary，无需额外处理）。
- **标签页（el-tabs）**：激活指示条使用 EP 默认 bar 结构，颜色走 primary；不做额外 inset-shadow 定制。
- **导航**：侧栏激活项用 primary 色文本 + 浅橙填充（light-9）；顶栏/页脚按布局组件现状使用 token。
- **阴影**：浮层（下拉、Popover、Dialog）保留 EP 默认阴影保证层级；卡片与常规容器禁用阴影。

## 6. Do's & Don'ts

### Do
- 背景用奶油色 `#fffefb`，文本用暖黑 `#201515`，边框用沙色 `#c5c0b1`；
- 橙色只用于主操作与激活态，不散布在装饰元素上；
- 用边框定义结构，卡片不加阴影；
- 中文文本必须走系统中文回退字体，不要依赖拉丁字体渲染中文。

### Don't
- 不使用纯白 `#ffffff` 与纯黑 `#000000`；
- 不引入商业字体（Degular、GT Alpina）与 Zapier 品牌资产；
- 不用橙色表达成功/警告/错误语义（这三个语义保留 EP 默认色）；
- 主按钮不用胶囊形（`--radius-xl` 仅用于标签类元素）。

## 7. 响应式与移动端

- 断点沿用 Element Plus 的 `xs/sm/md/lg/xl` 栅格体系，不引入自定义断点；
- 维修端与业主端（移动端）以 44px 以上触控目标为下限，导航与底部栏参照 `apps/web/src/layouts/` 现有骨架；
- 移动端间距收紧一级（`--spacing-md` 降为 `--spacing-sm` 起），字号不低于 14px。

### 7.1 P012 小程序视觉增量

- 小程序使用浅灰页面背景、蓝色渐变品牌区、白色圆角卡片、状态标签、纵向时间线、图片上传网格和全宽主按钮；只借鉴参考视频的信息层级，不复制其品牌或素材。
- 小程序 token 在 `apps/miniapp/src/styles/` 定义，语义与 Web token 对齐；禁止页面散落硬编码主题色。
- 页面水平安全间距不小于 24rpx，触控目标不小于 44px，并适配底部安全区；375/390 宽度不得出现横向滚动。
- 底部导航只承载已确认页面：业主首页/报修/账单/物业服务，维修工作台/工单/我的。

## 8. 与编码约定的关系

编码层面（组件命名、样式作用域、页面状态等）的约定见 `docs/coding-conventions.md` 第 3 章；本文档只负责"长什么样"，不负责"怎么写"。

## 9. 修订记录

| 版本 | 日期 | 变更 | 状态 |
|---|---|---|---|
| 0.1.0 | 2026-08-14 | 首版：确立 Zapier 风格视觉基线、token 体系与 EP 覆盖层 | Draft |
| 1.0.0 | 2026-08-14 | 项目负责人确认定稿，转 Active（不经独立 Review，P003 决策 4） | Active |
| 1.0.0 | 2026-08-19 | 元数据修正：related_documents 移除已归档 ExecPlan 引用（P003 归档 completed/） | Active |
| 1.1.0 | 2026-09-20 | 增加 P012 小程序视觉语言、token 位置、触控与安全区基线 | Active |
