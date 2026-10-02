# P012-6c2c Vitest 安全例外退出证据（2026-10-01）

## 变更

- `@property-agent/miniapp` 的 Vitest 从 `3.2.7` 升级到 `4.1.11`。
- 重新生成根 `package-lock.json`，Web 与 miniapp 复用已解析的 Vitest 4.1.11，同时保留 miniapp 构建所需 Vite 5.2.8 和 Web/Vitest 使用的 Vite 7.3.6。
- 删除 `osv-scanner.toml` 中 `vitest 3.2.7` 与 `@vitest/mocker 3.2.7` 两条限时例外；Vite 5.2.8、esbuild 0.20.2、phin 2.9.3 三条例外继续保留。

## 全新安装与依赖树

- Node：24.19.0；npm：11.12.1。
- 在无 `node_modules` 的独立 worktree 执行 `npm ci`，exit 0，安装 807 个包。
- 历史记录中的 express/cac 缺失未复现：DCloud plugin 解析到 `cac 6.7.9`、`express 4.22.3`；Vitest 4.1.11 解析到根 Vite 7.3.6，DCloud plugin 继续使用 miniapp Vite 5.2.8。
- `npm ls ... --all` 仍因根安全 override 将 DCloud 精确要求的 express 4.20.0 提升到 4.22.3 而 exit 1；同一结果已在未升级的 m9 基线复现，因此不是 Vitest 4.1.11 新增问题。

## 验证

| 命令 | 结果 |
|---|---|
| `npm run test:miniapp` | exit 0；36 passed，4 个需真实凭据的集成用例 skipped |
| `npm run typecheck:miniapp` | exit 0 |
| `npm run build:miniapp` | exit 0；mp-weixin 构建完成 |
| `npm run verify`（首次） | 在 Java 前因 Codex 进程 PATH 缺少 `powershell` 失败；前端、小程序、OpenAPI、Client 已通过 |
| `npm run verify`（补入 JDK 17、Windows PowerShell、Docker、uv PATH 后重跑） | exit 0；Web 166/166、小程序 36 passed/4 skipped、Java 745/745、Python 130/130，类型、Lint、构建、OpenAPI/Client 全部通过 |

Java 测试退出阶段出现既有 Spring Session/Hikari 容器关闭日志，Maven 汇总仍为 745 tests、0 failure/error/skip，`BUILD SUCCESS`。

## 尚未退出的例外

截至 2026-10-01，DCloud Vue 3 最新通道仍精确锁定 Vite 5.2.8、esbuild 0.20.2 和 Jimp 0.10.3 → phin 2.x。强制覆盖会违反 peer/exact/major 版本约束，本次不采用。三项须等待上游兼容版本、受控 fork/patch 或新的 Active 架构决策处理。

本记录不代表安全门禁通过；删除 Vitest 两条例外后的最终结论以 CI 中锁定版 `verify:security` 结果为准。
