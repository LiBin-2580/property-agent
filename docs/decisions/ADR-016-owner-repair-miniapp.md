---
title: 增量建设本地演示用业主与维修微信小程序
decision_id: ADR-016
status: Active
date: 2026-09-20
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/features/F001-owner-repair-miniapp.md
  - docs/plans/completed/P013-owner-repair-miniapp.md
  - docs/decisions/ADR-006-multi-end-web-architecture.md
  - docs/decisions/ADR-007-frontend-stack.md
  - docs/decisions/ADR-012-infrastructure-security-reliability.md
---

# ADR-016 增量建设本地演示用业主与维修微信小程序

## 问题

项目已用单一 Vue Web 应用交付管理端、维修端和业主端。现在需要为比赛演示补充微信小程序形态，但不应重写后端业务、不应影响管理端，也不能在未验证微信运行时认证能力前批量复制页面。必须决定小程序工程形态、与现有 Web 的关系、首期认证方式和本地演示边界。

## 背景与约束

- 项目负责人要求：在当前仓库新建分支，先按现有功能完成业主和维修小程序；管理端功能由项目负责人继续处理。
- 首期只在本地开发与录屏，不需要 AppID、生产域名或正式发布。
- 现有后端采用服务端 Session Cookie + CSRF，业主和维修使用不同 Principal；微信小程序不是浏览器，现有 `apps/web/src/shared/api/http.ts` 不能直接复用。
- Active PRD 和 ADR-006 当前只确认 Web，小程序仍属于范围外，因此本决策生效后必须先传播稳定文档。
- 不允许为了适配小程序关闭 CSRF、放宽对象权限或私自增加长期 JWT。

## 可选方案

### 方案 A：uni-app + Vue 3 + TypeScript，新增独立 workspace 应用（推荐）

- 优点：团队已有 Vue 3/TypeScript 经验；可保持组件、状态与测试写法接近现有前端；一个工程可通过分包承载业主与维修；后续仍可生成微信小程序。
- 缺点：需要引入新的构建依赖和微信运行时适配层；Element Plus 页面不能直接复制；生成的 OpenAPI Client 可能需要 transport 适配。
- 风险：库版本、Cookie/CSRF、上传 API 与微信开发者工具兼容性必须用最小 PoC 先验证。

### 方案 B：微信原生小程序 + TypeScript

- 优点：平台能力与调试路径最直接，运行时差异较少。
- 缺点：与现有 Vue 页面、组件组织和状态管理复用较少；两端页面维护成本更高；团队需要同时维护两套 UI 编程模型。
- 风险：短期交付速度和后续一致性低于方案 A。

### 方案 C：继续使用手机 Web，只在微信内打开

- 优点：零迁移，现有认证和页面可直接工作。
- 缺点：不满足“做成微信小程序”的交付要求；无法形成小程序项目和演示素材。
- 风险：形式验收不通过。

## 最终决定

1. 采用方案 A，在 monorepo 新增 `apps/miniapp`，使用 uni-app + Vue 3 + TypeScript；依赖版本只有在兼容性 Spike 通过后锁定。
2. 小程序是现有渠道的增量，不替代 `apps/web`。管理端继续位于 Web；原业主/维修 Web 保留为回退。
3. 一个小程序工程承载两种身份，但业务页面和状态按业主、维修分区；不新增“任意角色切换”，登录后由服务端身份决定入口。
4. 首期沿用现有手机号/密码业主登录与内部维修账号登录，不接 `wx.login`；仅用于本地演示。
5. 首个编码里程碑只做认证与请求 PoC：验证微信开发者工具中 Session Cookie 的接收/持久化/转发、XSRF Token Header、退出和两个 Principal 的互斥。PoC 未通过前不批量迁移页面。
6. 业务页面只调用 Active OpenAPI 已有公开端点；生成 Client 不直接改写，必要时通过小程序 transport 适配层复用类型和请求语义。
7. 首期不修改 Java 业务 API、数据库、状态机或 Agent Runtime。若认证 PoC 证明必须改变后端认证协议，停止 P012 并以新 ADR、OpenAPI 和安全测试单独评审。

## 选择理由

- 方案 A 最接近团队现有 Vue/TypeScript 能力，同时保留微信小程序交付形态。
- 增量应用与现有 Web 并存，可把平台适配风险隔离在 `apps/miniapp`，避免影响已经验收的管理端和移动 Web。
- 认证 PoC 前置，把最高风险的不确定性放在页面迁移之前验证，避免大量 UI 完成后发现 Session/CSRF 无法工作。
- 本地演示边界明确，不提前引入微信登录、支付和发布配置等与当前目标无关的复杂度。

## 代价与后果

- 仓库增加第二个前端运行时和构建门禁；公共业务类型可以复用，但 Web 组件不能直接复用。
- 需要维护小程序专用请求、Cookie、CSRF、文件上传、轮询和错误映射适配。
- 正式上线前必须重新评审 AppID、合法域名、TLS、隐私协议、微信登录与发布审核；本 ADR 不能作为生产发布依据。
- ADR-006/007 仍描述 Web 主应用，本 ADR 作为增量补充；稳定文档需明确两者边界而非把旧决策伪装成未发生变化。

## 影响范围

- 新增 `apps/miniapp` 及根 workspace/build scripts。
- 更新 Project Context、PRD、Product Design、System Design、Quality Spec、Delivery Plan、Traceability Matrix、CURRENT 和 CHANGELOG。
- 不计划修改数据库、Java 领域模型、Agent Runtime 或 Active OpenAPI 业务端点。

## 验证与复审条件

1. 2026-09-20 已确认方案 A、本地账号登录方式和首期功能边界；依赖仍须经过兼容性 Spike 后锁定。
2. 在微信开发者工具完成 Session + CSRF PoC，证明登录、查询、状态修改和退出均可工作；否则重新评审认证方案。
3. 业主和维修关键流程通过小程序人工 UAT，同时原 Web 回归通过。
4. 需要正式发布、微信登录/支付、生产域名，或后端认证协议发生变化时，必须创建新 ADR 或修订本 ADR。
