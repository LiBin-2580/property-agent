# P012-6 交付检查（2026-09-21）

> 以下保留当日检查与后续依赖实验的历史记录，包括当时 Draft、CI 阻塞、Vitest 4.1.11 实验和 403/404 待决事项；当前结论见文末复核及 [P012-6b 状态复核](P012-6b-status-20260927.md)。PR #43 已合入，最终 Vitest 为 3.2.7，契约已于 `c93187e` 校准。

状态：自动交付检查已完成，提交 `d05d237` 已推送，[草稿 PR #43](https://github.com/LiBin-2580/property-agent/pull/43) 已创建；正式微信录屏、另一成员独立 Review 和 CI/安全风险收口仍待完成。不是生产发布批准。

## Nginx 上传回归

- 使用独立 `WO-20260921-000009` / `a0c018ad-7c63-4326-9083-f6c6cd56804e`，不修改两张人工 UAT 工单。
- 修复前：`P012_PROXY_ACTIONS=1 node scripts/p012-proxy-upload-smoke.mjs --probe` 经 Nginx 上传 2 MiB 图片返回 413，断言预期 201 失败，未写附件。原因是 Nginx 默认请求体上限，Java 尚未收到上传。
- 修复：只在 `/api/` 配置 `client_max_body_size 91m`，与 Java 请求体设置一致，逐图 10 MiB/最多 9 张/文件头/权限仍由 Java 强制校验。`docker exec property-agent-nginx nginx -t` 通过后 reload。
- 同一 `--probe` 修复后返回 201；完整 `node scripts/p012-proxy-upload-smoke.mjs` 验证 exact 10 MiB=201、超出 1 byte=400/INVALID_FILE、缺 CSRF=403、第 10 张=400/INVALID_FILE，失败请求不增加附件。最终专属样本 9 张。
- 脚本通过环境变量读取凭据，不提交凭据或 SESSION。样本元数据文件仅存在本地 `evidence/P012-6-proxy-upload-sample.json`，不作为共享 ID 配置发布。

## 原移动 Web 回退

- 内置浏览器初始化失败：`Importing module node:process is not allowed`。没有绕过内置浏览器调试通道，改用仓库独立 Playwright 执行本地 Chrome/Edge E2E。
- 命令：配置 `P012_WEB_UAT=1` 和本地演示凭据，执行 `npx playwright test --config playwright.p012.config.ts`。
- Chrome/Edge × 375/390 × 业主/维修 = **8/8 通过**；全程走 `http://localhost` Nginx，真实登录/API，无响应 Mock。覆盖业主房屋、账单详情、报修详情、已有对话、维修工单列表/详情、拒单样本不可访问、退出后会话 401，以及无横向溢出和无页面 JS/服务端 5xx 错误。
- 首轮截图在抽屉动画未结束时拍摄；修正测试证据采集等待可见区域/透明度稳定后，同一 8 项重新运行通过（41.9 秒）。未修改 Web 生产代码。
- 截图索引：`screenshots/P012-6-{chrome|msedge}-{375|390}-{owner-home|owner-bill-detail|owner-work-order-detail|owner-conversation|repair-list|repair-detail}.png`，均为 Web 回退证据，不是微信录屏。
- 代表截图：[Chrome 375 维修详情](screenshots/P012-6-chrome-375-repair-detail.png)、[Edge 390 账单详情](screenshots/P012-6-msedge-390-owner-bill-detail.png)。

## 最终验证与 Review 边界

- P012-5 同一 Java/小程序/Web 生产代码已有完整通过记录：Java 740/740、小程序 39 + 独立写入 1 项、类型/构建、Web/契约检查，见 [P012-5 记录](P012-5-final-review-20260921.md)。本轮只有 Nginx 生产配置新增，不重复已覆盖的 Java 全量；实际代理链路与移动 Web E2E 是本轮新增验证。
- `node --check scripts/p012-proxy-upload-smoke.mjs`、`node --check scripts/p012-wechat-repair-uat.cjs`、对新增 E2E/config 的 TypeScript noEmit 检查通过。
- `npm audit --json` exit 1：0 critical / 13 high / 24 moderate / 5 low（42 total）。这是既有依赖风险，未降低安全门禁或擅自升级 DCloud。不能宣称安全扫描通过。
- 2026-09-22 PR #43 CI：统一验证成功；OSV 统计 19 个包 / 47 条（0 critical、12 high、28 medium、6 low、1 unknown）并阻塞安全 job。尝试将直接 Vite/Vitest 升到已修复版本：类型、36 项测试与 mp-weixin 构建通过，但 DCloud 5.26/5.27 仍精确要求 Vite 5.2.8，其他插件也不支持该组合；实验改动和生成 lock 已完整回退。不得以未受支持的依赖树或静默 ignore 伪造安全通过。
- 李彬随后将该依赖问题交由曾旭辉处理。保留受支持且已验证的 Vitest 4.1.11 升级；其余 DCloud 构建工具漏洞按 ADR-017 用确切包/版本、可达性原因和 2026-10-31 到期日配置。OSV-Scanner 2.5.0 显式加载配置后无未接受问题，gitleaks 8.30.1 扫描 351 个提交无泄露；空配置反向扫描仍以 17 包 / 45 条、exit 1 失败，证明没有关闭扫描。这不表示依赖无漏洞，正式发布前仍须清零。远端 CI 与李彬 Review Pending。
- 本地自 Review：Nginx 配置不扩大 Java 业务限制；专属样本隔离；浏览器截图等待动画；微信诊断脚本增加显式 opt-in，并禁止复用已拒单的验收对象重新派单。
- 截至本记录当日，旧维修详情实现 404 与 OpenAPI 403 描述漂移仍需负责人决策，本轮不单方面修改安全契约；该项后续已由 `c93187e` 校准。微信自动化仍无法建立稳定会话，正式录屏交由人工完成。

## 交接

运行与录屏步骤：[P012 手册](../docs/runbooks/P012-miniapp-local-demo.md)。用户已确认由李彬录屏，交接说明已准备。截至 2026-09-21 当日，PR #43 为 Draft、尚未合并，正式微信 MP4、另一名成员审批与远端 CI 尚未齐备，P012-6 保持 Active，不表述为已正式上线。首次 Git push 遇 TLS 握手失败，使用单次命令的 HTTP/1.1 设置重试后成功，未关闭证书校验或修改全局网络设置。

### 2026-09-27 复核

PR #43 已于 2026-09-22 以 `bccdce5` 合入 main，其 verify 与 verify:security check 成功。正式 MP4 在本机检查范围内未找到，仍待提供；GitHub formal reviews 为空，需核对项目记录所述 Review 的来源，不能推断线下评审未发生。P012-6b 保持未完成。详见 [P012-6b 状态复核](P012-6b-status-20260927.md)。
