---
title: 变更日志
status: Active
version: 1.1.0
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-08-12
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

- 统一验证命令 `npm run verify` 与 `npm run verify:security`（`scripts/verify.mjs`，P002-M1-5）：一键覆盖前端类型/Lint/构建/测试、OpenAPI 契约校验、生成 Client 一致性、Java 构建与测试、Python ruff/mypy/pytest；安全扫描走 osv-scanner 与 gitleaks。
- GitHub Actions CI 流水线（`.github/workflows/ci.yml`）：verify 与 security 独立 job，PR 与主干推送自动运行，任一阻塞检查失败阻止合并。
- 前端单元测试（vitest 4.1.10 + auth-store 测试）。

### Changed

- OpenAPI 契约升级 v1.0.1：`nullable: true` 改为 OpenAPI 3.1 `type` 数组写法，`POST /reset-password` 补充 4XX 响应，修正 YAML 缩进；生成 TypeScript Client 同步更新。
- README 验证与依赖章节改为引用统一验证命令。

### Fixed

- js-yaml 4.2.0 高危漏洞（GHSA-52cp-r559-cp3m、GHSA-5p4m-2wfm-xmqj）：overrides 强制 4.3.1（openapi-ts 传递依赖）。

### Removed

### Security

- gitleaks 密钥扫描接入统一验证：仅本地开发占位与测试假密钥白名单化（`.gitleaks.toml`），真实凭据不入库。
