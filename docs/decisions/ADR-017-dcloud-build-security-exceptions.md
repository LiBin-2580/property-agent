---
title: DCloud 本地构建链限时安全例外
status: Review
version: 0.1.0
owner: 曾旭辉
reviewers:
  - 李彬
last_updated: 2026-09-22
source_of_truth_for:
  - P013 小程序 DCloud 构建依赖的限时漏洞例外
  - OSV 例外范围、缓解措施、到期与退出条件
related_documents:
  - docs/decisions/ADR-016-owner-repair-miniapp.md
  - docs/plans/active/P013-owner-repair-miniapp.md
  - docs/08-quality-spec.md
  - osv-scanner.toml
---

# DCloud 本地构建链限时安全例外

## 背景

PR #43 的统一验证通过，但 OSV-Scanner 2.5.0 在 DCloud 5.26 Vue 3 构建链中报告 19 个包、47 条已知漏洞（0 critical、12 high）。DCloud 5.26 和 5.27 的官方 Vue 3 包仍精确要求 Vite 5.2.8，并锁定旧 Babel、Intlify、Jimp、ws 等传递依赖。

强制升级 Vite 6.4.3 与 Vitest 4.1.11 的实验中，类型、36 项单元测试和 mp-weixin 构建通过，但 Vite 6 违反 `@dcloudio/vite-plugin-uni` 及相关插件的 peer 契约，因此 Vite 实验已回退，不能作为受支持方案。Vitest 4.1.11 与现有 Vite 5 组合受支持且测试通过，予以保留，消除 Vitest 漏洞。

2026-09-22，李彬将该 PR 的依赖问题交由曾旭辉处理。鉴于首期仅用于本地微信开发者工具演示，不是生产发布，提出以下限时例外，等待 PR Review 确认。

## 决策

1. 保持 DCloud 5.26 官方锁定版本，不伪造 peer 兼容，不关闭 OSV 或 gitleaks。
2. `osv-scanner.toml` 只对确切包名和确切版本设置 `vulnerability.ignore=true`，逐项写明可达性和缓解原因，统一于 2026-10-31 到期。
3. 例外仅覆盖 DCloud 的本地编译、开发服务器、二维码/自动化工具依赖；任何新包、新版本或未列出的新漏洞继续使 CI 失败。
4. 小程序不部署 Node 服务；生产业务 API 仍由 Java/Nginx 提供。DCloud 开发服务器只用于本地环境，不处理不可信项目或归档；CI 使用隔离仓库源码。
5. `scripts/verify.mjs --security` 显式加载配置后继续执行完整 OSV 扫描，并在通过后扫描全部 Git 历史的密钥；不把“扫描通过”描述为依赖无漏洞，而表述为“无未接受漏洞”。
6. 该例外不构成正式发布批准。正式 AppID、体验版或生产发布前，必须升级到官方修复基线或以新 ADR 更换框架，并清空例外。

## 退出与复核

- 每次 DCloud 发布新 Vue 3 compiler 时检查 peer 和传递依赖；可安全升级的包必须先升级，不续期旧例外。
- 2026-10-31 前由李彬复核；未复核时配置自动失效，CI 再次阻塞。
- 若出现 critical、远程可达的新利用路径、开发服务器对外暴露或正式发布需求，立即撤销例外并停止合并/发布。

## 验证

- Vitest 升级后：typecheck 通过、36/36 普通测试通过、mp-weixin 构建通过。
- OSV-Scanner 2.5.0 使用配置扫描：无未接受漏洞。
- 使用空配置对同一 lockfile 反向验证：17 个包 / 45 条漏洞，退出码 1；证明扫描没有被关闭，只有仓库内精确例外改变判定。
- gitleaks 8.30.1：351 个提交，无密钥泄露。
- GitHub CI 必须重新运行；本地成功不替代远端结果。

## 状态

当前为 Review。李彬在 PR #43 审批即视为接受该限时例外；审批前 PR 保持 Draft，不合并 main。
