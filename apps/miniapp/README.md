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

当前首页只用于验证现有后端认证边界：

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

- 当前只完成 P012-1 最小工程与认证适配；业务页面仍以现有 Web 为准。
- 微信开发者工具 Stable v2.01.2510280 的 CLI 自动化端口在当前机器未能启动，平台侧认证按钮需人工执行一次后才能关闭 `BLK-P012-003`。
- DCloud 5.26 Vue 3 工具链要求 Vite 5.2.8，依赖审计仍报告上游构建链高风险项；当前无 critical。该限制只接受于本地演示，不作为生产发布基线。
