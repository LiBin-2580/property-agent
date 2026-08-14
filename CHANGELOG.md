---
title: 变更日志
status: Active
version: 1.3.1
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-08-14
last_reviewed: 2026-08-05
source_of_truth_for:
  - 已交付用户可见变化
related_documents:
  - docs/CURRENT.md
---

# 变更日志

本文件记录达到 Definition of Done、已经可以交付给用户的可见变化。未完成计划、内部讨论和仅创建文档骨架不写入功能变更。

格式遵循 Added、Changed、Fixed、Removed、Security 分类。

## Unreleased

### Added

- M2-1 identity 模块与内部账号认证交付（P003-M2-1，2026-08-14）：
  - 种子管理员 `seed-admin`（Migration V5，密码 `Admin@2026` 本地占位）：任何环境初始化后即可登录系统并创建其余账号，解决"无注册功能 + 无账号"的引导死锁。
  - 内部账号认证与账号管理 API 全量落地（`apps/server` identity 模块）：登录/登出/当前用户/改密/管理员重置密码/账号创建/查询/列表/更新/停用/启用，多角色并集授权，登录失败统一提示"账号或密码错误"，停用账号自动撤销全部会话。
  - 真登录页（`PAGE-AUTH-001`，替换占位页）与账号管理页（`PAGE-ADM-001`：列表/创建/角色分配/停用/启用/重置密码）。
  - Migration V4：`internal_account` + `role_assignment`（V1 五角色）与 RLS Policy，账号数据受租户隔离。
  - 安全加固：CSRF 双因子防护（Spring Security `csrf.spa()` + 前端 `XSRF-TOKEN` 回传）；登录上下文仅服务端可信（租户/小区/角色注入查询）。
- M1 工程底座交付（P002，2026-08-12）：
  - 本地一键启动三服务（PostgreSQL 18.4 双库 + MinIO + Nginx，Docker Compose）与健康检查（`infra/compose`、`start-dev.ps1`/`start-dev.sh`）。
  - Java 后端骨架（`apps/server`：Spring Boot 4.1.0 + Java 17 + Maven Wrapper 3.9.9 + MyBatis-Plus 3.5.17 + Spring Modulith 13 模块）与 Flyway 基线（三角色、Session 表、Tenant/Community 种子 + `FORCE RLS`）。
  - Web 三端骨架（`apps/web`：Vue 3.5.41 + Vite 7.3.6 + Element Plus，/admin、/repair、/owner 懒加载分区与登录占位页）与 OpenAPI 生成 Client（`packages/api-client`）。
  - Agent Runtime 骨架（`agent-runtime`：Python 3.13.12 + FastAPI + LangGraph 1.2.10 + Model Gateway 最小客户端）与 `serviceAuth` 内部服务认证（HMAC 签名，ADR-013，两端契约测试 TEST-CON-004 通过）。
  - 统一验证命令 `npm run verify` 与 `npm run verify:security`（`scripts/verify.mjs`，P002-M1-5）：一键覆盖前端类型/Lint/构建/测试、OpenAPI 契约校验、生成 Client 一致性、Java 构建与测试、Python ruff/mypy/pytest；安全扫描走 osv-scanner 与 gitleaks。
  - GitHub Actions CI 流水线（`.github/workflows/ci.yml`）：verify 与 security 独立 job，PR 与主干推送自动运行，任一阻塞检查失败阻止合并。
  - 前端单元测试（vitest 4.1.10 + auth-store 测试）。
  - Model Gateway 最小连通验证：真实 HTTP mock 网关测试（验证级别 mock，真实密钥延后 M4）。

### Changed

- OpenAPI 契约升级 v1.0.1：`nullable: true` 改为 OpenAPI 3.1 `type` 数组写法，`POST /reset-password` 补充 4XX 响应，修正 YAML 缩进；生成 TypeScript Client 同步更新。
- README 验证与依赖章节改为引用统一验证命令。
- 浏览器兼容性冻结版本（Chrome/Edge 最新稳定版及上一稳定版，Chromium 151/150 基线）与性能测试工具/数据集基准（Grafana k6）记录到 `docs/08-quality-spec.md`（v1.1.0）。
- Agent Runtime 运行时版本基线统一为 Python 3.13.12（`ADR-004` 同步修订）。

### Fixed

- js-yaml 4.2.0 高危漏洞（GHSA-52cp-r559-cp3m、GHSA-5p4m-2wfm-xmqj）：overrides 强制 4.3.1（openapi-ts 传递依赖）。

### Removed

### Security

- gitleaks 密钥扫描接入统一验证：仅本地开发占位与测试假密钥白名单化（`.gitleaks.toml`），真实凭据不入库。
