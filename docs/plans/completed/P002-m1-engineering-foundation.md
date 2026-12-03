---
title: M1 工程底座与验证基线落地计划
plan_id: P002
status: Active
version: 0.1.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-08-07
last_updated: 2026-08-07
scope:
  - 按 System Design 建立 monorepo 工程骨架
  - Docker Compose 本地环境（PostgreSQL 18.x、对象存储、Nginx）
  - Flyway 基线 Migration、数据库角色与 RLS 基础框架
  - 三服务（Web/API/Agent Runtime）最小可启动骨架
  - 统一验证命令、CI 流水线、浏览器兼容性与性能基准冻结
  - serviceAuth（HMAC）与 Model Gateway 最小连通验证
out_of_scope:
  - 任何业务实体、业务 API、业务页面的实现
  - 身份、台账、客服、工单、账单、催缴等业务功能
  - 具体业务 Migration 表结构
governing_document: docs/09-delivery-plan.md（M1 里程碑）
---

# M1 工程底座与验证基线落地计划

## 1. 目标与最终结果

本计划执行 Delivery Plan 的 M1 里程碑（代码初始化），把当前"只有文档、没有代码"的工作区推进到"三服务可启动、数据库可迁移、验证命令统一、CI 绿色"的工程底座状态，关闭代码初始化门禁（`BLK-QS-002`、`BLK-QS-003`、`BLK-DEL-003` 的 M1 部分）。

完成后应当达到以下可观察结果：

1. `infra/compose` 一条命令启动 PostgreSQL 18.x（`property_app` 业务库 + `agent_runtime` Checkpoint 库）、S3-compatible 对象存储与 Nginx。
2. `apps/server`（Spring Boot 4.1.x）与 `agent-runtime`（Python 3.13.12 FastAPI）通过健康检查；`apps/web`（Vue 3 + TypeScript）可本地启动并访问登录占位页。
3. Flyway 空库升级成功：Tenant/Community 种子、数据库角色（`application_role`/`migration_role`/`agent_role`）、`FORCE RLS` 基础 Policy 生效。
4. 统一验证命令可一键执行静态检查与构建（前端类型检查、Java 编译与 Modulith 结构验证、Python 静态检查、OpenAPI 规范校验）。
5. CI 流水线首个绿色构建；浏览器兼容性冻结版本与性能测试基准记录在案（关闭 `BLK-QS-002`、`BLK-QS-003`）。
6. `serviceAuth`（HMAC，ADR-013）签名/验签通过最小契约测试；Model Gateway 对 MiMo 完成最小连通验证（可用 mock 网关占位）。

## 2. 当前工作区状态

工作区仅包含文档体系（`docs/` 下全部 Active 文档）与治理文件，无任何产品代码目录。Git 当前分支为 `docs/delivery-plan-coding-readiness`。技术栈已由 ADR-004、ADR-006、ADR-007、ADR-009、ADR-011、ADR-012、ADR-013 确认；精确 patch 版本、锁文件与统一验证命令在本计划落地。

## 3. 工作范围和明确不包含内容

### 3.1 包含

- 目录骨架（System Design §3.1）：`apps/web/{admin,repair,owner,shared}`、`apps/server`、`agent-runtime/{orchestrator,agents,model_gateway,tool_client,checkpoints}`、`packages/api-client`、`infra/{compose,nginx}`。
- `infra/compose`：PostgreSQL 18.x、MinIO（或等价 S3-compatible 模拟）、Nginx 配置（同源反代、TLS 占位）。
- `apps/server`：Spring Boot + Maven Wrapper、Spring Modulith 模块骨架（模块注册与结构验证）、MyBatis-Plus 与 Flyway 集成、Spring Session JDBC、Argon2id 依赖、CSRF 与安全配置骨架、健康检查与 RFC 9457 Problem Details 错误处理骨架。
- Flyway 基线：角色创建与授权、Tenant/Community 种子、RLS 基础 Policy（`FORCE RLS`、`application_role` 无 `BYPASSRLS`）。
- `apps/web`：Vue 3 + TypeScript + Vite、Vue Router、Pinia、Element Plus、OpenAPI 生成 Client（`packages/api-client`）接入、三端路由分区骨架与登录占位页。
- `agent-runtime`：FastAPI 骨架、服务间认证（`X-Service-Id + X-Timestamp + X-Nonce + X-Body-Hash + HMAC-SHA256`，ADR-013）签名/验签中间件、Model Gateway 最小客户端（超时/重试框架，可用 mock 网关）、LangGraph 依赖引入与空图骨架。
- 统一验证命令：跨平台单一入口，覆盖 Quality Spec §5 全部静态检查与构建项；README 安装运行节同步。
- CI：GitHub Actions 流水线（静态检查 → 构建 → OpenAPI 校验 → 依赖与密钥扫描）。
- 冻结记录：浏览器兼容性版本（`NFR-UX-003`）与性能测试工具/数据集基准（`TEST-PERF-001/002`），写入 Quality Spec 或 README 指定位置。
- 契约测试最小集：`TEST-CON-001`（OpenAPI 规范校验）、`TEST-CON-004`（serviceAuth）、`TEST-MIG-001`（空库升级）。

### 3.2 明确不包含

- 任何业务实体、业务表、业务 API、业务页面与业务流程。
- 真实 MiMo 业务联调（仅最小连通验证；业务级联调属于 M4）。
- 性能测试执行（仅工具与基准冻结；执行属于 M9）。
- Excel 导入、对话、工单、账单、催缴等任何业务逻辑。

## 4. 关键约束和权威事实来源

- 技术栈与运行时：ADR-004、ADR-006、ADR-007、ADR-009、ADR-011；精确 patch 在本计划执行时冻结并记录。
- 数据库与租户隔离：ADR-009（PG 18、共享 Schema、`FORCE RLS`）、ADR-005（无 Redis）。
- 服务通信：ADR-010（Outbox、at-least-once、幂等内部 HTTP，本计划只搭骨架）、ADR-013（HMAC serviceAuth）。
- 部署与安全基线：ADR-012（单机 Docker Compose、服务端 Session、文件上限、RPO/RTO）。
- 质量与验证：`docs/08-quality-spec.md` §5（构建与静态检查）、§7（集成测试）、§11（Migration 测试）、`docs/09-delivery-plan.md` M1 节。
- 统一验证命令：以 Quality Spec §5 与 System Design §17 为验收依据，不虚构与最终技术栈不符的命令。

## 5. 目标目录或受影响文件

- 新增：`apps/**`、`agent-runtime/**`、`packages/api-client/**`、`infra/**`、`.github/workflows/**`、锁文件（`package-lock.json`、`pom.xml` 相关、`requirements.txt`/`pyproject.toml` 相关）。
- 修改：`README.md`（安装运行节）、`.env.example`（补齐）、`docs/08-quality-spec.md`（冻结版本/基准记录）、`docs/CURRENT.md`、`docs/00-index.md`（如需）。
- 不修改：任何 Active 业务文档的业务事实。

## 6. 里程碑与实施顺序

### P002-M1-1 仓库骨架与本地环境

1. 建立第 3.1 节目录结构与各服务初始化文件（`.gitignore` 已有，补充各子目录规则）。
2. 编写 `infra/compose`：PostgreSQL 18.x 双库、MinIO、Nginx；提供一键启动脚本与健康检查。
3. 验证：`docker compose up` 后两库可达，健康检查通过。

### P002-M1-2 Java 后端骨架与数据库基线

1. 初始化 `apps/server`：Spring Boot 4.1.x、Maven Wrapper、Spring Modulith 注册与结构验证、MyBatis-Plus、Flyway、Spring Session JDBC、Argon2id、CSRF、安全配置骨架、Problem Details 错误处理。
2. Flyway 基线 Migration：角色（`application_role`/`migration_role`/`agent_role`）、授权、Tenant/Community 种子、RLS Policy（`FORCE RLS`、`application_role` 无 `BYPASSRLS`）。
3. 健康检查端点与内部服务认证验证端点骨架。
4. 验证：空库 Flyway 升级成功（`TEST-MIG-001`）；`application_role` 连接无法绕过 RLS；Modulith 结构验证通过。

### P002-M1-3 Web 前端骨架与生成 Client

1. 初始化 `apps/web`：Vue 3 + TypeScript + Vite、Vue Router 三端路由分区（admin/repair/owner）、Pinia、Element Plus、ESLint 与 `vue-tsc` 严格类型配置。
2. `packages/api-client`：OpenAPI 生成 Client（基于 `docs/06-api-contract.yaml`）与生成脚本；生成结果纳入 CI 差异检查。
3. 登录占位页与三端布局骨架。
4. 验证：`vue-tsc` 与 ESLint 通过；生成 Client 与契约无差异（`TEST-CON-002`）。

### P002-M1-4 Agent Runtime 骨架与 serviceAuth ✅（2026-08-11）

1. ✅ 初始化 `agent-runtime`：Python 3.13.12、FastAPI、ruff/mypy 配置、LangGraph 依赖引入与空图骨架、Model Gateway 最小客户端（超时/重试框架，mock 网关优先）。
2. ✅ `serviceAuth` 中间件：HMAC 签名/验签、时间窗口（±5 分钟）、Nonce 去重（最小实现）、失败统一 401。
3. ✅ 验证：`serviceAuth` 最小契约测试通过（`TEST-CON-004`）；mock 网关连通；健康检查通过。
4. ℹ️ 偏差记录：Python 实际 3.13.12（uv standalone 最新支持），LangGraph 1.2.10（无 FastAPI 版本）、Starlette 0.55.2（带 FastAPI 版本）；V1 内部端点实现为独立 filter（服务端默认不加 application/json 安全头，客户端签名不受影响）。
5. ✅ 证据：`evidence/P002-M1-4-agent-runtime-evidence.md`、`evidence/P002-M1-4-service-auth-evidence.md`

### P002-M1-5 统一验证命令与 CI ✅（2026-08-12）

1. ✅ 统一验证命令：`scripts/verify.mjs` 跨平台单一入口（fail-fast），覆盖前端类型/Lint/构建/测试、OpenAPI 校验（`TEST-CON-001`）、生成 Client 一致性（`TEST-CON-002`）、Java 构建测试（含 Modulith/Testcontainers）、Python ruff/mypy/pytest；`verify:security` 走 osv-scanner（锁 v2.5.0）+ gitleaks（锁 v8.30.1）；写入 README 并冻结。发现问题并修复：osv-scanner v2.4+ 移除 `--exit-code-on-vulnerability`（发现漏洞默认退出码 1）；js-yaml 4.2.0 高危漏洞（`GHSA-52cp-r559-cp3m`/`GHSA-5p4m-2wfm-xmqj`，openapi-ts 传递依赖 ref-parser 固定 4.2.0）经 overrides 强制 4.3.1 修复；gitleaks 对 6 个本地占位/测试假密钥误报，`.gitleaks.toml` 白名单化。
2. ✅ CI：`.github/workflows/ci.yml` 按 Quality Spec §18 顺序编排（verify 与 security 独立 job，统一引用 `npm run verify`/`verify:security`），push main / PR 触发，任一阻塞失败阻止合并。
3. ✅ 验证：本地执行统一验证命令全部通过（前端 4 项、TEST-CON-001/002、Java 14 测试 BUILD SUCCESS、ruff/mypy/21 pytest）；`verify:security` 通过（312 包无漏洞、19 提交无密钥）；`docs/06-api-contract.yaml` v1.0.1 语法修复（`nullable` 改 3.1 `type` 数组、reset-password 补 4XX、YAML 缩进）并同步重新生成 Client。CI 首个构建绿色待 PR 推送后确认。
4. ✅ 证据：`evidence/P002-M1-5-verify-evidence.md`

### P002-M1-6 冻结记录与里程碑验收

1. 冻结并记录浏览器兼容性版本（`NFR-UX-003`，关闭 `BLK-QS-002`）。
2. 冻结并记录性能测试工具与数据集基准（`TEST-PERF-001/002`，关闭 `BLK-QS-003`）。
3. MiMo 最小连通验证记录（真实密钥或 mock 网关，注明验证级别）。
4. 按 Delivery Plan M1 完成定义与人工验收清单执行验收；更新 `docs/CURRENT.md`、P001/P002 进度与 `CHANGELOG.md`。

## 7. 编码或实施就绪门禁

本里程碑开始前：

1. `docs/09-delivery-plan.md` 已转 `Active`（已完成）。
2. 编码就绪评审通过（P001 里程碑 7，已完成：无未关闭 Blocking，仅剩实现门禁）。
3. 本 ExecPlan 经项目负责人确认。

每步完成必须满足 Quality Spec §5 对应静态检查与构建门禁；涉及 Migration 的步骤必须通过空库升级测试（`TEST-MIG-001`）；涉及契约的步骤必须通过 OpenAPI 校验（`TEST-CON-001`）。

## 8. 变更传播规则

- 技术栈、目录或验证命令与 Active 文档冲突时：停止并请求项目负责人决策，按 P001 §8 传播，先更新 System Design/ADR 再继续。
- 冻结的浏览器版本与性能基准：记录到 `docs/08-quality-spec.md` 对应位置并更新版本与修订记录。
- 本计划范围调整：经项目负责人确认后修订本文件并更新 `docs/CURRENT.md`。

## 9. 验证和人工验收方案

- 自动：统一验证命令一键执行（Quality Spec §5 全项）；`TEST-MIG-001`、`TEST-CON-001/002/004`；CI 绿色。
- 人工（Delivery Plan M1 人工验收）：
  1. 两名成员各自从零按 README 启动 local 环境成功；
  2. 浏览器打开 Web 骨架页，确认 Nginx 同源代理与登录占位页可访问；
  3. 查看 Flyway 迁移历史与 RLS Policy 生效（数据库侧检查）；
  4. Agent Runtime 健康检查与 serviceAuth 验签演示。

## 10. 风险与恢复方式

| 风险 | 影响 | 应对 |
|---|---|---|
| Spring Boot 4.1.x 与 MyBatis-Plus 3.5.x 精确兼容组合未验证 | 后端骨架失败 | Maven 依赖解析与最小编译 Spike 先行；失败则记录组合问题并请求决策（不擅自更换技术栈） |
| Windows 本地 Docker 环境差异 | compose 启动失败 | 提供启动前置检查脚本；以 Docker Compose 为唯一标准环境，本地差异记录到发现与意外 |
| 前端生成 Client 与契约体积大 | 构建缓慢 | 生成脚本按 tag 分区或按需生成；纳入 CI 差异检查 |
| MiMo 真实密钥不可用 | 连通验证受阻 | mock 网关先行（Quality Spec 假设 1），真实密钥验证延后到 M4，不阻塞本里程碑 |
| 统一验证命令跨平台差异 | 命令不可复现 | 以 PowerShell/批处理与 Bash 双入口或容器内执行方式保证一致性，写入 README |

## 11. 进度

- [x] 2026-08-07：创建本 ExecPlan（P002-M1）。
- [x] P002-M1-1：仓库骨架与本地环境。
  - 完成时间：2026-08-10
  - 结果：目录骨架按 System Design §5.1 建立；`infra/compose` 三服务（PostgreSQL 18.4 双库、MinIO、Nginx）启动并全部 healthy；一键启动脚本（PowerShell 验证通过，Bash 待 CI）与 `.env.example` 就绪。
  - 发现：MinIO 原定 `RELEASE.2025-10-15T17-29-55Z` tag 在 Docker Hub 不存在（社区版转 source-only），改用 `RELEASE.2025-09-07T16-13-09Z`；nginx 初次缺 healthcheck、`localhost` 解析 IPv6 导致健康检查失败，已修复。
  - 任务 spec：`tasks/P002-M1-1-repo-skeleton.md`、`tasks/P002-M1-1-docker-compose.md`
  - 验证证据：`evidence/P002-M1-1-evidence.md`
- [x] P002-M1-2：Java 后端骨架与数据库基线。
  - 完成时间：2026-08-10
  - 结果：`apps/server` Spring Boot 4.1.0 骨架完成（Java 17、Maven Wrapper 锁定 3.9.9、Modulith 13 模块注册与结构验证、MyBatis-Plus 3.5.17、Argon2id、CSRF、Problem Details、白名单健康检查）；Flyway V1~V3 基线（三角色、授权、Session 表、Tenant/Community 种子 + FORCE RLS）空库升级与真实库均成功；`TEST-MIG-001/004` 与 Modulith 验证全绿；健康检查端点与真实库 RLS 手工验证通过。
  - 发现：Spring Boot 4.1 自动配置模块化拆分（Flyway/Session JDBC 需显式依赖）、Boot BOM 不再托管 Testcontainers（显式 2.0.5 + artifact 改名）、migration_role 须为库 Owner 且带 CREATEROLE（否则 `permission denied for schema public` / `permission denied to create role`）、`set_config` 为事务局部变量（RLS 测试须 `setAutoCommit(false)`）、PG 18 无 `CREATE ROLE IF NOT EXISTS`。
  - 任务 spec：`tasks/P002-M1-2-spring-boot.md`、`tasks/P002-M1-2-flyway-rls.md`
  - 验证证据：`evidence/P002-M1-2-evidence.md`
- [x] P002-M1-3：Web 前端骨架与生成 Client。
  - 完成时间：2026-08-10
  - 结果：根 npm workspaces（`apps/*` + `packages/*`）+ `.gitattributes`（LF 统一）；`apps/web` Vue 3.5.41 + Vite 7.3.6 + vue-router 4.6.4 + pinia 4.0.2 + Element Plus 2.14.4（按需引入），严格 TS 5.9.3 + ESLint 10 门禁，三端懒加载分区 + 登录占位页（引用契约 `InternalLoginRequest` 类型）；`packages/api-client` 基于 `docs/06-api-contract.yaml` 用 @hey-api/openapi-ts 0.99.0 生成 16 文件（types/sdk/client，全量 140 操作，产物入 Git），`check:client` 落地 TEST-CON-002（正例 exit=0、契约改字段反例 exit=1）；`vue-tsc`/ESLint/build 全绿，dev server 四路径 200。
  - 发现：openapi-ts 0.99 手动 plugins 必须显式含 `@hey-api/sdk`；0.73+ 内置 client-fetch（无需外部依赖，已移除）；x- 扩展字段不进入生成产物（反例须用真实字段）；Windows 行尾须 .gitattributes 固定。
  - 任务 spec：`tasks/P002-M1-3-vue-frontend.md`、`tasks/P002-M1-3-api-client.md`
  - 验证证据：`evidence/P002-M1-3-evidence.md`
- [x] P002-M1-4：Agent Runtime 骨架与 serviceAuth。
  - 完成时间：2026-08-11
  - 结果：`agent-runtime`（Python 3.13.12 + FastAPI + LangGraph 1.2.10 空图 + Model Gateway 最小客户端）三端服务端口/健康检查就绪；`serviceAuth` 契约两端落地（Python 签名/验签/Nonce/审计 + Java filter/NonceStore/双密钥），TEST-CON-004 两端自动化通过（Python 21 个 + Java 9 个，全绿），跨服务手工冒烟通过（无头 401、合法 200、错误密钥 401）。
  - 发现：Python 3.13.14 不可用（uv standalone 最高 3.13.12，已确认采用）；LangGraph 1.2.10 无 FastAPI 版本、Starlette 0.55.2 才带 FastAPI 版本；服务端默认不添加 application/json 安全头，V1 内部端点实现为独立 filter（客户端签名不受影响）；PowerShell `Set-Content -Encoding UTF8` 会破坏 UTF-8 无 BOM 文件（本次修复 4 个 Java + 1 个 Python 文件，后续禁用）。
  - 任务 spec：`tasks/P002-M1-4-agent-runtime.md`、`tasks/P002-M1-4-service-auth.md`
  - 验证证据：`evidence/P002-M1-4-agent-runtime-evidence.md`、`evidence/P002-M1-4-service-auth-evidence.md`
- [x] P002-M1-5：统一验证命令与 CI。
  - 完成时间：2026-08-12
  - 结果：`scripts/verify.mjs` 统一验证入口（fail-fast：前端 4 项 + TEST-CON-001/002 + Java mvnw verify + Python ruff/mypy/pytest，`--security` 走 osv-scanner v2.5.0 + gitleaks v8.30.1）；`package.json` 冻结 `verify`/`verify:security`/`check:openapi`，README 同步；`.github/workflows/ci.yml` 按 Quality Spec §18 编排（verify/security 两 job，push main/PR 触发）；`apps/web` 补 vitest 4.1.10 与 auth-store 测试；契约 v1.0.1 语法修复（nullable→3.1 type 数组、reset-password 补 4XX、YAML 缩进）；本地 `npm run verify` 与 `verify:security` 全绿（312 包无漏洞、19 提交无密钥）；CI 首个构建待 PR 推送确认。
  - 发现：osv-scanner v2.4+ 移除 `--exit-code-on-vulnerability`（发现漏洞默认退出码 1）；js-yaml 4.2.0 高危漏洞（`GHSA-52cp-r559-cp3m`/`GHSA-5p4m-2wfm-xmqj`）来自 openapi-ts 传递依赖 ref-parser 精确固定 4.2.0，npm overrides 对已锁定精确依赖不生效（需删 lock 重装），overrides 强制 4.3.1 后 osv 扫描 0 漏洞；gitleaks 对本地占位/测试假密钥（`*_placeholder_2026`、`*-secret-2026`、`dev-placeholder-key`）的 generic-api-key 误报，用 `.gitleaks.toml` allowlist 精确白名单化；Windows shell:true 有 DEP0190 告警但 cmd.exe 手工拼接与 npm.cmd 引号规则不兼容，保留 shell:true（CI Node 22 无此告警）。
  - 验证证据：`evidence/P002-M1-5-verify-evidence.md`
- [x] P002-M1-6：冻结记录与里程碑验收。
  - 完成时间：2026-08-12
  - 结果：Quality Spec v1.1.0 冻结浏览器兼容性版本（Chrome/Edge 最新稳定版及上一稳定版，Chromium 151/150 基线）与性能测试工具/数据集基准（k6），关闭 `BLK-QS-002/003`；Agent Runtime Python 3.13.12 全仓库文档同步；新增 Model Gateway 真实 HTTP mock 网关连通测试（验证级别 mock，Python 23 用例全绿）；System Design §17 统一验证命令回填与 ADR-007/009/011 精确版本锁定回填；SecurityContext 决策（A 方案）登记 §13；M1 人工验收 A—D 全部通过（三服务健康检查、Nginx 四路径 200、Flyway V1~V3 + RLS 生效、serviceAuth 401/200/401）；`npm run verify` 全绿；P001 归档到 `docs/plans/completed/`。M1 工程底座里程碑完成。
  - 任务 spec：`tasks/P002-M1-6-browser-perf-freeze.md`、`tasks/P002-M1-6-python-version-sync.md`、`tasks/P002-M1-6-mimo-connectivity.md`、`tasks/P002-M1-6-docs-calibration.md`、`tasks/P002-M1-6-m1-acceptance.md`
  - 验证证据：`evidence/P002-M1-6-*-evidence.md`（4 份，验收见 m1-acceptance-evidence）

## 12. 发现与意外

- @hey-api/openapi-ts 0.99 手动定义 `plugins` 时必须显式包含默认插件 `@hey-api/sdk`，否则只生成类型、不生成 SDK 函数。
- @hey-api/openapi-ts 0.73+ 已内置 client-fetch（生成物自包含 `core/`），无需再依赖外部 `@hey-api/client-fetch` 包。
- openapi-ts 忽略 x- 扩展字段（不进 TS 类型）；TEST-CON-002 反例必须用真实 schema 字段变更才能检出差异。
- Windows 下生成物 LF/CRLF 差异会污染 `git diff`，必须用 `.gitattributes` 固定生成目录 `eol=lf`，避免 CI 误报。
- pinia 4.0.2 已 GA（peer 需 vue ^3.5.11、TS >=5.6）；typescript-eslint 8.66 peer 要求 TS <6.1，TS 7 暂不可用，前端锁定 TS 5.9.3。
- Spring Boot 4.1.0 的 `spring-boot-autoconfigure` 不再包含 Flyway/Session JDBC 自动配置类（模块化拆分到 `spring-boot-flyway`、`spring-boot-session-jdbc`），不显式引入则 Flyway 完全不执行。
- Spring Boot 4.1 BOM 不再托管 Testcontainers 版本；Testcontainers 2.0.5 起 artifact 改名（`testcontainers-postgresql`、`testcontainers-junit-jupiter`），`PostgreSQLContainer` 移至 `org.testcontainers.postgresql` 包且为非泛型类。
- `migration_role` 仅 LOGIN 时 V1 报 `permission denied for schema public`；补建角色还要求 `CREATEROLE`。最终方案：pg-init 创建三角色并 `ALTER DATABASE ... OWNER TO migration_role`（CREATEDB/CREATEROLE/BYPASSRLS）。
- `set_config(..., true)` 是事务局部变量：JDBC autocommit 下独立语句设置即失效（且 custom GUC 残留空串导致 `uuid: ""` 报错），RLS 测试必须 `setAutoCommit(false)` 并在事务内提交，印证 System Design §7.2 事务规则。
- PostgreSQL 18 无 `CREATE ROLE IF NOT EXISTS`，角色幂等改用 PL/pgSQL DO 块。
- `spring-modulith-docs` 的 `Documenter` 不在 test artifact 中，骨架阶段移除文档生成测试（延后）。
- CI 首个构建（2026-08-13，PR #9）：verify（1m16s）与 security（21s）两个 job 均绿色。非阻塞告警：① GitHub 强制弃用 Node 20 运行 Node 24 运行旧版 actions（checkout/setup-node/setup-java/setup-uv 被强制）；② `setup-java@v4` 已弃用，建议迁移 `actions/setup-java@v5`。均不阻塞合并，留待后续里程碑升级 actions 时处理。

## 13. 决策日志

- **SecurityContext 决策（2026-08-12，项目负责人拍板）**：`HmacServiceAuthFilter` 验签通过后不建立 Spring SecurityContext（P002-M1-4 遗留，M1-5 evidence 记录）。M2+ 新增 `/internal/*` 端点（ADR-010 outbox 投递等）时会被 `anyRequest().authenticated()` 拒绝。**采用 A 方案（filter 验签后写认证）**：验签成功后把服务身份（serviceId）写入 SecurityContext，`/internal/**` 授权层按已认证放行。理由：默认拒绝的安全兜底更稳（新 `/internal/*` 未配好即 401，而非裸奔放行）、支持后续基于服务主体的细粒度授权与审计。实现随 M2+ `/internal/*` 端点落地，本里程碑不改代码。
- migration_role 属性配置按既有 ADR-009 落地（无新架构决策）。

## 14. 结果与复盘

### 已实现结果（2026-08-12，M1 完成）

- 三服务（Web/API/Agent Runtime）本地可启动并通过健康检查；Nginx 同源代理四路径 200。
- Flyway V1~V3 基线在 Testcontainers 空库与真实库均迁移成功，三角色授权与 `FORCE RLS`（tenant/community Policy）生效，`application_role` 未设上下文 0 行、正确上下文见种子。
- 统一验证命令 `npm run verify` / `verify:security` 为 README、CI、System Design §17 共同引用的单一入口，本地全绿（前端 4 项、契约 2 项、Java 14 测试、Python 23 个、漏洞/密钥扫描通过）。
- CI 流水线按 Quality Spec §18 编排，首个绿色构建已确认（2026-08-13，PR #9：verify + security 双 job 通过）。
- 浏览器兼容性冻结版本与性能测试工具/数据集基准记录在案，关闭 `BLK-QS-002`、`BLK-QS-003`。
- serviceAuth 契约两端落地并通过自动化与跨服务手工验证；Model Gateway 完成真实 HTTP mock 网关最小连通验证（验证级别 mock，真实密钥延后 M4）。
- Agent Runtime Python 3.13.12 版本基线全仓库同步；SecurityContext 决策（A 方案）登记，实现延后 M2。

### 复盘要点

- **文档与实现偏差在里程碑内收口**：P002 落实过程中 Python 版本、浏览器/性能基准、精确版本、统一命令等多处"文档期望 vs 实现证据"偏差，在归档 P001 前通过 docs-calibration 一次性校准，避免带病进入 M2。
- **AI 代验收有效性**：opencode 真实运行命令并留存输出（健康检查、psql 查询、签名客户端），避免"理论上通过"的空口断言；纵向业务负责人独立复核机制保留。
- **遗留事项**：push main 触发路径待 PR 合入后观察；真实 MiMo 密钥联调延后 M4；k6 版本在首次压测时锁定；CI actions 弃用告警（Node 20 强制、setup-java v4→v5）留待后续升级。

## 15. 修订记录

- 2026-08-07：创建初版计划，作为 Delivery Plan M1 里程碑的实施 ExecPlan（P002）。
- 2026-08-12：M1 完成，P002-M1-6 勾选并记录验证摘要；§13 登记 SecurityContext 决策（A 方案）；§14 结果与复盘完成。
