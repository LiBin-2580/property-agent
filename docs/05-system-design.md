---
title: 物业 Agent V1 系统设计
status: Active
version: 1.1.56
owner: 李彬
reviewers:
  - opencode（受李彬委托代曾旭辉执行独立 Review）
last_updated: 2026-11-26
last_reviewed: 2026-10-04
source_of_truth_for:
  - V1 系统架构、模块边界与依赖方向
  - 技术栈、数据隔离、持久化与工程约束
  - 认证授权、文件存储、异步任务与部署结构
  - Model Gateway、Agent Orchestrator 与业务工具执行边界
related_documents:
  - docs/01-project-context.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/decisions/ADR-001-multitenant-foundation.md
  - docs/decisions/ADR-002-agent-risk-levels.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-004-runtime-version-baseline.md
  - docs/decisions/ADR-005-no-redis-v1.md
  - docs/decisions/ADR-006-multi-end-web-architecture.md
  - docs/decisions/ADR-007-frontend-stack.md
  - docs/decisions/ADR-008-java-backend-stack.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-010-outbox-internal-http.md
  - docs/decisions/ADR-011-mybatis-plus-data-access.md
  - docs/decisions/ADR-012-infrastructure-security-reliability.md
  - docs/decisions/ADR-018-work-order-batch-reason-lifecycle.md
  - docs/decisions/ADR-019-batch-assignment-manual-retry-limit.md
  - docs/decisions/ADR-021-b04-conversation-statistics-readonly-query.md
  - docs/decisions/ADR-022-api-infrastructure-failure-responses.md
  - docs/decisions/ADR-023-b05-arrears-task-readonly-query.md
---

# 物业 Agent V1 系统设计

## 1. 文档目的与状态

本文档把 Active 的 Project Context、V1 PRD、Product Design、Domain Model 和 ADR 转换为可实施的系统架构、模块边界和工程约束，不重新定义产品范围、页面行为、领域状态机或 Agent 风险等级。

项目负责人已确认全部 System Design 架构决策：`ADR-003` 与 `ADR-004` 固定独立 Python LangGraph Agent Runtime、JDK 17 和 Python 3.13.12；`ADR-005` 至 `ADR-011` 固定无 Redis、多端 Web、前后端技术栈、PostgreSQL RLS、Outbox 内部 HTTP 和 MyBatis-Plus；`ADR-012` 固定比赛部署、文件、安全与恢复基线。本文档已完成与 Active Product Design、Domain Model 的交叉校准，并由 opencode 受李彬委托代曾旭辉完成独立 Review，未发现新增 Blocking，当前为 `Active`，可以作为 API Contract、AI Agent Spec 与后续编码的架构依据；产品整体仍须通过编码就绪门禁。

## 2. 设计目标与约束

### 2.1 已确认输入

1. 产品采用前后端分离的 Web 形态，管理端以桌面为主，业主端和维修入口适配手机浏览器。
2. V1 面向一个 200—500 户小区、1000 名业主联系人和 20 个内部账号；比赛后继续产品化。
3. 系统采用多租户逻辑底座，V1 每个 Tenant 最多一个有效 Community，不提供多小区产品入口。
4. 所有人工、后台任务和 Agent 工具必须遵守相同的权限、状态机、不变量、幂等和审计规则。
5. Agent 使用DeepSeek（当前部署 `deepseek-flash`，网关地址与模型名称由本地环境配置提供），业务模块只能通过统一 Model Gateway 和 Agent Orchestrator 调用模型。
6. Agent 写操作执行 `L1 自动执行 / L2 人工审批 / L3 人工处理` 风险门禁。
7. 模型或 Agent 不可用时，核心人工业务必须继续可用。
8. 2026 年 9 月 5 日前完成比赛交付，开发团队为两人，不允许用不必要的分布式复杂度换“架构看起来高级”。
9. 多 Agent 编排采用独立 Python LangGraph Runtime；客服、维修和财务追缴三个 Agent 作为同一 Runtime 内的 Subgraph，可信业务执行仍由 Java 系统负责。

### 2.2 系统设计目标

- 在一套可部署、可测试的代码基线上覆盖管理端、业主端、维修移动入口、Java 后台任务和独立多 Agent Runtime。
- 以数据库约束、应用授权和 PostgreSQL RLS（Row-Level Security，行级安全策略）共同保护 Tenant 边界。
- 关键业务写入原子完成；网络重试、后台重试和模型重复调用不产生重复副作用。
- 业务模块不依赖模型供应商，不把大模型输出直接当作可信业务命令。
- 比赛环境可单机部署，后续可独立扩容 API、Worker、Agent Runtime、数据库和对象存储。

### 2.3 明确不采用

- Java 业务后端采用模块化单体；仅将职责和故障边界不同的 Agent Runtime 拆为一个独立服务，不把三个 Agent 分别拆成微服务。
- V1 不引入 Kubernetes、RabbitMQ、Kafka、服务网格或分布式事务。
- V1 不用 Redis 作为必需基础设施；会话、任务状态和幂等记录先使用 PostgreSQL。
- V1 不允许前端、Agent 或后台任务绕过应用服务直接修改业务表。
- V1 不把 JWT 存入 `localStorage`，不信任客户端提交的 Tenant、Community、角色或数据范围。
- V1 不建设通用低代码工作流、任意规则编排器或通用 Agent 平台。

## 3. 总体架构

### 3.1 已确认架构：模块化业务单体加独立 Agent Runtime

Java 业务后端采用模块化单体，并按运行角色启动为 API 与业务 Worker。账单取消、催缴终止、审批失效等跨模块动作仍在一个数据库事务中完成。Python Agent Runtime 使用 LangGraph 运行顶层 Orchestrator 与三个 Agent Subgraph，通过内部 Tool API 请求 Java 执行业务动作，不直接访问业务表。

```mermaid
flowchart LR
    U1["物业管理端"] --> RP["Nginx / TLS / 同源入口"]
    U2["业主手机 Web"] --> RP
    U3["维修手机 Web"] --> RP
    RP --> WEB["Vue Web 静态资源"]
    RP --> API["Spring Boot API"]
    API --> BDB[("PostgreSQL property_app")]
    API --> OBJ[("S3 兼容对象存储")]
    BDB --> JOB["任务 / 事件 / Outbox 表（property_app 内）"]
    WORKER["Java 业务 Worker"] --> JOB
    WORKER --> BDB
    WORKER --> OBJ
    JOB --> DISPATCH["Outbox Dispatcher"]
    DISPATCH --> AR["Python LangGraph Runtime"]
    AR --> ADB[("PostgreSQL agent_runtime")]
    AR --> CS["客服 Agent Subgraph"]
    AR --> WO["维修 Agent Subgraph"]
    AR --> COL["财务 Agent Subgraph"]
    AR --> TOOL["Java Agent Tool API"]
    TOOL --> API
    AR --> GW["Model Gateway"]
    GW --> DEEPSEEK["DeepSeek API"]
```

### 3.2 运行单元

| 运行单元 | 职责 | 扩展方式 |
|---|---|---|
| Web | 管理端、业主端和维修移动入口的同一 Vue 应用，按身份和布局分区 | 静态资源由 Nginx 提供 |
| API | 认证、授权、REST API、事务、状态转换、文件授权和任务提交 | 无状态横向扩容；会话在 `property_app` |
| Java Worker | 定时扫描、审批过期、超时提醒、Excel 校验、Outbox 投递和业务失败重试 | 使用数据库租约，多实例竞争领取任务 |
| Agent Runtime | LangGraph 多 Agent 编排、Checkpoint、L2 暂停恢复、Model Gateway 和工具计划 | 独立容器；三个 Agent 不分别拆服务 |
| PostgreSQL 18.x | 单实例内的 `property_app` 保存业务事实、会话、任务、幂等、审计和模块事件；`agent_runtime` 保存 LangGraph Checkpoint | 两个逻辑数据库、独立运行角色；后续可迁移到托管 PostgreSQL |
| 对象存储 | 报修图片、Excel 原文件、导入错误报告等私有对象 | 使用 S3-compatible 接口替换实现 |
| Nginx | TLS、同源反向代理、静态资源、上传大小和基础限流 | 单机部署；后续可由云负载均衡替代 |

### 3.3 已确认多端 Web 架构

根据 `ADR-006`，V1 的“多端”是一个 Vue 工程内的三个访问分区，不是三套后端或三套数据库：

| 分区 | 路由 | 账号与 Principal | 布局 | 服务端数据边界 |
|---|---|---|---|---|
| 物业管理端 | `/admin/*` | 内部账号 `InternalPrincipal`，主要使用 `ROLE-001` 至 `ROLE-003` | 桌面优先管理布局 | 按角色、Tenant、业务范围和审批资格授权 |
| 维修移动端 | `/repair/*` | 内部账号 `InternalPrincipal`，要求 `ROLE-004` | 手机优先任务布局 | 只返回分配给本人的工单和维修必要字段 |
| 业主移动端 | `/owner/*` | 独立登录端点与 `OwnerPrincipal` | 手机优先自助布局 | 只返回本人绑定房屋及相关业务数据 |

三端共享设计 Token、基础组件、请求基础设施和 OpenAPI 生成的 Client，但不共享业务页面、导航、权限路由或敏感业务 Store。浏览器端之间不直接通信；维修提交、物业验收、业主查看等跨端变化都先由 Java API 原子更新业务事实，其他端再查询最新状态。前端路由守卫只改善交互，Java API 的 Session、对象归属、角色、字段和状态校验才是安全边界。

### 3.4 P012 小程序增量架构

根据 `ADR-016`，仓库新增 `apps/miniapp`，使用 uni-app + Vue 3 + TypeScript 生成微信小程序，承载业主与维修两个身份分区。小程序是现有 Web 之外的增量客户端，不替代 `apps/web`，不直接访问数据库、对象存储管理端或 Agent Runtime。

小程序通过专用 transport 适配 `wx.request`、Cookie jar、CSRF Header、文件上传和 Problem Details；页面只使用 OpenAPI 生成类型及既有公开 API，不修改生成文件。首期采用现有业主/内部账号登录，仅用于本地开发者工具演示。认证 PoC 必须证明 Session、CSRF、退出和 Principal 互斥均有效；失败时停止迁移并重新评审，不允许关闭 CSRF 或临时引入长期 JWT。

## 4. 已确认技术栈

JDK 17 与 Python 3.13.12 已由 `ADR-004` 确认，前端技术栈已由 `ADR-007` 确认，Java 后端与数据访问技术栈已由 `ADR-011` 确认，数据库与租户隔离已由 `ADR-009` 确认。精确 patch、锁文件和兼容测试在代码初始化时冻结（P002 已落地，见 §17），不改变本节已经确认的架构组件。

| 层次 | 已确认方案 | 选择理由 |
|---|---|---|
| 前端 | Vue 3 + TypeScript + Vite（已确认） | 严格类型与 OpenAPI 生成 Client 支撑多端、权限 DTO、复杂状态及 AI Coding |
| 前端状态与路由 | Vue Router + Pinia（已确认） | 只管理页面路由、登录态和跨页 UI 状态；服务端数据不重复塞入全局 Store |
| UI | Element Plus + 项目内响应式样式（已确认） | 提高管理端交付速度；业主端和维修入口使用同一设计 Token，避免再引入第二套大型 UI 库 |
| Node.js 与包管理 | npm workspaces 已启用；Node.js CI 固定 22（本地 24.14.0），2026-08 已锁定 | 依赖版本依据官方兼容要求、锁文件和 CI 结果固定，不凭推荐稿提前钉死 |
| 后端 | JDK 17 + Spring Boot 4.1.x（已确认） | JDK 17 为已确认 LTS 基线；Spring Boot 4.1 官方最低要求为 Java 17 |
| 后端构建 | Maven Wrapper（已确认） | Windows 与 CI 使用相同 Maven 版本；不依赖开发机全局 Maven |
| 模块治理 | Spring Modulith 2.1.x（已确认） | 校验模块依赖无环、限制内部实现泄露，并支持模块级集成测试和可靠事件记录 |
| Agent Runtime | Python 3.13.12 + LangGraph 1.2.10 + langgraph-checkpoint-postgres 3.1.2 + psycopg 3.3.4 + FastAPI + Pydantic + HTTPX（已确认） | Python 版本已确认；LangGraph 已由 ADR-003 确认，Checkpoint 依赖由决策 2 批准（P006-M4-4a 实现）；FastAPI/Pydantic 作为其 HTTP 与 Schema 依赖；提供显式多 Agent 状态图、Subgraph、PostgresSaver Checkpoint 和人工中断恢复 |
| Agent HTTP | HTTPX + 版本化内部 REST/JSON（已确认） | 调用 DeepSeek 与 Java Agent Tool API；统一超时、相关 ID 和幂等键 |
| 数据访问 | MyBatis-Plus 3.5.x；复杂与安全关键查询使用显式 Mapper SQL/XML（已确认） | 常规 CRUD 减少样板；账务统计、任务领取、RLS 设置等关键路径保留显式 SQL 控制 |
| 数据库 | PostgreSQL 18.x（已确认） | 支持事务、约束、JSONB、`SKIP LOCKED` 和 RLS；单实例内分离业务库与 Agent Checkpoint 库 |
| Migration | Flyway（已确认） | 所有结构、索引、约束、数据库角色、RLS Policy 和种子配置通过版本化 Migration 落地 |
| API | REST + JSON + OpenAPI 3.1 | 与页面、Worker 和 Agent 工具建立明确契约；从契约生成前端类型和 Client |
| 测试 | JUnit 5、Testcontainers、Spring Modulith Test、Vitest、Playwright | 覆盖领域、真实 PostgreSQL 集成、模块边界、前端单测和端到端黄金场景 |
| 部署 | 单台 Linux VM + Docker Compose + Nginx | 满足比赛容量和两人运维能力；保留拆分 API/Worker/数据库的演进路径 |

版本规则：锁定大版本和基线小版本，初始化代码时记录精确版本及锁文件（P002-M1 已落地：PostgreSQL 18.4、Spring Boot 4.1.0、MyBatis-Plus 3.5.17、Python 3.13.12、Node 22 等，见证据与 §17）；补丁版本通过 CI 后可升级，不在本设计里长期钉死具体 patch。

### 4.1 TypeScript 工程约束

- 启用严格类型检查，使用 `vue-tsc` 独立执行类型门禁。
- OpenAPI 生成 TypeScript 类型和 API Client；页面不手工复制请求与响应 DTO。
- 禁止无说明扩散 `any`、非空断言或双重类型断言；第三方无类型数据在适配层完成运行时校验和类型收窄。
- Pinia 只存登录态和必要的跨页 UI 状态，服务端列表、详情和任务结果由页面查询生命周期管理。
- `/admin`、`/repair`、`/owner` 使用独立懒加载路由和布局，CI 分别执行冒烟与权限负向测试。

### 4.2 Java 工程约束

- Spring Boot 4.1.x 与 Spring Modulith 2.1.x 的精确补丁版本通过官方兼容矩阵和最小启动测试锁定。
- Maven Wrapper 是唯一受支持的 Java 构建入口，开发机、CI 和容器统一使用 JDK 17。
- 常规单表 CRUD 使用 MyBatis-Plus `BaseMapper` 与 Lambda Wrapper；任务领取、租户上下文、RLS、复杂统计和性能关键路径使用参数化显式 Mapper SQL/XML。
- 不使用 MyBatis-Plus 租户插件替代 PostgreSQL `FORCE RLS`；动态字段、排序和 SQL 片段必须经过服务端白名单，禁止直接接收前端 SQL 表达式。
- Spring Modulith 结构验证必须进入 CI，阻止模块环依赖、跨模块引用内部实现和共享模块业务化。
- Flyway 是共享环境唯一 Schema 变更入口；应用启动不得自动建表或静默修改结构。

## 5. 代码库与模块边界

### 5.1 推荐目录

```text
apps/
  web/                    # 单一 Vue 工程
  miniapp/                # P012 uni-app 微信小程序（业主/维修，本地演示）
    src/
      admin/              # /admin：物业管理端页面、路由与布局
      repair/             # /repair：维修移动端页面、路由与布局
      owner/              # /owner：业主移动端页面、路由与布局
      shared/             # 设计 Token、基础组件和请求基础设施
  server/                 # Spring Boot API 与 Worker 共用代码
    src/main/java/.../
      identity/           # 身份、账号、角色、会话授权
      property/           # Tenant、Community、楼栋、房屋、业主关系
      importjob/          # Excel 上传、校验和整批确认
      knowledge/          # 知识库版本与发布
      customerservice/    # 对话、消息、意图和接管
      workorder/          # 报修、指派、维修和验收
      billing/            # 收费标准、账单、缴费、分配和更正
      collection/         # 欠费任务、承诺和服务争议
      approval/           # L2 审批与动作快照
      agentbridge/        # Agent Run 注册、Outbox、Tool API、恢复回调和工具门禁
      operations/         # WorkItem、看板、审计查询和通知
      workflow/           # 需要跨聚合原子完成的应用级流程
      shared/             # 只放技术基础类型，不放业务“大杂烩”
  agent-runtime/          # Python、LangGraph、FastAPI 与三个 Agent Subgraph
    src/
      orchestrator/       # 顶层 Graph 与路由
      agents/             # 客服、维修和财务追缴 Subgraph
      model_gateway/      # DeepSeek 统一适配
      tool_client/        # Java Agent Tool API Client
      checkpoints/        # Checkpoint 配置与持久化适配
packages/
  api-client/             # OpenAPI 生成的 TypeScript Client
infra/
  compose/                # 本地和比赛部署编排
  nginx/                  # 反向代理配置
docs/
```

目录在技术栈确认和 System Design 激活后创建，本轮不初始化产品代码。

### 5.2 依赖规则

1. 每个业务模块只暴露应用服务接口、命令/查询 DTO 和已发布领域事件；其他模块不得引用其 `internal` 实现或 Repository。
2. `identity` 和 `property` 是基础模块；业务纵向模块只依赖它们公开的只读能力或标识类型。
3. `operations` 模块拥有 C05 `AuditExceptionCase`、处置命令和查询；通过自身的审计事实与授权查询读取源 AuditEvent，不新增从 `identity`/`property` 返回 `operations` 的依赖。转派目标资格仅通过公开的内部账号资格端口验证 ACTIVE ROLE-001。
3. `workflow` 负责需要单事务跨模块完成的动作，例如取消账单时同时终止催缴和失效审批。
4. `agentbridge` 只负责 Runtime 连接、Tool API 和风险门禁；Python Agent Runtime 不拥有业务 Repository 或业务数据库权限。
5. 业务模块不得依赖 Python Agent Runtime；需要触发 Agent 时在业务事务内写入 Outbox，投递失败不回滚已成立的业务事实。
6. `operations` 通过已提交事件构建待办、看板和审计视图，不反向控制业务状态机。
7. CI 使用 Spring Modulith 结构验证阻止模块环依赖和未声明依赖。

**P016-B04 07.b 只读组合查询例外（ADR-021）：** 为客服会话列表的 PAUSED/keyword 过滤与全量统计，`customerservice` 可在专用参数化 Mapper 中以只读 SQL 组合读取 `conversation`、`message`、`agent_control`、Owner 联系人/账号及 Property Unit 的必要事实；事实表仍归原模块所有。查询只可用 `EXISTS` 等集合谓词完成过滤/聚合，不得跨模块引用内部 Repository、领域对象或 DTO，不得返回无界跨模块实体/ID 列表，不得跨模块写入。所有 SQL 显式绑定可信 Tenant/Community 并受现有 FORCE RLS 保护；相关列表与统计使用同一 DataSource、只读 `REPEATABLE_READ` 事务和数据库快照。该例外仅适用于 P016-B04 07.b，经 ADR-021 明确批准；不授权新增 Migration、索引、视图/函数、数据库权限或其他 Candidate 的类似查询。若 EXPLAIN/事务/RLS 证据需要改变这些边界，须先重新 Review 并取得负责人决策。

**P016-B05 14.d 任务筛选只读组合查询例外（ADR-023）：** 负责人于 2026-10-13 独立批准 `collection` 专用 Repository 只读组合 `collection_task`、`bill.no`、`property_unit.name`，用于任务状态/房屋/创建日期及账单号或房屋编号关键词的完整匹配集 count/page。SQL 参数化，共用谓词并稳定排序；显式绑定可信 Tenant/Community，保留 FORCE RLS，使用同一 DataSource 的只读 `REPEATABLE_READ` 快照。不得读取其他跨模块字段、引用内部 Java Repository/领域类型、跨模块写入或无界搬运 ID；不授权 15.b 等其他 Candidate、Migration、索引、视图/函数、数据库权限或生产依赖。详见 ADR-023。

**ADR-023 2026-11-14 扩展（28 催缴数据导出）：** 经负责人规则包确认与 ADR-023「须重新决策」条款重新登记，`exportRows` 在同一只读例外形态下扩展读取 `bill.fee_type/unpaid_amount/due_date` 与 `owner_account.phone`、`owner_contact.name`（LEFT JOIN，行映射内脱敏），单条 `LIMIT 10001` 有界查询，审计先于文件返回。边界与验证要求见 ADR-023 扩展节；扩展生效以负责人 28 验收确认为准。

**P016-B04 11.b 单模块列表查询（2026-10-08 B03）：** `knowledge` 内完成 keyword/category/status 过滤和分页，不读取 Message 或 AgentControl，不沿用 ADR-021 跨模块例外。Repository 的 count/page 共用参数化谓词，显式绑定可信 Tenant/Community 并保留 FORCE RLS；单请求在同一 DataSource 的只读 REPEATABLE_READ 事务中取 count/items，updated_at DESC/id ASC 排序，无列表 asOf，不承诺跨请求冻结。管理搜索不调用带自然语言回退的 Agent 检索。搜索词仅请求/组件内存使用；成功、参数绑定/校验失败、数据库与其他错误均不回显或记录参数。实施时知识列表错误分支需固定安全 detail，错误日志只含无 query 路径、状态、异常类别及关联 ID，不打印异常 message/堆栈/SQL 绑定值；仅限定该 operation，不扩大其他接口错误语义。Nginx 沿用 D15 property_safe 并以正常/错误路径合成探针验证访问日志及 Referer。搜索优先范围不新增索引、扩展、Migration、实体或依赖；性能不足另行方案 Review。

## 6. 请求、身份与授权

### 6.1 认证方案

- 内部账号与业主账号使用不同登录端点和 Principal 类型，业主身份不能进入管理端授权链。维修人员仍是拥有 `ROLE-004` 的内部账号，通过 `/repair/*` 独立访问分区进入，不新增第三套账号体系。
- 采用服务端 Session；浏览器只持有 `Secure`、`HttpOnly`、`SameSite=Lax` Cookie。
- Session 存入 PostgreSQL `property_app`，支持账号停用后撤销全部会话；Cookie 中不保存 Tenant、角色或业务权限。只有出现多实例高并发 Session 读写瓶颈时才评估 Redis。
- 同库、同会话序列化格式的 Java 节点共享有效登录，新增节点与重启时保留共享会话表。Spring Session JDBC 拒绝已到期的会话，并定期清理。跨版本发布前验证新旧节点能相互读取会话。旧构建如启动并执行原全表清理器，会使同库全部登录失效。
- 业主账号登录手机号变更时，旧手机号 principal 下的全部 Session 必须与账号更新及成功 AuditEvent 同事务撤销；实现应使用参与调用方事务的持久化删除，不能使用独立提交的 Session Repository 删除接口。任一写入失败均回滚整项变更。
- 密码使用 Spring Security 支持的自适应哈希，推荐 Argon2id；禁止明文、可逆加密和日志记录密码。
- 所有状态修改接口启用 CSRF 防护；登录端点同时采用反向代理限流、账号/IP 失败计数和安全审计。
- API 与 Web 通过同一站点入口部署，减少跨域、Cookie 和 CSRF 配置复杂度。
- P012 小程序不具备浏览器 Cookie 自动管理能力，由受测 transport 显式维护服务端返回的 Session/XSRF Cookie 并为状态修改请求设置 `X-XSRF-TOKEN`；本地存储不得包含密码、Tenant、角色或业务权限。

### 6.2 可信上下文

认证成功后，服务端从账号记录建立：

```text
actor_type + account_id + tenant_id + community_id + active_roles + data_scope
```

客户端传入的 Tenant、Community、角色只可作为普通筛选值，不得覆盖可信上下文。对象查询先绑定 Tenant/Community，再校验角色、对象归属、字段范围、对象状态、暂停/接管控制和风险等级。

### 6.3 字段级授权

- Controller 不直接返回持久化实体，按使用场景映射响应 DTO。
- 客服账单摘要、主要缴费责任人账单详情、维修人员工单详情使用不同响应 Schema。
- 无权字段不返回 `null` 占位，避免客户端从字段存在推断敏感信息。
- 对不存在和无权访问的跨 Tenant 对象采用不泄露存在性的统一响应，并写安全审计。

## 7. 多租户与数据隔离

### 7.1 物理模型

根据 `ADR-009`，V1 使用一个 PostgreSQL 18.x 实例。Java 业务事实位于 `property_app`，采用共享数据库、共享 Schema，每行适用业务数据显式携带 `tenant_id` 与 `community_id`；LangGraph Checkpoint 位于独立 `agent_runtime` 数据库。两个逻辑数据库使用独立连接池和运行权限。后续若客户要求独立数据库，可保留同一领域模型迁移，不改变 V1 产品入口。

### 7.2 四层防线

1. **可信身份层**：Tenant/Community 只从认证身份或受控 Worker 任务建立。
2. **应用层**：所有 Repository 和应用服务显式使用 Tenant/Community 作用域；对象 ID 不构成授权。
3. **数据库层**：适用表启用并强制 RLS；`application_role` 不是表 Owner、没有 `BYPASSRLS`，`migration_role` 使用独立权限；`agent_role` 只能访问 `agent_runtime`。
4. **测试层**：人工、后台任务、Agent 工具、批量导入和 ID 猜测分别执行跨 Tenant 负向测试。

每个事务开始时通过参数化 SQL 使用 `set_config(..., true)` 设置局部 `app.tenant_id` 和 `app.community_id`。连接归还连接池时局部设置随事务结束失效，禁止使用跨事务 Session 变量。

### 7.3 约束与索引

- 所有适用的唯一约束包含 Tenant 或 Community 维度，例如房屋编号、手机号登录标识和有效账单业务键。
- 外键优先携带租户维度，防止跨 Tenant 引用；Migration 必须为高风险表补充约束测试。
- C05 `audit_exception_case` 对 `audit_event`、`community` 与内部账号使用 Tenant/Community 复合外键；源事件 ID 在 Tenant/Community 内唯一。表启用并强制 RLS，Policy 的 USING 和 WITH CHECK 均校验 tenant_id 与 community_id。
- V1 单 Community 规则由数据库部分唯一索引或等价约束与应用校验共同保证。
- 审计、任务、幂等和 Agent Run 同样携带 Tenant/Community，不设“系统任务默认全租户”后门。

### 7.4 数据库与角色边界

| 数据库/角色 | 允许范围 | 禁止范围 |
|---|---|---|
| `property_app` | Java 业务事实、Spring Session、Outbox、任务、幂等与审计 | LangGraph Graph State 不作为业务表写入 |
| `agent_runtime` | LangGraph Checkpoint 与恢复所需索引 | 不保存账单、缴费、房屋等业务权威事实 |
| `migration_role` | Flyway、表、索引、约束、角色和 RLS 变更 | 不作为 API、Worker 或 Agent 运行身份 |
| `application_role` | `property_app` 必要 DML | 不是 Owner，无 `BYPASSRLS`，不能访问 Agent Checkpoint |
| `agent_role` | `agent_runtime` Checkpoint 必要 DML | 不能连接或读取 `property_app` |

两个逻辑数据库统一进入备份和恢复演练。`property_app` 是唯一业务事实来源；Checkpoint 丢失或落后时只能把相关 Run 降级为人工任务，不得从 Checkpoint 倒灌业务状态。

## 8. 数据持久化与事务

### 8.1 类型基线

- 主键使用 UUID；外部 API 不暴露数据库自增序号。
- 时间使用 UTC `timestamptz`，API 使用 ISO 8601；V1 页面和报表自然日按 `Asia/Shanghai` 显示/分桶。V1 不支持 Community 单独配置时区；如未来增加时区配置，必须保证页面日期显示和报表分桶共用同一有效时区。
- 金额使用固定精度十进制，禁止 `float`/`double`；币种 V1 固定为 CNY，但字段和计算服务保留明确币种语义。
- 所有可并发修改的聚合包含 `version`，通过乐观锁和 API 条件更新拒绝陈旧写入。
- 模型输出、审批快照等可使用 JSONB 保存版本化结构；核心查询、金额、状态和权限字段必须是强类型列。

### 8.2 事务边界

- 一个命令对应一个应用事务；事务内重新读取并校验权限、状态、版本和不变量。
- C05 Case 的每个有效变更与唯一成功 AuditEvent 在同一事务提交；审计失败回滚 Case。已认证越权和对象隐藏拒绝经安全拒绝路径 `appendIsolated` 独立提交，失败时返回服务端错误。普通字段校验和 VERSION/STATE 冲突不产生拒绝 AuditEvent。
- Payment 与全部 PaymentAllocation 原子提交；失败不更新任何账单余额。
- 账单取消、有效催缴终止和待审批失效由 `workflow` 在同一事务完成。
- Excel 确认按 ImportBatch 整批事务写入；解析和校验不占用长事务。
- 模型调用和对象存储网络请求不放在数据库事务中；先持久化意图，Worker 调用外部服务，再用新事务提交受门禁保护的结果。

#### P016-B01-C03 批量工单分派事务

- 批量分派使用 `work_order_assignment_batch`（Tenant/Community、batchId、批次幂等键、规范请求摘要、发起人、状态和创建/完成/过期时间）及 `work_order_assignment_batch_item`（批次/顺序、工单/版本、逐项键、状态、安全错误结果和时间）两张新表；两表均启用 `FORCE ROW LEVEL SECURITY` 并同时校验 Tenant、Community。批次头对 `(tenant_id, idempotency_key)` 唯一；逐项幂等键沿用既有 Tenant 范围幂等记录唯一性。批次头、项和结果不得保存 reason 正文，也不得重复保存完整 WorkOrder DTO。
- 注册批次与项目采用短事务。协调器锁定批次头行并串行逐项处理；每项通过独立 Spring Proxy `REQUIRES_NEW` 事务提交工单派单、单项幂等结果、WorkOrderEvent、项目终态和 AuditEvent。失败项的安全错误、FAILED 终态与失败尝试 AuditEvent 在独立结果事务中原子提交；审计或终态写入失败时不得置终态，暂停协调并保留 RUNNING/PENDING 供原键恢复。
- 批次处于 RUNNING 时，批次头及所有项均不得清理且 `expires_at` 为空；转为 COMPLETED 时，在同一事务将头记录和所有项的 `expires_at` 设为 `completed_at + 24 hours`。仅 COMPLETED 且到期的记录可清理。客户端在完成后的 24 小时内用相同批次键、相同载荷读取/恢复；终态失败项的显式新尝试使用新批次键和逐项键。负责人已于 2026-09-29 批准该起算语义。

#### P016-B01-C03 异步 Worker 实施设计（Active；已实现并完成 Phase 5.5 验收）

- 性能复测的 20 项同步请求 P95 为 3232ms，超出 §15.1 的 1 秒目标。负责人批准复用现有异步 Worker：在线 POST 只可靠登记并返回 202，实际批量执行由 WorkflowTask Handler 完成。
- 复用现有 PostgreSQL `workflow_task`/`WorkerDispatcher`，不新增 Redis、消息代理或外部依赖。新请求在同一数据库事务内创建批次头、全部批次项与一条 WorkflowTask；事务提交后 Worker 才能领取，避免“批次已登记但任务未入队”或“任务可见但批次未提交”。payload 含 schema version、batchId、逐项命令（包括 `reason`）；Tenant/Community 仅从 WorkflowTask 可信列恢复，任务记录的可信域与批次表 FORCE RLS 上下文必须一致。`reason` 是受限的暂存数据：不得复制到 batch/item、管理端任务详情响应、FailedTask 摘要、lastError、AuditEvent context、应用日志或错误文本；批次进入 COMPLETED 的同一事务中清除同一 `correlationId=batchId` 下所有原始和 Retry WorkflowTask payload 的逐项 reason。完成批次重放依赖 request hash 与持久化结果，不依赖已清除的 payload。由于 RUNNING 批次没有过期清理或完成 SLA，最终 FAILED 后未人工 Retry 的 payload 可无固定期限保留；该隐私/存储后果已由负责人接受。成功派单仍由既有单笔规则将 reason 写入 WorkOrderAssignment 与 WorkOrderEvent。清理通过 `workorder.api.BatchAssignmentTaskPort`（workflow 实现）完成，workorder 既不直连 workflow Repository、也不引用 workflow.api：workorder 只声明入队与 payload 清理的业务端口，批量派单 TaskHandler 归 workflow 模块并通过 `workorder.api.BatchAssignmentExecutionPort` 回到 workorder 执行，模块依赖保持 workflow → workorder.api 单向（§5.2 无环）；每个关联 payload 替换为仅含 schemaVersion、batchId、`reasonScrubbed=true` 的 tombstone。Handler 先识别 tombstone 并读取批次状态；若已 COMPLETED 则幂等返回，避免完成事务已提交、Worker 状态更新尚未提交时重投造成重复派单。批次完成状态、统一 expires_at 和全部 payload 清理在同一事务提交，事务回滚时一并回滚。
- **实现状态：** Active OpenAPI v1.1.17 与生成 Client 定义 202 原子受理、完成重放 200、处理中/异载荷 409、进度查询及 FailedTask 人工 Retry 计数字段。当前 Controller 只做结构校验和原子登记，不在 HTTP 请求内执行工单副作用。
- TaskHandler（位于 workflow 模块）用 WorkflowTask 可信 Tenant/Community 建立 RLS 作用域；批次头行锁串行协调，逐项独立 `REQUIRES_NEW` 重验状态/风险/版本，WorkOrderEvent、AuditEvent 与逐项结果原子提交。已提交项通过持久状态跳过；`WorkOrderIntegrationTest` 全类 40/40 通过，覆盖跨 Tenant/Community RLS（数据库级读写与接口级 404）、租约过期重领、部分提交后中断恢复、24 小时清理边界、长期 FailedTask 保留与 L2/L3 风险竞态；真实进程登录态端到端已在一次性隔离库验证。
- **恢复规则：** Worker 自动尝试失败后批次保持 RUNNING、未完成项保持 PENDING，FailedTask 按 `correlationId=batchId` 关联；复用既有 Retry 续跑并保留原 payload。负责人批准仅 `batch_work_order_assignment` 可以在自动 attempts 达到 maxAttempts 后继续人工 Retry，最多 3 次/同一 FailedTask 链；其他任务类型仍严格遵守原上限。
- **租约与性能：** 保持现有 30 秒 Worker 租约，不改全局租约配置；批次头 `FOR UPDATE NOWAIT` 是同批并发屏障。租约过期重领、进程中断恢复与重复投递不产生重复副作用已由 Phase 5.5 集成用例验证。POST 受理 P95≤1 秒，GET 保持 §15.1 通用目标；端到端批次完成时限不设 SLA，不按时间自动失败。
- **保留与清理：** RUNNING 批次和项不清理；COMPLETED 后保留 24 小时。V26 允许 RUNNING 时 `expires_at=NULL`，完成事务设置统一到期时间；空库升级与约束测试通过，物理清理边界（未到期保留、到期由下一次登记删除批次头与项、RUNNING 与长期 FailedTask 不清理）已由 Phase 5.5 集成用例验证。长期 FAILED/待恢复任务持续保留并观察，不得按年龄清理。
- **人工 Retry 数据与事务边界（ADR-019）：** V27 为 `failed_task` 增加 `manual_retry_count` 与 `manual_retry_limit`，其他任务默认均为 0；批量派单最终失败登记 limit=3。既有 Retry 的任务创建、FailedTask `RETRY_SUBMITTED` 更新、manual count 原子递增和幂等完成同属当前事务；并发使用 If-Match/version 条件更新，最多一个请求获准。独立计数不突破 `attempts <= max_attempts` 数据库约束；失败回退时批量派单保持 attempts 不超 maxAttempts，并以 manualRetryCount/Limit 决定 retryable。成功仍写既有恢复状态和审计。第 3 次失败后 retryable=false，批次继续 RUNNING，未完成项继续 PENDING。
- **来源策略隔离：** `TaskHandler` 默认为 0 次人工额外 Retry，仅批量派单 Handler 声明 3；Worker 最终失败登记时传递此可信策略值。`FailedTaskRetryService` 仅当 taskType=`batch_work_order_assignment`、sourceType=`WORKFLOW_TASK`、人工次数未耗尽时绕过 `attempts >= maxAttempts` 检查；AgentRun 和其他 WorkflowTask 不得绕过。UI 展示 `manualRetryCount/manualRetryLimit`，达到上限禁用按钮；服务端仍为授权、并发与状态的最终边界。

### 8.3 不可变记录

Message 原文、Payment、PaymentAdjustment、已确认 Bill 计算快照、WorkOrderEvent、ApprovalRequest 快照和 AuditEvent 不提供普通更新/删除。修正通过追加关联记录完成；通用“软删除”不得代替领域停用、取消或失效状态。

### 8.4 Migration

- Flyway Migration 只前进，不在已共享环境修改历史脚本。
- 表、索引、约束、RLS Policy、数据库角色和必要参考数据均进入 Migration。
- 生产变更先备份，在与生产同版本 PostgreSQL 上验证升级和回滚方案。
- 破坏性 Schema 变更采用 expand/contract（先扩展兼容、迁移数据、再收缩）流程。
- P016-B02-C05 保留 Migration V29，新增 `audit_exception_case` 当前态表、唯一源事件约束、复合 Tenant/Community 外键、状态/版本/原因检查、队列查询索引与 FORCE RLS Policy；不回填推断 Case、不改历史 Migration、不建 CaseHistory 表。为支持复合外键，V29 为既有 `audit_event` 与 `internal_account` 分别增加 `(tenant_id, community_id, id)` 唯一候选键；其 `id` 已全局唯一，实施前仍须校验现存数据并在同一 forward-only Migration（只前进迁移）落地。

#### P016-B04 客服转工单事务边界（23.c D1～D4，设计已批准，未实施）

- customerservice编排经workorder.api.ManualWorkOrderCreationPort及同目录类型安全命令调用人工建单共同核心；不引用内部Repository/DTO/Controller，不调用Agent私有建单。workorder持有来源表与来源只读投影，无反向模块依赖；真实Modulith验证归实施门禁。
- 分支/错误优先级唯一引用[23.c 唯一分支决策表](../tasks/completed/P016-B04-23c-conversation-to-work-order.md#43-唯一分支决策表d2)，规范化按PRD BR-038；完整请求hash包含operation/conversation/source及四字段，来源hash仅固定四字段。category缺省内部null、显式null400，Backend不trim。人工初始工单及后续分类/风险沿B01，不改L1/L2/L3。
- 外层READ_COMMITTED单property_app事务，人工端口Spring代理MANDATORY；锁序幂等行→Conversation FOR UPDATE→ACTIVE Owner FOR SHARE→Unit/有效Binding→工单/来源写入。B2重放不走新建资格；B4～B8按唯一表检查。会话锁在创建前串行同源，数据库唯一兜底，不能先建单再捕获唯一异常继续写。
- 工单、STAFF CREATED时间线、来源、AuditEventService.append、成功幂等envelope及同步事件同事务；WorkOrderCreatedEvent只首次发布，同步TimeoutScan登记和BEFORE_COMMIT Agent Run登记均加入外层，任一失败全回滚。不采用REQUIRES_NEW/异步建单或事务内外部I/O；重放/同源返回不重复审计或Run/Task。独立清理短事务可REQUIRES_NEW，不属于业务成功原子链。
- conversation_work_order_source字段：可信tenant_id/community_id、work_order_id/conversation_id/source_message_id、source_sender_type、fingerprint_version=1、initial_request_hash（64位小写hex）、created_by/created_at，均非空。PK(tenant,community,workOrder)，UNIQUE(tenant,community,sourceMessage)，索引(tenant,community,conversation,createdAt,workOrder)。永久首次指纹，不保存phone/正文/rawKey。
- 复用V18 work_order/internal_account双域候选键，新增conversation(tenant,community,id)及message(tenant,community,conversation,id,sender_type)候选键；来源复合FK引用工单/会话/消息/创建员工，sender CHECK仅OWNER/STAFF，FK ON DELETE RESTRICT。独立不可变触发器拒绝普通UPDATE/DELETE；ENABLE/FORCE RLS且USING/WITH CHECK显式双域，缺上下文拒绝，无BYPASSRLS。可变Owner ACTIVE/当前绑定资格必须经现有公开持锁端口验证，FK不替代它。
- forward-only新增Migration，不改V10/V18/V30，不推断回填历史工单/Agent来源。编号按00-index登记并在实施前重新核对，不直接沿用旧Spec暂定V31。旧工单source=null；管理详情与客服关联列表由同一持久关系投影，保持原权限/双域，不扩Owner/Repair字段。
- 物理key='createWorkOrderFromConversation:v1:'+SHA256(固定JSON数组[v1,可信tenant,community,STAFF,actor,operation,rawKey])，35+64=99≤VARCHAR(128)；rawKey1～64且不trim，conversationId属于载荷而非scope。V7共享表仍仅Tenant RLS，可信映射/envelope校验承担community/actor隔离，不声称Schema已双域RLS。
- 原子claim/reclaim ON CONFLICT，冲突行FOR UPDATE、锁后DB statement_timestamp重判过期、有限重查；complete按hash/RUNNING/未过期条件更新恰好1行，否则整体回滚。envelope校验schema/operation/可信双域actor及conversation/source/workOrder ID，不从任意JSON抓UUID。24小时从claim起、不因重放续期；永久来源指纹独立保留。
- 23.c清理精确99字符namespace+合格envelope/可信双域，仅COMPLETED过期行；FOR UPDATE SKIP LOCKED/条件删除防重领误删，不删23.b91字符/其他writer/RUNNING或来源。复用现有调度入口但独立SQL和统计，启动立即运行、每60秒、每批1000；正常/故障恢复代表性积压≤5000目标到期后或恢复后5分钟内清理，失败/超期/损坏快照安全告警不泄漏。配置缺失安全失败；5分钟仅在线DB记录目标，不代表WAL/备份同步擦除。真实RLS/并发/原子回滚及清理SLA均未验证。

## 9. 幂等、并发与一致性

### 9.1 API 幂等

账单确认、缴费登记与分配、导入确认、派单、提醒发送和审批执行等命令要求 `Idempotency-Key`。服务端按 Tenant、账号/Agent、操作类型和 Key 保存请求摘要与结果：

- 同 Key、同请求返回首次结果；
- 同 Key、不同请求返回冲突；
- 处理中重试返回可查询的执行状态；
- 幂等记录的保留期统一为 24 小时（`idempotency_record.expires_at`，与审批过期对齐，B04-D20），并在 API Contract 与 Quality Spec 中固化；agentbridge/importjob/operations/customerservice 各接口引用同一策略，不各自定义。
- 幂等语义域为可信 Tenant、可信账号/Agent、操作类型（`operationId`）和客户端 `Idempotency-Key` 的组合。现有 `idempotency_record` 主键为 `(tenant_id,key)`，新操作必须在实现设计中证明物理键映射不会让不同 actor/operation 的请求碰撞；建议以 `operationId` 和可信 actor 范围命名空间化存储键，并对客户端 Key 做安全摘要，`request_hash` 仅比较同一语义域内的规范化请求。物理映射或唯一约束不满足时须先完成存储设计 Review；本条不预先决定 Migration。
- 23.b 物理键映射（B04-D36 已确认设计方向）：`createStaffConversation:v1:` 前缀实算 27 字符，加 SHA-256 hex64 后固定 **91 字符**。canonicalJson(["v1",tenantId,communityId,"STAFF",actorId,"createStaffConversation",rawKey]) 不变。完整 writer 核查为 7 模块/11 组 Key 派生/12 条写路径（含 completion-only）；旧原始 Key 直存 1～64 入口用长度隔离，其余按固定命名空间隔离。Agent 外层 agent-tool: 长度 12+t+k、回复内层 agent-reply: 长度 12+k 无统一 rawKey≤64 运行时校验，不能按原始头长度推断派生长度。pause=84、takeover=85、retry=82、billing 四 operation=78/80/78/75；完整清单与固定断言在 Child v0.4.0 及 docs/reviews 快照。不改旧 writer 或广域清理，91≤现有 VARCHAR(128)，不用 Migration。**C8 交叉测试运行结果须实施阶段取得（B04-D36），未运行不标通过。**
- 23.b 快照清理方案（B04-D33 原则批准、B04-D35 边界澄清，尚未实施）：customerservice 维护内部 JSONB envelope（schemaVersion/operationId/可信 community 与 actor/conversationId/首次 response），同创建事务完成；启动立即扫、fixedRate 60 秒、每批 1000 行，以数据库时间和严格 91 字符 Key 形态及 envelope 限定当前受信 V1 app.seed Tenant/Community 的 COMPLETED 过期记录，FOR UPDATE SKIP LOCKED 后复核 created_at/request_hash/expires_at 并原子删除，不误删并发 reclaim 的新记录、不删其他 writer/RUNNING。由本模块 RetentionService/Scheduler 负责，事务经 TenantSqlInterceptor 注入 RLS；finally 恢复上下文，不用 BYPASSRLS；**配置缺失时安全失败（跳过并告警），不绕过 RLS**。不依赖后续请求或惰性清理。逻辑重放 [claim,expiresAt) 为 24h；正常运行及代表性积压≤5000 时物理目标 expiresAt 后 5 分钟内，故障恢复立即清理并在 5 分钟内消化该积压；**5 分钟为在线数据库记录清理目标，不代表 PostgreSQL WAL 或备份数据同步彻底擦除**；超期/失败记录无敏感信息的计数/最老年龄/最后成功时间并报警，不能声称已删除。R1～R6 的无请求清理、隔离、边界、并发、5000 积压及恢复证据是实施验收门禁（运行结果实施阶段取得，不得预标通过）。
- 原子 claim 采用 `INSERT … ON CONFLICT (tenant_id,key) DO UPDATE … WHERE expires_at <= <数据库判定时间>`，claim 与业务写入、审计和 COMPLETED 响应快照同事务；claim 失败方在 `READ_COMMITTED` 下重读胜者提交记录：异载荷 409 `IDEMPOTENCY_CONFLICT`，同载荷 COMPLETED 重放原始快照，RUNNING 返回 409 `TASK_IN_PROGRESS` 不抢占。保留期从首次 claim 起 24 小时不因重放续期。
- 历史结果重放的授权顺序（B04-D30）：先比对请求指纹（异载荷总是冲突），再校验当前操作人角色与可信 Tenant/Community，再校验原资源当前可见性，均通过后才返回首次响应快照；不可见时不得返回历史响应中的敏感信息。重放只返回快照，不重建任何业务记录、控制事件或审计；新 Key 或过期 Key 走首次创建路径并重新校验目标资格。

### 9.2 乐观并发

修改业务对象必须携带版本，推荐通过请求字段或 `If-Match` 传输。版本不一致返回 `409 Conflict`，同时给出最新版本和安全错误码，不自动覆盖。

C05 的 claim、reassign、close、reopen 命令全部要求 If-Match；所有命令先比较版本，陈旧版本始终返回 `409 VERSION_CONFLICT`，即使重试目标已达成；版本匹配后才校验状态和目标资格。唯一有效更新递增 Case version。`IN_PROGRESS` 当前处理人以匹配版本重复认领、可转派的未关闭 Case 在目标仍符合 ACTIVE ROLE-001 资格时指向当前处理人为明确 no-op，不递增 version、不写成功事件；重开后已分派 OPEN 不可认领，CLOSED 不可转派；其他非法状态边返回 `409 STATE_CONFLICT`。

缴费承诺到期扫描与账单缴清事件按承诺行 `FOR UPDATE` 串行化。缴费事务沿用 `Bill → PaymentPromise` 锁序；daily scan 不反向锁 Bill，只锁定 PaymentPromise 后创建到期 WorkItem 并检查乐观更新结果。缴费赢得竞态时扫描不得创建 WorkItem；扫描先完成时，缴费在同一事务把承诺置为 `FULFILLED`、关联活跃 WorkItem 置为 `DONE` 并写审计。

### 9.3 业务唯一键

- 有效正式账单：Tenant + Community + 房屋 + 费用类型 + 计费期间。
- 有效催缴任务/提醒：Tenant + Bill + 阶段/计划节点 + 有效状态。
- 审批执行：ApprovalRequest ID + 已批准版本 + 执行动作类型。
- 工单指派：WorkOrder + 当前版本；历史指派只追加。

数据库唯一约束是最后防线，应用层先返回可理解的业务错误。

### 9.4 批量派单幂等与恢复

- `POST /work-orders/batch-assignments` 的 `Idempotency-Key` 作为批次键；每项 `itemIdempotencyKey` 进入既有 Tenant 范围幂等记录。批次头 `SELECT ... FOR UPDATE NOWAIT` 排斥同键并行协调。相同规范化请求恢复或重放；请求摘要不同返回 409 `IDEMPOTENCY_CONFLICT`，正在协调返回 409 `TASK_IN_PROGRESS` 与 batchId。
- 进程退出释放行锁；已经提交的终态项保留。客户端用原批次键和原请求体重发，取得锁后跳过 SUCCEEDED/FAILED 项并继续 PENDING 项。失败终态不会由同一请求重新执行业务副作用；显式再次尝试必须创建新批次和新项键。
- RUNNING 批次/项持续保留；COMPLETED 后保留 24 小时再清理。客户端使用 `GET /work-order-assignment-batches/{batchId}` 查询，ROLE-001 在同一 Tenant/Community 内不限原发起者可读。不存在和跨 Tenant/Community 对象统一返回相同逐项 NOT_FOUND，不泄漏对象存在性。

## 10. 异步任务与领域事件

### 10.1 已确认方案

根据 `ADR-010`，V1 不引入独立消息中间件。业务数据库保存领域事件、定时任务、Agent Outbox 和执行租约，API 负责在业务事务内原子写入业务事实与任务意图，事务内不发起网络调用。Java Worker 使用 `FOR UPDATE SKIP LOCKED` 竞争领取；Agent Dispatcher 通过幂等内部 HTTPS/REST 把 Agent Run 投递给 LangGraph Runtime。Runtime 不可用时 Outbox 保留并退避重试。

任务至少记录：Tenant/Community、类型、载荷版本、业务唯一键、计划时间、状态、尝试次数、租约截止时间、最后错误、关联对象、相关 ID 和创建来源。

### 10.2 任务语义

- 状态：`PENDING → RUNNING → SUCCEEDED | RETRY_WAIT | FAILED | CANCELLED`。
- Worker 崩溃后，租约过期的 `RUNNING` 任务可重新领取；业务副作用仍由幂等键和业务约束保护。
- 指数退避只用于瞬时错误；权限、状态冲突、无效模型输出等业务错误直接安全失败或转人工。
- 达到最大尝试次数后进入失败任务页面，不静默丢弃。
- 每日欠费扫描、1/7/15/30 天节点、30 分钟接单超时、24 小时验收超时和审批 24 小时过期均由同一任务机制承载。
- 投递语义是 at-least-once；每条任务携带稳定 `event_id`、`agent_run_id`、载荷版本、业务唯一键、`correlation_id` 和幂等键，不宣称 Exactly-once。
- Agent Runtime 对重复 `agent_run_id` 返回同一 Run；Java Tool API 对同幂等键同载荷返回首次结果，对同键不同载荷返回冲突。
- **V13 失败任务登记**：`failed_task` 表（FORCE RLS，唯一约束 `(tenant_id, task_id)` 幂等）由 `AgentRunDispatcher` 业务错误路径写入，`FailedTaskService`（`operations.api` @NamedInterface）提供 `register` 方法。M4 阶段仅登记，M8 实现接管/重试界面。
- **M8-3a 来源 SPI 冻结**：AGENT_RUN/WORKFLOW_TASK 只能通过各自模块公开端口查询、重试和回写；operations 禁止直查来源表。失败任务 lifecycle（接管、重试、回退、恢复）使用 V24_2__failed_task_lifecycle.sql 扩展 failed_task 表。
  - `operations.api.FailedTaskSourceHandler`（由 `agentbridge` 和 `workflow` 分别实现）：`sourceType()` 返回来源类型；`findSource(...)` 返回统一脱敏摘要；`submitRetry(...)` 提交重试。
  - `operations.api.FailedTaskRetryResultService`（结果回写端口）：`recovered(failedTaskId, retryTaskId, ...)`；`failed(failedTaskId, retryTaskId, errorCode, errorMessage, ...)`。
  - 约束：operations 只依赖自己的 API/SPI，不引用 agentbridge/workflow 的 application/repository/domain/DTO；businessDomain 由来源实现计算；回写必须校验 failedTaskId + retryTaskId + 状态为 RETRY_SUBMITTED；重复或过期回调不得覆盖当前状态。
  - P016-B01-C03 人工重试扩展：`TaskHandler.manualRetryLimit()` 默认 0，批量分派 Handler 返回 3；Worker 最终失败登记时传入此可信策略。operations 仅依据 FailedTask 持久字段计数，不查询 workflow 内部状态。Retry 条件更新须用 `manual_retry_count < manual_retry_limit` 防止并发超额，并与新任务创建、版本更新及幂等结果同事务；批量重试失败回写不递增超出 maxAttempts 的 FailedTask attempts。AgentRun 与其他 WorkflowTask 保持原策略。

### 10.3 事件一致性

模块内事务事件与业务写入同事务登记；事务提交后由 Worker 更新看板、待办或触发 Agent。需要与业务事实原子一致的规则直接在应用事务内完成，不能依赖最终一致事件“以后补上”。

### 10.4 已确认不引入 RabbitMQ/Kafka

- 当前只有 Java 与一个 Agent Runtime 两个服务边界，事件吞吐远低于消息队列的能力下限。
- Outbox 与业务事实同事务写入，解决“业务成功但消息丢失”；Dispatcher 的租约、重试和幂等解决 Agent 服务暂时不可用。
- RabbitMQ 或 Kafka 会额外引入 Broker 部署、权限、重试、死信、监控和消息 Schema 运维，不能替代业务幂等与数据库事务。
- 当出现多个独立消费者、高事件吞吐、跨系统广播、严格流式处理、长期事件回放或 Agent Runtime 需要独立大规模扩容时，再通过 ADR 升级；普通任务优先评估 RabbitMQ，事件流与长期回放再评估 Kafka。

### 10.5 Redis 适用性结论

Redis 能用于 Session、缓存、限流、分布式锁、任务队列和 Agent Memory，但 V1 对应能力已有更简单的权威实现：

| 候选用途 | V1 方案 | 何时再引入 Redis |
|---|---|---|
| Session | Spring Session JDBC 存业务关系数据库 | API 多实例且 Session 查询成为数据库瓶颈 |
| 业务缓存 | 首版不缓存，以数据库索引和分页满足 500 户容量 | 压测证明热点读无法满足 P95 目标 |
| 限流 | Nginx 基础限流 + Java 登录失败策略 | 多 API 实例需要严格共享计数 |
| 分布式锁 | 数据库行锁、唯一约束、乐观版本和任务租约 | 出现无法用业务约束表达的跨资源协调 |
| 任务队列 | 数据库 Outbox + `SKIP LOCKED` | 高吞吐、多消费者或跨系统广播成为实际需求 |
| Agent Checkpoint | LangGraph PostgreSQL Checkpointer 推荐方案 | 明确改用 Redis Checkpointer 并通过恢复测试 |
| Agent 语义缓存/长期记忆 | V1 不做；业务事实从 Java Tool API 查询 | Token 成本或延迟数据证明收益，且隐私边界明确 |

根据 `ADR-005`，Redis 不属于 V1 基础设施，也不预留“先装上以后再说”的空依赖。达到任一触发条件后必须用压测或故障证据创建新 ADR，再决定引入用途和数据一致性边界。

### 10.6 P016-B02-C09 业主站内公告批次

- 业务所有者为 `operations`。为兼容现存依赖图并防止 `identity → operations → identity` 模块环，受众读取端口由 `operations.api` 声明，分别由 `identity` 实现账号状态/姓名查询、由 `property` 实现楼栋/绑定资格查询；`operations` 仅依赖自身公开端口，不依赖 identity/property。identity 与 property 不新增反向依赖。WorkflowTask Handler 位于 `workflow`，经 `operations.api` 执行批次；`operations.api` 声明入队端口（由 workflow 实现）和执行端口（由 operations 实现），保持 workflow 对业务的单向调用。Python Agent Runtime 不参与。
- 管理端预览按认证身份建立 Tenant/Community，查询 ACTIVE OwnerAccount 与 `effective_to IS NULL` 且已生效的房屋绑定，按账号去重并以稳定 ID 顺序给出完整名单、人数和受众指纹。提交对相同筛选重新求值，指纹不同 409；受理事务创建 `owner_notification_batch`、`owner_notification_batch_item` 全部快照、一条仅含 schemaVersion/batchId 的 WorkflowTask 和创建 AuditEvent。提交前以 Community 范围行锁/数据库唯一约束串行检查“同刻至多一批 RUNNING”和“距上次受理至少 10 分钟”，并用 Tenant/Community + Idempotency-Key 唯一键抵御并发重放。
- 新表以 Migration 增量创建，均带 tenant_id/community_id、复合外键、索引及 FORCE RLS；batch 保存标题/正文一份，item 保存收件账号、状态与错误码，`UNIQUE(batch_id, owner_account_id)` 防重复。正文不进入 WorkflowTask payload、FailedTask 摘要、AuditEvent context、错误文本或日志。owner 公告列表按认证 ownerAccountId 与可信 Tenant/Community 只返回本人 SENT 项并关联 batch 取正文；其他账号猜 ID 不可读。
- Worker 使用任务可信 Tenant/Community 建立 RLS 上下文，批次头锁协调同批执行。逐项新事务检查账号 ACTIVE 与有效绑定；失效写 SKIPPED，成功把 item 原子转 SENT，该行立即成为业主收件记录，可分类永久失败写 FAILED。已终态项在租约过期重领时直接跳过。暂时性数据库/审计故障使该项保持 PENDING，沿用 WorkflowTask 退避重试但此任务 maxAttempts=3；扩展 `TaskHandler` 的任务终失败钩子，在 `WorkerDispatcher.finalizeFailure` 的事务中与 FAILED/FailedTask 登记一起将批次及汇总审计原子转 INTERRUPTED。若终失败事务不可提交，租约到期重领时发现 attempts 已达上限，先查批次事实：已 COMPLETED 则仅补记 WorkflowTask 成功；否则只重试终失败登记，不再次执行逐项 handler。未完成项保留 PENDING，旧任务不会再次执行；同批无人工 Retry。所有项目终态时批次及汇总审计原子转 COMPLETED。终态审计不可写则保持原状态并在恢复路径重试，不以响应伪报完成。
- V1 不新增外部发送服务、Redis 或消息队列；批次与收件项不自动清理。进入真实试点前遵循 PRD §14 补充隐私告知、保留、导出与删除设计。合同中的 SENT 是站内入箱，不存在设备送达或已读回执。

### 10.7 P016-B02-C05 审计异常处置

- Case 当前态归属 `operations` 模块，源 AuditEvent 保持只追加。仅 ROLE-001 可从其可见事件详情创建 Case，独立队列/详情只允许 ROLE-001；不改写审计查询角色域，不向 ROLE-002/003/004 返回 Case 处置字段。
- Migration V29 新表 `audit_exception_case` 保存状态、唯一源事件、创建者、当前处理人、当前关闭结论/原因、关闭者、版本及时间元数据；唯一约束使每个可信事件最多一个 Case，源 AuditEvent、Community 和 InternalAccount 均以复合 Tenant/Community 外键约束。V29 为 `audit_event` 与 `internal_account` 增加复合候选键以支持这些引用。一个 Case 不额外建立历史表，所有处置历史来自同事务写入的 AuditEvent。
- Case 的读写在每个事务设置可信 RLS 上下文；数据库 Policy 使用 FORCE RLS，application_role 无 DELETE 权限。Repository 和 Service 同时校验 Tenant/Community 与 ROLE-001；ACTIVE ROLE-001 目标验证通过 `operations.api` 发布、由 `identity` 实现的内部账号资格端口，不形成反向模块依赖。404 对象隐藏与数据库隔离互为防线。
- 明确状态仅 OPEN、IN_PROGRESS、CLOSED；目标处理人限同 Community ACTIVE ROLE-001。重开后的 OPEN 可以保留处理人；已分派且未关闭的 Case 可以转派，未分派 OPEN 与 CLOSED 不可转派。原因 trim 后 1–500 Unicode code point，页面提示不得填写个人信息。版本更新、状态转换、无操作语义和成功/拒绝审计按 PRD BR-033 与 Domain Model STATE-EXC-001/INV-019。
- 不引入 Agent Runtime、WorkflowTask、批量框架、告警或通知入口。源事件不自动判定为异常；Case 仅表示管理员决定跟进。

## 11. 文件与 Excel 导入

### 11.1 对象存储

- 采用私有 S3-compatible Bucket，不允许公开读。
- 对象 Key 由服务端生成并包含不可伪造的 Tenant 分区、用途和随机 ID；原文件名只作为元数据保存。
- 上传经 API 流式转发或受控临时凭证完成；服务端校验声明类型、文件头、大小、数量和业务权限后才创建业务关联。
- 下载先执行对象级授权，再签发短时效预签名 URL 或由 API 流式返回。
- 上传失败、数据库提交失败和孤儿对象由补偿任务清理；对象删除也采用可审计的延迟清理。

报修图片只允许 JPEG、PNG、WebP，单文件不超过 10 MiB、单次不超过 9 张；Excel 只允许 `.xlsx`，单文件不超过 10 MiB。前端、Nginx、API 与安全测试必须使用同一限制，服务端校验是最终边界。

审计报告导出是受控的同步响应，不使用对象存储或临时服务器文件：服务端先在可信 Tenant/Community 与 ROLE-001 边界内物化最多 10,000 行，再构造 CSV 响应；超过上限整批返回 Problem Details，不发送部分内容。成功响应设置附件文件名及 `Cache-Control: no-store`，响应结束后不保留文件副本。CSV UTF-8 BOM、字段白名单和公式注入防护由 BR-032 定义。

### 11.2 Excel 导入

1. ROLE-001 在正式上传前可调用映射预检：服务端按既有 `.xlsx` 扩展名、PK 文件头和 10 MiB 上限校验文件，从 multipart 请求读取首个工作表的固定表头及 I1 模板版本；只接受 `v1`、8 个预期列头完全匹配且顺序一致的模板。Servlet 容器可在受保护的非持久化临时目录暂存请求内容；该临时文件只服务当前请求，响应结束（成功或失败）后自动清理，不配置为持久卷，也不为预检提高全局 multipart 内存阈值。只返回模板版本、预期列/匹配状态和支持状态，不返回单元格/数据行、用户原始表头或文件名。
2. 映射预检不写入数据库，不创建 ImportBatch、WorkflowTask 或 ImportError，不调用对象存储，不写业务数据或 AuditEvent；不得在请求结束后留存文件副本。列缺失、重排、改名、额外列或不支持的模板版本返回 `supported=false` 和稳定问题码，客户端不得继续正式上传；文件类型/大小/结构解析失败返回 `400 INVALID_FILE`。
3. 正式上传路径再次执行同一固定模板结构校验，防止绕过预检后按列位置误读文件；通过后创建 ImportBatch，原文件进入私有对象存储。
4. Worker 流式解析 `.xlsx`，对模板版本、字段、手机号、楼栋、房屋、重复项和现有冲突逐行校验。
5. 错误结果写入结构化 ImportError，并生成可下载报告；校验阶段不修改业务台账。全部通过后状态进入 `READY`，ROLE-001 查看新增、更新和冲突摘要并二次确认。
6. ROLE-001 导入历史查询只读 `ImportBatch` 元数据，使用可信 Tenant/Community 与 FORCE RLS；列表字段白名单不含原文件名、任务 ID、文件内容和逐行错误。全量状态计数与当前分页列表在同一响应快照内计算，offset/limit 使用通用默认 20、最大 100，按 `created_at DESC, id DESC` 稳定排序。此能力不增加 ImportBatch、原文件或错误报告的保留/删除策略；历史只展示仍存在的批次记录，不提供下载入口。
7. 经理以 Idempotency-Key 和批次版本确认，单事务整批写入；失败进入 `FAILED` 且不留部分数据。

### 11.3 知识文档导入

- 只接受可提取文本的 PDF/DOCX，单文件不超过 10 MiB，不支持 OCR；当前毕业设计、比赛和内部演示版仅允许 ROLE-001 上传受信任演示文件，不面向不受信任公众开放；不集成 ClamAV 或其他独立杀毒服务。格式校验与解析限制不能替代恶意软件扫描，不得直接作为公开生产上传服务交付。扩展名、真实类型、结构、大小均须校验，拒绝损坏、加密、不支持及无文本文件。解析依赖选定 PDFBox 3.0.8（pdfbox/fontbox/pdfbox-io）与传递依赖 commons-logging 1.3.5，复用现有 POI 5.4.0；均为 Apache-2.0、兼容 Java 17。已核查公开安全公告：PDFBox 3.0.x 核心文本提取无未修复已知 CVE（CVE-2026-33929 仅影响 ExtractEmbeddedFiles 示例工具，本设计不使用该示例）；POI 5.4.0 为既有依赖。依赖的实际引入随实施授权按仓库流程添加到生产清单。
- 对象存储使用既有私有 S3-compatible 边界；对象 Key 由服务端生成且包含可信 Tenant 分区与随机值（`knowledge-import/{tenantId}/{communityId}/{randomUUID}`，无扩展名），绝不公开读。上传标题由 ROLE-001 在请求中手工提供，category 可空或取现存值，不用原文件名作为 KnowledgeArticle 标题；原文件名不持久化、不回显、不写日志。
- 解析和对象存储网络 I/O 不进入数据库事务；任何失败都不得创建部分 DRAFT。只有 DRAFT 文章、来源元数据、成功 AuditEvent 和凭据完成状态可在业务数据库事务中提交；对象上传后提交失败需清理对象并支持清理失败的发现/重试。首期同步导入，不引入消息队列或完整异步系统；同步处理总预算 15 秒（解析子预算 8 秒），持久模型与恢复设计见下节 21.b 实施设计。
- 每份文件最多创建一条 DRAFT，仍由 ROLE-001 人工编辑并调用现有发布操作；自动导入不得发布或覆盖文章。来源元数据保存来源标识、格式、文件摘要哈希、导入人/时间、Article 关联和原件删除期限；AuditEvent/应用日志不写文件正文或原文件名。
- 原件自关联 DRAFT 创建时间起保留 90 天，期满删除原件并保留非敏感来源元数据/审计。删除任务须能发现并重试失败；清理机制不得删除 Article 或发布历史。

#### 21.b 演示版实施设计（2026-10-11 定稿，含 PoC 验证）

以下设计由 2026-10-11 最小 PoC 验证（隔离目录 `temp/poc-21b/`，17 项用例两轮结果一致；PoC 程序不进入业务代码）。数值为冻结的初始实现参数，实施阶段 M4 按验收矩阵回归。

**解析栈与进程隔离（PoC 已验证）**

- 子进程解析：Java 父进程接收 multipart 后在事务外落专用临时目录并流式计算 SHA-256；以 `ProcessBuilder` 启动独立 Java 子进程执行 PDFBox/POI 解析。子进程参数 `-Xmx192m -XX:MaxMetaspaceSize=96m`；启动前清空继承环境变量（PoC 验证清空后正常工作），因此不携带数据库/MinIO 凭据；classpath 限定解析库与解析器类，不进入数据库、MinIO 与模型网关的任何客户端路径。
- 强制终止：解析墙钟 8 秒超时后父进程调用 `destroyForcibly()` 并以 `waitFor(5s)` 确认死亡后才清理临时目录（PoC 验证 8 秒超时→5 秒内确认死亡）。同步处理总预算 15 秒（不含客户端传输）；超预算终止后续步骤。PoC 亦证实：父进程异常退出时 Windows 子进程不会级联终止——正式实现必须在启动恢复时扫描专用临时目录的进程标记、终止脱管解析进程并清理目录。
- 启动恢复的进程身份：owner PID 仍存活时保留材料，不以跨 JVM 启动时刻不等推定旧 owner 已退出。Linux 解析器的私有 `parser.identity` v2 在原 PID、epoch 启动时刻、nonce 后增加 `boot_id + /proc/<pid>/stat` 启动 tick；只在原生身份、完整解析标记/nonce/父进程参数/临时路径均匹配，且终止前复核身份和终止后确认退出时清理。原有 v1 四行格式继续读取；v1 活 PID 的时间不匹配、v2 原生身份错误或不可读取、命令身份不明一律保留并告警，不降级放行。无身份文件的进程枚举中，活进程的时间变化属于 UNKNOWN。此保守规则可能延迟 owner PID 被复用后的清理，直至该 PID 退出或人工核实；回滚至旧读取器遇 v2 会保留目录。`owner.marker` 与子进程 CLI 参数保持原格式，不新增公开协议或依赖。
- 内存与隔离的诚实边界（PoC 验证）：`-Xmx192m` 堆上限硬生效（专用用例 OOM 被捕获且干净退出）；JVM 堆限制不是 OS 总内存隔离，同 OS 账号子进程不是安全沙箱，该剩余风险仅在可信演示范围内接受。子进程不主动访问外部网络、不执行嵌入内容、不抓取外链，为 PDFBox/POI 文本提取 API 的库行为声明，未做沙箱级网络隔离。
- PDF 限制：最多 200 页；提取结果增量限制 100,000 Unicode code point 且 UTF-8 输出不超过 1 MiB（PoC 以包装 Writer 在输出回调中逐段计数，超限即整份拒绝，实测超限样本在 1 秒内拒绝且堆峰值 92 MiB 未 OOM）。拒绝含 owner 密码加密的 PDF（包括可用空用户口令打开的加密文档，`isEncrypted` 判定）。
- DOCX 限制（POI ZipSecureFile，按实际读取量生效，PoC 已验证触发）：最低膨胀比 0.01（实测 280:1 炸弹触发 "Zip bomb detected: max. ratio"）、单条目解压上限 8 MiB（实测 9 MiB 条目触发 "max size of the expanded data"）、提取文本上限 8 MiB。解析前用 `java.util.zip.ZipFile` 仅读 central directory 预扫描：条目数超过 1,000 或发现 `vbaProject` 条目即拒绝（精确宏错误码），不展开条目数据。
- 格式签名预检：PDF 以 `%PDF` 头、DOCX 以 `PK` 头 + OPC 结构判定，非法签名（如 exe 伪装 .docx）2 毫秒内拒绝。损坏 PDF/DOCX、无文本 PDF（PoC 确认空页提取为空）、加密 PDF 分别返回稳定问题码。
- 性能（PoC 实测，Windows/JDK 17.0.16）：子进程 JVM 启动约 160–200 毫秒；3 页文本 PDF 提取 0.9–1.0 秒（首轮含类加载约 1 秒、次轮约 0.4 秒）；30 段中文 DOCX 约 0.5 秒；200 页/10 万字符合规样本约 0.75 秒；解压后 7 MiB DOM 的极端 DOCX 约 1.7 秒、堆峰值 156 MiB。合规文件端到端解析显著低于 8 秒预算；首用例曾出现一次未复现的冷启动慢（约 8 秒，疑与 Defender 扫描/字体缓存有关），实施时预留预算余量并在隔离环境验收复测。

**持久模型（方案对比后定稿：两张新表）**

- 对比结论：复用通用 `idempotency_record`（V7，主键 `(tenant_id,key)`、无 `community_id` 列）无法满足双域 FORCE RLS 与"未补偿对象不得随 24 小时到期删除"的豁免要求，否决；单表"attempt 兼任幂等/处理状态/来源元数据"会偏离已批准的 D20 幂等记录 24 小时物理清理语义，否决。定稿为"处理凭据表 + 成功来源表"两张表，均启用双域 FORCE RLS。
- `knowledge_import_credential`（处理凭据，本入口专用幂等与失败补偿）：复合主键 `(tenant_id, idem_key)`；`idem_key VARCHAR(128)` 按 23.b 命名空间化模式派生（`importKnowledgeDocument:v1:` 前缀 27 字符 + SHA-256 hex64 = 91 字符，含可信双域/actor/operationId/rawKey 语义，实施时以固定断言校验长度）；`community_id`、`actor_id`；`request_hash`（规范化载荷指纹 = 文件 SHA-256 + 格式 + 字节大小 + 规范化标题/分类）；`status` CHECK 限定 `PROCESSING/COMPLETED/FAILED`；`object_key`（claim 短事务预分配随机键）；`object_pending`（**保守语义**：`true` 表示本行当前 `object_key` 或其历史 `object_key` 可能已存在 MinIO 对象，需要补偿核实/清理；为 `true` 期间本行不可被重 claim、不可物理清理、不随 `expires_at` 到期删除）；`claim_token UUID`（完成/对账/补偿条件更新凭证）；`claim_expires_at`（claim 后 60 秒，大于 15 秒总预算）；`pending_since TIMESTAMPTZ`（首次置 `object_pending=true` 的时间，补偿时间门控依据）；`response JSONB`（首次响应快照，成功与失败均保存安全字段白名单——问题码/HTTP 状态/安全文案，不含文件名/正文）；`expires_at`（创建/重 claim 时重置 24 小时）；`created_at/updated_at`。
- `knowledge_article_source`（成功来源，永久保留）：`id UUID` 主键；双域列；`article_id UUID NOT NULL`，**双域复合外键** `FOREIGN KEY (tenant_id, community_id, article_id) REFERENCES knowledge_article (tenant_id, community_id, id)` 强制 Article 与 Source 同 Tenant/Community（V9 无此候选键，Migration 按纯新增 `ALTER TABLE knowledge_article ADD CONSTRAINT uq_kb_article_tenant_community_id UNIQUE (tenant_id, community_id, id)` 补充候选键——`id` 为全局唯一主键，该候选键对存量数据天然成立，forward-only 不改 V9）；`UNIQUE (article_id)` 保证一篇 Article 至多一个导入来源（1:1）；`import_claim_token UUID NOT NULL` 保存成功处理代次的凭据 `claim_token`，作为长期追溯标识且不设外键（凭据行可在 24 小时后清理，来源仍可追溯到原代次）；`source_format`（pdf/docx）；`file_sha256`；`file_size_bytes`；`object_key`（原件键，原件删除后保留作元数据）；`imported_by/imported_at`（= DRAFT 创建时间）；`original_expires_at`（`imported_at + 90 天`）；`cleanup_status`（`PENDING/DELETED`）；`cleanup_attempts`、`cleanup_next_attempt_at`；`created_at/updated_at`。两表均 FORCE RLS 双域 Policy；来源表无 `ON DELETE` 级联，90 天清理只删 MinIO 原件与置 `cleanup_status`，不删 Article。
- 状态机：凭据 `PROCESSING → COMPLETED`（完成事务）；`PROCESSING → FAILED`（PUT 前失败短事务，写入真实失败快照；或对账任务对 `claim_expires_at` 过期行的转换，写入合成 `IMPORT_INTERRUPTED` 快照）。`FAILED` 为终态，同键 24 小时内重放持久化失败快照（业务失败重放首次真实结果、中断行重放合成快照，均非 201），显式重试一律用新 `Idempotency-Key`（与 B01/23.b 失败终态语义一致）。
- **核心不变量（防孤儿对象）**：`object_pending=true` 必须在发起 MinIO PUT **之前**持久化（"先标记后上传"）。因此「PUT 已发出或已成功后进程崩溃」的行必然处于 `PROCESSING + object_pending=true`，不满足重 claim 的 `object_pending=false` 条件，旧 `object_key` 始终保有行内持久清理依据；`object_pending=false` 的 PROCESSING 行在物理上不可能存在已发出且未完成的 PUT（PUT 只能在标记事务提交后发生）。重 claim 覆盖 `object_key` 仅发生在 `object_pending=false` 的行上，此时旧键对象要么从未上传、要么已被补偿确认删除。

**事务边界与失败恢复次序（PoC 与既有模式对齐后冻结）**

1. 请求校验（事务外）：认证/ROLE-001/可信双域 → 大小（≤10 MiB）、扩展名与签名预检 → multipart 流式落专用临时目录并计算文件 SHA-256。
2. Claim 短事务：`INSERT INTO knowledge_import_credential (...) VALUES (...) ON CONFLICT (tenant_id, idem_key) DO UPDATE SET claim_token = excluded.claim_token, object_key = excluded.object_key, status = 'PROCESSING', object_pending = false, pending_since = NULL, request_hash = excluded.request_hash, response = NULL, expires_at = <now + 24h>, claim_expires_at = <now + 60s>, updated_at = now() WHERE (status = 'PROCESSING' AND claim_expires_at <= <数据库判定时间> AND object_pending = false) OR (status IN ('COMPLETED','FAILED') AND expires_at <= <数据库判定时间> AND object_pending = false)`。因 `object_pending` 在 PUT 前置 true（不变量），PUT 后崩溃的行永不满足复用条件，其 `object_key` 不会丢失清理依据。冲突且 WHERE 不满足时在同一事务重读胜者行，按下方判定顺序返回。新键/条件满足即插入或复位（生成新 `claim_token`、新随机 `object_key`）。
3. 解析与标记：事务外子进程解析（8 秒墙钟）。解析成功后、发起 MinIO PUT **之前**执行标记短事务：`UPDATE knowledge_import_credential SET object_pending = true, pending_since = now(), updated_at = now() WHERE tenant_id = ? AND idem_key = ? AND claim_token = ? AND status = 'PROCESSING'`；0 行更新（已被对账/重 claim 动过）则放弃导入并清理临时文件。该标记是"先标记后上传"不变量的落点。
4. 事务外执行：MinIO 单 PUT 上传（10 MiB 上限内不分片，规避碎片清理）。
5. 完成短事务（条件更新 `UPDATE ... SET status='COMPLETED', object_pending=false, pending_since=NULL, response=<成功快照> WHERE tenant_id = ? AND idem_key = ? AND claim_token = ? AND status = 'PROCESSING'`）：UPDATE 凭据 → INSERT `knowledge_article`(DRAFT) → INSERT `knowledge_article_source` → INSERT 成功 AuditEvent，同一事务原子提交（不变量 `COMPLETED ⇒ object_pending=false` 由此保证）。**0 行更新时禁止无条件删除对象**：先在同一可信双域内重读凭据行与来源引用，解析实际提交结果——`status='COMPLETED'`（提交已成功但响应确认丢失，可能为本次提交后连接中断或重试触发）→ **必须保留对象**（来源表正引用该 `object_key`），按成功快照安全重放；`status='FAILED'` → 保留对象并交由补偿任务按清理资格删除（处理者自身不删，删除入口唯一化）；`status='PROCESSING'`（异常状态）→ 保留对象交对账接管。该设计消除"完成事务已提交、处理者误判 0 行而删除已引用原件"的窗口。
6. 失败路径（PUT 前失败）：解析失败/超时/限制拒绝/解析进程异常 → 失败短事务 `UPDATE ... SET status='FAILED', response=<失败快照（问题码/HTTP 状态/安全文案）> WHERE ... AND claim_token = ? AND status = 'PROCESSING'`；此路径未发生 PUT 且 `object_pending` 尚为 false，保持 false。PUT 中/PUT 后失败或崩溃：标记事务已提交（`object_pending=true`），行由对账任务接管。
7. 模块私有定时维护（复用 23.b RetentionService 调度/RLS/分批模式，仅限受信 V1 单 Tenant/Community，配置缺失安全失败），对账优先级如下：
   a. **对账转换**：`UPDATE ... SET status='FAILED', response=<中断快照>, updated_at=now() WHERE status='PROCESSING' AND claim_expires_at <= <数据库判定时间>`（不改 `object_pending`——true 保持待补偿，false 保持无对象）。**中断快照（修正 B）**：崩溃/中断行从未返回过 HTTP 结果，对账写入的是**新的合成稳定错误响应**，不虚构"首次原始响应"——`HTTP 500`、问题码 `IMPORT_INTERRUPTED`、固定安全中文文案"导入处理中断，未生成草稿；请稍后使用新的 Idempotency-Key 重试"。同键同载荷重试命中该行时重放此 500 错误（+`Idempotency-Replayed: true`），**不得因缺少失败快照返回空响应或 201**；重放实现须防御 `response IS NULL` 的 FAILED 行（理论不可能，防御性返回同款 `IMPORT_INTERRUPTED`）。中断失败与业务失败（失败短事务写入的真实问题码）按快照内问题码自然区分；
   b. **对象补偿**：仅对 `status='FAILED' AND object_pending=true` 行执行，**顺序固定为"先删后解除"**：第一步按 `object_key` 删 MinIO 对象（404 忽略，删除幂等、宽限期内可重复执行——晚到 PUT 重建的对象由下一轮再次 DELETE 收敛）；第二步在删除调用成功返回后，以条件更新获得清理资格并解除标记——`UPDATE ... SET object_pending=false, pending_since=NULL, updated_at=now() WHERE tenant_id=? AND idem_key=? AND status='FAILED' AND object_pending=true AND pending_since <= <数据库判定时间> - interval '120 seconds'`，**1 行更新才生效**；0 行（状态已被改变或宽限期未满）则停止，`object_pending` 保持 true 留待后续对账。该顺序保证任何时刻崩溃都不会产生"对象存在但标记已解除"的无人认领状态：删除成功、解除前崩溃 → 标记仍 true → 下轮重复 DELETE（幂等）后再次尝试解除。**时间门控语义（诚实边界）**：120 秒**不构成"任意迟到 PUT 都不发生"的证明**——它依赖以下终止假设链：处理者受 15 秒总预算约束并由父进程 `destroyForcibly()` 确认退出；MinIO 客户端调用必须配置不超过剩余预算的显式连接/写/响应超时（挂起的 PUT 由超时取消，进程终止即断开 socket 使 MinIO 侧未完成请求失效）；父进程崩溃后启动恢复扫描终止脱管解析进程。**任一环节无法确认旧 PUT 已终止（如客户端超时配置缺失、启动恢复不可用）时，不得解除 `object_pending`**——保持 true，对象清理留待人工核实；该条件并入启动自检。
   c. **凭据清理**：`expires_at` 已过期且 `status IN ('COMPLETED','FAILED')` 且 `object_pending=false` 的行物理清理；
   d. **90 天原件清理**：对来源表 `original_expires_at` 到期且 `cleanup_status='PENDING'` 行删原件并置 `DELETED`，失败计数退避重试并告警。维护只清理/补偿/对账，不自动重新执行导入；清除原件不动 Article、来源行与发布历史。
- 晚到 PUT 与补偿 DELETE 的竞态收敛：旧处理者（租约过期后仍在运行）完成事务因 `claim_token`/`status` 条件 0 行更新后**不删除对象**（见步骤 5——先重读凭据行解析实际提交结果，COMPLETED 则保留并重放）；补偿 DELETE 与其 PUT 的任意交错下，只要 `object_pending` 仍为 true，补偿任务会按 `object_key` 再次 DELETE（幂等），直至宽限期过后标记才解除。**"提交成功但确认丢失"判定**：完成事务已提交（COMPLETED + 来源引用对象）后响应丢失，同键重试按判定顺序①重放成功快照，处理者 T2 重入 0 行后重读为 COMPLETED → 保留对象——不会出现"已提交 DRAFT 的原件被删除"。**"补偿与完成并发"**：完成事务仅从 `PROCESSING` 出发、补偿仅作用于 `FAILED` 行，两者状态互斥不可能同时获准；对账把行转 FAILED 后到达的完成事务必然 0 行 → 保留对象 → 由补偿按资格删除，无重复 DRAFT。清理任务不删除被成功来源引用的 `object_key`（COMPLETED 行 `object_pending=false` 恒成立且不在补偿扫描集）；同一对象键只关联一个凭据行。解析、网络调用期间不持有数据库事务或行锁。
- **数据库完成状态未知的判定顺序**（T2 提交后连接断开、客户端重试同键时按序判定）：① 读凭据行 `status='COMPLETED'` → 按 B04-D30 顺序（request_hash 已同载荷 → 角色/可信双域 → 原 Article 当前可见性）校验后返回首次成功快照（201 + `Idempotency-Replayed: true`），不重建任何记录；② `status='PROCESSING'` 且 claim 未过期 → 409 `TASK_IN_PROGRESS`；③ `status='PROCESSING'` 且 claim 已过期 → 409 `IMPORT_RECOVERING`（对账任务即将转换，稍后同键重查或新键重试）；④ `status='FAILED'` 且 `object_pending=true` → 409 `IMPORT_RECOVERING`；⑤ `status='FAILED'` 且 `object_pending=false` → 重放持久化失败快照（与快照内相同的 HTTP 状态与问题码 + `Idempotency-Replayed: true`；业务失败为首次真实结果，对账中断行为合成 `IMPORT_INTERRUPTED` 500 快照——非虚构原始响应，不返回 201，快照缺失时防御性返回同款 `IMPORT_INTERRUPTED`）；⑥ 行不存在或键未被占用 → 首次导入路径。提交结果未知时不断言"草稿未创建"，一律以持久凭据为准。
- 幂等与保留的独立性：重放窗口 24 小时（D20，从 claim 起算不因重放续期）由凭据 `expires_at` 承担；90 天原件保留由来源表承担；两者表、字段、清理任务互不依赖，未完成补偿的凭据行不随 24 小时到期删除。
- **同键请求判定优先级**（在线请求统一按此顺序，任何分支命中即返回）：① 键无行 → 首次导入；② 行存在先比 `request_hash`，异载荷一律 409 `IDEMPOTENCY_CONFLICT`（B04-D30：指纹比较先于一切授权与状态判断，但重放授权仍须后续校验角色/双域/可见性）；③ 同载荷按状态：`PROCESSING`+claim 未过期 → 409 `TASK_IN_PROGRESS`；`PROCESSING`+claim 过期 → 409 `IMPORT_RECOVERING`；`FAILED`+`object_pending=true`（含已过期）→ 409 `IMPORT_RECOVERING`（补偿优先于复用，与 claim WHERE 条件一致）；`COMPLETED` 未过期 → 成功重放 201 + `Idempotency-Replayed: true`；`FAILED` 未过期且无待补偿 → 失败重放（与首次相同的 HTTP 状态码与问题码 + `Idempotency-Replayed: true` 头）；`COMPLETED/FAILED` 已过期且 `object_pending=false` → 不会进入本判定（claim WHERE 条件已捕获并重 claim 走首次路径，与 23.b"过期走首次路径"口径一致）。**失败重放不返回 201**——仅当资源真实创建时才使用 201；失败快照只含稳定问题码与安全中文文案，重放无新增敏感信息，仍校验当前操作人角色与可信双域。24 小时保留期从首次 claim 起算、不因重放续期；重 claim 时重置；显式重试一律新 Key（新 Key 重新走完整首次路径与资格校验）。
- OpenAPI 契约（v1.1.45 冻结）：`POST /api/v1/knowledge/documents/import`（multipart/form-data：`file` 必填、`title` 必填、`category` 可选；`Idempotency-Key` 头），首次成功与成功重放均 201 + `Idempotency-Replayed` 头，失败重放返回与首次相同的错误状态码；错误为稳定问题码 `INVALID_FILE`、`FILE_TOO_LARGE`、`UNSUPPORTED_FORMAT`、`ENCRYPTED_FILE`、`NO_TEXT_EXTRACTED`、`PARSE_TIMEOUT`、`PARSE_RESOURCE_LIMIT`、`IMPORT_BUSY`（唯一解析进程繁忙，直接拒绝不排队）、`IMPORT_RECOVERING`、`TASK_IN_PROGRESS`、`IDEMPOTENCY_CONFLICT`、`IMPORT_STORAGE_FAILED`、`IMPORT_INTERRUPTED`（对账转换的中断快照，500，明示未生成草稿且不虚构首次响应）；响应不回显文件原文或原文件名；不提供异步任务查询 API。
- 公开生产上传的前置条件不变：重新批准上传威胁模型、实际恶意软件扫描能力与故障策略、OS 级硬资源/文件系统/网络隔离、目标部署容量和同步预算、依赖及独立安全 Review。演示版受限解析措施不能代替这些条件。本轮不设计扫描服务。
- 能力依据：[POI ZIP 限制](https://poi.apache.org/components/configuration.html)、[PDFBox 3.0 文本提取](https://pdfbox.apache.org/)；PoC 结论基于本地实测，不代表目标部署容量与生产性能验收。


## 12. HTTP API 与前端通信

- API 统一前缀 `/api/v1`，使用 JSON；文件上传和下载使用专用端点。
- OpenAPI 3.1 是 HTTP 字段与协议唯一事实来源；Controller、前端 Client 和 Mock 不手写重复类型。
- 错误采用 RFC 9457 Problem Details 风格，包含稳定业务错误码、相关 ID 和安全中文提示，不返回堆栈或 SQL。
- 数据库连接/资源不可用统一返回 HTTP 503 `SERVICE_UNAVAILABLE` 与 `application/problem+json`；最外层 API Filter 覆盖进入 Spring Session/MVC 前的故障，MVC 全局异常处理覆盖已进入 DispatcherServlet 的故障。异常分类与响应提交边界见 ADR-022；普通 SQL/业务异常保持原映射。
- 列表使用游标或稳定分页；审计和时间线按时间加唯一 ID 排序。
- 长任务创建返回 `202 Accepted` 与任务资源 URL；前端每 2 秒轮询状态，确保 Agent 请求 10 秒内展示处理、审批、降级或失败状态。V1 不为此引入 WebSocket。
- 所有写接口明确声明所需角色、数据范围、允许状态、幂等要求和并发版本。
- API Contract 必须覆盖页面、后台任务管理入口和 Agent 工具所需契约，但内部 Worker 不通过公开 HTTP 回调自己。

### 12.1 端间通信

| 通信双方 | 方式 | 可靠性与安全 |
|---|---|---|
| 浏览器 → Java API | 同源 HTTPS REST/JSON；文件使用 multipart 或授权下载 | Session Cookie + CSRF；Tenant 从可信身份建立 |
| P012 小程序 → Java API | 本地开发者工具中的 REST/JSON；文件使用 `wx.uploadFile`/授权下载 | 复用 Session + CSRF，经认证 PoC 后启用；Tenant/角色仍由服务端身份建立 |
| 浏览器 ← 长任务状态 | 首版轮询任务资源；普通回答需要逐字展示时可使用 SSE | 任务 ID、版本和相关 ID；断线后可继续查询 |
| Java → Agent Runtime | Outbox Dispatcher 调用内部 HTTPS/REST，提交幂等 Agent Run | 服务身份、时间戳、相关 ID、超时、重试；重复提交返回同一 Run |
| Agent Runtime → Java Tool API | 内部 HTTPS/REST/JSON | 只暴露白名单 Tool；Java 重新校验 Tenant、权限、状态、版本和风险等级 |
| Java → Agent Runtime 恢复 | 审批完成后调用 Run Resume，或由 Runtime 查询已授权恢复结果 | ApprovalRequest ID、Run ID 和对象版本必须匹配 |
| Java → Agent Runtime 运维快照 | 从管理端只读入口查询 Runtime 聚合 | Java 用 HMAC 签名的 POST 请求体携带服务端推导的租户、小区及 Agent 类型。Runtime 从自身数据库读取最新运行元数据聚合，不返回 Run 标识、模型上下文或运行日志 |
| Java → Agent Runtime 单 Run 状态 | 复用管理端角色门禁及 AGENT_RUN 任务详情授权。授权后用签名 POST 请求读取指定 Runtime Run | Runtime 校验 Run ID、可信双域和 Agent 类型完全匹配，仅返回状态和时间戳。作用域内无记录、Runtime 不可用、Java 任务无权查询分别处理 |
| Agent Runtime → DeepSeek | 官方 HTTPS OpenAI-compatible API | Model Gateway 管理密钥、超时、限流、结构化输出和脱敏日志 |

服务间认证使用独立服务身份、私有网络、内部 HTTPS 和可轮换签名凭证；仍不得仅凭“端口没暴露”视为可信。精确 Header、签名格式、时间窗口、重放防护和错误 Schema 进入 API Contract。

三个浏览器端不互相调用或推送消息。跨端可见状态以 Java 数据库中的业务事实为准：普通列表在进入页面、用户操作完成和窗口重新激活时重新查询；Agent、Excel 导入等长任务按任务资源轮询；只有普通回答确需逐字展示时使用 SSE。V1 不为多端状态同步引入 WebSocket 或消息 Broker。

## 13. Model Gateway 与 Agent Orchestrator

### 13.1 Model Gateway

Model Gateway 位于 Python Agent Runtime，是唯一模型出口，封装DeepSeek 的 OpenAI-compatible 协议，负责：

- Provider、模型 ID、超时、重试、限流和熔断；
- Prompt 模板版本、结构化输出、完整 JSON 拼接与 Schema 校验；
- Token、时延、结束原因、错误分类和脱敏观测；
- 将供应商响应转换为内部稳定 DTO，不向业务模块泄露 SDK 类型；
- 只对未产生业务副作用的模型请求重试。

V1 经 DeepSeek 的 OpenAI-compatible Chat Completions 获取非流式结构化响应，完成分类与计划。所有 JSON 输出仍须本地 Schema、枚举、长度和权限校验；普通回答是否启用流式输出另行评估。

模型配置分层与就绪检查：进程环境只负责网关地址、密钥和默认模型；`config/model_catalog.json` 负责型号能力；小区设置负责各小区主模型。Runtime 启动时生成本地只读就绪快照，覆盖 Checkpoint 存储、目录匹配、型号状态、密钥是否存在和部署指纹，不调用供应商、不消耗 token。`GET /livez` 仅报告进程存活；`GET /healthz` 保持 Checkpoint 存储语义；`GET /readyz` 聚合两者，任一不可用返回 503，并以稳定失败码区分缺失地址、缺失模型、密钥缺失、目录不可用、型号撤销/非 ACTIVE 和部署身份未配置。管理端只经 Java 聚合并读取该快照，只显示网关主机名和密钥是否存在，不返回密钥或完整网关地址。配置不可用时新模型轮次继续返回 `MODEL_UNAVAILABLE`，不自动切换供应商或型号。`P017_UNIFIED_GATEWAY_ENABLED=false` 属紧急回退：`/readyz` 不因此阻断，管理端卡片显示“统一网关已关闭”。

### 13.2 Agent Orchestrator

LangGraph 顶层 Orchestrator 管理一次 Agent Run，客服、维修和财务追缴能力分别实现为 Subgraph。业务状态与 Graph Checkpoint 分离，Checkpoint 只描述编排进度，不替代业务事实。

一次 Agent Run 的显式状态为：

```text
QUEUED → RUNNING → WAITING_APPROVAL | WAITING_HUMAN | SUCCEEDED | FAILED | CANCELLED
```

每一步保存输入引用、Prompt 版本、模型结果、工具请求、风险判定、业务对象版本、执行结果和相关 ID。Agent 之间只通过版本化 Graph State、已授权业务对象和显式事件协作，不共享不可审计的内存黑箱。L2 使用 LangGraph interrupt 暂停；Java 审批成立后才能恢复对应 Run。

### 13.3 工具执行管线

```text
模型建议
→ JSON Schema 校验
→ 工具白名单与参数校验
→ Tenant/角色/数据范围校验
→ 当前业务状态与对象版本校验
→ 暂停/接管检查
→ L1/L2/L3 风险门禁
→ 幂等业务命令
→ 结果与审计
```

- L1：全部条件满足后调用与人工入口相同的应用服务。
- L2：只创建包含对象快照和版本的 ApprovalRequest；批准后重新校验当前状态，再执行原子业务命令。
- L3：只创建 WorkItem 和材料摘要，不生成可自动执行的工具调用。
- 人工专属财务动作不进入 Agent 写工具集合。
- **暂停/接管检查**（V13 ControlGate）：`assertWritable` 联合检查 HUMAN_TAKEOVER（M3）与三范围 PAUSED——CONVERSATION(conversationId)、OWNER(ownerAccountId，经 `ConversationContextQueryService`)、AGENT(AgentScopeConstants 预置 UUID)；任一命中返回 409 STATE_CONFLICT。只读工具（query-context/wiki-index/wiki-read-pages）不经过 ControlGate。`agent_control` 表（FORCE RLS，部分唯一索引防重复 PAUSED）存储暂停记录，`AgentControlQueryService`（`agentbridge.api` @NamedInterface）提供 `isPaused(scopeType, scopeId)` 查询。
- 模型看到的是最小必要、已脱敏上下文；密钥、密码、跨 Tenant 数据和无权财务字段永不进入 Prompt。
- **tool_client（M4-4a / P018）**：Python Agent Runtime 通过 `tool_client` 模块调用 Java Tool API 的白名单端点（query-context、wiki-index、wiki-read-pages、reply-message、create-work-item、handoff-collection 与维修/追缴工具）。每次调用携带 `X-Agent-Run-Id`，写工具携带 `Idempotency-Key`（SHA-256 确定性生成，前缀 `agent-tool:`），使用现有 serviceAuth HMAC 签名，总超时 5 秒。错误映射为稳定结构化结果（SERVICE_UNAVAILABLE / UNAUTHENTICATED / FORBIDDEN / STATE_CONFLICT / INVALID_INPUT / IDEMPOTENCY_CONFLICT / KNOWLEDGE_EVIDENCE_INVALID / AGENT_PAUSED / HUMAN_TAKEOVER），不把原始异常交给模型猜测。tool_client 不自动重试，Runtime/Orchestrator 作为唯一重试决策层。
- **PostgresSaver Checkpoint（M4-4a）**：LangGraph Checkpoint 使用 `langgraph-checkpoint-postgres` 接入独立 `agent_runtime` 库（psycopg 3.3.4），独立初始化命令以 migration_role 幂等 setup 建表，服务进程不得持有迁移凭据；服务只以 agent_role 连接已准备的表。`/livez` 仅报告存活，`/healthz` 检查数据库身份、Schema 版本和必要 DML 权限；存储不可用返回 503，依赖 Checkpoint 的请求也返回 503。Checkpoint 只描述编排进度（RuntimeState TypedDict：当前节点/Subgraph、工具结果引用、审批恢复元数据），不保存业务事实。Checkpoint 丢失时将相关 Run 降级为人工处理，不从 Checkpoint 倒灌业务状态。
- **P010 有界对话上下文**：客服 Agent 的“记忆”由每次 Run 通过 Java `query-context` 从 `property_app.message` 权威事实读取最近 10 条消息实现，每条内容最多 500 字符且排除当前触发消息。历史只在当前 Run 的 Prompt 中使用，不写入 `agent_runtime` Checkpoint，不建立长期/语义记忆副本；Tenant/Community 隔离继续由 Java Tool API 强制执行。

## 14. 审计、日志与可观测性

### 14.1 AuditEvent 与技术日志分离

- AuditEvent 是不可变业务/安全事实，存于 PostgreSQL，面向有权限用户查询。
- 技术日志用于排错和运行监控，不替代 AuditEvent；日志默认 JSON，包含 `trace_id`、`correlation_id`、Tenant、运行单元、错误码和耗时。
- 日志不记录密码、Session、API Key、完整手机号、缴费凭据正文或未经脱敏的模型上下文。
- **P016-B04-D15 查询隐私：** Nginx 必须显式设置脱敏 access log 格式，保留必要运维字段（方法、无 query 的规范化路径、状态、耗时、请求关联 ID），不得记录 `$request`、`$request_uri`、`$args`、`$query_string` 或 `$http_referer`。部署 Review 须检查实际生效配置及样例日志，确保 keyword 不进入访问日志；不要求关闭全部访问日志。
- HTTP 请求、后台任务、Agent Run、工具调用、审批和领域事件沿用同一 `correlation_id`。
- P016-B01-C03 的成功派单与已分类失败尝试均需 AuditEvent，并与对应项目终态处于同一项目级事务。审计失败时项目不进入终态，批次协调暂停供原键恢复；不能记录“失败”来掩盖审计写入失败。
- **P016-B02-C03 内部账号操作：** `InternalAccountApplicationService` 在既有 `identity` 事务中直接追加成功 `IDENTITY` AuditEvent；账号/角色数据库变更、账号启停或密码操作的 Session 撤销与审计原子提交，审计写失败整体回滚。仅针对内部账号变更端点的已认证 ROLE 拒绝，以及应用层隐藏对象拒绝，通过适用的安全拒绝路径调用 `appendIsolated` 写 `SECURITY/REJECTED`，action 为 `INTERNAL_ACCOUNT_MUTATION_REJECTED`，objectType 为 `internal_account_management`、objectId 为可信 Community ID，subjectActorId 为被拒绝操作者，context 仅含契约 operationId；目标对象仍按既有 404 隐藏策略响应，拒绝审计持久化失败时返回服务端错误。拒绝事件不记录原始路径参数、请求体或密码。普通验证、旧密码错误、版本冲突不新增失败事件。
- C03 成功事件的 context 白名单仅包括 `changedFields`、`rolesAdded`、`rolesRemoved` 等非值摘要；状态转换放在 `fromState/toState`。显示名/手机号的新旧值、密码/hash/session、Session ID、完整请求体不得进入 AuditEvent。
- **P016-B02-C10 审计导出审计：** 每个已认证 ROLE-001 的导出请求追加 `OPERATIONS/AUDIT_EVENTS_EXPORTED` AuditEvent。context 只含 from/to、筛选字段名集合、结果和行数；不含 actorId/objectId 等筛选 UUID 值、审计行或文件内容。该事件记录写入成功后才提交 CSV 响应；记录失败时返回服务端错误且不发送文件。实现须保证响应体开始发送前审计已提交；不新增导出任务表、对象存储对象或 Migration。
- **P016-B02-C05 Case 审计：** Case 创建/认领/转派/关闭/重开分别记 `OPERATIONS/SUCCESS` 的 `AUDIT_EXCEPTION_CASE_CREATED/CLAIMED/REASSIGNED/CLOSED/REOPENED`，对象类型 `exception_case`，objectId 与 correlationId 为 Case ID。context 只含源 AuditEvent 引用、状态、处理人标识与关闭结论等白名单，不复制源 context 或个人信息；reason 使用 AuditEvent 独立 reason 字段并限 500 code point。成功变更与成功事件同事务；ROLE 拒绝/对象隐藏拒绝以 `SECURITY/REJECTED/AUDIT_EXCEPTION_MUTATION_REJECTED` 通过 `appendIsolated` 写入；写入失败返回服务端错误，且拒绝上下文不含客户端猜测对象 ID。校验、版本与状态冲突不追加拒绝事件。

### 14.2 最小运行观测

- Spring Boot Actuator 提供存活和就绪探针；就绪检查区分数据库、对象存储和 DeepSeek。
- DeepSeek 不可用只降低 Agent 自动化状态，不让核心人工 API 整体失去就绪。
- 看板展示任务积压、失败任务、Agent 暂停、审批积压和外部依赖状态。
- V1 先使用结构化日志与健康检查；Prometheus/OpenTelemetry 等外部平台在部署环境确定后评估，不作为首版强依赖。

## 15. 性能、可靠性与安全基线

### 15.1 性能

- 以 PRD 验收容量构造数据集，代表性非 AI API 的 P95 服务端响应目标不超过 1 秒，为网络和渲染保留余量以满足 2 秒可见结果。
- 列表、审计、欠费、工单状态和任务领取按真实查询建立组合索引；禁止无分页全表读取。
- Excel 校验、统计重算、模型调用和批量提醒进入 Worker；在线请求不等待它们完成。
- 首版不使用业务缓存；500 户规模下优先保证权限和一致性。只有压测证明需要时再引入缓存。

### 15.2 可靠性

- API、Worker 和 Migration 均支持安全重启；数据库是唯一业务事实来源。
- 外部依赖调用使用连接、响应和总时限；重试带抖动并有上限。
- 对象存储或 DeepSeek 失败时保留原业务状态，创建可见失败任务或人工待办。
- 每日自动备份 PostgreSQL 和对象存储元数据；比赛环境执行 `RPO ≤ 24 小时、RTO ≤ 4 小时`，交付前至少完成一次恢复演练并记录结果。

### 15.3 安全

- 所有公网流量使用 HTTPS；数据库、对象存储管理端口不暴露公网。
- 密钥只来自环境变量或部署平台 Secret，不进入 Git、镜像、前端和日志。
- 容器使用非 root 用户、只读根文件系统（需要写入的临时目录单独挂载）和固定镜像版本。
- 上传文件使用随机对象名、内容类型校验和下载时 `Content-Disposition`；不执行上传内容。
- 数据库应用角色最小权限，Migration、备份和运行角色分离。
- 依赖锁定并在 CI 执行依赖漏洞与密钥扫描；高危问题阻止发布。

## 16. 部署与环境

### 16.1 环境

| 环境 | 数据 | 用途 |
|---|---|---|
| local | 虚构数据 | 日常开发，Docker Compose 启动 PostgreSQL 和对象存储模拟实现 |
| test/CI | 每次隔离生成 | 单元、集成、契约、RLS 和 Migration 测试 |
| demo | 固定脱敏/虚构种子 | 比赛演示和人工验收，不与开发库混用 |

进入真实试点前必须增加独立生产环境、隐私授权、保留期限、备份恢复演练和正式安全 Review。

### 16.2 已确认比赛部署

- 一台 4 vCPU、8 GiB RAM、SSD Linux VM 作为容量起点，Docker Compose 运行 Nginx、API、Worker、Agent Runtime 和 PostgreSQL；业务文件使用私有 S3-compatible 对象存储，商务试点前重新评审数据库、对象存储与故障域。
- Web 与 API 通过同一域名；Nginx 将 `/api` 转发到 API，其余路径提供静态资源。
- 只有 Nginx 暴露 80/443；SSH 限制来源并使用密钥。
- 发布流程依次执行备份、Migration、API/Worker 滚动替换、健康检查和黄金冒烟；失败使用上一个不可变镜像恢复，数据库按已评审恢复方案处理。

**部署形态注记（2026-08-19，P003-M2-6）**：当前 `infra/nginx/nginx.conf` 的 `/api` 反代目标为 `host.docker.internal:8080`，这是 Windows/Mac Docker Desktop 的本地开发形态（Nginx 容器经宿主机回连宿主侧 API）；比赛部署（Linux VM 单机 Docker Compose，API 与 Nginx 同 Compose 网络）必须改为 compose 服务名 `http://server:8080` 并回归同源链路（八页全链路 + 登录 + 导入），改动仅部署配置，不涉及代码与契约。

云厂商、地域、域名、TLS 证书与具体 S3-compatible 提供商作为交付配置，在 Delivery Plan 中指定，不重新打开架构 Blocking。

## 17. 验证与统一命令

System Design 只规定验证能力，不在产品代码初始化前虚构可执行命令。代码初始化时必须在仓库根目录落地跨平台统一入口，并由 README、CI 和本文件共同引用同一组真实命令。Java 使用 Maven Wrapper，前端使用 npm Script，Python Agent 使用项目内隔离环境和锁文件；精确命令、patch 版本和依赖锁属于实现基线，不作为架构方案是否成立的替代证据。

**统一验证命令已落地（2026-08，P002-M1-5）**：`npm run verify`（日常：前端类型/Lint/构建/测试 + OpenAPI 契约校验 TEST-CON-001 + 生成 Client 一致性 TEST-CON-002 + Java `mvnw verify` + Python ruff/mypy/pytest）与 `npm run verify:security`（osv-scanner 依赖漏洞扫描 + gitleaks 密钥扫描）。README、CI（`.github/workflows/ci.yml`）与本文件共同引用，Quality Spec §18.4 同步。

验证范围至少包括：

1. Spring Modulith 模块依赖和无环检查；
2. Flyway 从空库升级及已发布版本升级；
3. Testcontainers 真实 PostgreSQL 下的事务、唯一约束和 RLS；
4. 内部账号、业主、维修、Worker 和 Agent 工具跨 Tenant 越权；
5. 工单、账单、催缴、争议和审批状态机；
6. 幂等重放、并发版本冲突、Worker 崩溃重领和外部依赖超时；
7. OpenAPI 校验和前端 Client 生成无差异；
8. Playwright 黄金场景及手机视口关键流程；
9. 备份恢复与 demo 环境冒烟。

## 18. Blocking 关闭记录

| 编号 | 决策事项 | 已确认方案 | 关闭依据 |
|---|---|---|---|
| `BLK-SYS-001`（Closed） | 主技术栈架构 | Vue 3 TypeScript、npm、JDK 17、Spring Boot 4.1.x、Maven Wrapper、Spring Modulith 2.1.x、MyBatis-Plus 3.5.x、Flyway、PostgreSQL 18.x、Python 3.13.12、LangGraph、FastAPI、Pydantic 与 HTTPX | 已由 ADR-004、ADR-007、ADR-009、ADR-011 及本文档确认；精确 patch、锁文件与兼容测试已由 P002 代码初始化冻结 |
| `BLK-SYS-002`（Closed） | 架构形态 | Java 模块化业务单体 + API/Worker；独立 Python LangGraph Agent Runtime；三个 Agent 不分别拆服务 | 已由项目负责人确认并形成 ADR-003 |
| `BLK-SYS-003`（Closed） | 多租户物理隔离 | PostgreSQL 单实例内分离 `property_app` 与 `agent_runtime`；业务库共享 Schema，显式 Tenant/Community 字段 + 应用校验 + `FORCE RLS`；Migration、应用和 Agent 角色分离 | 已由项目负责人确认并形成 ADR-009 |
| `BLK-SYS-004`（Closed） | 比赛部署拓扑与存储边界 | 单台 Linux VM + Docker Compose + Nginx；PostgreSQL 与应用容器同机但不暴露公网；文件进入私有 S3-compatible 对象存储。云厂商、地域、域名和证书属于部署配置 | 已由项目负责人确认并形成 ADR-012 |
| `BLK-SYS-005`（Closed） | 文件限制 | 报修 JPEG/PNG/WebP，10 MiB/张、最多 9 张；Excel 仅 `.xlsx`、10 MiB | 已由项目负责人确认并形成 ADR-012 |
| `BLK-SYS-006`（Closed） | 可靠性目标 | 比赛环境 RPO 不超过 24 小时、RTO 不超过 4 小时；每日备份，交付前做一次恢复演练 | 已由项目负责人确认并形成 ADR-012 |
| `BLK-SYS-007`（Closed） | 模型网关架构接入基线 | Model Gateway 独占官方 OpenAI-compatible API 与 `deepseek-flash`；结构化输出和 Tool Calling 必须经本地 Schema 与风险门禁；失败降级为人工任务。真实密钥下的图片、超时、限流和错误响应验证进入 Agent 实现门禁 | 架构边界已由已确认模型选择、Model Gateway 和 Agent Runtime 设计覆盖；联调证据不再作为 System Design Blocking |
| `BLK-SYS-008`（Closed） | 认证方案 | 同源服务端 Session + PostgreSQL Session + HttpOnly Cookie + CSRF；不使用前端持久化 JWT | 已由项目负责人确认并形成 ADR-012 |
| `BLK-SYS-009`（Closed） | 服务通信与中间件 | PostgreSQL Outbox + 数据库租约 + `SKIP LOCKED` + at-least-once + 幂等内部 HTTPS/REST；V1 不引入 Redis、RabbitMQ 或 Kafka | 已由项目负责人确认并形成 ADR-005、ADR-010 |

`BLK-SYS-001` 至 `BLK-SYS-009` 已全部关闭。精确依赖、锁文件、真实数据库集成和 DeepSeek 联调属于后续实现门禁，不再混入架构决策。部署供应商、域名、证书和备份工具属于 Delivery Plan 的交付配置。

## 19. Assumption 与后续边界

以下为不改变业务含义的保守假设，Review 时需确认或修订：

1. 比赛 demo 同一时间在线用户远低于 20 个内部账号与 1000 名业主联系人总量，不按突发公网流量设计自动扩缩容。
2. V1 只有 Web 端站内消息，不需要短信、微信、邮件或推送服务。
3. 比赛环境只使用虚构或脱敏数据，因此精确保留期限不阻塞比赛交付；真实试点前另做合规设计。
4. V1 已确认使用单 PostgreSQL 实例；不建设读写分离仍作为保守假设，备份不是高可用替代品。
5. V1 不引入 Redis、RabbitMQ 或 Kafka 已由 `ADR-005`、`ADR-010` 确认，不再属于 Assumption；达到 ADR 中的实测触发条件后再评审升级。

## 20. 编码就绪检查

    编码就绪：Not Ready

已确认：

- Project Context、V1 PRD、Product Design 和 Domain Model 均为 Active。
- 产品范围、页面入口、核心状态机、权限不变量、审计和幂等要求已经明确。
- 本文档已形成覆盖技术栈、模块、隔离、异步、文件、Model Gateway、测试和部署的已确认方案，并已完成独立 Review 转为 `Active`。

Blocking：

- `docs/06-api-contract.yaml`、`docs/07-ai-agent-spec.md`、`docs/08-quality-spec.md` 和 `docs/traceability-matrix.md` 尚未创建或激活。
- 统一验证脚本、产品代码、Migration 和自动化测试尚未初始化。

达到 Ready 的条件：

1. 按文档地图继续完成 API Contract、AI Agent Spec、Quality Spec 和 Traceability Matrix。
3. 在 Delivery Plan 中冻结部署供应商、域名、证书、备份工具和演练安排。
4. 为首个实现里程碑创建独立 ExecPlan，并通过完整编码就绪评审。

## 21. 外部依据

- [Spring Boot System Requirements](https://docs.spring.io/spring-boot/system-requirements.html)：Spring Boot 4.1 的 Java 与构建工具基线。
- [Python 3.13.12 Release](https://www.python.org/downloads/release/python-31312/)：Python 3.13.12 正式维护版本与发布日期（Agent Runtime 实际采用，uv standalone 最高支持）。
- [Spring Modulith Reference](https://docs.spring.io/spring-modulith/reference/index.html)：模块边界、结构验证和模块测试能力。
- [LangGraph Overview](https://docs.langchain.com/oss/python/langgraph/overview)：持久执行、Human-in-the-loop 与 Agent 编排 Runtime。
- [LangGraph Subgraphs](https://docs.langchain.com/oss/python/langgraph/use-subgraphs)：多 Agent Subgraph 与 Checkpoint 边界。
- [PostgreSQL Row Security Policies](https://www.postgresql.org/docs/current/ddl-rowsecurity.html)：RLS 默认拒绝、Policy 与绕过条件。
- [Vue with TypeScript](https://vuejs.org/guide/typescript/overview)：Vue 3、Vite、TypeScript 与 `vue-tsc` 官方工具链。
- [DeepSeek API 接入](https://api-docs.deepseek.com/)：官方端点和模型名称。
- [DeepSeek JSON 输出](https://api-docs.deepseek.com/guides/json_mode/)：结构化请求的格式要求。
- [Amazon S3 Presigned URLs](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html)：私有对象的时效访问和上传授权机制。

外部资料只用于验证技术能力，不替代本项目的产品、权限、状态机和验收事实。引入具体依赖时仍需检查许可证、版本兼容和安全公告。

## 22. Review 与转为 Active 的条件

- [x] 覆盖前后端、模块、认证、授权、租户隔离和数据访问。
- [x] 覆盖事务、幂等、并发、异步任务、文件和 Excel 导入。
- [x] 覆盖 Model Gateway、Agent Orchestrator、风险门禁和人工降级。
- [x] 覆盖性能、安全、审计、部署、备份和统一验证方案。
- [x] 项目负责人确认 `BLK-SYS-002`，形成 `ADR-003`。
- [x] 项目负责人确认 V1 不引入 Redis，形成 `ADR-005`。
- [x] 项目负责人确认单一 Vue 项目与三个 Web 端分区，形成 `ADR-006`。
- [x] 项目负责人确认 Vue 3 + TypeScript 前端技术栈，形成 `ADR-007`。
- [x] 项目负责人确认 Spring Boot 模块化 Java 后端与 MyBatis-Plus 数据访问技术栈，形成 `ADR-011` 并替代 `ADR-008`。
- [x] 项目负责人确认 PostgreSQL 18.x、业务/Checkpoint 数据库边界与共享 Schema RLS，关闭 `BLK-SYS-003` 并形成 `ADR-009`。
- [x] 项目负责人确认 Outbox、at-least-once、幂等内部 HTTP 与 V1 不引入 RabbitMQ/Kafka，关闭 `BLK-SYS-009` 并形成 `ADR-010`。
- [x] 将精确 patch、锁文件、真实数据库测试与 供应商模型联调归入实现门禁，关闭架构层 `BLK-SYS-001`、`BLK-SYS-007`。
- [x] 项目负责人确认其余 System Design Blocking。
- [x] 核心技术选择形成 ADR。
- [x] 与 Active Product Design、Domain Model 完成交叉校准。
- [x] 独立 Review 完成，未发现新增 Blocking。

## 22.1 独立 Review 结果

2026 年 8 月 6 日，opencode 受李彬委托代曾旭辉执行独立 Review，检查范围包括：全文与 `ADR-003` 至 `ADR-012` 逐项一致性，与 Active 的 Project Context、V1 PRD、Product Design、Domain Model 交叉校准，以及与 P001 ExecPlan 里程碑 4 验收条件的比对。已确认以下事实无冲突：

- 独立 Python LangGraph Agent Runtime、Subgraph、Java Tool API 与 L2 interrupt 恢复边界（ADR-003）。
- JDK 17、Python 3.13.12 与前端、后端、数据访问、数据库隔离、Outbox 通信、部署安全恢复基线（ADR-004 至 ADR-012）。
- PRD 容量与性能目标（500 户、1000 名联系人、20 个内部账号；95% 2 秒可见结果；Agent 请求 10 秒内显示状态）、超时规则（30 分钟接单、24 小时验收、24 小时审批过期）与 Domain Model 账单取消同事务语义均已在本文档落实。
- 财务领域 L2 仅允许 `ROLE-003` 审批等权限不变量已由 Active Domain Model 承载，不在此重复定义。

已顺手修正不改变既有架构决策的表述问题：技术栈表补齐 Agent Runtime 与 Agent HTTP 行的"（已确认）"标注；架构图中明确任务、事件与 Outbox 表位于 `property_app` 内。独立 Review 未发现新增 Blocking，本文档满足转为 `Active` 的条件。

## P017 模型网关与受理

T04 替换新工作对话的执行路径。Java 先提交受理、固化型号与目录，再签名通知 Runtime。在单轮内 Python 用统一 LangGraph 的 reason 和 execute_tool 节点经真实网关选择 TOOL 或 FINAL，执行后回到 reason。Java 工具端点逐次重验实际员工权限、活动轮、启用范围及参数；供应商请求发送前另走签名权限复核。Python 不持业务库凭据。前端轮询同一轮，Java 增量吸纳步骤和唯一终态。Runtime 终态短时保存在实例内，失联轮由 120 秒超时机制收口；显式重试另建轮。

T02 三个财务只读操作由 Java 处理，复用 T03 账单筛选和物业模块的主要责任人查询。引用绑定租户、小区、员工、登录实例、来源轮次与用途，通过认证加密保护。页面只在内存传递选择，调用原 getBill 前后均核对目标；导航地址不含账单 ID、引用或金额。

历史 T03 基线：工作对话的 T03 路径通过受签名的内部调用在 Python Runtime 本地识别已登记问法；没有外部模型发包。Java 从登录态查当前有效能力，在同一可重复读事务内按真实账单和物业绑定标识计算人数与未收。提交前受理键防重；成功提交后重新鉴权再返回财务数。原有逾期清单继续按既有业务定义筛选。

Java 与 Python 读取同一份型号能力目录。受理用共享锁固定型号，管理员启用通过检查的候选时用排他锁。统一网关开启时，三条既有业务图及助手通过共同的协议适配器和 HTTP 传输；旧 DTO 在入口转换，原重试预算、默认型号及输出校验继续适用。探针和业务工具各自验证本用途所需的能力。

派单建议由独立 Python 图产生类型化决定，Java 在持久化决定后读取权威工单与人员数据。每次外发均核授权和固定消息模板。处理进程重启后可以从下一次待决定或待执行的只读步骤继续；可能已发送的尝试超时后以结果未知收口。

确定性的员工候选查询使用一个受权一致性快照，无需模型。两步 AI 对照的业务许可在 Java 领取实际尝试时固定；图声明规范化消息和一项允许的布尔信息，网关独立核准发送的精确字节。Runtime 还对受保护请求核对本实例配置指纹；配置提升跨节点失配时保持现有设置。

助手 complete 仅接受固定用途、受理绑定及受限参数（布尔观察或公开题号）。登记模板分别在进入适配器和网络发送前重建并校验；调用方不能提交任意请求作为许可；原业务使用专门的兼容入口。部署绑定基于实际实现的 Python 语法树、关键运行依赖、已配置的发布代次与原有路由／型号能力。可独立管理部署证明密钥。可选排空路由仅供截止前已受理且有固定指纹的旧任务：主节点先验用途和可用性，旧节点须再验完整匹配，只在一个确定目标发送一次。

**T04.1 隔离财务演示的许可。** 仅使用隔离演示库和合成数据。在既有财务/Loop 范围及实时权限核验之上，Java 分别以 `P017_CHAT_HISTORY_SCOPES` 控制保存与本人展示、`P017_CHAT_CONTEXT_SCOPES` 控制 DeepSeek 历史外发。默认两项均空。只开保存可展示，只开外发不能读取或落库服务端历史。两项同时开启才允许发送经验证的最小投影。Java 处理身份和来源归属，Runtime 在模型调用前复核许可。中途撤销外发后阻止后续带历史的发包，本地可见性继续按保存范围和当前读权判断。标题、摘要、工具轨迹不能绕过同一许可。

终态反馈和诊断绑定原轮、本人与登录实例。页面核对后端当前有效角色的摘要，角色变化时清除已显示的旧对话和定位。历史与实时轨迹均使用现有隔离和到期规则。模型调用明细在签名进度验证后异步写入，诊断以 Runtime 报告的执行次数和已落库的明细分别显示。

一期员工次数由 Java 在实际受理前计数。会话工具次数由 Java 在有权执行的首次工具尝试时计数，后续失败仍保留计数。进度携带有限的模型审计记录，响应签名绑定本次请求并由 Java 核验。

**P017-T05 运营只读工具目录升级。** `config/staff_tool_catalog.json` 由 `staff-query-tools-v1` 升为 `staff-query-tools-v2`，新增 `ops.audit.query`（ROLE-001）与 `ops.approval.query`（ROLE-001/003）两个只读工具，`maxToolSteps` 仍为 6。Java `StaffToolCatalog`、Runtime `catalog.py`/`contracts.py`、OpenAPI 逐工具路径与前端标签必须同提交原子变更，任一缺失即目录 fail-closed 不可用。工具执行仍走既有校验链（Runtime 目录过滤 → Java `catalog.validate(role, toolId, args)` → `authority.authorize/recheck` → RLS）；`AuditEventQueryService`/`ApprovalRequestApplicationService` 按 D8 显式接收 roles/operatorId，工具分支传入轮次角色与 actorId，复用既有 SQL，不写新全量查询。内部新增 `/internal/agent-tools/staff-query/ops.audit.query` 与 `/internal/agent-tools/staff-query/ops.approval.query` 两个只读端点；审计结果排除 SECURITY 域，审批不提供 `actionType` 筛选。
**P017-T06 审计异常处置工具。** 目录升为 `staff-query-tools-v3`，新增 `ops.audit_exception.query`（仅 ROLE-001）与内部端点 `/internal/agent-tools/staff-query/ops.audit_exception.query`。新增 Modulith 公共只读端口 `operations.api.StaffAuditExceptionQueryPort`，由 `AuditExceptionCaseServiceImpl` 显式接收 `(roles, operatorId)`；仓储/Mapper 增加 `excludeSecurity` 条件（`countPage` 按需联表），工具分支强制排除 SECURITY 源事件，页面路径默认不排除、语义不变。`readableDigests()` 同时兼容 v1/v2 历史抽屉，旧目录会话追问继续 fail-closed。
**P017-T08 客服只读工具与多角色并集。** 目录升为 `staff-query-tools-v4`（8 个只读工具，`maxToolSteps` 仍 6），新增 `wo.work_order.overview` 与 `cs.conversation.overview`（均 ROLE-001/002）及各自内部端点。新增 Modulith 端口 `workorder.api.StaffWorkOrderQueryPort` 与 `customerservice.api.StaffConversationStatsPort`，端口内再次断言角色仅 001/002，并复用 `WorkOrderApplicationService`/`ConversationApplicationService` 既有只读查询与白名单投影（不含业主、房号、描述、维修员、会话正文/标识）。Migration V48 为 `assistant_finance_chat_turn` 增加 `loop_roles text[]`（回填 `ARRAY[loop_role]`；expand 阶段允许旧实例写 NULL，读取回退主角色，收紧留待后续 contract Migration）；轮次受理记录角色并集，`LoopTurnAuthority`/`LoopTurnStore`/`StaffQueryHistory` 以"当前角色包含全部受理角色"过滤轮次与历史，`StaffToolCatalog.permitsAny` 与工具分支的"工具允许角色子集"共同保证只读边界。Runtime `TurnInput.roles` 与 `ToolCatalog.for_roles` 按并集装配工具，提示词展示多角色；旧请求缺 `roles` 回退 `[role]`。

**P017-T09 财务只读明细与 P017-T10 看板/制度检索。** 目录继续升为 `staff-query-tools-v5`/`staff-query-tools-v6`（最终 13 个只读工具，`maxToolSteps` 仍 6，Runtime `_File.tools` 上限由 8 调至 16）。T09 新增 `fin.bills.query`/`fin.arrears.query`/`fin.charge_standard.query`（ROLE-001/003）与 Modulith 端口 `billing.api.StaffBillingQueryPort`；实现复用 `BillingApplicationService.listBills/listArrears/listChargeStandards` 与 `ChargeStandardAdjustmentService.listHistory`，固定前 20 条、账期成对且 ≤31 天、调价历史仅前 10 个标准的最近一条，不写新 SQL。T10 新增 `ops.dashboard.overview`（仅 ROLE-001）与 `kb.article.search`（仅 ROLE-001）：`operations.api.StaffDashboardQueryPort` 复用 `DashboardQueryService`/`DashboardOperationsService`，两者增加显式 `roles` 重载，避免内部工具无 SecurityContext 时指标失效；知识检索直接复用 `knowledge.api.KnowledgeSearchService.searchPublished`。`StaffToolCatalog.readableDigests()` 保留 v5/v4/v3/v2/v1 历史摘要；OpenAPI 五个内部端点、Client、Runtime facts/demo/prompt 与前端标签同批更新。

## 23. 修订记录

- 2026-09-20：增加 P012 uni-app 小程序增量架构、目录、transport 与 Session/CSRF PoC 门禁；现有 Web、后端和 Agent 边界不变（v1.1.0）。

- 2026-08-06：依据 Active Project Context、V1 PRD、Product Design、Domain Model、ADR-001 和 ADR-002 创建 Draft v0.1.0；形成模块化单体、共享库 RLS、多层授权、PostgreSQL 持久化任务、S3-compatible 文件、统一 Model Gateway、单机 Docker Compose 部署等推荐方案，登记八项 System Design Blocking。
- 2026-08-06：项目负责人确认独立多 Agent Runtime；创建并激活 ADR-003，将架构修订为 Java 模块化业务单体加 Python LangGraph Agent Runtime，补充 Subgraph、内部 Tool API、Outbox + HTTP 通信及消息中间件延后条件，形成 Draft v0.2.0。
- 2026-08-06：项目负责人确认 JDK 17 与 Python 3.13.14，创建并激活 ADR-004；补充 Redis 各候选用途、V1 替代方案与引入触发条件，形成 Draft v0.3.0。
- 2026-08-06：项目负责人确认 V1 不引入 Redis，创建并激活 ADR-005；将 Redis 从通信中间件 Assumption 中移出，保留 Outbox + HTTP 与 RabbitMQ/Kafka 取舍为 `BLK-SYS-009`，形成 Draft v0.4.0。
- 2026-08-06：项目负责人确认一个 Vue 工程承载 `/admin`、`/repair`、`/owner` 三个路由与布局分区，创建并激活 ADR-006；补充 Principal、授权、共享代码和跨端状态同步边界，形成 Draft v0.5.0。
- 2026-08-06：项目负责人确认 TypeScript 更利于多端 OpenAPI 契约和 AI Coding，创建并激活 ADR-007；确认 Vue 3、Vite、Vue Router、Pinia、Element Plus 与 npm，补充严格类型和生成 Client 约束，形成 Draft v0.6.0。
- 2026-08-06：项目负责人确认 JDK 17 + Spring Boot 4.1.x、Maven Wrapper、Spring Modulith 2.1.x、JPA/Hibernate 和 Flyway，创建并激活 ADR-008；补充 Java 模块、数据访问与 Migration 工程约束，形成 Draft v0.7.0。
- 2026-08-06：项目负责人确认 PostgreSQL 18.x、单实例双逻辑数据库、共享 Schema、显式 Tenant/Community 字段、应用授权与 `FORCE RLS`，创建并激活 ADR-009，关闭 `BLK-SYS-003`，形成 Draft v0.8.0。
- 2026-08-06：项目负责人确认 PostgreSQL Outbox、数据库租约、`SKIP LOCKED`、at-least-once、幂等内部 HTTPS/REST 与 V1 不引入 RabbitMQ/Kafka，创建并激活 ADR-010，关闭 `BLK-SYS-009`，形成 Draft v0.9.0。
- 2026-08-06：项目负责人将 Java 数据访问方案由 JPA/Hibernate 调整为 MyBatis-Plus；创建并激活 ADR-011，替代 ADR-008，保留 Flyway 与 PostgreSQL `FORCE RLS` 边界，形成 Draft v0.10.0。
- 2026-08-06：按项目负责人“当前只确定系统架构”的边界，移除架构文档中的虚构验证命令，将精确 patch、锁文件、真实数据库测试与 MiMo 联调下沉为实现门禁；关闭 `BLK-SYS-001`、`BLK-SYS-007`，形成 Draft v0.11.0。
- 2026-08-06：项目负责人确认部署拓扑、文件限制、RPO/RTO 与服务端 Session 方案；创建并激活 ADR-012，关闭全部 System Design Blocking，完成与 Active Product Design、Domain Model 的交叉校准，进入 Review v0.12.0。
- 2026-08-06：opencode 受李彬委托代曾旭辉完成独立 Review，未发现新增 Blocking；顺手修正技术栈表标注与架构图任务表归属表述；文档转为 Active v1.0.0。
- 2026-08-12：M1/P002 落实后的版本基线同步：Python 3.13.14 → 3.13.12（Agent Runtime 实际采用，uv standalone 最高支持，见 ADR-004 修订记录）；§17 统一验证命令回填为已落地命令（`npm run verify` / `verify:security`）；ADR-007/009/011 精确版本锁定补充。
- 2026-08-19：§16.2 补 Nginx 部署形态注记——本地开发（`host.docker.internal:8080`）与比赛部署（compose 服务名 `http://server:8080`）差异与回归要求（v1.0.2，P003-M2-6）。
- 2026-09-03：§10.2 M8-3a 来源 SPI 冻结——`FailedTaskSourceHandler`（sourceType/findSource/submitRetry）和 `FailedTaskRetryResultService`（recovered/failed）接口契约；operations 只依赖自己的 API/SPI；V24_2 Migration 规范（v1.0.3，P009-M8-3a）。
- 2026-09-09：P010 客服上下文边界——明确“记忆”复用 Java 权威消息事实，以最近 10 条、单条 500 字符的有界上下文进入本次 Prompt，不新增 Runtime 长期/语义记忆或 Checkpoint 业务副本（v1.0.4）。

- 2026-09-12：P010 Runtime 边界修复（v1.0.5）——初始化进程与服务凭据分离，Runtime 配置白名单与专属环境文件，增加真实就绪检查及存储不可用 503。
- 2026-09-14：P010-12 Review follow-up（v1.0.6）——冻结到期扫描/缴费的 `Bill → PaymentPromise` 单向锁序、乐观更新结果检查及关联 WorkItem 自动完成语义。
- 2026-09-28：明确 V1 管理端和报表自然日统一使用 `Asia/Shanghai`，不引入 Community 时区配置（v1.1.1，P016-B01）。
- 2026-09-28：负责人批准 P016-B01-C03 六项批量分派技术/体验决定；新增两张批次/项表、Tenant/Community FORCE RLS、24 小时保留、批次锁续跑、逐项事务/审计原子性和性能验证要求（v1.1.2）。
- 2026-09-29：负责人批准 RUNNING 批次及项不清理、COMPLETED 后 24 小时清理；补入 `expires_at` 起算与长期 FailedTask 保留风险。其余异步失败映射/恢复、租约和完成 SLA 仍处 Review（v1.1.4，P016-B01-C03）。
- 2026-09-29：负责人确认最终失败任务与批次关联、复用既有 Retry、批次不设完成 SLA；明确 30 秒租约及头行锁单飞为验证门禁，独立 Review 通过并转 Active（v1.1.5，P016-B01-C03）。
- 2026-09-29：负责人接受批量 reason 生命周期规则：WorkflowTask payload 暂存逐项 reason 并于批次完成事务清除关联任务中的原文；未完成任务可无固定期限保留，管理端任务摘要、日志、错误和 AuditEvent context 不得暴露原文；更新 §8.2 批量事务/持久化边界（v1.1.6，P016-B01-C03）。
- 2026-09-29：确认 C03 WorkflowTask payload 清理需写入最小 tombstone 并与批次 COMPLETED 原子提交；验收增加重投幂等与事务回滚断言。实现验证发现最大尝试后的 FailedTask 被通用重试上限拒绝，登记 C03-BLK-RETRY-001（v1.1.7）。负责人随后批准仅批量派单最多 3 次独立人工 Retry；增加 V27、TaskHandler 白名单策略、服务端次数门禁与失败任务页计数显示（v1.1.8，ADR-019）。
- 2026-09-28：负责人选择转异步 Worker；记录复用 workflow_task 的原子入队、租户 RLS 与逐项事务提案，并登记通用 Worker 最终失败恢复未决；本文转 Review（v1.1.3，P016-B01-C03 性能复审）。
- 2026-09-29：B01 Phase 5.5 验收完成；全量门禁发现 workorder↔workflow 模块环后按方案 Z 解环——批量派单的任务平台需求改由 `workorder.api.BatchAssignmentTaskPort`（workflow 实现）声明、TaskHandler 归 workflow 并经 `workorder.api.BatchAssignmentExecutionPort` 回到 workorder 执行，依赖保持 workflow → workorder.api 单向；§7.3 实施状态、租约与清理边界同步更新（v1.1.9，P016-B01-C03）。
- 2026-10-02：负责人通过 P016-B02-C03 Child Spec Review；校准账号变更拒绝事件的 subjectActorId 为被拒绝操作者，与 SECURITY 本人可见裁剪一致（v1.1.11）。
- 2026-10-02：按负责人批准的 C06 规则，要求手机号 principal 对应的全部持久化 Session 删除参与 OwnerAccount 更新与 AuditEvent 的同一事务，避免 Session Repository 独立提交破坏回滚语义（v1.1.12）。
- 2026-10-02：C09 §10.6 确定 operations 公告事实源、workflow 异步处理与终失败原子回写、独立 batch/item FORCE RLS 存储、正文单份保存及无 Agent/Conversation/Collection 发送路径（v1.1.13）。
- 2026-10-03：按负责人确认修订受众端口方向：窄端口声明于 operations.api、identity/property 分别实现，operations 不反向依赖这两个模块，避免现有依赖环（v1.1.14）。

- 2026-10-03：新增 C10 同步审计 CSV 响应和审计先提交约束；导出不使用对象存储、临时文件或 Migration（v1.1.15）。
- 2026-10-03：C05 设计传播：operations 负责 Case 当前态，预留 V29 复合外键/FORCE RLS；冻结显式状态操作、If-Match 版本优先、状态合法时的 no-op、成功审计原子提交及拒绝审计独立事务，不引入 Agent/批量路径（v1.1.16）。
- 2026-10-03：B03 增加服务端固定模板映射预检和 ROLE-001 导入历史读取边界：预检内存处理、不建批次/任务/文件；上传前再次验证固定模板；历史只读白名单元数据与全量状态计数，不改现有导入留存（v1.1.17）。
- 2026-10-04：按 ADR-020 将映射预检改为允许容器临时目录在请求期间缓冲；成功/失败响应结束后清理，不进入持久卷或对象存储，不调整全局 multipart 内存阈值（v1.1.18）。
- 2026-10-04：补充 P016-B04 客服转工单公开模块应用端口/单数据库事务约束及知识文件导入私有存储、扫描前置、失败补偿、DRAFT 原件 90 天清理边界；未决定物理模型、扫描产品或 sync/async 实现（v1.1.19）。
- 2026-10-04：B04-D20 将幂等记录保留期固化为统一 24 小时（与审批过期对齐），§9.1 由“待 API Contract 和 Quality Spec 确定”改为已定口径并引用统一策略；同步 OpenAPI 通用约定与 Quality Spec（v1.1.20）。
- 2026-10-04：按负责人指示落实 B04 建议：§9.1 明确可信 Tenant/actor/operationId/客户端 Key 幂等语义域，要求适配现有 `(tenant_id,key)` 唯一键；§7.3 固定 D18/D24 原始请求指纹比较约束；§14.1 要求 D15 使用排除 query/Referer 的脱敏 Nginx access log；未预设 Migration（v1.1.21）。
- 2026-10-07：按负责人批准的 ADR-021，为 P016-B04 07.b 增加 `customerservice` 专用只读组合查询例外；限定查询事实、集合谓词、可信 Tenant/Community、FORCE RLS 与同一只读 `REPEATABLE_READ` 快照，明确不授权 Migration、索引或其他 Candidate 扩展（v1.1.22）。
- 2026-10-08：新增 ADR-022，冻结数据库连接不可用时 Filter/MVC 两层统一 503 Problem Details、异常分类和响应提交边界；验证要求纳入 Quality TEST-REL-005（v1.1.23）。
- 2026-10-08：按完整套件故障注入结果，将事务回滚基础设施异常与 PostgreSQL `57P` 管理端终止纳入 503 分类，同时明确查询取消 `57014` 不升级；全量 Java 验证 923/923（v1.1.24）。
- 2026-10-08：传播11.b负责人B01～B03批准设计：Phase3搜索优先，category精确输入/本页建议，共谓词/稳定分页/只读REPEATABLE_READ/安全错误；热门operation等Deferred，搜索未实施、Coding Ready未批准（v1.1.25）。

- 2026-10-09：23.b Changes Required：86→91，全部writer长度重算及7模块口径；新增明确物理清理待复审设计、期限与责任，不改Schema/旧writer（v1.1.27）。
- 2026-10-09：负责人二轮 Review 确认 B04-D33～D36：快照清理方案转原则批准（含配置缺失安全失败、5 分钟在线 DB 目标≠WAL/备份擦除边界）；91 字符/writer 隔离方向确认，C8/R1～R6 运行结果归实施期（v1.1.28）。
- 2026-10-11：传播 B04-D37 演示范围决定（21.b 不集成恶意软件扫描，仅 ROLE-001 可信文件，公开生产另行安全评审），§11.3 同步演示边界（v1.1.29，补记）。
- 2026-10-11：21.b 实施设计定稿——§11.3 冻结 PDFBox 3.0.8 + commons-logging 1.3.5 依赖、子进程隔离参数（-Xmx192m/96m Metaspace、8 秒解析墙钟、15 秒总预算、200 页/10 万字符/1 MiB 输出、DOCX 膨胀比 0.01/条目 8 MiB/文本 8 MiB/1,000 条目预扫描）、`knowledge_import_credential` + `knowledge_article_source` 两张新表、claim/完成/失败/补偿事务边界与晚到 PUT/崩溃对账恢复次序、同步导入性能 PoC 结论；替代此前"待负责人确认"的建议数值。正式 Migration、依赖引入与业务编码仍待实施授权（v1.1.30）。
- 2026-10-11：21.b 编码前定向修正（负责人原则认可后的独立检查三项）：① 孤儿对象防护——`object_pending` 重定义为保守语义并新增 `pending_since`，冻结"先标记后上传"不变量（PUT 前必须持久化 `object_pending=true`），PUT 后崩溃行永不满足重 claim 条件；补偿删除增加 120 秒时间门控关闭"补偿 DELETE 后晚到 PUT 重建对象"窗口；同键请求统一判定优先级链与完成状态未知判定顺序。② 来源表 `article_id` 改双域复合外键 `(tenant_id, community_id, article_id) → knowledge_article(tenant_id, community_id, id)`（Migration 纯新增候选键，forward-only），`UNIQUE(article_id)` 保证 1:1。③ 失败重放语义——成功重放 201，失败重放返回与首次相同的错误状态码 + `Idempotency-Replayed` 头，不返回 201；OpenAPI 同步 v1.1.44（v1.1.31）。
- 2026-10-11：M1 授权前两项恢复设计修正：① 防误删已提交原件——完成事务 0 行后禁止无条件删除对象，先重读凭据行解析实际提交结果（COMPLETED 保留并重放 / FAILED 保留交补偿 / PROCESSING 交对账），删除入口唯一化为补偿任务且以"先删后解除"顺序 + 条件更新资格（`status='FAILED' AND object_pending=true AND 宽限期`）执行；② 中断快照——对账转换写入合成 `IMPORT_INTERRUPTED` 500 快照（明示未生成草稿、不虚构首次响应），同键重放该错误且不得空响应或 201；③ 120 秒宽限期改为诚实边界表述（依赖终止假设链：总预算强杀 + MinIO 客户端显式超时 + 启动恢复扫描；无法确认旧 PUT 已终止时不得解除 `object_pending`）。OpenAPI v1.1.45（v1.1.32）。
- 2026-10-11：M1 Migration 来源追溯字段定为 `import_claim_token UUID NOT NULL`，保存成功处理代次的 `claim_token`；不依赖 24 小时清理的凭据行，保留长期追溯语义（v1.1.33）。

- 2026-10-12：按负责人23.c D1～D4设计决策定向传播：规范化/历史重放唯一分支、持久回源及端口/来源/事务/清理；两项Major修订待独立复审，未授权业务编码或运行验证。
- 2026-11-20：v1.1.41，补充统一协议适配器、受理绑定及分步恢复的服务边界。
- 2026-11-20：v1.1.42，登记员工规则查询、语义许可及部署绑定的本轮变更。
- 2026-11-20：v1.1.43，补齐 P017 同终点验收、制度对照、回执恢复与滚动发布的本轮口径。
- 2026-11-22：v1.1.47，登记有限演示范围的双许可与发送前核权。
- 2026-11-23：v1.1.48，记录共享 JDBC Session 在 Java 滚动发布中的保留和到期规则。
- 2026-11-24：v1.1.49，P017-T05 目录升级 v2，新增审计/审批两个只读工具与内部端点，D8 显式角色/操作者入参复用既有 SQL。
- 2026-11-24：v1.1.50，P017-T06 目录升级 v3，新增审计异常处置工具、只读端口与 SECURITY 源事件排除；兼容 v1/v2 历史抽屉。
- 2026-11-25：v1.1.51，P017-T08 目录升级 v4，新增工单/会话只读端口与端点；V48 `loop_roles` 支持多角色并集与全角色存续校验。
- 2026-11-25：v1.1.52，登记 P017-T09/T10 目录 v5/v6、财务明细/看板/知识工具、显式 roles 重载与工具上限 16。
- 2026-11-26：v1.1.53，P018 Phase 0 传播——登记 LLM 原生 Wiki 数据层（`V49+`）、V30 1:N 单一清理归口、受控两步目录检索与 `KNOWLEDGE_CURATION` 独立网关故障域/模板（[P018 Spec](plans/completed/P018-llm-wiki-knowledge-spec.md)、`ADR-024/025`）。
- 2026-11-26：v1.1.54，P018 Phase 1 Ticket 03 实施——Python 客服图落两步式 Wiki 导航、`QuotaEnforcingGateway`/`RunQuotaTracker`（客服 `calls=4, input=16000`）与 `reply_message` TOCTOU 条件边；`tool_client` 端点与 409 错误分类同步更新。
- 2026-11-26：v1.1.55，P018 Phase 1 Ticket 04 实施——V50 来源回填、导入/90 天清理单一归口 `knowledge_source_document`、`curation-sources` 与 `outbound-settings`；Python 策展独立令牌桶/熔断、60s `http_timeout` 与封闭模板。澄清 `client.py` 属 P017 `_PROFILE_SOURCES`，部署指纹随本票代码变更合法更新，`staff_templates.py` 未修改且回归测试通过。
- 2026-11-26：v1.1.56，P018 Phase 1 Ticket 05 实施——V51 策展作业 `request_hash`/`request_json`/日额度索引；异步 `curation-jobs` 受理、90 秒续约 Worker、8k-12k 分块、Java 严格输出校验、整作业原子 `IN_REVIEW` 落库与 `CONFLICT_SKIPPED`。

## 27.d 催缴批量编排（2026-10-18）

V33新增collection_reminder_batch/item保存双域批次、原发起人、规范请求哈希、父批、固定节点、逐项安全结果和消息/审批ID；两表FORCE RLS及双域复合约束，不保存消息正文，不引入额外生产依赖。资源保护每批最多100个明确任务，查询最近20批及单批全部项。批次元数据随审计保留，无新增清理周期。

collection内部TaskHandler复用既有workflow.api（与daily_scan相同依赖方向），payload仅batchId/schemaVersion。登记批次/项/审计/任务同事务，逐项处理独立事务、项锁→billing公开端口账单行锁→既有房屋事务锁→任务重读，租约重领仅续PENDING。OWNER_WEB通过customerservice公开端口在同一数据库事务创建消息，禁止新增网络发送系统；发送前按锁内当前账单事实刷新尚未发送节点的确定性正文，避免部分缴费后重试沿用旧欠费金额；条件更新不得改写已发送/跳过/草稿或进行中节点。成功消息、提醒、逐项结果与审计原子提交。异常回滚后单独记录安全FAILED，基础设施错误可由既有任务恢复，耗尽后INTERRUPTED。D30复用原审批命令，不直接发送。

POST受理/重试以actor+双域+操作版本命名空间及规范hash去重，ON CONFLICT/FOR UPDATE串行化；批次幂等随元数据保留。retry新建关联批次且固定原节点，只处理失败/中断未处理项。每次执行重查欠费/暂停/争议/节点资格，不跨模块直查或直写billing/customerservice内部表。

## 27.d-S1 系统催缴通知会话（2026-10-18）

V34为conversation增加source（LEGACY/OWNER/STAFF/COLLECTION_REMINDER）及首次创建来源列，部分唯一索引保证同Tenant/Community/Owner/Unit至多一个COLLECTION_REMINDER会话；CHECK约束拒绝未知来源、无房屋的系统通知会话及不完整来源组合。approval_request增加requester_type（历史默认SYSTEM），供D30审批执行器判断可信发起来源。

customerservice新增CollectionNotificationConversationService公开端口：校验业主-房屋有效绑定→advisory xact lock（tenant/community/owner/unit）→JDBC行锁→复用/重激活/创建→SYSTEM+OWNER_WEB消息。行锁与唯一索引探测统一走JdbcTemplate（同事务刚插入的行在MyBatis selectList(... FOR UPDATE)下不可见），读取实体仍走仓储。WAITING_OWNER复用；RESOLVED重激活并审计；OPEN/WAITING_STAFF保守跳过且不写消息。消息幂等键为独立命名空间+业务键SHA-256，长度不超过idempotency_record.key(128)。

collection新增SendPolicy：既有claimAndSend保持EXISTING_ONLY；批量1/7/15与批量来源D30使用AUTO_CREATE并要求SystemNotificationOrigin（batchId+itemId或approvalId）。严格路径异常向上抛出，当前项事务整体回滚后由process外层独立记录FAILED；HUMAN_FOLLOWUP_PENDING记SKIPPED并保留可重试失败节点。D30仅STAFF且批次项approval_id匹配时自动建会话；扫描来源保持只读既有会话。Agent双层门禁：MessageSendService不发布系统通知会话事件，AgentRunRegistrationListener经ConversationAutomationEligibility二次拒绝登记。

## P018 LLM 原生 Wiki 底座、受控检索与策展故障域隔离（2026-11-26）

- **数据层与零扩展策略（`ADR-024`、`ADR-025`、`V49+` forward-only）**：在既有 `knowledge` 模块内扩展 `knowledge_article` 并新增 `knowledge_article_version`（含 I7 `BEFORE UPDATE` 不可变触发器）、`knowledge_section`、`knowledge_article_audience`、`knowledge_link`（含 `PROPOSED/ACTIVE/REJECTED`）、`knowledge_citation`、`knowledge_source_document`、`knowledge_article_source_link`、`knowledge_outbound_setting`、`knowledge_curation_job`、`knowledge_gap` 与 `knowledge_gap_occurrence`。全部新表强制 `(tenant_id, community_id)` 双域列、`ENABLE + FORCE RLS` 与按 `ADR-009 #8` 带双域前缀的复合唯一/外键约束；Phase 1 保持零数据库扩展（不装 `pg_trgm`、不引入 `pgvector`）。
- **V30 1:N 单一清理权威升级（对 §11.3 的演进）**：保持 `POST /api/v1/knowledge/documents/import` 向后兼容，新增 `POST /api/v1/knowledge/curation-sources` 复用同一 V30 子进程安全解析与 `knowledge_import_credential`；Phase 1 Migration 回填存量 `knowledge_article_source` 至 `knowledge_source_document` + `knowledge_article_source_link` 并冻结旧表，由 `knowledge_source_document` 作为唯一 90 天 MinIO 清理权威，`markOriginalDeleted()` 同事务删除 MinIO 对象并将有界 `extracted_text` 置 `NULL`；`knowledge_citation` 的已归档标记由 `knowledge_source_document.cleanup_status = 'DELETED'` 派生。
- **受控两步目录检索与安全隔离**：Phase 1 下线旧 `/internal/agent-tools/knowledge-search`，新增受 `ToolWhitelist(Set.of("CUSTOMER_SERVICE"))` 保护的 `/internal/agent-tools/wiki-index`（`FLAT/CATEGORIES/CATEGORY_PAGES`，>150 页或 >6000 token 自动切两级目录）与 `/internal/agent-tools/wiki-read-pages`（1～3 页，≤12,000 字，最多 1 跳 `ACTIVE` 摘要提示 ≤300 字）；`KnowledgeSearchService.searchPublished` 强制显式接收 `WikiScope`；管理端读接口与制度对照经 `InternalAccountQueryService.findActiveRolesInScope` 校验活角色并对 `ROLE-002/003` 屏蔽草稿与未授权内部页。`reply-message` 在 `IdempotentCommand` 前执行 `CUSTOMER_SERVICE + ANSWER` 非空 `sources` 与每条 `sectionId` 的 TOCTOU 复核（失败返 `409 KNOWLEDGE_EVIDENCE_INVALID`）；`AgentReplySource` 改为强类型 DTO 并由 `ConversationResponseAssembler.ownerMessage()` 裁剪业主端内部 `versionId/sectionId`。
- **策展编排与 Model Gateway 隔离**：`POST /api/v1/knowledge/curation-jobs` 校验 `knowledge_outbound_setting.curation_outbound_enabled`（关闭返 `403 EXTERNAL_SEND_DISABLED`）后返回 `202 Accepted`；Java 后台 Worker 持 `claim_token` 与 90 秒可续约租约分块调用 serviceAuth `POST /internal/runtime/knowledge/curate-chunk`（60 秒超时），全分块通过去重与确定性护栏后单一事务落库（任一分块失败整体 `FAILED` 零孤儿草稿）。`V51` 为作业补 `request_hash`/`request_json` 与日额度索引；受理按幂等键同载荷重放、异载荷 `409`，日额度默认 20 可配置（超限 `429`）。Worker 使用 `FOR UPDATE SKIP LOCKED` 抢占、每分块前续约，Java 侧再严格校验 `knowledge-wiki-draft-v1`；已有活跃工作修订版的目标页记 `CONFLICT_SKIPPED`，总页数 ≤20/章节 ≤200。`ModelGatewayClient._post()` 增加策略白名单上限约束的 `http_timeout`（策展最高 60 秒），新建完全独立的 `(curation_bucket, curation_circuit)` 与 `model_gateway/curation_templates.py`（不触碰 P017 `staff_templates.py`；`client.py` 按本票要求新增 `http_timeout`，P017 `deployment_proof` 回归测试保持通过，部署指纹随代码版本合法更新）；`RuntimeService` 正式接线 `RunQuotaTracker`（客服 `calls=4, input=16000`），`StructuredGateway.chat_structured()` 支持单次 `attempt_timeout`（`wiki_navigate` 8s/`max_retries=0`）。
