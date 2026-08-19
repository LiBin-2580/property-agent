---
title: 物业 Agent V1 编码约定
status: Active
version: 1.0.0
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-08-19
last_reviewed: 2026-08-14
source_of_truth_for:
  - Java 与前端代码的命名、分层、组织与实现约定
  - 测试编写约定（不重复测试方法与门禁细节）
related_documents:
  - docs/00-index.md
  - docs/05-system-design.md
  - docs/08-quality-spec.md
  - docs/09-delivery-plan.md
  - docs/design-system.md
---

# 物业 Agent V1 编码约定

## 1. 文档目的与范围

本文档补充各工具门禁（eslint、vue-tsc、checkstyle、spotless、CI）不强制、但要求团队与 AI 一致遵守的编码约定，保证多 Agent 并行产出的代码风格统一、可互审。本文档**不重复**以下既有事实，只引用：

- 架构、模块边界、依赖方向、存储与部署：`docs/05-system-design.md`（§4 工程约束、§5 模块边界、§8 数据约定）；
- 测试方法、覆盖率、质量门禁：`docs/08-quality-spec.md`；
- 页面状态、交互：`docs/03-product-design.md`；
- 视觉表现：`docs/design-system.md`（token 一律从 tokens.css 取值，禁止硬编码色值/间距/字号）。

## 2. Java 约定

### 2.1 命名（对齐阿里巴巴 Java 开发手册，黄山版 2022.2.3 强制级）

- 类名 UpperCamelCase（DTO/VO/DO 除外，按类型后缀区分）；方法、参数、局部变量 lowerCamelCase；常量全大写加下划线；包名小写单词。
- 布尔字段**不加 `is` 前缀**（POJO 属性名与 JSON 字段一致，避免 Jackson/MyBatis 映射歧义）。
- 抽象类以 `Abstract` 或 `Base` 开头；异常类以 `Exception` 结尾；测试类以 `Test` 结尾；枚举类名以 `Type`/`Status` 结尾（业务含义后缀），枚举常量全大写下划线。
- 分层类后缀固定：Controller、ApplicationService（Application Service）、Repository、Mapper、DomainService、DTO（入参/出参按用途再细分）、DO（数据对象）、Converter、Worker、Scheduler。

### 2.2 分层与依赖

- Controller 只做协议适配（参数校验、状态码映射），不含业务逻辑；事务与领域规则一律在 Application Service（命令 = 事务边界，事务内重读校验）。
- 模块间（Modulith）只经 Application Service 互调，禁止跨模块访问 Repository 或领域对象；同模块内 Repository 仅供本模块 Application Service 使用。
- 公共工具与基础类型放 `shared` 模块，禁止在业务模块内复制公共代码。

### 2.3 DTO 与字段级授权

- 出参 DTO 按场景（列表/详情/导出）分别定义，禁止一个 DTO 通吃；无权字段**不返回**（不返回 null 占位）。
- DTO 字段名与 `docs/06-api-contract.yaml` 完全一致；时间一律 `Instant`（序列化为 ISO-8601 UTC）；金额一律 `BigDecimal`，禁止 `double`。
- 入参 DTO 必须声明 Bean Validation 注解（字段级规则以 API Contract 为准）。

### 2.4 异常

- 业务异常统一抛 `BusinessException`（携带稳定错误码 `xxx_yyy`），由全局异常处理器转换为 RFC 9457 Problem Details（`type` 为错误码、`title`/`detail` 为中文文案）。
- 错误码与文案在 API Contract 与错误码清单中登记；禁止向客户端泄露堆栈、SQL 或内部路径。
- 禁止吞异常；日志必须带上下文（租户、操作对象 ID、请求追踪 ID）。

### 2.5 数据与审计

- 主键 UUID，时间 `timestamptz`（UTC 存储），金额 `BigDecimal`；变更类实体必须带 `@Version` 乐观锁。
- 审计字段（created_by/created_at/updated_by/updated_at）由基类统一维护；敏感操作（权限、删除、导出、收款）同时写结构化日志，M2 只落日志，审计事件表在 M8 落地。

### 2.6 MyBatis-Plus

- 简单查询用 Wrapper，但**禁止**把 Wrapper 传出 Repository 边界；复杂查询用 XML Mapper，SQL 必须显式携带租户条件（RLS 之外的双保险）。
- 批量写入用批量方法，禁止循环单条 insert/update；`selectById` 等单条查询在租户上下文内使用，防止跨租户读取。

## 3. 前端约定

### 3.1 API 调用

- **唯一 HTTP 层**是 `packages/api-client` 生成的 Client；页面与 store 禁止直接使用 axios/fetch 裸请求。
- 页面内不内联类型定义接口响应：类型一律来自 api-client 导出；接口返回的字段在进入组件前完成规范化（默认值、枚举映射），组件内不再做防御性兜底。

### 3.2 目录与组件划分

- `views/` 按三端分区（admin/repair/owner），域内按业务分子目录；页面私有组件放各自 `views/<分区>/<域>/components/`，禁止全局挂载。
- 跨页面复用的通用组件放 `shared/components/`；基础组件不建独立目录，直接使用 Element Plus。
- `composables`（`useXxx`，含响应式状态逻辑）与 `utils`（纯函数，无副作用）分目录；禁止在 utils 中引入响应式 API。

### 3.3 组件规范（对齐 Vue 官方风格指南 Priority A）

- 组件名多词（PascalCase 文件 + PascalCase 模板引用），禁止与原生 HTML 冲突。
- prop 定义必须详细（至少 `type` 必填，必要时 `required`/`validator`）；`v-for` 必须带 `key`；禁止 `v-if` 与 `v-for` 同元素。
- 组件样式一律 `scoped`（App/布局级全局样式除外）；颜色、间距、字号一律取 tokens.css 或 EP 变量，禁止魔法值。

### 3.4 状态管理

- Pinia store 按领域拆分（如 `auth-store`）；单页局部状态（表单、列表筛选）留在组件/composable，禁止升仓。
- 异步 UI 状态用判别联合 `status: 'idle' | 'loading' | 'success' | 'error'`（配合 `error` 信息），禁止用多个 boolean 组合表达；页面状态覆盖范围见 `docs/03-product-design.md` 第 6 章。
- 错误提示统一走错误码映射的文案，禁止在组件内硬编码后端错误文案。

### 3.5 样式

- 布局与页面级样式使用 scoped CSS；全局样式只允许存在于 `shared/styles/`（tokens.css、theme.css）。
- 禁止内联样式（动态值除外，如进度条宽度）；禁止 `!important`（覆盖 EP 组件内部样式时用更深作用域选择器替代）。

## 4. 测试约定

- 测试框架、覆盖率、命名与门禁以 `docs/08-quality-spec.md` 为准；本文档只补充：
  - Java 集成测试基类与 Testcontainers 模板的复制场景见 `quality-spec` 与 P002 已确认模式；
  - 前端组件测试只测行为不测样式；涉及 EP 组件的交互用真实挂载（mount）而非 mock 整棵组件树；
  - 所有测试必须可离线运行（不依赖外部网络与真实云服务）。

## 5. 参考来源

- Vue 官方风格指南（Priority A / B）：https://vuejs.org/style-guide/
- 阿里巴巴 Java 开发手册（黄山版 2022.2.3）：https://github.com/alibaba/p3c
- 社区 Vue 3 + TypeScript 工程实践（目录分层、composables 与 utils 区分、状态联合判别）：开源社区共识整理（详见 `docs/design-system.md` 与 P003 决策日志）
- 视觉 token 与样式取值：`docs/design-system.md`

## 6. 修订记录

| 版本 | 日期 | 变更 | 状态 |
|---|---|---|---|
| 0.1.0 | 2026-08-14 | 首版：Java（P3C 适配）与前端（Vue 官方 A 级 + 社区实践适配）编码约定 | Draft |
| 1.0.0 | 2026-08-14 | 项目负责人确认定稿，转 Active（不经独立 Review，P003 决策 4） | Active |
| 1.0.0 | 2026-08-19 | 元数据修正：related_documents 移除已归档 ExecPlan 引用（P003 归档 completed/） | Active |