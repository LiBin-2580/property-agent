---
title: 当前项目状态
status: Active
version: 1.131.40
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-09-28
last_reviewed: 2026-08-06
source_of_truth_for:
  - 当前里程碑
  - 当前任务和下一步
  - 当前阻塞
  - 活跃执行计划
related_documents:
  - docs/00-index.md
  - docs/09-delivery-plan.md
  - docs/design-system.md
  - docs/plans/completed/P009-m8-agent-governance-audit-and-operations.md
  - docs/plans/completed/P010-m10-uat-issue-fixes.md
  - docs/plans/completed/P011-m9-demo-experience-improvements.md
  - docs/plans/active/P012-trusted-ai-visual-system-migration.md
  - docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md
  - docs/plans/active/P013-owner-repair-miniapp.md
  - docs/plans/active/P014-admin-prototype-layout-refinement.md
  - docs/plans/active/P015-admin-api-gap-review.md
  - docs/plans/active/P016-admin-api-implementation-roadmap.md
  - tasks/completed/P016-API-01-work-order-reopen-confirmation.md
  - tasks/completed/P016-B01-C01-work-order-sla-statistics.md
  - tasks/completed/P010-uat-issue-tracker.md
  - tasks/completed/P012-UI-8-login-mobile-shells.md
  - tasks/completed/P012-UI-9-owner-repair-pages.md
  - docs/features/F001-owner-repair-miniapp.md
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
  - docs/decisions/ADR-014-m4-customer-service-runtime-boundaries.md
  - docs/decisions/ADR-016-owner-repair-miniapp.md
  - docs/decisions/ADR-017-dcloud-build-security-exceptions.md
---

# 当前项目状态

## 当前版本

物业 Agent V1 实现阶段。M1—M7 已完成并归档，M8 收尾与 UAT 修复进行中（见"进行中"）。比赛交付日 2026-09-05 已过，项目按既定计划继续用于商务推广。

## 当前里程碑

M1—M7 已完成并归档。P009-M8（Agent 治理、审计与运营看板）、P010-M10（UAT 问题修复）和 P011-M9（演示环境与 Agent 可观察性改进）已完成代码实现、自动回归和独立 Review，于 2026-09-21 归档至 `docs/plans/completed/`。下一次自然到期样本的人工复验、正式录屏和签字仍 Pending。

2026-09-21，项目负责人确认三端采用“可信智能运营（Calm Intelligence）”视觉方向：管理端为 AI 运营驾驶舱，业主端为温暖轻服务，维修端为现场任务工作台。P013 管理端迁移已于 2026-09-25 经负责人验收归档。业主/维修微信小程序的渠道需求、架构与认证边界已由 F001/ADR-016/System Design 确认，首期实现已合入 main；P012 继续负责业主/维修 H5 视觉迁移和三端收口。Design System v2.1.1 同时维护管理端原型局部规则与小程序移动基线。

## 当前负责人

- 项目、产品和技术负责人：李彬。
- 纵向业务功能负责人、核心 PR Review 和回归验证：曾旭辉。

## 已完成

- [x] P013（管理端可信智能运营前端迁移）：2026-09-25 完成 P013-UI-1～UI-7、P013-8a/b 与 P013-7。危险色对浅危险底为 5.88:1；Web 130/130、typecheck/build 通过、Lint 0 error/55 warnings。负责人接受既有真实 API 截图和视觉检查结果，并豁免修色后认证态重复截图及逐页复验；计划归档至 `docs/plans/completed/`。
- [x] P014（七页管理端原型排版改造）：2026-09-25 经负责人明确确认整体验收通过并收口。逐页 API 操作和本次 Web 门禁未单独留证，作为负责人接受的验收豁免；未实现的导入/导出、趋势和支付渠道能力留待后续需求/API 评审。
- [x] P014-UI-7 第一轮（管理端 15 菜单原型工程化）：15 路由、焦点/对比度、ROLE-001/003 可见边界、隔离库线下缴费、催缴暂停/恢复、失败任务接管与审计详情验收完成；当时 Web 131/131、typecheck/build 通过、Lint 0 error/55 条既有 warning。审批队列/Agent 暂停对象为空，外部 Runtime 重试和无输入的导入链路未执行且未声称通过；隔离库已删除。后续发现辅助区细节遗漏，已重新打开 UI-7。

- [x] 确认并激活三端“可信智能运营”视觉基线 v2.0.0：冻结品牌/AI/语义 Token、三端差异化布局、Agent 阶段与 L1/L2/L3 视觉语义、可访问性、Legacy 迁移和截图 Review 门禁；未修改现有前端代码，未提前确认小程序技术架构。
- [x] P008-M7（智能追缴与争议）：M7-0~M7-8 全部完成（2026-08-29~09-01），PR #33 已合入 main，P008 归档 completed/。collection 模块全量实现：Migration V21/V22（collection 四表 + 种子）、每日扫描 Worker、缴费承诺状态机、服务争议状态机、审批执行器、财务追缴 Agent Subgraph（10 节点）、Orchestrator COLLECTION 路由切换、M7-8 验收文档与前端页面。Phase 3-6b 修复全部完成（33 个提交）。Java 338/338 全绿（含 45 个 M7 新增）、Python 88/88 全绿（含 13 个 collection eval）。**M7 里程碑完成，PR #33 已合入 main。**
- [x] P007-M5（报修与审批）：M5-0~M5-8 全部完成（2026-08-26~29），PR #32 于 2026-08-30 合入 main，P007 归档 completed/。workorder、approval、超时提醒、前端三端页面、维修 Agent 四个工具端点与 Python 维修子图已完成；对抗 eval、安全矩阵和端到端链路通过。Java 287/287、前端 65/65、Python 67/67 全绿。**M5 里程碑完成。**
- [x] P005-M6（账单与缴费）：M6-1~M6-8 主链路完成（2026-08-22），PR #30 合入 main，P005 归档 completed/。收费标准、批量账单、线下缴费与分配、更正/取消、欠费与收缴率统计、业主字段级授权和四个页面交付。遗漏修复和本地验证完成（2026-08-23/24）。**M6 里程碑完成。**
- [x] P006-M4（Agent 运行时底座与客服 Agent）：M4 全部完成（2026-08-22/23），P006 归档 completed/。Agent Run 登记与 Dispatcher、Tool API 与 L1/L2/L3 门禁管线、AgentControl 与暂停/接管门禁收口、Model Gateway 完整能力与 tool_client、客服 Agent Subgraph 与 Orchestrator 顶层图、eval 首批与前端 Agent 状态、MiMo 真实联调与安全收口。Java 211 测试全绿、Python 37 测试全绿 + eval mock 39 用例全绿。eval live P/R = 0.692/0.667 未达标（如实记录，不降阈值），编造率 0.000 达标。**M4 里程碑完成。**
- [x] P004-M3-1~M3-6（M3 知识库与客服对话人工闭环，2026-08-20/21）：M3 全部完成——知识库管理（Migration V9、6 个契约操作、状态机 STATE-KB-001）、对话消息（Migration V10、7 个契约操作、keyword 三段并集、幂等三态、状态消息驱动）、接管控制与 AC-008 框架（STATE-CS-001 控制状态机、ConversationControlQueryService）、客服账单摘要与字段级授权（Migration V11、getCustomerServiceBillSummary 白名单裁剪）、安全隔离与回归收口（SecurityIsolationIntegrationTest 扩展、前端四页七类状态抽查、Nginx 全链路人工验证）、M3 人工验收与文档传播（US-003 人工链路、AC-031/AC-008 验收、FR-CS-001/002/008/009/010 矩阵行满足）。P004 归档 completed/。**M3 里程碑完成。**
- [x] P003-M2-1~M2-6（M2 身份与基础台账，2026-08-14/19）：M2 全部完成——identity 模块与内部账号认证（Migration V4、11 个认证/账号 API）、property 模块与基础台账（Migration V6、15 个台账 API）、importjob 模块与 Excel 导入（Migration V7、7 个契约操作、最小 Outbox/Worker 骨架）、业主账号与业主端入口（业主登录体系、ownerMe）、安全与隔离测试收口（Migration V8 唯一索引、SecurityIsolationIntegrationTest）、M2 人工验收与文档传播（US-001/US-002 完整链路、AC-001~005/AC-028 验收）。P003 归档 completed/。**M2 里程碑完成。**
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

- P014-UI-7 / UI-12 管理端 15 菜单：UI-7 的七页辅助区已补齐；UI-12 已实现账号同屏样板、管理端局部 Token 和 15 菜单默认首屏。2026-09-27 按负责人反馈完成台账导入、工作台、小区台账、业主联系人、业主账号、知识库、工单、对话列表/详情、Agent 控制、审批、催缴、收费标准、账单、审计及 V2 工单/催缴/账单/审计详情优化；负责人已确认本轮视觉验收全部通过。页面只展示当前真实接口数据，缺少的统计、时间、搜索口径不造数。P015 已完成 P014-API-01～32 第二轮源码、契约、Client、前端及 Active 需求静态复核，负责人于 2026-09-28 确认本轮 Gap Review 通过；源码核查不代表端点经过运行时验证。P016 工单重开确认 API-32 已在克隆隔离库完成 ROLE-001/002 成功写入、旧版本 409 及其他角色拒绝；原任务已归档，测试库已删除，常驻演示库未写入。B01 Phase 1 的 12.a/13.a 列表/详情和角色回归已完成。C01 的业务口径 blocker 已解决并通过 Spec Review/Coding Readiness；P016 B01 Phase 2 C01 已完成统计 API 与页面接线及验证，无 Schema 变化，具体结果见归档 C01 Spec。下一门槛为 Phase 3 记录 13.b 延期处置；22.a 尚未启动，22.b 批量语义仍待决。P015 Not Ready 保留为 Gap Review 现状；UI-7 与 UI-12 专项功能复核仍待补齐。
- P013 业主/维修小程序（历史实施标签 P012）：首期已合入 main（PR #43）；正式录屏和 ADR-017 OSV 例外到期清理仍 Pending。小程序复用既有 API，不改变服务端业务权限；原业主/维修 Web 保留回退入口。
- P012（三端可信智能运营视觉迁移）：**Active v1.2.1，待负责人确认移动端与三端收口边界**。已审计全局 Token、Element Plus 主题、字体依赖、37 个 Vue 文件和编码规范残留；管理端 P014 使用 Design System §6.1 局部原型蓝规则，业主/维修共享靛蓝不变。P012-UI-8/9 的未确认 Spec 已按负责人指示归档；登录与业主/维修 H5 未实施、未验收，后续是否新建任务待边界确认。

## 下一步

1. **P016 B01 后续门槛**：C01 Phase 2 已完成；按路线记录 13.b 当前 B01 延期处置后，22.a 仍须完成自身 Spec Review/Coding Readiness 才能实施。当前不进入 22.a。P014-UI-7 / UI-12 的视觉和功能复核另行继续，不与本批混做。
2. **P012 移动端与三端收口**：负责人已指示归档未确认的 UI-8/9 Spec；相关登录和业主/维修 H5 清理未实施、未验收。确认是否建立新任务或调整最终收口边界后，再安排迁移与 Legacy 清零。
3. **人工证据**：下一次自然到期样本缴清后，在管理端确认唯一 `WORK_ITEM_COMPLETED / PENDING → DONE`；补正式录屏索引和负责人签字，不用自动化结果代替人工结论。
4. **M9 性能与比赛交付**：人工证据完成后，启动容量、性能、eval、恢复演练和比赛交付包。

## 当前阻塞

- `BLK-DEL-003`（实现门禁）：M2 部分已关闭（2026-08-19），M3 部分已关闭（2026-08-20），M4 部分已关闭（2026-08-23），M5 部分已关闭（2026-08-26），M6 部分已关闭（2026-08-22），M7 部分随 P008 执行关闭；无未关闭阻塞。
- `BLK-SYS-007`（真实 MiMo 联调）：**部分关闭（2026-08-23）**——网关连通成功 + 编造率 0 + 错误路径验证通过；P/R 未达标如实记录（精确率 0.692/召回率 0.667 < 0.90），不降阈值。图片多模态验证留 M9。
- 无可靠来源的行业数字已排除出项目事实；效率和收益数字仅作为试点假设，不进入 V1 硬性验收。

## 活跃计划

- `docs/plans/completed/P001-full-project-documentation-system.md`（已完成并归档，2026-08-12）
- `docs/plans/completed/P002-m1-engineering-foundation.md`（已完成并归档，2026-08-13；M1 工程底座交付）
- `docs/plans/completed/P003-m2-identity-and-ledger.md`（已完成并归档，2026-08-19；M2 身份与基础台账交付，验收通过）
- `docs/plans/completed/P004-m3-knowledge-and-customer-service.md`（已完成并归档，2026-08-21；M3 知识库与客服对话人工闭环交付，验收通过）
- `docs/plans/completed/P005-m6-billing-and-payments.md`（已完成并归档，2026-08-31；M6 账单与缴费交付，PR #30 合入 main）
- `docs/plans/completed/P006-m4-agent-runtime-and-customer-service-agent.md`（已完成并归档，2026-08-31；M4 Agent 运行时底座与客服 Agent 交付，M4 里程碑完成）
- `docs/plans/completed/P007-m5-workorder-and-approval.md`（已完成并归档，2026-08-31；M5 报修工单闭环与 L2 审批交付，PR #32 合入 main）
- `docs/plans/completed/P008-m7-collection-and-disputes.md`（已完成并归档，2026-09-01；M7 智能追缴交付，含 create-work-order 接线，PR #33 合入 main）
- `docs/plans/completed/P009-m8-agent-governance-audit-and-operations.md`（已完成并归档，2026-09-21；M8 Agent 治理、审计与运营看板交付，UAT follow-up Review Approved）
- `docs/plans/completed/P010-m10-uat-issue-fixes.md`（已完成并归档，2026-09-21；M10 UAT 问题修复交付，P010-01～15 Review Approved；追踪表已按负责人指示归档，真实样本/录屏/签字仍 Pending）
- `docs/plans/completed/P011-m9-demo-experience-improvements.md`（已完成并归档，2026-09-21；M9 演示环境与 Agent 可观察性改进交付，Independent Review Approved）
- `docs/plans/active/P012-trusted-ai-visual-system-migration.md`（Active v1.2.1；UI-8/9 未确认 Spec 已归档，移动端实现未完成，最终边界待确认）
- `docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md`（2026-09-25 归档；P013-UI-1～UI-7、P013-8a/b 与 P013-7 均验收完成）
- `docs/plans/active/P013-owner-repair-miniapp.md`（Active v1.10.2；小程序首期已合入 main，正式录屏与 OSV 例外清理 Pending）
- `docs/plans/active/P014-admin-prototype-layout-refinement.md`（Active v2.2.29；七页返工已获签收，UI-7 复核与 UI-12 功能复核进行中；P015 API Gap Review 本轮已通过，P016 API-32 与 C01 Phase 2 已完成）
- `docs/plans/active/P015-admin-api-gap-review.md`（Active v1.2.1；P014-API-01～32 第二轮现状复核已通过；A 项后续逐个建任务 Spec，B/C 项先补 Active 产品事实）
- `docs/plans/active/P016-admin-api-implementation-roadmap.md`（Active v0.5.4；Candidate 与批次顺序不变；B01 Phase 1、Phase 2 C01 已完成，下一门槛为 Phase 3）
- `tasks/P016-B01-work-orders.md`、`tasks/completed/P016-B01-C01-work-order-sla-statistics.md`（B01 主 Spec 进行中；C01 已完成归档）
- `tasks/completed/P016-API-01-work-order-reopen-confirmation.md`（API-32 隔离手验通过并归档）
- `tasks/completed/P010-uat-issue-tracker.md`（负责人指示归档；代码与自动验证完成，真实样本人工验收仍 Pending）
- `tasks/completed/P012-UI-8-login-mobile-shells.md`、`tasks/completed/P012-UI-9-owner-repair-pages.md`（负责人指示归档未确认 Spec；未实施/未验收）

## 当前验证状态

- Git：`origin/main` 最新为 PR #40 合并（`5798e9e`，P009 UAT 收尾与 P010-01~15 修复、安全扫描修复已合入）；工作分支 `feat/m8-agent-governance-operations` 已全部合入 main。
- 文档体系：全部稳定文档 Active，追踪矩阵 87 行 `Ready`，无未关闭阻塞级问题；三端视觉基线为 Design System v2.0.2，管理端已完成可信智能视觉迁移，业主端/维修端与登录页仍由 P012 收口。
- 产品代码基线：
  - Java：Spring Boot 4.1.0 + Java 17 + Maven Wrapper 3.9.9，Modulith 模块结构验证通过；Flyway V1~V24.4 已落地，`application_role` 无 BYPASSRLS 受 RLS 约束。
  - 前端：Vue 3.5.41 + Vite 7.3.6 + Element Plus 2.14.4，`vue-tsc`/ESLint/build 全绿；`packages/api-client` 生成 Client 入 Git，`check:client` 通过。
  - Agent Runtime：Python 3.13.12 + FastAPI + LangGraph 1.2.10，`ruff`/`mypy`/`pytest`（130 个）全绿；`serviceAuth` 契约两端落地；Model Gateway 完成真实 HTTP mock 网关连通验证。
- 测试基线：
  - Java：2026-09-15 P010-15 最终统一门禁 731/731，0 failure/error/skip（含公开 `POST /payments` 审计失败整事务回滚回归，此前 Worker 生命周期 3 项既有失败未复现）；2026-09-14 P010-12 Review 后曾为 718/718。
  - 2026-09-13 UAT 修复 Java：首次完整门禁 710 项中 2 项既有 Worker 时序失败，该类单独复跑 3/3；第二次完整门禁 710/710。
  - 2026-09-14 Review follow-up Java：受影响专项 101/101；首次完整 714 项有 1 项旧测试夹具未适配新必填来源字段及 2 项 Worker 时序抖动，修正夹具并复跑安全+Worker 4/4；最终 `clean verify` 714/714，0 failure/error/skip，JAR 生成。
  - Web：2026-09-28 P016 C01 统计接线：23 个测试文件、136/136 通过，typecheck、lint、build 通过；OpenAPI 校验通过（71 条既有 warning）。生成 Client 重新生成稳定，确认 Index 原为空后临时暂存生成文件执行 `check:client` 通过，随后撤销暂存。Java Clock 固定时刻下 `WorkOrderIntegrationTest` 29/29 通过，统计专项 2/2。P016 API-32 克隆隔离库手工验收已通过，详见归档任务；常驻演示库未写入。2026-09-25 P013-7 本地真实 API 验收与 P013-8b 待审批修复后全量 130/130（22 个测试文件）；typecheck、build、diff check 通过；lint exit 0（55 warnings）；构建产物已移除 Inter Tight。工作台、工单列表、Agent 控制/失败任务三类 1440×900 截图、焦点环与无横向溢出检查完成；待审批摘要/队列差异已修复。P013-7 随后修正危险色、量化代表性 Token 对比度并复核 L1/L2/L3、Agent 事实源码；负责人接受现有证据并豁免修色后认证态截图与逐页复验。P013 已验收归档。P014-UI-7 Web 全量门禁 131/131，typecheck/build 通过、Lint 0 error/55 条既有 warning。
  - Python：2026-09-15 当前完整门禁 130/130、ruff、mypy 通过；覆盖结构化拒绝传播、账单唯一选择及日期/金额消歧。
  - OpenAPI/Client：v1.1.9 校验通过（72 个现存 lint warning），Client 已按管理看板待审批可见范围说明重新生成。
  - Migration：V1~V24.4 全部通过。
- CI 流水线（`.github/workflows/ci.yml`）按 Quality Spec §18 编排，PR/主干阻塞失败阻止合并。
- M1 验收（2026-08-12）：P002-M1-6 人工验收清单 A—D 全部通过。P001 归档。
- M2 验收（2026-08-19，P003-M2-6）：US-001/US-002 完整链路通过，AC-001~005/AC-028 验收完成。P003 归档。
- M3 验收（2026-08-21，P004-M3-6）：US-003 人工链路通过，AC-008/AC-031 验收完成。P004 归档。
- M4 验收（2026-08-23，P006-M4-6）：MiMo 真实联调成功，编造率 0，P/R 如实记录。P006 归档。
- M5 验收（2026-08-29，P007-M5-8）：PR #32 于 2026-08-30 合入 main。P007 归档。
- M6 验收（2026-08-22，P005-M6-8）：PR #30 合入 main。P005 归档。
- M7 验收（2026-09-01，P008）：M7-0~M7-8 全部完成，含 create-work-order 接线，PR #33 已合入 main。P008 归档。
- M8 验收（2026-09-14，P009）：桌面页面、缴费承诺登记和移动端 UAT 已通过；UAT follow-up Review Approved。下一次自然到期样本的完成审计复验、录屏、签字 Pending。P009 于 2026-09-21 归档。
- M9 验收（2026-09-19，P011）：演示库重置、三服务健康、维修决策/业主隔离、L2 时间线、拒单后重新决策、对象分页/搜索、管理端截图及终态最终刷新均已验证；Independent Review Approved。P011 于 2026-09-21 归档。
- M10 验收（2026-09-15，P010）：P010-01～15 已完成代码、自动回归和完整门禁；P010-15 Review Approved。下一次自然到期样本人工复验、录屏和签字 Pending。P010 于 2026-09-21 归档。

## 接手提示

继续工作前依次读取：

1. `AGENTS.md`
2. 本文件
3. 检查 Git 状态（`git status --short` + `git log --oneline -10`）
4. 按任务需要读取 `docs/00-index.md`、活跃 ExecPlan（移动端与三端收口读取 P012）；P013 管理端实现与验收记录已归档至 `docs/plans/completed/`
