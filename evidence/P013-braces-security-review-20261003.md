# P013 braces 新增安全公告处置记录（2026-10-03）

状态：Approved（2026-10-03），PR #50 已合入；审批记录见文末。

## 失败复现

## 已完成审批和最终门禁

2026-10-03 20:39 CST，李彬在 [PR #50 评论](https://github.com/LiBin-2580/property-agent/pull/50#issuecomment-5969251546) 明确确认“review通过，同意合并”；覆盖 head `cebbedf`（含 ADR-017 v1.1.0），PR 已由李彬合入 main（`1d85043`）。两个 CI check 均成功，见 [CI run 37107176423](https://github.com/LiBin-2580/property-agent/actions/runs/37107176423)。
ADR-017 已登记为 Active v1.1.1；正式微信录屏继续延期，P012-6b/P013 未关闭。

- PR：[PR #50](https://github.com/LiBin-2580/property-agent/pull/50)
- 提交：`a175fb2842a7d3d3f580af512dc3547e7afd213a`
- `CI / 统一验证（npm run verify）`：成功。
- `CI / 安全扫描（verify:security）`：32 秒后失败；OSV-Scanner 报告 `braces@3.0.3` 命中 [GHSA-vfj7-8cjw-p6xm](https://github.com/advisories/GHSA-vfj7-8cjw-p6xm)，CVSS 8.7，当前无修复版本，退出码 1。

该失败发生在新安全公告进入漏洞数据库后；PR #50 在失败前只修改文档，没有改变 `package.json` 或 `package-lock.json`，因此不是文档变更引入的新依赖。

## 依赖与可达性核对

`npm ls braces --all --package-lock-only` 显示两条路径：

```text
@property-agent/miniapp
└─ @dcloudio/uni-cli-shared
   ├─ chokidar@3.6.0 -> braces@3.0.3
   └─ fast-glob@3.3.3 -> micromatch@4.0.8 -> braces@3.0.3
```

- `braces` 用于 DCloud CLI 本地/CI 构建时的 glob 解析，不进入小程序运行产物中的 Node 服务；生产业务 API 仍由 Java/Nginx 提供。
- 当前构建输入和 glob 模式来自隔离仓库源码，不接收网络用户或外部归档提供的不可信模式。
- 官方公告当前没有 patched version，无法通过普通 npm 版本升级退出。

## 提议的限时处置

- 在 `osv-scanner.toml` 使用 `[[IgnoredVulns]]` 仅忽略 `GHSA-vfj7-8cjw-p6xm`，不对 `braces` 包做整体豁免。
- `ignoreUntil = 2026-10-31`，与 ADR-017 现有例外统一到期；任何正式 AppID、体验版或生产发布前必须删除。
- `braces` 发布修复版本或 DCloud 移除依赖后立即升级并删除例外，不等待到期日。
- 若出现远程可达路径、外部不可信 glob 输入或 critical 升级，立即撤销例外并阻塞合并/发布。

## Review 要求（已由 PR #50 审批满足）

ADR-017 v1.1.0 已重新进入 `Review`。李彬需确认：

1. 接受上述仅限本地/隔离 CI 构建的可达性判断；
2. 接受确切 GHSA ID 的临时例外，而非包级静默放行；
3. 接受 2026-10-31 到期和正式发布前必须清零的边界。

上述要求已随李彬对 PR #50 的确认和合并收口，ADR-017 已登记为 `Active v1.1.1`。

## 验证计划

1. 推送配置和文档修订，确认 PR #50 的 `verify:security` 从该 OSV 失败变为成功，并继续执行 gitleaks。
2. 确认 `npm run verify` 仍成功；本次不修改依赖锁文件或业务代码。
3. Review 通过后再转 ADR-017 为 `Active`，重新运行 PR 门禁。

## 第二次远端结果

- 推送确切 GHSA ID 例外后，OSV-Scanner 明确显示该公告及一个 alias 因既定原因被过滤，随后输出 `No issues found`；说明 braces 例外的范围和配置字段已经生效。
- 安全 job 随后进入 gitleaks，扫描 440 个提交并报告 `leaks found: 1`，因此仍以退出码 1 阻塞。当前命令未启用 verbose，只给出数量，无法定位文件、规则和提交。
- `scripts/verify.mjs` 保留 `--redact` 并增加 `--verbose`，使下一轮 CI 输出 100% 脱敏后的定位信息；没有修改 allowlist，也没有降低密钥扫描退出条件。

## gitleaks 脱敏定位与处置

启用 `--redact --verbose` 后，第三次远端扫描定位到：

- 规则：`generic-api-key`；
- 文件：`apps/server/src/test/java/com/propertyagent/server/identity/OwnerPortalIntegrationTest.java`；
- 提交：`f63c406822cad7edc7c29cb5343fc9bee1ee2f43`（P016 C09 测试提交，来自其他远端分支历史）；
- 行：309；用途为集成测试中固定的 `Idempotency-Key`，验证同一请求键重放返回同一批次。

脱敏核对确认：该值长度 22，不带已知真实 Token 前缀，仅在该测试文件出现一次，作为局部变量传给测试请求头；不是环境变量、账号凭据或生产密钥。无需轮换，也不修改 P016 代码。

处置采用 `.gitleaksignore` 的精确 fingerprint（提交 + 文件 + 规则 + 行号），只排除这一条历史误报；不按文件、规则或字符串模式放宽扫描。下一轮 CI 必须确认 gitleaks 继续扫描全部历史且 0 条未接受命中。
