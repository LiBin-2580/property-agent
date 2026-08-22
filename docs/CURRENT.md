---
title: 当前项目状态
status: Active
version: 1.42.0
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-08-21
last_reviewed: 2026-08-06
source_of_truth_for:
  - 当前里程碑
  - 当前任务和下一步
  - 当前阻塞
  - 活跃执行计划
related_documents:
  - docs/00-index.md
  - docs/09-delivery-plan.md
  - docs/plans/completed/P001-full-project-documentation-system.md
  - docs/plans/completed/P002-m1-engineering-foundation.md
  - docs/plans/completed/P003-m2-identity-and-ledger.md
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
  - docs/decisions/ADR-013-internal-service-auth.md
---

# 当前项目状态

## 当前版本

物业 Agent 完整 V1 文档准备阶段。比赛交付日期为 2026 年 9 月 5 日，比赛后继续用于商务推广。

## 当前里程碑

P001 里程碑 3 至里程碑 6 均已完成，`docs/01-project-context.md` 至 `docs/09-delivery-plan.md` 全部 Active。2026-08-07 完成里程碑 7：创建 `docs/09-delivery-plan.md`（M1—M9 纵向业务增量拆分，含业务目标、前置依赖、范围、负责人、影响文件、API、Migration、交付物、自动检查、人工验收、回归范围与完成定义），项目负责人确认拆分、按业务纵向链路分工与 4 周排期，独立 Review 无 Blocking（修正 7 处一致性级问题并同步 Quality Spec/矩阵两处源头编号）；执行编码就绪评审（稳定文档全部 Active、链接与编号唯一、追踪矩阵 87 行 Ready、页面/状态机/API/Agent 权限一致、无未关闭阻塞级问题），创建首个实现 ExecPlan `P002-m1-engineering-foundation.md`（M1 工程底座，含代码初始化门禁）。当前进入 M1 实施阶段，核心编码以 P002 为入口开始。

## 当前负责人

- 项目、产品和技术负责人：李彬。
- 纵向业务功能负责人、核心 PR Review 和回归验证：曾旭辉。

## 已完成

- [x] 确认采用完整 V1 文档驱动体系。
- [x] 创建 P001 落地执行计划。
- [x] 初始化 Git 仓库，默认分支为 `main`。
- [x] 创建 `AGENTS.md` 和 `docs/PLANS.md` 治理规则。
- [x] 创建文档索引和当前状态框架。
- [x] 创建 Feature Spec、ExecPlan 和 Decision 模板。
- [x] 创建并验证项目级 `product-doc-driven-design` Skill。
- [x] 确认产品名称、交付日期、比赛与商务用途。
- [x] 确认采用前后端分离，具体技术栈延后到 System Design 评审。
- [x] 确认采用多租户逻辑底座，V1 单 Tenant 单小区。
- [x] 确认小米 `mimo-v2.5` 和 Web 产品形态。
- [x] 确认双人职责和 Git/PR 规则。
- [x] 完成里程碑 1 治理文档 Review。
- [x] 在 `AGENTS.md` 中加入 GitHub 成熟方案检索与复用规则，并保留许可证、安全、项目事实和技术门禁约束。
- [x] 精简 `AGENTS.md`，将固定前置加载改为最小入口加按需路由，并移除与索引、Skill 和 ExecPlan 重复的细则。
- [x] 完成 Agent 路由审计，为各类事实建立逐项权威来源映射，并增加跨类型任务和未知任务的兜底规则。
- [x] 确认采用 L1 自动执行、L2 人工审批、L3 人工处理的 Agent 风险分级，形成 `ADR-002` 并统一项目定位表述。
- [x] 确认直接用户、业务参与方式、痛点优先级、黄金场景、比赛成功结果和商业数字处理规则，Project Context 进入 Review。
- [x] Codex 受李彬委托代曾旭辉完成 Project Context 独立 Review；修正假设使用边界，确认无 Blocking 并转为 Active v1.0.0。
- [x] 确认业主入口、账单与缴费、报修验收、催缴、客服 Agent、角色权限、数据和容量八项 PRD 推荐方案。
- [x] 创建完整 V1 PRD Draft v0.1.0，建立角色、场景、功能、规则、NFR、验收和 Blocking 编号。
- [x] 确认并关闭 `BLK-PRD-001` 至 `BLK-PRD-008`，将结果传播到具体需求、业务规则和验收标准，V1 PRD 进入 Review v0.2.0。
- [x] 创建 GitHub 私有仓库 `LiBin-2580/property-agent`，配置 SSH `origin`；`zxh123456-source` 已接受邀请并获得 `write` 权限。
- [x] 建立仓库级 `.gitignore` 并完成敏感文件扫描，未发现真实密钥、Token、私钥或本地 `.env`。
- [x] 完成 V1 PRD 独立 Review，关闭财务领域 L2 审批权限冲突 `BLK-PRD-009`，将 PRD 转为 Active v1.0.0。
- [x] 完成 Product Design 与 Domain Model，确认工单终止、账单取消和 L2 审批生命周期规则，交叉校准后转为 Active v1.0.0。
- [x] 完成 System Design 独立 Review（opencode 受李彬委托代曾旭辉执行），未发现新增 Blocking，`docs/05-system-design.md` 转为 Active v1.0.0。
- [x] 创建 `docs/06-api-contract.yaml` Draft v0.1.0：123 个路径、140 个操作，覆盖管理端/维修端/业主端、后台任务管理入口与内部 Agent 工具/Runtime 契约；73 个 FR 全部显式引用，OpenAPI 3.1 规范校验通过；登记 `BLK-API-001` 至 `BLK-API-003` 与五项展示级假设。
- [x] 创建 `docs/07-ai-agent-spec.md` Draft v0.1.0：统一运行时策略与 L1/L2/L3 风险门禁、三个 Subgraph 规格（客服/维修/财务追缴）、Orchestrator 顶层路由与 US-010 黄金场景流转、工具权限总表、固定 eval 清单与效果指标、成本时延基线、模型/Prompt/Schema 版本管理；提出内部服务认证方案（HMAC + 时间戳 + Nonce）与催缴函草稿承载方案（DAY_30 提醒记录 `DRAFT_LETTER`）解决 `BLK-API-002/003`，登记 `BLK-AGT-001` 至 `BLK-AGT-005` 等待项目负责人确认。
- [x] 项目负责人确认 `BLK-AGT-002` 至 `BLK-AGT-005` 四项方案：服务间认证 HMAC 方案（创建并激活 `ADR-013`）、催缴函草稿承载方案、效果指标与成本时延基线、`send-reminder` 双入口语义；契约升级 v0.2.0 冻结 `serviceAuth` 描述与催缴函审批载荷（关闭 `BLK-API-002/003`，登记 x-resolved，OpenAPI 校验通过），AI Agent Spec 升级 Review v0.2.0。
- [x] 完成 AI Agent Spec 独立 Review（opencode 受李彬委托代曾旭辉执行），逐项校准 PRD、Domain Model、System Design、ADR-002/003/013 及 API Contract，未发现新增 Blocking；关闭 `BLK-AGT-001`，`docs/07-ai-agent-spec.md` 转为 Active v1.0.0。
- [x] 完成 API Contract 独立 Review（opencode 受李彬委托代曾旭辉执行），逐项校准 Active PRD、Domain Model、System Design、Agent Spec、ADR-002/003/013，确认权限、状态机、幂等、serviceAuth 全部一致，展示级假设 API-ASM-001~005 已确认；关闭 `BLK-API-001`，`docs/06-api-contract.yaml` 转为 Active v1.0.0。
- [x] 创建 `docs/08-quality-spec.md` Draft v0.1.0：建立 Definition of Done、测试层级与门禁、状态机/权限/Migration/Agent eval/异常降级测试责任、AC/NFR 到 TEST 的映射、人工验收流程与测试编号体系（TEST-IDN/IMP/KB/CS/WO/BILL/COL/AGT/SM/SEC/REL/PERF/CON/MIG/AGENT/E2E/UAT），登记 `BLK-QS-001` 至 `BLK-QS-003`。
- [x] 创建 `docs/traceability-matrix.md` Draft v0.1.0：73 个 `FR` 全部映射到 `BR`、`PAGE/FLOW`、`ENTITY/STATE`、`API`、`AGENT`、`AC`、`TEST`，并覆盖 10 个 `US` 与 14 个 `NFR`；全部“不适用”显式声明；登记 `BLK-TM-001` 至 `BLK-TM-003`（其中 `BLK-TM-002` 涉及三个无独立 AC 的 FR 处理方式，需项目负责人确认）。
- [x] 项目负责人确认 `BLK-TM-002`（2026-08-07）：`FR-WO-010`、`FR-OPS-004`、`FR-OPS-006` 采用人工验收与端到端抽查覆盖，不补充独立 AC。
- [x] Claude Code 受李彬委托代曾旭辉完成 Quality Spec 与 Traceability Matrix 独立 Review，未发现新增 Blocking；关闭 `BLK-QS-001`、`BLK-TM-001`、`BLK-TM-003`，矩阵 87 行状态更新为 `Ready`，两份文档转为 Active v1.0.0；里程碑 6 完成。
- [x] 创建 `docs/09-delivery-plan.md` Draft v0.1.0：把完整 V1 拆分为 M1—M9 纵向业务增量里程碑（工程底座、7 个业务增量、交付收尾），每里程碑含业务目标、前置依赖、范围、负责人、影响文件、API、Migration、交付物、自动检查、人工验收、回归范围与完成定义；登记 `BLK-DEL-001` 至 `BLK-DEL-003`。
- [x] 项目负责人确认（2026-08-07）：里程碑拆分、按业务纵向链路分工（李彬：基础与账单+催缴链路及 Agent 底座；曾旭辉：客服+报修链路）与 4 周排期；关闭 `BLK-DEL-002`，Delivery Plan 推进到 Review v0.2.0。
- [x] 完成 Delivery Plan 独立 Review（opencode 受李彬委托代曾旭辉执行）：73 FR/35 AC/10 US 全覆盖、状态机归属正确、API tag 与 TEST 编号引用有效、无 Blocking；修正 7 处一致性级问题，并同步修正 Quality Spec §19/§21 与 Traceability Matrix 两处源头编号（v1.0.1）；关闭 `BLK-DEL-001`，`docs/09-delivery-plan.md` 转为 Active v1.0.0。
- [x] 完成编码就绪评审（P001 里程碑 7）：稳定文档全部 Active、文档链接与编号唯一、追踪矩阵 87 行 `Ready`、页面/状态机/API/Agent 权限一致、无未关闭的阻塞级问题；仅剩实现门禁（`BLK-QS-002/003`、`BLK-DEL-003`）由 M1/P002 关闭。
- [x] 创建首个实现 ExecPlan `docs/plans/active/P002-m1-engineering-foundation.md`（M1 工程底座）：目录骨架、Docker Compose、Flyway 基线与 RLS 框架、三服务骨架、统一验证命令、CI、浏览器兼容性与性能基准冻结、serviceAuth 与 Model Gateway 最小验证；P002-M1-1 至 P002-M1-6 六个步骤。
- [x] 完成 P002-M1-1（仓库骨架与本地环境，2026-08-10）：按 System Design §5.1 建立 monorepo 目录骨架并补充 `.gitignore`；`infra/compose` 编排 PostgreSQL 18.4（property_app + agent_runtime 双库）、MinIO（RELEASE.2025-09-07，Docker Hub 社区版最后可用 tag）、Nginx（1.30.4-alpine，TLS 占位）三服务，`docker compose up` 全部 healthy；`scripts/start-local.ps1/sh` 一键启动脚本（90 秒健康检查超时，PowerShell 验证通过，Bash 待 CI）与 `.env.example` 本地变量就绪；发现并修复 nginx 健康检查两个问题（缺 healthcheck、localhost IPv6 解析）。
- [x] 完成 P002-M1-2（Java 后端骨架与数据库基线，2026-08-10）：`apps/server` 初始化（Spring Boot 4.1.0、Java 17、Maven Wrapper 锁定 3.9.9、Spring Modulith 13 模块注册、MyBatis-Plus 3.5.17、Argon2id、CSRF、Problem Details、健康检查白名单）；Flyway 基线 V1~V3（三角色与授权、Session 表、Tenant/Community 种子 + FORCE RLS）在 Testcontainers 空库与真实库均迁移成功；`TEST-MIG-001/004`（空库升级、RLS 不可绕过、agent_role 不可连接业务库）与 Modulith 结构验证全绿，`clean verify` 打包成功；真实库手工验证（未设上下文 0 行、设上下文见种子、agent_role 拒绝连接）通过；`.env.example` 补充应用/迁移角色变量；pg-init 改为创建三角色并将库 Owner 交给 migration_role（解决 `permission denied for schema public` 与缺 CREATEROLE 两个真实库问题）。
- [x] 完成 P002-M1-3（Web 前端骨架与生成 Client，2026-08-10）：根 npm workspaces + `.gitattributes`；`apps/web`（Vue 3.5.41 + Vite 7.3.6 + vue-router 4.6.4 + pinia 4.0.2 + Element Plus 2.14.4 按需引入，TS 5.9.3 严格模式 + ESLint 10 门禁）三端懒加载分区骨架与登录占位页，`vue-tsc`/ESLint/build 全绿，dev server 四路径 200；`packages/api-client` 用 @hey-api/openapi-ts 0.99.0 从 `docs/06-api-contract.yaml` 全量生成 16 文件（types/sdk/client，产物入 Git），`check:client` 落地 TEST-CON-002（正例 exit=0、契约变更反例 exit=1）。
- [x] 完成 P002-M1-4（Agent Runtime 骨架与 serviceAuth，2026-08-11）：`agent-runtime` 初始化（Python 3.13.12 + FastAPI + LangGraph 1.2.10 空图 + Model Gateway 最小客户端，uv 管理，ruff/mypy strict/pytest 全绿 21 个）；`serviceAuth` 契约两端落地（Python signing/verifier/nonce_store/audit 与 Java HmacServiceAuthFilter/NonceStore/双密钥注入，时间窗 ±5 分钟、Nonce 去重 ≥10 分钟、失败统一 401 code=UNAUTHENTICATED + 审计日志），TEST-CON-004 两端自动化通过（Python 11 个 + Java 9 个），跨服务手工冒烟通过（无头 401、Python 签名客户端 → Java 200、错误密钥 401、审计日志含 service_auth_rejected 且无密钥泄露）；Python 版本采用 3.13.12（uv standalone 最高支持，ADR-004 的 3.13.14 待 M1-6 冻结记录同步修订）。
- [x] 完成 P002-M1-5（统一验证命令与 CI，2026-08-12）：`scripts/verify.mjs` 跨平台单一验证入口（fail-fast，前端类型/Lint/构建/测试 + TEST-CON-001/002 + Java mvnw verify + Python ruff/mypy/pytest；`--security` 走 osv-scanner 锁 v2.5.0 + gitleaks 锁 v8.30.1）并冻结到 `package.json`（verify/verify:security/check:openapi）与 README；`.github/workflows/ci.yml` 按 Quality Spec §18 编排（verify/security 独立 job，统一引用 verify 命令，push main/PR 触发，任一阻塞失败阻止合并）；`docs/06-api-contract.yaml` 升级 v1.0.1（nullable 改 OpenAPI 3.1 type 数组、reset-password 补 4XX、YAML 缩进），生成 Client 同步更新（TEST-CON-002 通过）；修复 js-yaml 4.2.0 高危漏洞（GHSA-52cp-r559-cp3m/GHSA-5p4m-2wfm-xmqj，overrides 强制 4.3.1）；`.gitleaks.toml` 白名单仅含 6 个本地占位/测试假密钥；本地 `npm run verify` 全绿（前端 4 项、契约 2 项、Java 14 测试含 Testcontainers、ruff/mypy/pytest 21 个），`verify:security` 全绿（312 包无漏洞、19 提交无密钥）。CI 首个构建绿色待 PR 推送后确认。
- [x] 完成 P002-M1-6（冻结记录与里程碑验收，2026-08-12）：Quality Spec v1.1.0 冻结浏览器兼容性版本（Chrome/Edge 最新稳定版及上一稳定版，Chromium 151/150 基线）与性能测试工具/数据集基准（Grafana k6，数据集 500 户/1000 联系人/20 账号，阈值 P95≤1s/可见≤2s/Agent 10s），关闭 `BLK-QS-002/003`；Agent Runtime Python 版本 3.13.12 全仓库同步（ADR-003/004、System Design、AI Agent Spec、00-index、README、P002 正文）；新增 Model Gateway 真实 HTTP mock 网关连通测试（验证级别 mock，Python 23 用例全绿，真实密钥延后 M4）；System Design §17 统一验证命令回填、ADR-007/009/011 精确版本锁定回填、README/CURRENT/Delivery Plan/00-index 校准，SecurityContext 决策（A 方案：filter 验签后写认证）登记 P002 §13；M1 人工验收 A—D 全部通过（三服务健康检查、Nginx 同源代理四路径 200、Flyway V1~V3 + RLS 生效、serviceAuth 无签名 401/合法 200/错误密钥 401 且审计含 service_auth_rejected）；`npm run verify` 全绿；P001 归档到 `docs/plans/completed/`。M1 工程底座里程碑完成。CI 首个构建绿色待 PR 推送后确认。

## 进行中

- 2026-08-22 完成 P006-M4-1b（AgentRunDispatcher 与 RuntimeClient、状态回写）：V12_1 Migration（agent_run 移除 RLS，参照 workflow_task 先例，Dispatcher 跨租户领取）；ServiceAuthSigner（签名器，算法与 Python signing.py 一致，固定向量测试锁定）；RuntimeClient（submitAgentRun/getAgentRun/resumeAgentRun 三方法，5 秒超时，错误分类：RuntimeUnavailableException 瞬时 vs RuntimeBusinessException 业务）；AgentRunDispatcher（独立 @Scheduled fixedDelay=2000，双阶段：claimForDispatch→markRunning→submitAgentRun + claimForPoll→getAgentRun→markTerminal/extendLease，SKIP LOCKED + 租约/退避 + 终态只写一次）；ConversationProcessingStateUpdater（customerservice.api @NamedInterface，条件更新不经乐观锁）；AgentRunMapper 扩展（claimForDispatch/markRunning/claimForPoll/extendLease/markTerminal 原生 SQL）；AgentBridgeIntegrationTest 6 用例（claimForDispatch/claimForDispatchSkipsLocked/markRunning/markTerminal/expiredLease/extendLease）；MigrationTest 13 迁移 + agent_run 无 RLS 负向断言；InternalServiceAuthTest 12 用例（+3 ServiceAuthSigner）；ModulithStructureTest 通过（模块集合 16）；npm run verify 全绿（Java 119 测试、前端 4 项、TEST-CON-001/002、Python 23）。任务 spec：`tasks/P006-M4-1b-dispatcher-and-runtime-client.md`；验证证据：`evidence/P006-M4-1b-evidence.md`。下一步 P006-M4-2（Tool API 与 L1/L2/L3 门禁管线）。
- 2026-08-21 完成 P006-M4-1a（Migration V12 与 agentbridge 模块骨架、Run 登记服务）：Migration V12（agent_run 表 + conversation.processing_state 列，FORCE RLS + 两个唯一约束）；agentbridge 模块五层骨架（AgentRun DO/Mapper/Repository + @NamedInterface("api")）；AgentRunRegistrationService（幂等登记，registration_key 唯一约束兜底 + DuplicateKeyException 重查）；MessageSentEvent 事件类型（customerservice.api，依赖方向单向无环）；AgentRunRegistrationListener（@TransactionalEventListener BEFORE_COMMIT，同事务登记，Outbox 一致性）；customerservice 接线（publishMessageSentAndSetProcessing 统一方法：channel 非 OWNER_WEB 且未接管时置 PROCESSING + 发布事件，三个调用点统一）；ConversationResponseAssembler.owner() 改读 conversation.getProcessingState()；ConversationIntegrationTest 扩展 1 用例（agentRunRegistrationAndProcessingState：客服补录登记 + 幂等重放 + 接管不登记 + processingState 响应）；MigrationTest 12 迁移 + agent_run RLS/约束断言；ModulithStructureTest 通过（模块集合 14）；npm run verify 全绿（Java 107 测试、前端 4 项、TEST-CON-001/002、Python 23）。任务 spec：`tasks/P006-M4-1a-migration-and-registration.md`；验证证据：`evidence/P006-M4-1a-evidence.md`。下一步 P006-M4-1b（AgentRunDispatcher + RuntimeClient + 状态回写）。
- 2026-08-20 完成 P004-M3-1（knowledge 模块与知识库管理）：Migration V9（knowledge_article + knowledge_article_event 双表，FORCE RLS + 索引，事件表只追加）、6 个契约操作（create/update/get/list/publish/disable，状态机 STATE-KB-001：DRAFT→PUBLISHED→DISABLED 且 DISABLED 可重新发布产生新事件；PUBLISHED 编辑回 DRAFT 并清空发布时间（假设 1）；无 status 列表默认仅 DRAFT/PUBLISHED（假设 1）；publish/disable 服务端乐观锁防御 409 VERSION_CONFLICT + 非法前置状态 409 STATE_CONFLICT；SecurityConfig 知识库门禁 GET ROLE-001/002/003、写 ROLE-001）、前端 PAGE-KB-001（状态标签色 DRAFT warning/PUBLISHED success/DISABLED info、状态筛选/分页、创建/编辑对话框、发布/停用 confirm、已发布编辑提示回草稿、errorMessage 统一错误映射）；KnowledgeArticleIntegrationTest 6/6（TEST-KB-001 全生命周期 + 事件审计 TEST-SM-003、TEST-SM-002 状态机负向 + Repository 层乐观锁 0 行）、MigrationTest 6/6（TEST-MIG-001/003/004 覆盖新表）、mvnw verify 67 测试全绿、前端 typecheck/lint/build/test 与 TEST-CON-001/002 全绿。**实施记录**：契约 `KnowledgeArticleUpdateRequest` 无 version（按契约实现，服务端乐观锁防御保留，与 P003-M2-4 同哲学登记为观察；乐观锁 0 行经 Repository 层双实体测试验证，同事务 MyBatis 一级缓存复用对象、并发实体须独立构造）；publish 允许 DRAFT/DISABLED→PUBLISHED（STATE-KB-001 含 DISABLED 重新发布）；`KnowledgeArticleResponse` 无 updatedAt（契约定义，DTO 已对齐）。下一步 P004-M3-2（customerservice 模块与对话消息）。
- 2026-08-20 完成 P004-M3-2（customerservice 模块与对话消息）：Migration V10（conversation/message/intent/conversation_control_event 四表，FORCE RLS + message_immutable 触发器）、7 个契约操作（业主 4：create/list/get/createOwnerMessage；客服 3：list/get/createStaffMessage，channel 枚举校验，takeover/release 归 M3-3）、keyword 三段并集（姓名/房屋/消息内容，ESCAPE 转义）、幂等三态复用共享表 idempotency_record（重放 200 + Idempotency-Replayed、异载荷 409、处理中 409）、状态消息驱动（业主回 OPEN、客服置 WAITING_OWNER 且保持）、乐观锁 version 409、SecurityConfig 门禁（ROLE-005 / ROLE-001·002）；Modulith 合规经 identity.api/property.api 新增 3 个 @NamedInterface 接口（ConversationOwnerQueryService/ConversationUnitQueryService/CurrentActorService）；前端 PAGE-OWN-003（对话列表 + 会话气泡 + 发起诉求 + 发送带 Idempotency-Key + 处理中过渡 + 状态标签）、OwnerHome 物业卡片接线、router owner 分区 conversations 子路由。实施修复 4 项根因：跨模块同名 bean 冲突（IdempotencyMapper 重命名 + Repository 显式 bean 名，发现 20）、写操作缺事务致 RLS 0 行 404（发现 21）、JdbcTemplate Instant 绑定（发现 22）、测试首响幂等头断言取反。验证：ConversationIntegrationTest 9/9（TEST-CS-001）、MigrationTest 6/6、ModulithStructureTest 通过、mvnw verify 76 测试全绿、`npm run verify` 全绿（前端 4 项 + TEST-CON-001/002 + Python 23）。下一步 P004-M3-3（接管控制与 AC-008 框架）。
- 2026-08-21 完成 P004-M3-3（接管控制与 AC-008 框架）：契约操作 `takeoverConversation`/`releaseConversation`（ROLE-001/002，SecurityConfig 既有门禁覆盖零改动）；STATE-CS-001 控制状态机（AGENT_ACTIVE ↔ HUMAN_TAKEOVER，他人已接管 409 STATE_CONFLICT 经最新控制事件 operator_id 判定、本人重复接管幂等 200 不写事件、无接管状态归还幂等 200、乐观锁 version 防御 409 VERSION_CONFLICT）；控制事件只追加（真实转换必写事件，接管历史可追溯）；`ConversationControlQueryService`（customerservice.api @NamedInterface，AC-008 框架，M4 agentbridge 复用：HUMAN_TAKEOVER→false、不存在→false、tenantId null 拒绝）；前端 PAGE-CS-001（状态/接管状态筛选、关键词、分页、接管打标）与 PAGE-CS-002（消息时间线、channel 补录、接管原因必填、人工控制中横幅、状态冲突自动刷新）、AdminLayout「客服中心 → 对话列表」接线；`ConversationControlIntegrationTest` 11/11（TEST-SM-003：全转换 + 幂等 + 负向 + 并发乐观锁 + AC-008 语义 + RESOLVED 对话照常接管 + 接管期间人工消息 201）；`npm run verify` 全绿（Java 87、前端 4 项、TEST-CON-001/002、Python 23）；真实环境冒烟通过（登录→列表→接管→列表打标→归还→事件 2 条落库）。无新 Migration/契约/依赖。下一步 P004-M3-4（客服账单摘要与字段级授权）。
- 2026-08-21 完成 P004-M3-4（客服账单摘要与字段级授权）：Migration V11 建立最小 bill 表（id/tenant_id/community_id/unit_id/fee_type/amount/paid_amount/unpaid_amount/period_start/period_end/due_date/status/arrears_days/version/created_at/updated_at，FORCE RLS + M6 扩展点注释）；billing 模块五层结构（domain/Bill.java、repository/BillMapper+BillRepository+BillRepositoryImpl、application/BillSummaryApplicationService、dto/CustomerServiceBillSummaryResponse、controller/CustomerServiceBillController）；SecurityConfig 新增 `/api/v1/customer-service/bills/**` 门禁（ROLE-001/002）；`getCustomerServiceBillSummary` 端点实现字段级授权（白名单裁剪：13 字段精确相等，不含付款方式/凭据/冲销/财务内部备注）；unitName 经 `ConversationUnitQueryService.findUnitNames` 获取（billing 依赖 property 只读能力，System Design §5.2）；金额 `BigDecimal.stripTrailingZeros().toPlainString()`（128.50→"128.5"、100.00→"100"，Money 正则匹配）；paymentPromise/disputeStatus 恒 null（假设 6，M7 接线）；selectList 覆盖禁用 selectOne（P003 发现 1/10、P004 §10 纪律）；前端 `billSummary.ts` 纯函数（BILL_STATUS_TEXT/TAG、FEE_TYPE_TEXT、formatMoney、formatPeriod、placeholder）+ `BillSummaryCard.vue` 摘要卡片组件 + `ConversationDetailPage.vue` 接线（relatedObjects.billIds 非空时渲染）+ `bill-summary.spec.ts` 纯函数单元测试（13 用例）；`CustomerServiceBillSummaryIntegrationTest` 7 用例（TEST-SEC-010：ROLE-001/002 200 + 白名单断言 + 金额格式断言 + ROLE-003/004/005 403 + 未登录 401 + 跨 Tenant/不存在 404）；MigrationTest 补 bill 断言（空库/增量表存在、FORCE RLS、未设上下文 0 行）；mvnw verify 93 测试全绿（87 既有 + 6 新）、前端 typecheck/lint/test/build 全绿、`npm run verify` 全绿。无新依赖、无契约变更。下一步 P004-M3-5（安全隔离与回归收口）。
- 2026-08-21 完成 P004-M3-5（安全隔离与回归收口）：M3 三模块越权拒绝路径 security_event 日志补全（KnowledgeArticleApplicationService 4 处、ConversationApplicationService 4 处、OwnerConversationApplicationService 5 处、BillSummaryApplicationService 1 处，共 14 处 log.warn 结构化日志）；SecurityIsolationIntegrationTest 扩展（TRUNCATE CASCADE 清理方式、Tenant A/B M3 资源夹具、Tenant A 第二业主资源、新增 3 用例，总计 8 用例）；MigrationTest 增量升级基线调整（V3→V8，V8 时代业务数据保留验证）；V11 bill 表 expand/contract 回滚演练（独立容器，drop 表不伤数据、脚本可完整重放、Flyway 重复执行保护）；全量回归 `npm run verify` 全绿（Java 97 测试、前端 4 项、TEST-CON-001/002/003、Python 23）；selectOne 清零校验通过。**前端四页七类状态抽查 + Nginx 全链路人工验证通过**（证据 `evidence/P004-M3-5-evidence.md`）。下一步 P004-M3-6（M3 人工验收与文档传播）。
- 2026-08-21 完成 P004-M3-6（M3 人工验收与文档传播）：US-003 人工链路 HTTP 层真实执行通过（经理创建/发布知识条目 → 业主端发消息 → 管理端对话列表可见 → 客服补录 channel=OFFLINE → 业主端可见补录内容，人工消息通道验证）；客服接管 → 界面明确显示人工控制状态（HUMAN_TAKEOVER）→ 归还恢复（AGENT_ACTIVE）；AC-031 演示通过（bill 最小表直插数据，客服账单摘要仅见允许字段：13 字段精确相等，不含付款方式/凭据/冲销/财务内部备注，金额 stripTrailingZeros 格式）；AC-008 框架验收通过（ConversationControlQueryService.isAgentWriteAllowed 在 HUMAN_TAKEOVER 下返回 false，M4 agentbridge 复用同一检查）；FR-CS-001/002/008/009/010 矩阵行全部满足。文档传播完成（CURRENT/00-index/Delivery Plan/CHANGELOG 五处同步，P004 归档 completed/）。证据 `evidence/P004-M3-6-evidence.md`。**M3 里程碑完成。**
- M2（身份与基础台账）已批准启动：ExecPlan `docs/plans/active/P003-m2-identity-and-ledger.md` 已创建（2026-08-13，分支 `feat/m2-identity-and-ledger`），编码就绪检查无未解决 Blocking；项目负责人已批准整体计划与三项决策（新增依赖 POI + MinIO SDK、最小 Outbox/Worker 骨架提前到 M2、AC-028 与 TEST-SEC-004/005 的 M2 阶段口径）。2026-08-14 完成 M2-1 前置步骤（决策 4）：视觉基线采用 Zapier 风格设计系统（`docs/design-system.md`，Active）与编码约定（`docs/coding-conventions.md`，Active）单独立档，`tokens.css` 演进为设计 token 并新增 `theme.css`（Element Plus 主题覆盖 + Inter 自托管字体），前端 lint/build 全绿。
- 2026-08-14 完成 P003-M2-1（identity 模块与内部账号认证）：Migration V4（internal_account + role_assignment + RLS）、11 个认证/账号 API（login/logout/me/改密/重置/创建/查询/列表/更新/停用/启用，多角色并集授权，登录建立 Tenant/Community/角色可信上下文）、真登录页（PAGE-AUTH-001）与账号管理页（PAGE-ADM-001）；TEST-IDN-001 9/9、server 全量 23/23 绿，前端 typecheck/lint/test/build 绿。实施中发现并修复两个根因级问题：MP 3.5.6 `selectOne` 不触发 TenantSqlInterceptor（登录后 GUC 残留空串 `''` 导致 RLS `''::uuid` 崩溃，仓库查询改 `selectList` 覆盖）与乐观锁插件未注册（`@Version` 更新抛 BindingException，注册 `OptimisticLockerInnerInterceptor`），详见 P003 §12/§13。V1 无自注册功能，为解决引导死锁新增 Migration V5 种子管理员（`seed-admin`/`Admin@2026` 本地占位/ROLE-001，决策 6），真实库验证登录→建号→列表闭环，M2-2 台账 Migration 编号顺延为 V6。
- 2026-08-16 完成 P003-M2-2（property 模块与基础台账）：Migration V6（台账六表 + community.address + binding.terminated_reason，FORCE RLS + 唯一/部分唯一索引）、property 模块 15 个台账 API（Community/楼栋/房屋/联系人/绑定）与 identity 2 个只读业主账号 API（listOwnerAccounts/getOwnerAccount）、责任人唯一与切换语义（INV-003：切换同事务结束原责任人、历史保留、部分唯一索引冲突 409 PRIMARY_PAYER_CONFLICT）、terminateBinding 幂等、ROLE-004 台账负向 403（BR-003）、前端 PAGE-ADM-002（小区台账：Community/楼栋/房屋）与 PAGE-ADM-003（业主联系人/绑定面板：选号绑定/指定责任人/切换/终止/历史展示）；PropertyLedgerIntegrationTest 6/6、MigrationTest 4/4、Modulith 结构验证与 `npm run verify` 全绿。模块边界落地 `identity.api` 命名空间（@NamedInterface 暴露 OwnerAccountQueryService，发现 3/决策 7）。下一步开始 P003-M2-3（importjob 模块与 Excel 导入）。
- 2026-08-17 完成 P003-M2-4（业主账号与业主端入口）：业主账号写端点 5 个 + 业主登录体系 3 个（ownerLogin/ownerLogout/ownerMe，BR-007 角色门禁收口、BR-002 仅本人绑定房屋、BR-005 停用/重置撤销会话、登录 429 限流落地）、前端 PAGE-AUTH-002 业主登录页 + PAGE-OWN-001 房屋摘要骨架 + ownerAuth store 与双身份互斥路由守卫、OwnerPortalIntegrationTest 16/16 与 `npm run verify` 全绿；修订 §4 口径并登记发现 16/17/18（详见「已完成」）。下一步开始 P003-M2-5（安全与隔离测试收口）。
- 2026-08-18 完成 P003-M2-5a（PAGE-ADM-005 业主账号管理页，M2-5 前置步骤，文档驱动先行）：前端 `OwnerAccountsPage.vue`（列表/关键词搜索/分页/绑定房屋 hover 展开/创建选联系人自动带入手机号/重置/停用/启用，操作按钮仅 ROLE-001）、路由 `admin-owner-accounts`（ROLE-001/002）与 AdminLayout 菜单接线；后端决策 8 方案 B（`createOwnerAccount` 加 `findByContactId` 联系人唯一校验，409 DUPLICATE_KEY）；`OwnerPortalIntegrationTest` 补负例并新增无账号联系人夹具（修复旧用例误用已建账号联系人），16/16 全绿、server 全量 51/51、`npm run verify` 全绿。决策 8 ②（Migration V8 唯一索引 + 契约错误码升级 + 导入路径对齐）留 M2-5 第 6 步。
- 2026-08-19 完成 P003-M2-5（安全与隔离测试收口）：决策 8 彻底强制——Migration V8 唯一索引 `(tenant_id, contact_id)`（含人工排查 SQL 指引）+ 契约 v1.0.2 错误码 `CONTACT_ACCOUNT_EXISTS`（createOwnerAccount 409 双码、ProblemDetails 枚举、Client 重新生成）+ 应用层替换（方案 B 错误码升级、`createWithPlaceholderPassword` 兜底校验）+ 导入两路径对齐（行级联系人维度校验、confirm 重校验防御拦截、`errors.ts` 映射）；文档登记不变量（PRD FR-ADM-006 v1.0.2、Domain Model INV-015/ENTITY-IDN-002/§4/§8、追踪矩阵 v1.0.3、Quality Spec §10 v1.1.1）；TEST-SEC-001~003 新建 `SecurityIsolationIntegrationTest`（三入口跨 Tenant 越权 404/403 逐字段一致 + `security_event` 结构化安全日志断言）；TEST-MIG-002/005 增量升级与 expand/contract 回滚演练；TEST-SEC 实现注记：业主（ROLE-005）无对象 ID 端点，403 统一不泄露由 SecurityConfig 拦截（详见 spec）；`PAGE-HOME-001` 管理工作台骨架（授权导航分区 + 数据摘要占位 M8 接线）；`npm run verify` 全绿（Java 60 测试、前端 4 项、TEST-CON-001/002、Python 3 项）；M2-5 步骤 4/8 前端冒烟同日人工执行完成——接线启用 Nginx 同源代理（`infra/nginx/nginx.conf` 启用 `/api` 反代 → `host.docker.internal:8080`，`docker-compose.yml` 挂载 `apps/web/dist`），八页四态逐页抽查全部通过、Nginx 同源全链路无 4xx/5xx、无 CORS（记录 `evidence/P003-M2-5-evidence.md`）。下一步 P003-M2-6（M2 人工验收与文档传播，含 Nginx 部署形态注记与 `GET /units/{id}` 500 观察项评估）。
- 2026-08-19 完成 P003-M2-6（M2 人工验收与文档传播）：US-001 完整链路 HTTP 层真实执行通过（建客服账号 → 维护台账 → 下载模板 → 坏批次 INVALID 含 DUPLICATE_UNIT 精确命中且零落库 → 错误列表/报告下载 → 修正批次 READY → confirm CONFIRMED created=2 → 落库核对 2 楼栋/2 房屋/2 联系人/2 账号）；US-002 业主登录 + ownerMe 房屋摘要（isPrimaryPayer）通过；BR-005 停用撤销会话演示通过（reset-password → 登录 200 → disable 204 → 会话立即 401 → 重登录 401）；AC-003 跨 Tenant 越权负向抽查通过（契约端点 4 项随机 ID 全部 404 不泄露）；AC-001~005、AC-028（绑定与责任人部分）验收记录完成；观察项 `GET /units/{id}` 500 扩大登记发现 19（`GET /buildings/{id}`、`GET /owner-contacts/{id}` 同族无契约端点，评估为容错瑕疵不修、排期处理）；文档传播完成（CURRENT/00-index/Delivery Plan/CHANGELOG/System Design §16.2 五处同步，P003 归档 completed/，`BLK-DEL-003` M2 部分关闭）。**M2 里程碑完成（验收证据 `evidence/P003-M2-6-evidence.md`）；曾旭辉独立复核（M2 验收 + M1 验收复核）2026-08-19 完成：opencode 受李彬委托代执行，独立实测抽查全部通过、无 Blocking，结论入档（见证据文件「复核结论」区）。**
- 2026-08-19 完成发现 19 修复（P003-FIX19，专项收尾）：根因（`GET /buildings/{id}` 等路径命中既有 PUT 端点模式、方法不匹配被 `GlobalExceptionHandler` 兜底 500）已修复——新增 `HttpRequestMethodNotSupportedException → 405` 处理器（带 RFC 9110 Allow 头），无模式路径保持 404；回归用例入 `SecurityIsolationIntegrationTest`（5/5 绿），`npm run verify` Java 61 测试全绿，真实环境（独立 8082 实例）冒烟通过；契约零变更、无新依赖、无 SecurityConfig 改动；P003 §12 发现 19 处置状态更新为已关闭（`feat/m2-6-acceptance-docs` 合并后以 `fix/method-not-allowed-405` 分支提交推送）。

## 下一步

1. P006-M4-1b 已完成（2026-08-22），下一步 P006-M4-2（Tool API 与 L1/L2/L3 门禁管线）。
2. M4/M5/M6 并行窗口：李彬负责 M4（P006）与 M5（P007），曾旭辉负责 M6（P005）；P006 状态已转 Active v1.0.0（三决策已确认），P005/P007 待确认。

## 当前阻塞

- `BLK-DEL-003`（实现门禁）：M2 起的具体 Migration 表名与字段在对应 ExecPlan 中按 System Design/API Contract 细化——**M2 部分已关闭（2026-08-19）**，**M3 部分已关闭（2026-08-20，P004 §6 细化并批准）**；M6 部分由对应 ExecPlan 细化时关闭。
- 真实 MiMo 网关联调（图片、超时、限流、错误响应）属于实现门禁，延后到 M4 验证；M1 已以 mock 网关完成最小连通验证（验证级别 mock）。
- 无可靠来源的行业数字已排除出项目事实；效率和收益数字仅作为试点假设，不进入 V1 硬性验收。

## 活跃计划

- `docs/plans/completed/P001-full-project-documentation-system.md`（已完成并归档，2026-08-12）
- `docs/plans/completed/P002-m1-engineering-foundation.md`（已完成并归档，2026-08-13；M1 工程底座交付）
- `docs/plans/completed/P003-m2-identity-and-ledger.md`（已完成并归档，2026-08-19；M2 身份与基础台账交付，验收通过）
- `docs/plans/completed/P004-m3-knowledge-and-customer-service.md`（已完成并归档，2026-08-21；M3 知识库与客服对话人工闭环交付，验收通过）
- `docs/plans/active/P005-m6-billing-and-payments.md`（Draft，2026-08-21 创建；M6 账单与缴费，负责人曾旭辉）
- `docs/plans/active/P006-m4-agent-runtime-and-customer-service-agent.md`（Active v1.0.0，2026-08-21；M4 Agent 运行时底座与客服 Agent，负责人李彬，三决策已确认，P006-M4-1a 已完成）
- `docs/plans/active/P007-m5-workorder-and-approval.md`（Draft，2026-08-21 创建；M5 报修工单闭环与 L2 审批，负责人李彬）

## 当前验证状态

- Git：已初始化，`origin` 为 `git@github.com:LiBin-2580/property-agent.git`；首次基线提交用于初始化空仓库的 `main`，此后按协作规范通过分支和 PR 修改。
- GitHub 协作：`zxh123456-source` 已接受邀请并获得 `write` 权限，可以按 `CONTRIBUTING.md` 使用分支和 PR 协作。
- 文档结构：里程碑 1 治理基线已完成。
- 项目级 Skill：校验通过。
- Agent 治理规则：已加入外部成熟方案检索、评估、溯源和验证要求。
- Agent 上下文负担：基础读取已收敛为 `AGENTS.md`、本文件和 Git 状态，其他文档按任务需要加载。
- Agent 路由完整性：产品、设计、领域、系统、API、Agent、质量、交付、追踪、计划和实现事实均有唯一入口；跨类型任务读取全部相关来源。
- Project Context：已通过独立 Review 并形成 `Active` v1.0.0；评审由 Codex 受李彬委托代曾旭辉执行，未发现 Blocking。
- V1 PRD：已关闭 `BLK-PRD-001` 至 `BLK-PRD-009`，通过独立 Review 并形成 `Active` v1.0.0；财务领域 L2 动作仅允许 `ROLE-003` 审批。
- Product Design：已关闭三项 Review Blocking，覆盖 24 个页面、8 条核心流程和通用页面状态，与 Domain Model 交叉校准并形成 `Active` v1.0.0。
- Domain Model：已关闭三项 Review Blocking，覆盖 29 个实体、核心状态机、14 条权限与业务不变量、幂等与审计规则，形成 `Active` v1.0.0。
- System Design：已通过独立 Review（opencode 受李彬委托代曾旭辉执行）并转为 Active v1.0.1；`BLK-SYS-001` 至 `BLK-SYS-009` 已全部关闭，ADR-003 至 ADR-012 已记录架构决策；v1.0.1（2026-08-12）同步 Python 3.13.12、回填统一验证命令与精确版本锁定。
- API Contract：`docs/06-api-contract.yaml` Active v1.0.1，覆盖 123 个路径、140 个操作与内部 Agent 工具/Runtime 契约，73 个 FR 全部显式引用，OpenAPI 3.1 规范校验通过；`BLK-API-001` 至 `BLK-API-003` 已全部关闭，展示级假设 API-ASM-001~005 已确认，已完成独立 Review（opencode 受李彬委托代曾旭辉执行）；v1.0.1 修正 nullable 语法、reset-password 补 4XX 与 YAML 缩进（P002-M1-5）。
- AI Agent Spec：`docs/07-ai-agent-spec.md` Active v1.0.0，覆盖三个 Subgraph 规格、工具权限总表、固定 eval 与版本管理；`BLK-AGT-001` 至 `BLK-AGT-005` 已全部关闭，已完成独立 Review（opencode 受李彬委托代曾旭辉执行）。
- Quality Spec：`docs/08-quality-spec.md` Active v1.1.0，DoD、测试层级、门禁、AC/NFR 到 TEST 映射与人工验收已建立，`BLK-QS-001` 至 `BLK-QS-003` 全部关闭；v1.1.0（2026-08-12）冻结浏览器兼容性版本与性能测试工具/数据集基准。
- Traceability Matrix：`docs/traceability-matrix.md` Active v1.0.1，73 个 FR 双向追踪完整，87 行状态全部为 `Ready`，`BLK-TM-001` 至 `BLK-TM-003` 已全部关闭；v1.0.1 修正两处 eval 责任编号。
- Agent 决策记录：`ADR-013` 已创建并激活（内部服务间认证 HMAC 签名方案）。
- Agent 风险治理：`ADR-002` 已生效，`AGENTS.md`、`README.md` 和 Project Context 已统一为 L1/L2/L3 混合模式。
- Delivery Plan：`docs/09-delivery-plan.md` Active v1.0.2，M1—M9 纵向业务增量拆分完成，73 个 FR 全部落入 M2—M8，依赖链与并行窗口已确认，`BLK-DEL-001/002` 已关闭，`BLK-DEL-003` 为实现门禁；M1 里程碑已完成（2026-08-12），M2 里程碑已完成（2026-08-19，人工验收通过）。
- 编码就绪评审：已完成（P001 里程碑 7），全部稳定文档 Active、无未关闭阻塞级问题、追踪矩阵 `Ready`；首个实现 ExecPlan（P002，M1 工程底座）已创建并可独立执行。里程碑 7 全部文档变更经 Claude Code 第二次独立 Review，结论通过、无 Blocking、无一致性级问题，P002 可开始执行。
- 产品代码检查：`apps/server` Spring Boot 4.1.0 骨架已就绪（P002-M1-2），Java 17 + Maven Wrapper 3.9.9，Modulith 结构验证与 `TEST-MIG-001/004` 全绿；Flyway V1~V3 基线已在真实库生效（三角色、Session 表、Tenant/Community 种子 + FORCE RLS），`application_role` 无 BYPASSRLS 受 RLS 约束。
- 前端骨架：`apps/web`（Vue 3.5.41 + Vite 7.3.6 + vue-router 4.6.4 + pinia 4.0.2 + Element Plus 2.14.4）三端懒加载分区与登录占位页就绪，`vue-tsc`/ESLint/build 全绿；`packages/api-client` 生成 Client（@hey-api/openapi-ts 0.99.0）16 文件入 Git，`check:client` 通过（TEST-CON-002）。
- Agent Runtime：`agent-runtime`（Python 3.13.12 + FastAPI + LangGraph 1.2.10 + Model Gateway 最小客户端）就绪，`ruff`/`mypy`/`pytest`（23 个）全绿；`serviceAuth` 契约两端落地（TEST-CON-004），Python 侧 11 个、Java 侧 9 个自动化测试通过，跨服务手工冒烟 3 场景通过（无头 401、合法签名 200、错误密钥 401 code=UNAUTHENTICATED），审计日志确认无密钥泄露；Model Gateway 完成真实 HTTP mock 网关最小连通验证（验证级别 mock，真实密钥延后 M4）。
- 统一验证命令：`npm run verify`（前端 4 项 + TEST-CON-001/002 + Java 14 测试 + ruff/mypy/pytest 23 个）与 `npm run verify:security`（osv-scanner v2.5.0 + gitleaks v8.30.1）本地全绿；CI 流水线（`.github/workflows/ci.yml`）按 Quality Spec §18 编排，verify/security 独立 job，PR/主干阻塞失败阻止合并；js-yaml 高危漏洞已修复（overrides 4.3.1），gitleaks 白名单仅含本地占位/测试假密钥。
- M1 验收（2026-08-12）：P002-M1-6 人工验收清单 A—D 全部通过——A 三服务从零启动健康检查正常（Docker 全 healthy、Java/Agent Runtime/Nginx health 200）；B Nginx 同源代理与登录占位页四路径 200；C Flyway V1~V3 迁移成功 + RLS Policy（tenant/community）生效（application_role 未设上下文 0 行、正确上下文见种子）；D serviceAuth 验签演示通过（无签名 401、合法签名 200、错误密钥 401 code=UNAUTHENTICATED，审计含 service_auth_rejected）；`BLK-QS-002/003` 关闭；M1 工程底座完成，P001 归档。
- M2 验收（2026-08-19，P003-M2-6，证据 `evidence/P003-M2-6-evidence.md`）：US-001 完整链路（建客服账号→维护台账→模板→坏批次 INVALID 零落库→错误报告→修正批次 CONFIRMED→落库核对）、US-002（业主登录 + ownerMe 房屋摘要 isPrimaryPayer）、BR-005（停用撤销会话 401 + 重登录 401）、AC-003 越权负向抽查（契约端点随机 ID 全部 404）全部通过；AC-001~005、AC-028（绑定与责任人部分）验收记录完成；发现 19（无契约 GET 端点 500）登记待排期；`BLK-DEL-003` M2 部分关闭；M2 里程碑完成。曾旭辉独立复核（M2 + M1 验收记录）2026-08-19 完成，无 Blocking，结论见证据文件。
- M2-1（2026-08-14）：identity 模块与内部账号认证完成——Migration V4（internal_account + role_assignment + RLS Policy）、11 个认证/账号 API 全量落地（登录/登出/Me/改密/重置/账号 CRUD 与启停，失败统一"账号或密码错误"、连续异常写安全审计、停用撤销全部 Session、多角色并集授权、登录建立 Tenant/Community/角色可信上下文）、真登录页与账号管理页（PAGE-AUTH-001/PAGE-ADM-001，含 CSRF `csrf.spa()` + 前端 XSRF-TOKEN 回传）；TEST-IDN-001 9/9 绿、server 全量 23/23 绿（含 TEST-MIG-001/003/004）、前端 typecheck/lint/test/build 绿；修复 MP `selectOne` 绕过 RLS 注入与乐观锁插件缺失两个根因（P003 §12）；TEST-CON-002 依赖生成 Client 产物提交后全绿。
- M2-2（2026-08-16）：property 模块与基础台账完成——Migration V6（building/property_unit/owner_contact/owner_contact_unit/property_owner_binding/owner_account 六表 + community.address + binding.terminated_reason 扩展，FORCE RLS + 唯一/部分唯一索引）、property 模块 15 个台账 API（Community 读写、楼栋/房屋/联系人 CRUD 与列表、绑定创建/更新/终止/列表）与 identity 2 个只读业主账号 API（listOwnerAccounts/getOwnerAccount）；责任人唯一与切换（INV-003：切换同事务结束原责任人、历史保留可追溯、部分唯一索引冲突 409 PRIMARY_PAYER_CONFLICT）、terminateBinding 重复终止幂等 200、ROLE-004 台账一律 403（getCommunity 除外，BR-003）、乐观锁（unit/contact/binding）与 409 DUPLICATE_KEY/VERSION_CONFLICT/NOT_FOUND 语义全量落地；前端 PAGE-ADM-002（小区台账：Community 信息/楼栋/房屋分页维护）与 PAGE-ADM-003（业主联系人：列表/新建/绑定面板选号/指定责任人/切换/终止/历史展示）；PropertyLedgerIntegrationTest 6/6、MigrationTest 4/4、Modulith 结构验证与 `npm run verify` 全绿（前端 4 项 + TEST-CON-001/002 + Java 全量 + Python 23 个）；模块边界新增 `identity.api` @NamedInterface 命名空间（发现 3/决策 7）。
- M2-2 Review（2026-08-16）：后端实现完整，满足 ExecPlan 和 P003 决策 3 定义的 M2 阶段口径。前端发现 5 个技术债务：① Bug—PAGE-ADM-003 路由 meta.roles 缺少 ROLE-003（财务无法进入页面）；② PAGE-ADM-002 设计要求"树形维护"但实际为扁平结构；③ 错误提示硬编码中文未走错误码映射；④ ROLE-003 编辑权限过大；⑤ 绑定历史缺少责任人变更时间线视图。以上记录为技术债务，不阻塞 M2-3 启动。
- M2-2 前端债务修复（2026-08-16）：5 个技术债务统一修复完成（任务 spec：`tasks/P003-M2-2-frontend-debt-fixes.md`）——① 路由补 ROLE-003 + AdminLayout 菜单按角色过滤（账号管理 ROLE-001、小区台账 ROLE-001/002、业主联系人 ROLE-001/002/003）；② 房屋区改"楼栋-房屋树"（楼栋父节点懒加载、关键字搜索分页拉满分组挂树）；③ 新建 `shared/api/errors.ts` 错误码映射（16 契约错误码 → 中文文案，映射→detail→fallback 回退链）替换 5 个组件硬编码提示；④ ContactList 编辑入口收紧为 ROLE-001/002（ROLE-003 只读，契约能力保留）；⑤ BindingPanel 新增责任人变更时间线（el-timeline，当前责任人高亮）。仅改前端展示层，后端/契约/依赖未动；typecheck/lint/verify 全绿。
- 2026-08-16 完成 P003-M2-3（importjob 模块与 Excel 导入）：Migration V7（import_batch + import_error + idempotency_record，FORCE RLS + 幂等键唯一约束）、7 个契约操作（模板下载/上传/校验状态查询/错误分页/错误报告下载/确认/批次详情，上传 202 + Worker 异步校验）、最小 Outbox/Worker 骨架（workflow_task + SKIP LOCKED 租约领取 + at-least-once + TaskHandler 路由，决策 2）、POI 流式 SAX 解析与模板往返、MinIO 对象存储接入（ObjectStorageConfig，依赖决策 1）、幂等键三态（TEST-CON-003）、前端导入向导页（PAGE-ADM-004）；ImportIntegrationTest 5/5、MigrationTest 4/4、Modulith 与 `npm run verify` 全绿。实施修复 7 项根因：RLS 策略空串强转崩溃（custom GUC 未激活回退 `''` 非 NULL，V3/V4/V6/V7 全部改 `NULLIF(..., '')::uuid`）、Worker/校验/确认非事务路径无 RLS 注入（validate/confirm 补 @Transactional）、TenantSqlInterceptor 改为每事务注入（REQUIRES_NEW 场景短路失效）、markFailed 自调用事务失效迁移独立 bean（ImportBatchStateService）、幂等 RUNNING 与 response NOT NULL 冲突（V7 改可空 + complete 原生 SQL typeHandler）、JSONB 绑定（JsonbStringTypeHandler）、MinIO SDK 引入后 M2-2 测试回归（@MockitoBean 修复），详见 P003 §12 发现 4—10。M2 前三个步骤（M2-1~M2-3）完成；M2-4（业主账号与业主端入口）、M2-5（安全与隔离测试收口）、M2-6（人工验收与文档传播）尚未执行。
- 2026-08-17 完成 M2-3 真实环境联调与遗留修复（用户报告"导入无反应"，真实端到端打通）：① 前端 `apps/web/src/shared/api/http.ts`（CSRF 拦截器 + throwOnError）自创建起从未被引用，403 被静默吞掉（发现 13），`main.ts` 补全局 import；② MinIO 凭证无默认值（application.yml/start-dev.ps1/.env.example 三处补齐 minioadmin 占位，发现 14）+ 存储故障误报 INVALID_FILE 改 INTERNAL_ERROR 500；③ XSSFSheetXMLHandler null DataFormatter 遇数值单元格 NPE，批次卡 VALIDATING（发现 11，传 `DataFormatter(Locale.ROOT)`，测试 fillTemplate 改数值单元格覆盖）；④ 用户文件 8 行 DUPLICATE_UNIT 系"房屋编号小区内唯一"契约语义（跨楼栋也不得重复），模板表头补批注提示（发现 12）；⑤ 真实环境全链路验证通过：上传 202 → READY(13 行) → confirm CONFIRMED created=13 → 台账 3 楼栋/13 房屋/13 联系人/13 账号/13 绑定；ImportIntegrationTest 5/5 绿。追加（发现 15）：用户 IDEA（local profile）上传仍 500"系统繁忙"——`application-local.yml` 写死 root/root123 与 compose 实际 minioadmin/minioadmin 不符，覆盖主配置默认值；已改正并用 local profile 实例验证上传 202；IDE 启动需重启应用生效。当前进度：M2-1~M2-3 已完成；P003 §11 中 M2-4（业主账号与业主端入口）、M2-5（安全与隔离测试收口）、M2-6（人工验收与文档传播）尚未执行，下一步进入 P003-M2-4。
- 2026-08-17 完成 P003-M2-4（业主账号与业主端入口）：业主账号全生命周期 5 端点（create/update/disable/enable/reset-password，创建校验联系人归属 404、手机号唯一 409、停用/启用/重置幂等 204、改手机号与停用/重置自动撤销全部会话）、业主登录体系（ownerLogin/ownerLogout/ownerMe，手机号租户内唯一登录标识，登录失败统一 401"手机号或密码错误"不泄露存在性 + failureWindow 连续异常安全审计；同日补 429 限流落地——连续失败 ≥5 次（10 分钟窗口）返回 429 RATE_LIMITED，internal/owner 两入口一致，观察关闭）；BR-007 收口（SecurityConfig：`/auth/internal/**` ROLE-001~004、`/auth/owner/logout|me` ROLE-005、owner-accounts 写端点按契约 x-roles 门禁）；ownerMe 仅返回本人有效绑定房屋（BR-002，含 isPrimaryPayer，跨模块查询经依赖倒置后的 `identity/api/OwnerUnitQueryService` 由 property 实现）；前端 PAGE-AUTH-002 业主登录页（手机号+密码、错误码映射、双身份会话互斥提示与兜底）、PAGE-OWN-001 房屋摘要骨架（绑定房屋列表 + isPrimaryPayer 标识 + 空态 + 账单/消息/报修占位卡片）、ownerAuth store 与分区路由守卫（/owner 走 ownerMe、/admin|/repair 走 internalMe）；OwnerPortalIntegrationTest 16/16（TEST-SEC-005：绑定范围 + Tenant B 隔离、存在性不泄露三合一、disable 撤销会话、BR-007 正负向、CSRF 精确三断言、并发 disable 幂等、429 限流）、IdentityIntegrationTest 10/10、server 全量 50/50、Modulith 与 `npm run verify` 全绿。修订 P003 §4 口径（ownerMe/ownerLogout 归 M2-4、downloadFile 留后续，发现 16）；发现 16 登记 OwnerUnitQueryService 接口下沉破环（依赖倒置）；发现 17 修复 P002-M1-6 Mock 网关测试 Windows 偶发 WinError 10053（未读请求体即关连接，响应前先读 body + Connection: close，连跑 6 次稳定）。下一步 P003-M2-5（安全与隔离测试收口）。

## 接手提示

继续工作前依次读取：

1. `AGENTS.md`
2. 本文件
3. 检查 Git 状态
4. 按任务需要读取 `docs/00-index.md`、活跃 ExecPlan 和相关 Active 文档
