---
title: DCloud 本地构建链限时安全例外
status: Review
version: 2.0.0
owner: 曾旭辉
reviewers:
  - 李彬
last_updated: 2026-11-05
source_of_truth_for:
  - P013 小程序 DCloud 构建依赖的限时漏洞例外
  - OSV 例外范围、缓解措施、到期与退出条件
related_documents:
  - docs/decisions/ADR-016-owner-repair-miniapp.md
  - docs/plans/completed/P013-owner-repair-miniapp.md
  - docs/08-quality-spec.md
  - osv-scanner.toml
---

# DCloud 本地构建链限时安全例外

## 2026-11-05 零例外维护候选（待采用确认）

用户已批准受控兼容改造和独立验证，并要求验证后再决定合入。原五项例外均于 2026-10-31 到期；本轮没有续期，当前 `osv-scanner.toml` 不再包含任何接受条目。以下是本轮候选的新决策范围，下文旧固定版本/例外条款仅保留历史依据。

- Vue/compiler/renderer 统一 3.5.44，Vite 7.3.7、配套官方 Vite 插件、esbuild、Intlify、PostCSS 与其他修复版本由根 overrides 和锁文件明确维护。不声称 DCloud 官方支持这些组合；`npm ls --all` 对上游原精确声明的差异不能当作官方兼容证明。
- `vendor/dcloud-compat/` 保存两个项目维护包。DCloud 插件仅修改 manifest（版本、peer、配套插件依赖）；Jimp core 使用 phin 3 官方 `unpromisified` 入口，dist/es 各一行并同步 source map。其余上游文件保持原字节和完整成员清单。
- `scripts/prepare-dcloud-compat.mjs` 从官方 npm archive 重建，执行前核对固定 SHA-512，在独立临时目录变换，打包前后检查所有成员和哈希白名单；现有归档可重复重建。来源、版本和维护范围见 [维护说明](../../vendor/dcloud-compat/README.md)。
- 每次相关升级必须通过全新 `npm ci`、小程序类型/测试/微信构建、Web 四项及 `test:build-compat`；后者覆盖本地 PNG、真实 loopback HTTP、404 和断连。本回归已进入统一 verify。
- 原 braces 公告 [GHSA-vfj7-8cjw-p6xm](https://api.osv.dev/v1/vulns/GHSA-vfj7-8cjw-p6xm) 于 2026-10-23 撤回，删除接受条目不表述为升级修复。

基线递归扫描：17 包/40 条漏洞记录，exit 1。整合候选 `npm run verify:security` 已通过：原生递归扫描 JS、Maven、PyPI 无发现，Git 历史 508 commits 密钥扫描无命中；原始 npm audit 为 0。独立 Review 已关闭 Jimp 回调挂起与归档临时目录污染问题。完整业务门禁、采用审批和正式微信人工验收仍分别核对，不以该扫描替代；证据见 [本轮验证](../reviews/P013-upgrade-20261105/verification.md)。

当前为 Review：负责人确认采用此项目维护方案后再激活；新漏洞继续阻塞，不能恢复过期白名单。正式录屏继续延期，P013 未归档。

## 背景

PR #43 的统一验证通过，但 OSV-Scanner 2.5.0 在 DCloud 5.26 Vue 3 构建链中报告 19 个包、47 条已知漏洞（0 critical、12 high）。DCloud 5.26 和 5.27 的官方 Vue 3 包仍精确要求 Vite 5.2.8，并锁定旧 Babel、Intlify、Jimp、ws 等传递依赖。

2026-09-22 的整合处理（与根 `package.json` overrides 真修复并行）：
- Vite 6.4.3 升级实验违反 `@dcloudio/vite-plugin-uni` 及相关插件的 peer 契约，已回退，不能作为受支持方案。
- 2026-09-22 的 Vitest 4.1.11 实验因 npm 全新解析丢失 express/cac 依赖链而回退。2026-10-01 在独立空 `node_modules` worktree 使用 npm 11.12.1 重试后，`npm ci` 成功，express/cac 均存在；小程序三项门禁及完整 `npm run verify` 通过，因此正式升级 Vitest 4.1.11，并删除 Vitest/@vitest/mocker 两条例外。
- 根 `package.json` overrides 已把可修复的 10 组 DCloud 锁定传递依赖（`@babel/core`、`@intlify/*`、`adm-zip`、`ws`、`express` 及 body-parser 链、`jpeg-js`、`path-to-regexp`、`postcss`、`postcss-selector-parser`）提升到修复版本，`npm audit` 13 high → 1 high；本例外当前仅保留仍被 DCloud/Jimp 锁定、无受支持兼容升级路径的条目（Vite 5.2.8、esbuild 0.20.2、phin 2.9.3）。

2026-10-03，PR #50 的安全检查新增报告 `braces@3.0.3` 高危漏洞 [GHSA-vfj7-8cjw-p6xm](https://github.com/advisories/GHSA-vfj7-8cjw-p6xm)（CVSS 8.7）。官方公告确认受影响版本为 `<=3.0.3` 且当前无修复版本；本仓库依赖路径仅为 `@dcloudio/uni-cli-shared → chokidar → braces` 与 `@dcloudio/uni-cli-shared → fast-glob → micromatch → braces`。该包只处理仓库控制的本地/CI 构建 glob，不进入小程序或 Java/Nginx 生产运行时。由于这是 v1.0.0 激活后出现的新漏洞，不能沿用既有审批静默放行，v1.1.0 修订重新进入 Review。

2026-09-22，李彬将该 PR 的依赖问题交由曾旭辉处理。鉴于首期仅用于本地微信开发者工具演示，不是生产发布，提出以下限时例外。2026-10-03，李彬在 PR #49 留下“Review 通过，同意 ADR-017 转为 Active”的可定位评论，本决策据此完成 Review。

2026-10-05 前后，三条 advisory 的披露或影响范围更新命中 DCloud 编译链既有传递依赖，导致 2026-10-08 的 CI `verify:security` 阻塞（main 上一次 CI 为 2026-10-04，在这些披露/更新之前，故非任何功能分支引入）。三条的披露时间并不一致，须区分首次披露与后续影响范围更新：`source-map-js` 1.2.1 命中 [GHSA-68fv-2mgg-jv7q](https://github.com/advisories/GHSA-68fv-2mgg-jv7q)（**2026-09-18 首次披露，2026-10-05 更新影响范围**至 1.2.1；CVSS 8.7，事件循环 DoS，修复 1.2.2）；`postcss-selector-parser` 6.1.4 命中 [GHSA-rj75-hqrm-r3gf](https://github.com/advisories/GHSA-rj75-hqrm-r3gf)（**2026-10-05 首次披露**；CVSS 5.9，选择器解析二次复杂度，修复 7.1.6）；`@vue/server-renderer` 3.4.21 命中 [GHSA-g2v6-rqmx-r4w6](https://github.com/advisories/GHSA-g2v6-rqmx-r4w6)（**2026-10-05 首次披露**；CVSS 7.2，属性名黑名单缺 CR 过滤导致 XSS，修复 3.5.42）。三者均位于 `@dcloudio/uni-cli-shared`、`@dcloudio/uni-h5*` 与 `apps/miniapp` 的嵌套依赖；根 `vue` 为 3.5.43，其自带 `@vue/server-renderer` 3.5.43 不受影响。其中 `postcss-selector-parser` 6.1.4 正是 2026-09-22 overrides 显式钉住的版本，说明当时的"修复版本"已被新公告追平。

2026-10-08，负责人李彬审阅兼容性实验与可达性分析后**有条件批准**：前两条走真修复（升级后兼容性实测通过），`@vue/server-renderer` 3.4.21 无受支持兼容升级路径，按精确漏洞 ID 单项限时接受；批准范围限于当前 DCloud 依赖链与隔离本地/CI 构建场景，不适用于新增 SSR 服务或正式生产发布。

## 决策

1. 保持 DCloud 5.26 官方锁定版本，不伪造 peer 兼容，不关闭 OSV 或 gitleaks。
2. `osv-scanner.toml` 的包级例外只对确切包名和确切版本设置 `vulnerability.ignore=true`；无修复版本的新公告必须优先使用 `IgnoredVulns` 按确切漏洞 ID 接受，避免豁免同一包未来出现的其他漏洞。所有条目逐项写明可达性和缓解原因，统一于 2026-10-31 到期。
3. 例外仅覆盖 DCloud 的本地编译、开发服务器、二维码/自动化工具依赖；任何新包、新版本或未列出的新漏洞继续使 CI 失败。
4. 小程序不部署 Node 服务；生产业务 API 仍由 Java/Nginx 提供。DCloud 开发服务器只用于本地环境，不处理不可信项目或归档；CI 使用隔离仓库源码。
5. `scripts/verify.mjs --security` 显式加载配置后继续执行完整 OSV 扫描，并在通过后扫描全部 Git 历史的密钥；不把“扫描通过”描述为依赖无漏洞，而表述为“无未接受漏洞”。
6. 该例外不构成正式发布批准。正式 AppID、体验版或生产发布前，必须升级到官方修复基线或以新 ADR 更换框架，并清空例外。
7. 对 `GHSA-vfj7-8cjw-p6xm` 仅接受 `braces@3.0.3` 在隔离 CI/本地 DCloud 构建中的可用性风险；不得向 glob/文件匹配入口传入网络用户或外部归档提供的不可信模式。出现修复版本后立即移除该例外并重新安装/验证锁文件。
8. **2026-10-08 单项限时接受 `GHSA-g2v6-rqmx-r4w6`（`@vue/server-renderer` 3.4.21）**，依据与边界如下：
   - **依赖路径与版本**：仅 `@dcloudio/uni-cli-shared`、`@dcloudio/uni-h5`、`@dcloudio/uni-h5-vite`、`@dcloudio/uni-h5-vue`、`apps/miniapp` 各自的 `vue@3.4.21` 嵌套 `node_modules/@vue/server-renderer@3.4.21`；根 `node_modules/@vue/server-renderer` 为 3.5.43，不受影响。
   - **可达性证据**：全仓唯一引用 `@vue/server-renderer` 的位置是 `@dcloudio/uni-cli-shared/dist/hbx/alias.js` 第 24、112、114 行的 `require.resolve('@vue/server-renderer')` 与构建模块别名映射（`'@vue/server-renderer': serverRendererPath`），只解析路径、不执行 HTML 渲染；业务代码中 `renderToString`/`renderToNodeStream` 命中 0 处、`import '@vue/server-renderer'` 命中 0 处。`apps/miniapp/src/main.ts` 存在 `createSSRApp(App)`（来自 `vue` 而非 `@vue/server-renderer`），系 uni-app 跨端模板要求的 `createApp` 工厂写法，仅创建 app 实例、不触发服务端渲染，不构成漏洞利用入口。构建产物 `apps/web/dist` 与 `apps/miniapp/dist` 中 `renderToString` 命中 0 个文件；Web 为纯 CSR 静态产物、小程序为微信原生渲染，均无 SSR 执行入口。
   - **缓解措施**：构建输入为仓库内可信源码，隔离本地/CI 执行，不处理不可信项目或归档；小程序不部署 Node 服务，生产业务 API 由 Java/Nginx 提供。
   - **作用范围声明**：`IgnoredVulns` 按漏洞 ID **作用于整个扫描树**，不限于 DCloud 目录；仅接受该精确漏洞 ID，不豁免本包其他漏洞，不设包级豁免。
   - **边界**：批准范围限于当前 DCloud 依赖链与隔离本地/CI 构建场景；**不适用于新增 SSR 服务或正式生产发布**。
   - **退出条件**：DCloud 发布基于 Vue ≥3.5.42 的兼容工具链后立即升级并删除本例外，不等到期日；若出现生产 SSR 使用、不可信属性名输入、远程可达利用路径或依赖路径变化，立即重新评估并暂停本审批。最迟 2026-10-31 到期，不自动续期。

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
- 2026-10-08 兼容性实验（隔离 worktree `fix/security-osv-20261008`，基于 main `1c94432`）：`source-map-js` 升 1.2.2、`postcss-selector-parser` 升 7.1.6 后，`npm update` 精准刷新 lockfile（未删除 lock、未执行 `audit fix --force`，lock 改动 3 行）；小程序 `build`/`typecheck`/`test`（36 passed）全过，Web `lint`/`typecheck`/`build`/`test`（166 passed）全过，`npm run verify` 全量 ALL CHECKS PASSED（Java BUILD SUCCESS、Python 130/130）；`npm audit` 复验两条已修复漏洞从报告消失。`@vue/server-renderer` 3.4.21 保持不变，不做强制覆盖。
- 本次例外同样须由远端 `verify:security` 真实验证；本机缺少锁定版 OSV-Scanner 2.5.0 与 gitleaks 8.30.1，不伪称本地扫描通过。

## 2026-10-21 升级复核

本节为事实复核，不新增、延长或扩大风险接受。现行 `osv-scanner.toml` 仍为三项精确包版本例外及两项精确 GHSA 例外，统一于 **2026-10-31** 到期，正式发布前必须清零。此前“仅剩三项”的验证数字是 2026-10-01 的历史快照。

实时 npm Registry 查询确认：Vue 3 非 alpha 最新仍为当前 `3.0.0-5020620260917001`；`vue3` dist-tag 已更新至 `3.0.0-alpha-5030320261021002`。不能使用插件的 `latest` 标签代替 Vue 3 通道判断；该标签仍指向早期 Vite 2 工具链。发布版本与候选约束来自 [uni-app registry](https://registry.npmjs.org/%40dcloudio%2Funi-app)、[vite-plugin-uni 候选](https://registry.npmjs.org/%40dcloudio%2Fvite-plugin-uni/3.0.0-alpha-5030320261021002)、[uni-cli-shared 候选](https://registry.npmjs.org/%40dcloudio%2Funi-cli-shared/3.0.0-alpha-5030320261021002)和 [uni-mp-weixin 候选](https://registry.npmjs.org/%40dcloudio%2Funi-mp-weixin/3.0.0-alpha-5030320261021002)。

| 既有例外 | 2026-10-21 候选与约束 | 退出判断 |
|---|---|---|
| Vite 5.2.8 | 最新 Vue 3 alpha 的 vite-plugin-uni peer 仍精确为 5.2.8 | 升级 alpha 不能退出；强制 Vite 6/7/8 不满足该已发布 peer |
| esbuild 0.20.2 | 最新 alpha 的 uni-cli-shared 仍精确依赖 0.20.2 | 没有官方兼容升级证据；跨 0.x minor override 需要另行实验及负责人确认 |
| phin 2.9.3 | 最新 alpha 仍用 Jimp 0.10.3；@jimp/core 要求 phin `^2.9.1` | [修复版 3.7.1](https://github.com/advisories/GHSA-x565-32qp-m3vf) 已发布，但超出父依赖范围；不是直接兼容替换 |
| GHSA-vfj7-8cjw-p6xm（braces） | [registry](https://registry.npmjs.org/braces) 最新仍为 3.0.3，[公告](https://github.com/advisories/GHSA-vfj7-8cjw-p6xm)无修复版；候选仍含 chokidar/fast-glob 旧链 | 目前没有已发布补丁可采用 |
| GHSA-g2v6-rqmx-r4w6（@vue/server-renderer） | 最新 alpha 仍用 Vue/compiler/server-renderer 3.4.21；[公告](https://github.com/advisories/GHSA-g2v6-rqmx-r4w6)修复线为 3.5.42 | 不能把 renderer 单独升到 3.5.x 就宣称整组 DCloud 兼容；仍需上游支持或另行批准的兼容方案 |

结论仅限截至实查日期：尚无已发布、满足现有官方依赖约束的五项清零方案，不预测后续发布结果。到期前复查新正式版并执行安装、构建、类型、测试和安全扫描；若仍无方案，遵循既有退出条款请负责人决定接续处置，配置不得静默续期，正式发布保持阻塞。

### 补丁前发现的未接受问题

最新 main `e5006cd` 的锁文件执行 `npm audit --json --package-lock-only` 返回 exit 1：23 high、5 moderate（包括传递依赖聚合，非独立漏洞数量）。本轮没有安装候选版本、修改锁文件或新增例外：

- `follow-redirects@1.16.0` 经 `Jimp → load-bmfont → phin@3.7.1 → centra@2.7.0` 引入；`centra` 要求 `^1.15.6`，可容纳已发布的 1.16.1。两条公告 [GHSA-q3jh-wrc6-jgq8](https://github.com/advisories/GHSA-q3jh-wrc6-jgq8)、[GHSA-8r9p-f939-6h3c](https://github.com/advisories/GHSA-8r9p-f939-6h3c)均指定修复 1.16.1。这是可进行定向锁文件升级验证的路径，不属于旧 `phin@2.9.3` 包级接受。
- 根 `Vite@7.3.6` 与 `uni-h5-vite` 嵌套 `Vite@6.4.3` 命中新公告，均不受 `vite@5.2.8` 的精确包例外覆盖。[launch-editor 公告](https://github.com/advisories/GHSA-698v-4r3x-3vcv)列出修复线 7.3.7 / 6.4.4；registry 已发布这两个版本。补丁仍需核对各层依赖范围及其他公告，不能把替换版本号当作已完成安全修复。

后续修复先按实际父依赖范围做最小锁文件变更，运行 miniapp 三项门禁；共享 Vite 变更补 Web 类型/Lint/测试/构建，核对 peer 树、audit 差量，再运行完整必需门禁与锁定版 `verify:security`，通过 Review 后按授权交付。不得执行 `audit fix --force`、降回旧 DCloud 通道或为这些新问题扩大现有例外。

本轮 `npm run verify:security` exit 1，原因是本机缺 OSV-Scanner 2.5.0 和 gitleaks 8.30.1，扫描尚未开始；npm audit 不能替代该门禁。PR #51 的历史双 CI 成功已核实，但不证明 10 月 21 日的依赖安全状态。原始 audit、registry 摘要及本地回归输出位于 `temp/P013-security-20261021/`。

### 2026-10-21 授权补丁结果

用户明确授权后，仅在锁文件实施以下修复；不新增生产依赖、override 或风险接受。三个目标的 registry 元数据中 dependencies/engines/peer/optional 约束均与原版一致，现有父依赖范围可容纳补丁，全新 `npm ci` 成功：

| 锁文件路径 | 原版 → 当前版 | 兼容依据 |
|---|---|---|
| `node_modules/follow-redirects` | 1.16.0 → 1.16.1 | centra 2.7.0 要求 `^1.15.6` |
| `node_modules/vite` | 7.3.6 → 7.3.7 | Web 要求 `^7.3.6`；Vitest 和根 Vue 插件的 peer 均允许 Vite 7 |
| `node_modules/@dcloudio/uni-h5-vite/node_modules/vite` | 6.4.3 → 6.4.4 | 嵌套 @vitejs/plugin-basic-ssl 的普通 peer 为 `^3 || ^4 || ^5 || ^6`，并非强制替换小程序的 Vite 5 |

锁文件结构比较确认仅上述三个条目的 version/resolved/integrity 共九个字段变化，其余包条目与依赖声明不变。Web 四项、小程序三项回归均 exit 0；Web 360/360，小程序 38 passed / 4 skipped，Lint 0 error / 16 warnings。额外真实 loopback HTTP 对照使用官方原版 1.16.0 与安装后的 1.16.1：数组格式 Authorization/Cookie 和含正则字符的自定义敏感头，在旧版跨源重定向时泄露、在补丁版不泄露，6 项断言通过；没有真实凭据或外部请求。

OSV-Scanner 2.5.0 和 gitleaks 8.30.1 从官方 Release 下载，执行前验证官方 SHA-256；只在验证进程 PATH 中加入独立版本目录。`npm run verify:security` exit 0，实际覆盖根 JS 锁文件（提取 790 个包）与 Git 历史密钥扫描（500 个提交、无泄漏）。既有脚本未带 recursive，本次成功不能外推为 Java/Python 依赖递归扫描已通过。

补丁后原始 npm audit 仍为 exit 1、22 high / 5 moderate（含聚合项）：follow-redirects 命中消失，Vite 的受影响节点只剩 `apps/miniapp/node_modules/vite@5.2.8`。OSV 在既有三项包级例外及两项 GHSA 接受下无未接受问题，不等于无已知漏洞；本次未扩大任何接受。`osv-scanner.toml` 的 SHA-256 在 HEAD、补丁前和补丁后均为 `cc52b960528daaa3a98995b673bb1ad5f161a2aab28e5bb20fa5e4099b074f3e`，全部期限仍为 2026-10-31。

原始证据在 `temp/P013-security-patch-20261021/`，包含锁前快照、registry 元数据、工具版本/哈希、回归、audit 和漏洞 HTTP 对照。本节登记已授权补丁与验证事实，不构成另一成员正式 Review、合并或发布批准；本轮不提交/推送，正式录屏仍延期。

额外的递归扫描 `osv-scanner scan --recursive --config osv-scanner.toml .` 已完成并 exit 1，实际加入 uv.lock 和 pom.xml 后，Maven/PyPI 共 12 包报告 33 条已知漏洞（6 Critical / 15 High / 12 Medium），详见 `osv-recursive.log`。这些发现不在本 ADR 接受范围内；两个后端依赖文件本轮未改，不扩大本轮 JS 补丁范围、不新增接受，不以根锁扫描成功宣称全库通过。后续需核对有效依赖与可达性，选择兼容补丁并完成后端回归及递归复扫。独立技术 Review 对三个 JS 锁条目结论为 Blocking/Major/Minor 均 0，同时保留该全库安全失败事实；当前未提交差异的 gitleaks 扫描也通过。

## 状态

2026-10-03，评审人李彬在 [PR #49](https://github.com/LiBin-2580/property-agent/pull/49) 的 Conversation 中明确评论“Review 通过，同意 ADR-017 转为 Active”，v1.0.0 据此激活。该评论不覆盖随后由新公告触发的 `braces` 例外。

2026-10-03 20:39 CST，李彬在 [PR #50 评论](https://github.com/LiBin-2580/property-agent/pull/50#issuecomment-5969251546) 明确确认“review通过，同意合并”；覆盖 head `cebbedf`（含 ADR-017 v1.1.0），PR 已由李彬合入 main（`1d85043`）。两个 CI check 均成功，见 [CI run 37107176423](https://github.com/LiBin-2580/property-agent/actions/runs/37107176423)。 本修订状态转为 `Active v1.1.1`，仅登记审批结果，例外范围和到期日保持不变。三项包级例外及一项漏洞 ID 例外仍于 2026-10-31 到期，且正式发布前必须清零。

2026-10-08，李彬审阅 `fix/security-osv-20261008` 的兼容性实验、漏洞可达性分析与回归验证报告后，**有条件批准**本次安全修复方案及单项限时风险例外（审批要点：确认两条真修复方向并保留最小依赖变更；同意 `@vue/server-renderer@3.4.21` 的 `GHSA-g2v6-rqmx-r4w6` 单项限时接受，范围限当前 DCloud 依赖链与隔离本地/CI 构建；授权写入 `osv-scanner.toml` 精确 ID 条目与本 ADR 记录；授权推送独立安全 PR 进入 CI 与独立 Review）。本修订据此转为 `Active v1.1.2`。**合并权限由负责人保留**：安全 PR 须通过全部自动化、远端 `verify:security` 真实扫描与独立 Reviewer 审查，且本 ADR 与实际依赖/扫描配置一致后，由负责人确认合并。当前例外合计：三项包级例外（esbuild 0.20.2、phin 2.9.3、vite 5.2.8）与两项漏洞 ID 例外（`GHSA-vfj7-8cjw-p6xm`、`GHSA-g2v6-rqmx-r4w6`），均于 2026-10-31 到期、不自动续期，正式发布前必须清零。
