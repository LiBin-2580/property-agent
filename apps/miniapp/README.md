# Property Agent 微信小程序（P013）

本应用使用 uni-app + Vue 3 + TypeScript，面向微信开发者工具本地演示。管理端和原业主/维修 Web 继续保留；小程序是业主与维修端的增量渠道，不替代原移动 Web。

实施计划的 canonical 编号为 P013。编号调整前创建的认证 PoC、步骤和证据沿用历史标签 `P012-*`；编号映射与完整实施边界见 [P013 实施计划](../../docs/plans/completed/P013-owner-repair-miniapp.md)。项目当前进度统一查看 [docs/CURRENT.md](../../docs/CURRENT.md)。

## 环境要求

- Node.js 22 LTS 或仓库根 `package.json` 允许的更高版本
- 微信开发者工具
- 本地 Java API：`http://127.0.0.1:8080`

不需要正式 AppID。构建产物的 `project.config.json` 使用 `touristappid`，仅供本地验证。

## 命令

在仓库根目录执行：

```powershell
npm install
npm run test:miniapp
npm run typecheck:miniapp
npm run build:miniapp
```

持续编译：

```powershell
npm run dev:miniapp
```

微信开发者工具导入目录：

```text
apps/miniapp/dist/build/mp-weixin
```

本地调试时关闭“校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书”。正式发布不允许使用该设置，必须另行评审合法域名、TLS、AppID、隐私和审核配置。

## 认证与会话边界

历史认证 PoC 页面为 `pages/poc/index`，正式入口现为 `pages/login/index`。PoC 验证内容：

1. 业主手机号/密码登录并接收 `SESSION`、`XSRF-TOKEN`。
2. GET `/auth/owner/me` 验证 Session。
3. POST `/auth/owner/logout` 验证 Cookie 与 `X-XSRF-TOKEN` 回传。
4. 维修账号重复上述流程，并校验服务端角色包含 `ROLE-004`。

微信小程序不会像浏览器一样自动保持 Cookie。`src/api/cookieJar.ts` 只在内存中保留 `SESSION` 和 `XSRF-TOKEN`，不持久化密码、Session、Tenant、角色或业务权限；应用重启后需要重新登录。

可选真实 API 集成测试通过环境变量启用，变量值不得写入仓库或日志：

```powershell
$env:MINIAPP_AUTH_POC='1'
$env:MINIAPP_OWNER_PHONE='演示手机号'
$env:MINIAPP_OWNER_PASSWORD='演示密码'
$env:MINIAPP_REPAIR_USERNAME='演示维修账号'
$env:MINIAPP_REPAIR_PASSWORD='演示密码'
npm run test:miniapp -- --run tests/authIntegration.spec.ts
```

## 演示与发布边界

- 当前交付状态、待办和验收证据以 [docs/CURRENT.md](../../docs/CURRENT.md) 和 [P013 实施计划](../../docs/plans/completed/P013-owner-repair-miniapp.md) 为准；历史步骤标签及证据文件保留 `P012-*` 名称。
- 首期双身份登录、业主账单/报修/物业对话和维修工单闭环已由 PR #43 合入 main；Review 补证及 ADR-017 既有审批状态已由 PR #51 合并登记。P013 已于 2026-11-19 经负责人确认收口并归档；P012-6b 正式录屏等遗留项延期、不计交付。延期不阻塞代码合入，但不能据代码合入或自动检查宣称整体交付完成。
- 本应用当前用于本地开发与演示，不代表已具备微信正式发布条件。AppID、合法域名、TLS、隐私配置和审核发布需另行评审；构建依赖安全例外见 [ADR-017](../../docs/decisions/ADR-017-dcloud-build-security-exceptions.md)。
- 不要为绕过本地工具限制而开启登录票据权限、关闭服务端安全校验或填写虚构正式 AppID。

## 本地运行、代理与录屏

- Java、数据库和对象存储按[仓库根 README](../../README.md)启动；已有验收数据时不要执行演示环境重置脚本。
- 默认 API 地址是 `http://127.0.0.1:8080/api/v1`。需要代理演示时，在构建前设置 `$env:VITE_API_BASE_URL='http://127.0.0.1/api/v1'`，然后重新构建和导入；只影响本次构建，改回默认时移除该环境变量再构建。
- Nginx `/api/` 请求体上限为 91 MiB（9 × 10 MiB 加 multipart 开销）；Java 仍强制逐文件 10 MiB、最多 9 张、MIME/文件头、Session/CSRF 和对象权限。不存在放开单图大小或越权上传。
- 原移动 Web 回退：`http://localhost/owner/login`（业主）、`http://localhost/login`（维修）；使用演示账号，凭据从本地安全渠道获取，不写进录屏或提交内容。
- 原录屏手册（docs/runbooks/P012-miniapp-local-demo.md）已于 2026-11-19 删除；恢复正式录屏时从 Git 历史找回录屏步骤、验收对象保护和提交清单。

可选代理边界验证（会创建或复用专属测试工单并上传图片，不要在生产运行）：配置 `P012_PROXY_ACTIONS=1` 及 `MINIAPP_MANAGER_*`、`MINIAPP_OWNER_*`、`MINIAPP_REPAIR_*` 演示环境变量后运行 `node scripts/p012-proxy-upload-smoke.mjs`。

原 Web 回退验证：配置上述业主/维修凭据与 `P012_WEB_UAT=1` 后，运行 `npx playwright test --config playwright.p012.config.ts`；要求本机 Chrome/Edge、Nginx 和 Java 已启动。测试不创建业务对象，不模拟 API 响应。
