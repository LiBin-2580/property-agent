---
title: 当前项目状态
status: Active
version: 1.131.105
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-10-04
last_reviewed: 2026-10-04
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
  - docs/plans/completed/P014-admin-prototype-layout-refinement.md
  - docs/plans/active/P015-admin-api-gap-review.md
  - docs/plans/active/P016-admin-api-implementation-roadmap.md
  - docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md
  - docs/plans/completed/P016-B02-C10-audit-export-implementation.md
  - docs/plans/completed/P016-B02-C03-internal-account-audit.md
  - tasks/completed/P016-B02-C06-owner-account-edit.md
  - tasks/completed/P016-B02-C05-audit-exception-lifecycle.md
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
  - docs/decisions/ADR-018-work-order-batch-reason-lifecycle.md
  - docs/decisions/ADR-019-batch-assignment-manual-retry-limit.md
  - docs/decisions/ADR-020-import-preview-request-temp-files.md
---

# 当前项目状态

## 当前版本

物业 Agent V1 持续完善与商务推广阶段。M1—M7 已完成并归档，P009/P010/P011 已完成；P014 管理端 UI 升级已于 2026-10-03 归档；当前并行跟踪 P012 三端视觉收口、P013 小程序尾项和 P016 管理端 API 分批升级。比赛交付日 2026-09-05 已过。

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

- P014-UI-7 / UI-12 管理端 15 菜单：**已于 2026-10-03 由负责人确认收口归档**；功能复核暴露的 32 项能力缺口移交 P015/P016，未执行项如实记录。P015 已完成 P014-API-01～32 第二轮源码、契约、Client、前端及 Active 需求静态复核，负责人于 2026-09-28 确认 Gap Review 通过；源码核查不代表端点运行时验证。P016 B01 Phase 1–5 已完成并于 2026-09-29 关闭；13.b 延期且不计交付；22.a 自动化验证通过，完整写路径浏览器 E2E 和统计接口最新后端复验仍是负责人接受的既有遗留（负责人 2026-09-29 指示不做浏览器视觉验收）。22.b 同步方案 20 项 Testcontainers P95=3232ms 超门槛的实现事实保留，已按批准方案改为异步受理。负责人于 2026-09-29 确认异步 Worker、RUNNING 长期保留/完成后 24 小时清理、FailedTask correlationId 恢复、不设完成 SLA，接受 ADR-018 reason 暂存规则，并批准 ADR-019：仅批量派单可在自动上限后通过既有 Retry 最多提交 3 次，其他任务策略不变。Phase 5.5 验收于 2026-09-29 完成：RLS 跨租户/社区、租约过期重领与部分提交后中断恢复、24 小时清理边界与 FailedTask 长期保留、L2/L3 风险竞态均通过自动化用例（`WorkOrderIntegrationTest` 全类 40/40）；真实进程登录态端到端在一次性隔离库验证 202 → COMPLETED、逐项成功、无重复派单、审计关联与 payload 清理，隔离环境已清理，常驻演示库未写入。全量 `clean verify` 曾报 workorder↔workflow 模块环（`C03-BLK-MODULITH-001`），负责人批准方案 Z：`workorder.api` 新增 `BatchAssignmentTaskPort`（入队、清理，workflow 实现）与 `BatchAssignmentExecutionPort`（状态/续跑，workorder 实现），批量 TaskHandler 归入 `workflow`，依赖恢复 workflow → workorder.api 单向并同步 System Design §7.3（v1.1.9）；Modulith 结构验证与全量门禁通过。P015 C / Not Ready 保留为 Gap Review 快照。
- P016 B02（身份、账号与运营审计）：**Phase 1–6 已完成；C03/C04/C06/C07/C09/C10 均经负责人验收关闭并完成自动化验证。**C01/C02 已交付；C08 当前 Deferred。C10 已通过 TEST-OPS-005、负责人功能/视觉验收并归档。Phase 7 C05 已完成实施及作者记录的自动验证，负责人于 2026-10-03 确认视觉验收通过并指示收口归档；独立实现 Review 的三条遗留（409 保留输入、读拒绝审计口径、If-Match 优先级）已于 2026-10-03 修复并重跑门禁（后端全量 877/877，0 failure/error/skip；前端定向 12/12、typecheck/lint/build 通过）。**2026-10-04 隔离环境真实 HTTP 验证完成并正式关闭 C05**：JDK 17 启动真实 JAR（877/877 产物）连接一次性克隆库，C05 七个 operation 的 38 项场景全部符合 Active 契约与 BR-033；隔离环境已清理，常驻演示库零写入，证据摘要见 `evidence/P016-B02-C05-evidence.md`。负责人视觉验收已通过，功能页面验收未单独记录。B02 整体仍保持打开，待批次收口决策。
- P016 B03（社区台账、联系人与 Excel 导入）：04.b/05.b/18/19.b 按负责人决定 Deferred、不计交付；P015 Not Ready 分类保留为历史快照。负责人于 2026-10-04 通过 10.b Spec/ExecPlan Review，10.b Coding Ready；**同日 Phase 1 D 项回归完成**（04.a/05.a/10.a/19.a 定向回归 28/28 通过：PropertyLedger 6、Import 7、SecurityIsolation 15）且**分页 total 缺口以临时探针隔离核验通过**（3/3，total 全量语义、探针即删），JDK 17 进程级环境 + Testcontainers 一次性库，常驻演示库零写入，证据 `evidence/P016-B03-phase1-regression-evidence.md`；负责人同日授权 10.b Phase 2 编码（仅限 10.b），实施进行中。10.c 的预检临时缓冲语义已由 ADR-020 批准，并传播到 PRD v1.1.21、System Design v1.1.18、OpenAPI v1.1.29、Quality v1.4.27；10.c 正式 Coding Readiness 等 10.b Phase 2 验收后按 P016 放行。B03 Client 已于 `613e4d2` 基于 OpenAPI 1.1.28 生成，实施时按 1.1.29 重生成验证。
- P013 业主/维修小程序（历史实施标签 P012）：首期已合入 main（PR #43），PR #49 的 Review 补证已完成；用户已确认正式录屏延期。Vitest 已升级 4.1.11 并移除两条例外；PR #50 已经李彬 Review 并合入，两个 CI 通过；ADR-017 当前为 Active v1.1.1。小程序复用既有 API，不改变服务端业务权限；原业主/维修 Web 保留回退入口。
- P012（三端可信智能运营视觉迁移）：**Active v1.2.1，待负责人确认移动端与三端收口边界**。已审计全局 Token、Element Plus 主题、字体依赖、37 个 Vue 文件和编码规范残留；管理端 P014 使用 Design System §6.1 局部原型蓝规则，业主/维修共享靛蓝不变。P012-UI-8/9 的未确认 Spec 已按负责人指示归档；登录与业主/维修 H5 未实施、未验收，后续是否新建任务待边界确认。

## 下一步

1. **P016 B02 遗留收口：** C05 子项已于 2026-10-04 经独立 Review 正式关闭：三条 Review 遗留已修复、后端全量 877/877、隔离环境真实 HTTP 验证 38 项通过；负责人视觉验收已通过，功能页面验收未单独记录。B02 整体仍打开，批次收口另行决策。
2. **P016 B03 后续门槛：** 10.b 已 Coding Ready；Phase 1 D 项回归（28/28）与分页 total 核验（3/3）已于 2026-10-04 完成，负责人同日授权 10.b Phase 2 编码（仅限 10.b），实施进行中。10.b 实施验收后，正式完成 10.c Phase 3 Coding Readiness，再按序进入 Phase 4；ADR-020 已确认请求期间容器临时缓冲并在成功/失败响应结束后清理。04.b/05.b/18/19.b Deferred、不计交付；10.c 及其余项未授权。
3. **P012 移动端与三端收口**：负责人已指示归档未确认的 UI-8/9 Spec；相关登录和业主/维修 H5 清理未实施、未验收。确认是否建立新任务或调整最终收口边界后，再安排迁移与 Legacy 清零。
4. **P013 小程序**：PR #50 已由李彬确认并合入，两个 CI 成功，ADR-017 已激活。正式录屏继续按用户决定延期，恢复时补齐七段 MP4 元数据/索引并运行适用最终门禁。三项包级例外及一项漏洞 ID 例外按 2026-10-31/正式发布门禁清理。
5. **人工证据**：下一次自然到期样本缴清后，在管理端确认唯一 WORK_ITEM_COMPLETED / PENDING → DONE；补正式录屏索引和负责人签字，不用自动化结果代替人工结论。
6. **M9 性能与比赛交付**：人工证据完成后，启动容量、性能、eval、恢复演练和比赛交付包。

## 当前阻塞

- `BLK-DEL-003`（实现门禁）：M2 部分已关闭（2026-08-19），M3 部分已关闭（2026-08-20），M4 部分已关闭（2026-08-23），M5 部分已关闭（2026-08-26），M6 部分已关闭（2026-08-22），M7 部分随 P008 执行关闭；无未关闭阻塞。
- `BLK-SYS-007`（真实 MiMo 联调）：**部分关闭（2026-08-23）**——网关连通成功 + 编造率 0 + 错误路径验证通过；P/R 未达标如实记录（精确率 0.692/召回率 0.667 < 0.90），不降阈值。图片多模态验证留 M9。
- 无可靠来源的行业数字已排除出项目事实；效率和收益数字仅作为试点假设，不进入 V1 硬性验收。
- **P016 B01 Phase 5 实施门禁：已解除（2026-09-29）。** 同步 20 项 P95=3232ms 超门槛的实现事实保留，异步受理方案已完成功能验收：3 次边界、并发原子性、授权/审计、attempts 约束、RLS、中断恢复与 24 小时清理均有自动化证据；真实会话登录态端到端通过。
- **`C03-BLK-MODULITH-001`（已解决，2026-09-29）：** 全量 `clean verify` 曾报 Modulith 结构验证失败——`Cycle detected: Slice workflow -> Slice workorder -> Slice workflow`。按负责人批准的方案 Z：`workorder.api` 新增 `BatchAssignmentTaskPort`（入队、payload 清理，workflow 实现）与 `BatchAssignmentExecutionPort`（批次状态、续跑，workorder 实现），批量 TaskHandler 归 `workflow` 模块；依赖恢复 workflow → workorder.api 单向，System Design §7.3 与修订记录同步（v1.1.9）。`ModulithStructureTest` 与全量门禁通过。
- **P016 B02 状态：** `C01-BLK-001` 已解决；C03/C04/C06/C07/C09/C10 已验收关闭，C08 Deferred。C05 已于 2026-10-04 完成独立 Review 并正式关闭：三条实现 Review 遗留已修复并重跑门禁（后端全量 877/877），隔离环境真实 HTTP 验证 38 项全部通过（JDK 17 + 一次性克隆库，隔离环境已清理）。负责人视觉验收通过，功能页面验收未单独记录；B02 整体保持打开。
- `BLK-P012-001/002/003` 均已于 2026-09-20 关闭；核心实现无未关闭 Blocking，但 P013 交付证据仍未完成，计划不能归档。
- P013 交付阻塞：用户已确认 P012-6b 录屏延期；2026-10-03 李彬已在 PR #49 Conversation 明确确认 Review 通过，Review 补证完成。七段正式微信 MP4 及元数据恢复并复核前，P013 不归档。
- P013 安全状态：PR #50 两个 CI 成功，李彬已确认并合入 `1d85043`；ADR-017 为 `Active v1.1.1`。全部漏洞例外仍于 2026-10-31 到期，且正式发布前必须清零。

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
- `docs/plans/completed/P016-B02-C04-audit-statistics-implementation.md`（2026-10-02 归档；C04 负责人验收通过）
- `docs/plans/active/P012-trusted-ai-visual-system-migration.md`（Active v1.2.1；UI-8/9 未确认 Spec 已归档，移动端实现未完成，最终边界待确认）
- `docs/plans/completed/P013-admin-trusted-ai-frontend-migration.md`（2026-09-25 归档；P013-UI-1～UI-7、P013-8a/b 与 P013-7 均验收完成）
- `docs/plans/active/P013-owner-repair-miniapp.md`（Active v1.10.11；PR #50 Review/合并与两个 CI 已收口，ADR-017 已激活；正式微信录屏继续延期）
- `docs/plans/completed/P014-admin-prototype-layout-refinement.md`（Archived v2.3.0；管理端七页返工与 15 菜单视觉验收完成，功能复核缺口移交 P015/P016，2026-10-03 归档）
- `docs/plans/active/P015-admin-api-gap-review.md`（Active v1.2.3；P014-API-01～32 第二轮现状复核已通过；A 项后续逐个建任务 Spec，B/C 项先补 Active 产品事实）
- `docs/plans/active/P016-admin-api-implementation-roadmap.md`（Active v0.9.25；B01 已关闭；B02 状态见 Batch；B03 10.b Coding Ready，10.c 等 Phase 2 验收后正式就绪评估；ADR-020 已确认请求期缓冲边界）
- `docs/plans/active/P016-B03-10b-import-history.md`（Active v0.2.0；Phase 2 Coding Ready；Phase 1 回归与单独编码授权待完成）
- `docs/plans/active/P016-B03-10c-import-mapping-preview.md`（Active v0.2.0；方案已批；Phase 2 验收后正式完成 Phase 3 Coding Readiness，Phase 4 编码授权待另行确认）
- `docs/plans/completed/P016-B02-C05-audit-exception-lifecycle.md`（Archived v0.5.0；C05 实施完成、负责人视觉验收通过；三条 Review 遗留已修复并重跑门禁；2026-10-04 隔离环境真实 HTTP 验证 38 项通过）
- `docs/plans/completed/P016-B02-C10-audit-export-implementation.md`（Archived v0.5.0；C10 实施、TEST-OPS-005 自动化验证与负责人功能/视觉验收完成，2026-10-03 归档）
- `docs/plans/completed/P016-B02-C09-owner-notification-implementation.md`（Archived v0.3.0；V28、Java/Web 与定向回归完成；2026-10-03 负责人功能/视觉验收通过）
- `docs/plans/completed/P016-B02-C07-owner-registration-statistics-implementation.md`（Archived v0.4.0；C07 实施、自动门禁、最终 Review 和负责人验收完成）
- `docs/plans/completed/P016-B02-C04-audit-statistics-implementation.md`（Archived v0.4.0；C04 实施、自动化验证和负责人验收完成，2026-10-02 归档）
- `tasks/P016-B02-identity-and-operations-audit.md`、`tasks/P016-B02-spec-review.md`、`tasks/P016-B02-C08-wechat-binding-statistics.md`（未关闭件与 Deferred 件留根目录）；`tasks/completed/` 已归档 C01～C10 全部已完成 Child Spec 及 C10-TEST-OPS-005（C01/C02/C10-TEST-OPS-005 于 2026-10-04 按 README 防遗漏机制补归档，C03/C05/C06/C09 归档件同步补入 Git；C05 视觉验收通过、三条 Review 遗留已修复、2026-10-04 隔离 HTTP 验证 38 项通过；B02 未整体关闭）
- `tasks/P016-B03-community-ledger-contact-import.md` 与 10.b/10.c Child Spec（10.b Coding Ready；10.c 方案已批准、正式 Coding Readiness 等 Phase 2 验收后；当前未授权编码）；04.b/05.b/18/19.b Deferred、不计交付。
- `tasks/completed/P016-B01-work-orders.md`、`tasks/completed/P016-B01-C03-batch-work-order-assignment.md`、`tasks/completed/P016-B01-C01-work-order-sla-statistics.md`、`tasks/completed/P016-B01-C02-work-order-decision-evidence.md`（B01 已关闭；C01 完成，C02 延期且不计交付）
- `tasks/completed/P016-API-01-work-order-reopen-confirmation.md`（API-32 隔离手验通过并归档）
- `tasks/completed/P010-uat-issue-tracker.md`（负责人指示归档；代码与自动验证完成，真实样本人工验收仍 Pending）
- `tasks/completed/P012-UI-8-login-mobile-shells.md`、`tasks/completed/P012-UI-9-owner-repair-pages.md`（负责人指示归档未确认 Spec；未实施/未验收）

## 当前验证状态

- Git：`origin/main` 最新为 PR #51 合并（`1c94432`，P013 收尾、miniapp Vitest 升级与 ADR-017 激活）；本地 `main` 已同步至 `1c94432`。工作分支 `codex/admin-api-implementation` 于 2026-10-04 合并该 main 快照并解决 `docs/00-index.md`、`docs/CURRENT.md` 文档冲突（融合 P013/P014 收尾事实与 P016 B01/B02/B03 实施状态），P016 实施提交随合并保留，尚未推送/合入 main。
- PR #49 门禁（历史记录保留）：head `751b65b` 已于 2026-10-02 由李彬合入 `main`，merge commit `8358a092`；`npm run verify` 与 `verify:security` 均成功。录屏恢复时重新拉取最新干净 main 并构建，不使用历史产物或存在其他 WIP 的工作树。
- PR #50 门禁（历史记录保留）：head `cebbedf` 的统一验证及安全扫描均 completed/success（CI run `37107176423`）；李彬 Review 通过，PR 已合入 main（`1d85043`）。
- 文档体系：PRD v1.1.21、Product Design v1.1.23、Domain Model v1.1.10、System Design v1.1.18、OpenAPI v1.1.29、Quality v1.4.27、Traceability v1.1.26 已同步 C05 与 B03 规则；ADR-020 记录 10.c 请求期临时缓冲决策；ADR-017 激活（Active v1.1.1，例外 2026-10-31 到期）。C09/C10 均已完成负责人功能/视觉验收与自动化验证并关闭，C10 实施计划已归档（v0.5.0）；ADR-018/019 与 C06 历史规则保持不变。
- 产品代码基线：
  - Java：Spring Boot 4.1.0 + Java 17 + Maven Wrapper 3.9.9；C09 新增 V28，空库 Migration 计数 32；**2026-10-03 C10 全量 `clean verify` 834/834**（786 基线 + C10 新增 CSV 编码器 11、导出集成 37），0 failure/error/skip，BUILD SUCCESS，JAR 生成。新增覆盖导出权限/角色、可信 Tenant/Community 隔离、`from`/`to` 与 31 天边界和 `asOf` 截断、10,000 成功与 10,001 为 422 无部分 CSV、CSV 字段白名单/空值/BOM/转义/公式防护、操作审计与审计写失败零文件字节、响应头与不落对象存储；Modulith 结构验证通过。
  - 前端：Vue 3.5.41 + Vite 7.3.6 + Element Plus 2.14.4；C10 抽取导出纯逻辑并新增 19 项导出测试，typecheck/lint/build 通过；全量 Web 219/220（唯一失败是既有未修改的 OwnerImportResultPage 旧 Token 断言）。C10 导出不显示白名单外字段；生成 Client 重生成 SHA-256 稳定。
  - Agent Runtime：Python 3.13.12 + FastAPI + LangGraph 1.2.10，`ruff`/`mypy`/`pytest`（130 个）全绿；`serviceAuth` 契约两端落地；Model Gateway 完成真实 HTTP mock 网关连通验证。
- 测试基线：
  - Java：**2026-10-02 P016 B02 C07 全量 `clean verify` 771/771，0 failure/error/skip，JAR 生成**（含 C07 新增 `OwnerAccountStatisticsIntegrationTest` 5 项与应用服务测试 1 项）；最终类型/布局微调后 C07 定向测试再次 6/6。此前 2026-09-30 C04 全量 `clean verify` 766/766（含 `AuditEventStatisticsIntegrationTest` 6/6）；C01/C02 全量 760/760，Phase 2 回归专项 108/108，`WorkItemControllerIntegrationTest` 13/13，`AuditEventQueryIntegrationTest` 28/28；更早批次验证记录保留如下：2026-09-30 P016 B02 C01 全量 758/758；2026-09-29 P016 B01 C03 全量 758/758（含 `ModulithStructureTest`、`WorkOrderIntegrationTest` 40/40、`MigrationTest` 31 项迁移计数）；2026-09-15 P010-15 统一门禁 731/731。
  - Java：**2026-10-02 P016 B02 C06 全量 `npm run verify` 中 Maven `verify` 782/782，0 failure/error/skip，BUILD SUCCESS、JAR 生成**；C06 定向 `OwnerPortalIntegrationTest` + `OwnerAccountApplicationServiceTest` 25/25。此前 C03 全量 `clean verify` 776/776（含审计失败回滚）、C07 771/771、C04 766/766、C01/C02 760/760 与 Phase 2 回归 108/108 等记录保留。
  - Web：2026-10-02 C06 全量 33 个测试文件、197/197 通过，typecheck、lint、build 通过；新增手机号编辑入口/字段边界/校验与错误反馈测试。此前 C03 32 个测试文件、194/194（账号历史面板）、C02 31 个测试文件、185/185，C01 30 个测试文件、181/181 等记录保留。
  - 统一门禁：2026-10-02 C06 `npm run verify` 全部通过；Java 782/782、Python 130/130、Web 197/197，miniapp typecheck/build 通过（36 项通过、4 项按既有条件跳过）；OpenAPI 校验通过（70 条 lint warning），生成 Client 确定性与 check 通过。Maven 在测试汇总后打印 Surefire fork 收尾提示，但最终 `BUILD SUCCESS`，根命令退出码为 0。
  - 2026-09-13 UAT 修复 Java：首次完整门禁 710 项中 2 项既有 Worker 时序失败，该类单独复跑 3/3；第二次完整门禁 710/710。
  - 2026-09-14 Review follow-up Java：受影响专项 101/101；首次完整 714 项有 1 项旧测试夹具未适配新必填来源字段及 2 项 Worker 时序抖动，修正夹具并复跑安全+Worker 4/4；最终 `clean verify` 714/714，0 failure/error/skip，JAR 生成。
  - Web：2026-09-30 P016 B02 C02：31 个测试文件、185/185 通过，typecheck、lint、build 通过；新增 `account-list-login-history.spec.ts`（查询参数、行级入口与账号上下文、状态分支与请求序号、只读无写操作）。2026-09-30 P016 B02 C01：30 个测试文件、181/181 通过，新增 `admin-home-work-items.spec.ts`。2026-09-29 P016 B01 C03：全量 24 个测试文件、143/143 通过；OpenAPI 校验通过（71 条既有 warning）；生成 Client 连续生成哈希一致。Java `WorkOrderIntegrationTest`、`FailedTaskReliabilityIntegrationTest`、`AgentBridgeIntegrationTest` 合计 62/62 通过，随后人工 Retry 并发边界专项 1/1 通过。2026-09-28 P016 C01 统计接线 Java `WorkOrderIntegrationTest` 29/29、统计专项 2/2；P016 API-32 克隆隔离库手工验收已通过，详见归档任务；常驻演示库未写入。此前 P013/P014 验证记录保留为历史。
  - Python：2026-09-15 当前完整门禁 130/130、ruff、mypy 通过；覆盖结构化拒绝传播、账单唯一选择及日期/金额消歧。
  - OpenAPI/Client：v1.1.9 校验通过（72 个现存 lint warning），Client 已按管理看板待审批可见范围说明重新生成。
   - Migration：既有 V1~V24.4 基线通过；P016-B01-C03 V25/V26/V27 随本次提交入库，`MigrationTest.emptyDatabaseMigratesSuccessfully` 更新为 31 项并通过；V27 约束、独立跨 Tenant/Community RLS 与 24 小时清理边界均已由集成测试验证。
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
