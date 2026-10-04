---
title: DCloud 本地构建链限时安全例外
status: Active
version: 1.1.1
owner: 曾旭辉
reviewers:
  - 李彬
last_updated: 2026-10-03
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

2026-09-22 的整合处理（与根 `package.json` overrides 真修复并行）：
- Vite 6.4.3 升级实验违反 `@dcloudio/vite-plugin-uni` 及相关插件的 peer 契约，已回退，不能作为受支持方案。
- 2026-09-22 的 Vitest 4.1.11 实验因 npm 全新解析丢失 express/cac 依赖链而回退。2026-10-01 在独立空 `node_modules` worktree 使用 npm 11.12.1 重试后，`npm ci` 成功，express/cac 均存在；小程序三项门禁及完整 `npm run verify` 通过，因此正式升级 Vitest 4.1.11，并删除 Vitest/@vitest/mocker 两条例外。
- 根 `package.json` overrides 已把可修复的 10 组 DCloud 锁定传递依赖（`@babel/core`、`@intlify/*`、`adm-zip`、`ws`、`express` 及 body-parser 链、`jpeg-js`、`path-to-regexp`、`postcss`、`postcss-selector-parser`）提升到修复版本，`npm audit` 13 high → 1 high；本例外当前仅保留仍被 DCloud/Jimp 锁定、无受支持兼容升级路径的条目（Vite 5.2.8、esbuild 0.20.2、phin 2.9.3）。

2026-10-03，PR #50 的安全检查新增报告 `braces@3.0.3` 高危漏洞 [GHSA-vfj7-8cjw-p6xm](https://github.com/advisories/GHSA-vfj7-8cjw-p6xm)（CVSS 8.7）。官方公告确认受影响版本为 `<=3.0.3` 且当前无修复版本；本仓库依赖路径仅为 `@dcloudio/uni-cli-shared → chokidar → braces` 与 `@dcloudio/uni-cli-shared → fast-glob → micromatch → braces`。该包只处理仓库控制的本地/CI 构建 glob，不进入小程序或 Java/Nginx 生产运行时。由于这是 v1.0.0 激活后出现的新漏洞，不能沿用既有审批静默放行，v1.1.0 修订重新进入 Review。

2026-09-22，李彬将该 PR 的依赖问题交由曾旭辉处理。鉴于首期仅用于本地微信开发者工具演示，不是生产发布，提出以下限时例外。2026-10-03，李彬在 PR #49 留下“Review 通过，同意 ADR-017 转为 Active”的可定位评论，本决策据此完成 Review。

## 决策

1. 保持 DCloud 5.26 官方锁定版本，不伪造 peer 兼容，不关闭 OSV 或 gitleaks。
2. `osv-scanner.toml` 的包级例外只对确切包名和确切版本设置 `vulnerability.ignore=true`；无修复版本的新公告必须优先使用 `IgnoredVulns` 按确切漏洞 ID 接受，避免豁免同一包未来出现的其他漏洞。所有条目逐项写明可达性和缓解原因，统一于 2026-10-31 到期。
3. 例外仅覆盖 DCloud 的本地编译、开发服务器、二维码/自动化工具依赖；任何新包、新版本或未列出的新漏洞继续使 CI 失败。
4. 小程序不部署 Node 服务；生产业务 API 仍由 Java/Nginx 提供。DCloud 开发服务器只用于本地环境，不处理不可信项目或归档；CI 使用隔离仓库源码。
5. `scripts/verify.mjs --security` 显式加载配置后继续执行完整 OSV 扫描，并在通过后扫描全部 Git 历史的密钥；不把“扫描通过”描述为依赖无漏洞，而表述为“无未接受漏洞”。
6. 该例外不构成正式发布批准。正式 AppID、体验版或生产发布前，必须升级到官方修复基线或以新 ADR 更换框架，并清空例外。
7. 对 `GHSA-vfj7-8cjw-p6xm` 仅接受 `braces@3.0.3` 在隔离 CI/本地 DCloud 构建中的可用性风险；不得向 glob/文件匹配入口传入网络用户或外部归档提供的不可信模式。出现修复版本后立即移除该例外并重新安装/验证锁文件。

## 退出与复核

- 每次 DCloud 发布新 Vue 3 compiler 时检查 peer 和传递依赖；可安全升级的包必须先升级，不续期旧例外。
- 2026-10-31 前由李彬复核；未复核时配置自动失效，CI 再次阻塞。
- 若出现 critical、远程可达的新利用路径、开发服务器对外暴露或正式发布需求，立即撤销例外并停止合并/发布。
- `braces` 发布修复版本或 DCloud 构建链移除该依赖后，立即升级并删除 `GHSA-vfj7-8cjw-p6xm` 的 `IgnoredVulns`；不得等待统一到期日。

## 验证

- 2026-10-01 Vitest 4.1.11 全新安装后：小程序 36 项普通测试通过、4 个真实凭据集成用例跳过，typecheck 与 mp-weixin 构建通过；完整门禁 Web 166/166、Java 745/745、Python 130/130 通过。
- `osv-scanner.toml` 已删除 Vitest/@vitest/mocker 例外，只保留 3 组精确版本例外：Vite 5.2.8、esbuild 0.20.2、phin 2.9.3。最终安全结论以 PR CI 的锁定版 OSV-Scanner 2.5.0 结果为准。
- gitleaks 8.30.1：360 个提交，无密钥泄露。
- PR #49 head `751b65b` 的 `npm run verify` 与 `verify:security` 均为 `completed/success`；PR 于 2026-10-02 由李彬合入 `main`，merge commit 为 `8358a092`。
- PR #50 首次安全检查在 OSV 阶段按预期失败：`braces@3.0.3` 命中 `GHSA-vfj7-8cjw-p6xm`，退出码 1；统一验证成功。仓库锁文件反向依赖核对确认仅有上述两条 DCloud 构建路径。
- 本修订添加确切 GHSA ID 和 2026-10-31 到期日后，必须由 PR #50 的远端 `verify:security` 重新验证；本机当前缺少锁定版 OSV-Scanner 2.5.0，不伪称本地扫描通过。

## 状态

2026-10-03，评审人李彬在 [PR #49](https://github.com/LiBin-2580/property-agent/pull/49) 的 Conversation 中明确评论“Review 通过，同意 ADR-017 转为 Active”，v1.0.0 据此激活。该评论不覆盖随后由新公告触发的 `braces` 例外。

2026-10-03 20:39 CST，李彬在 [PR #50 评论](https://github.com/LiBin-2580/property-agent/pull/50#issuecomment-5969251546) 明确确认“review通过，同意合并”；覆盖 head `cebbedf`（含 ADR-017 v1.1.0），PR 已由李彬合入 main（`1d85043`）。两个 CI check 均成功，见 [CI run 37107176423](https://github.com/LiBin-2580/property-agent/actions/runs/37107176423)。 本修订状态转为 `Active v1.1.1`，仅登记审批结果，例外范围和到期日保持不变。三项包级例外及一项漏洞 ID 例外仍于 2026-10-31 到期，且正式发布前必须清零。
