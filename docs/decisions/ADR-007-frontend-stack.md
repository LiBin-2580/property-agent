---
title: 采用 Vue 3 TypeScript 前端技术栈
decision_id: ADR-007
status: Active
date: 2026-08-06
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/03-product-design.md
  - docs/05-system-design.md
  - docs/decisions/ADR-006-multi-end-web-architecture.md
---

# ADR-007 采用 Vue 3 TypeScript 前端技术栈

## 问题

多端 Web 架构已经确认使用一个 Vue 项目，但仍需确定 JavaScript/TypeScript、构建工具、路由、状态管理、UI 组件库和包管理器。项目需要同时维护三个路由分区、OpenAPI Client、角色权限、复杂业务状态和 Agent 运行状态，并会大量使用 AI Coding，因此必须让接口变化和跨模块误用尽可能在编码阶段暴露。

## 最终决定

1. 前端采用 Vue 3 + TypeScript + Vite。
2. 使用 Vue Router 管理 `/admin/*`、`/repair/*`、`/owner/*` 三个懒加载路由分区。
3. 使用 Pinia 管理登录态和必要的跨页面 UI 状态；服务端业务数据不复制到长期全局 Store。
4. 使用 Element Plus 支撑物业管理端通用组件；业主端和维修端复用设计 Token 与必要基础组件，使用项目内响应式样式，不再引入第二套大型 UI 组件库。
5. 使用 npm 管理依赖；是否启用 workspace 以及 Node.js 精确版本在代码初始化和依赖兼容 Spike 时锁定。
6. OpenAPI 生成 TypeScript 类型和 API Client；页面不得手工维护一套重复的请求与响应接口定义。
7. TypeScript 启用严格检查。禁止无说明扩散 `any`、非空断言和不受控类型断言；确需绕过时必须局部化并说明外部数据校验边界。
8. 前端独立执行 ESLint、`vue-tsc`、单元测试、生产构建和 Playwright 端到端测试。

## 选择理由

- 三个端共享一个工程，TypeScript 能更早暴露路由参数、权限 DTO、组件属性和 API 字段漂移。
- OpenAPI 生成类型可以把服务端契约变化传播到页面编译检查，减少手工同步错误。
- 明确类型与模块边界有利于 AI Coding 生成、修改和重构代码时保持上下文一致。
- Vue 3、Vite、Vue Router、Pinia 和 Element Plus 与既定单工程多端方案匹配，团队只需维护一套前端工具链。

## 代价与后果

- 初期需要维护类型、生成 Client 和严格检查，简单页面的代码量会略高于纯 JavaScript。
- 第三方库类型不完整时需要编写局部适配层，不能用全局关闭严格模式来省事。
- Element Plus 偏管理后台，移动端必须控制引入范围并做真实手机视口验证，不能直接把桌面表格硬塞进业主端。
- Node.js、npm 和各依赖的精确版本仍需在初始化时通过官方兼容要求、锁文件和 CI 验证后固定。

## 验证条件

1. `vue-tsc` 严格类型检查无错误，生产构建成功。
2. OpenAPI 契约变化能够使不兼容的前端调用在生成或类型检查阶段失败。
3. 三个路由分区分别完成权限、懒加载和桌面/手机视口测试。
4. ESLint 阻止未使用代码、危险 Promise、明显类型逃逸和不受控依赖方向。
5. 依赖锁文件可在开发机和 CI 重复安装，并输出锁定的 Node.js 与 npm 版本。

## 修订记录

- 2026-08-12：npm workspaces 已启用（P002-M1-3），前端精确版本已锁定：Vue 3.5.41 + Vite 7.3.6 + vue-router 4.6.4 + pinia 4.0.2 + Element Plus 2.14.4 + TS 5.9.3；CI 固定 Node 22 LTS（本地 Node 24.14.0），`package-lock.json` 入 Git。
