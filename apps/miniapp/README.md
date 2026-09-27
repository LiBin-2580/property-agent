# Property Agent 微信小程序（P012）

本应用使用 uni-app + Vue 3 + TypeScript，首期只用于微信开发者工具本地演示。管理端和原业主/维修 Web 继续保留。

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

## P012-1 认证 PoC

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

## 已知限制

- P012-1～5 已完成：双身份登录/导航、业主账单/报修/物业对话、维修工单接单/拒单/进度/图片/完工；人工验收证据见 [验收记录](../../evidence/P012-miniapp-evidence.md)。P012-6 交付检查进行中，正式录屏和另一名成员审批未完成。
- 微信开发者工具 Stable v2.01.2510280 / 基础库 3.17.2 的服务端口可以开启，但本机游客模式自动化仍出现元素查询挂起、导航/截图超时；人工操作已验证通过。不要为此开启登录票据权限或填写虚构正式 AppID。
- DCloud 5.26 Vue 3 工具链要求 Vite 5.2.8；2026-09-21 `npm audit` 报告 13 high / 24 moderate / 5 low / 0 critical，安全门禁不是全绿。已知上游风险只接受于本地演示，不作为生产发布基线。

## 本地运行、代理与录屏

- Java、数据库和对象存储按仓库根 README 启动；已有验收数据时不要执行演示环境重置脚本。
- 默认 API 地址是 `http://127.0.0.1:8080/api/v1`。需要代理演示时，在构建前设置 `$env:VITE_API_BASE_URL='http://127.0.0.1/api/v1'`，然后重新构建和导入；只影响本次构建，改回默认时移除该环境变量再构建。
- Nginx `/api/` 请求体上限为 91 MiB（9 × 10 MiB 加 multipart 开销）；Java 仍强制逐文件 10 MiB、最多 9 张、MIME/文件头、Session/CSRF 和对象权限。不存在放开单图大小或越权上传。
- 原移动 Web 回退：`http://localhost/owner/login`（业主）、`http://localhost/login`（维修）；使用演示账号，凭据从本地安全渠道获取，不写进录屏或提交内容。
- 录屏步骤、验收对象保护和提交清单见 [本地演示与录屏手册](../../docs/runbooks/P012-miniapp-local-demo.md)。

可选代理边界验证（会创建或复用专属测试工单并上传图片，不要在生产运行）：配置 `P012_PROXY_ACTIONS=1` 及 `MINIAPP_MANAGER_*`、`MINIAPP_OWNER_*`、`MINIAPP_REPAIR_*` 演示环境变量后运行 `node scripts/p012-proxy-upload-smoke.mjs`。

原 Web 回退验证：配置上述业主/维修凭据与 `P012_WEB_UAT=1` 后，运行 `npx playwright test --config playwright.p012.config.ts`；要求本机 Chrome/Edge、Nginx 和 Java 已启动。测试不创建业务对象，不模拟 API 响应。
