# 任务级 Spec: P002-M1-3-A Web 前端骨架（Vue 3 + Vite + 三端分区）
> 状态：已完成 | 2026-08-10

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-3（第 1、3 条）
- 权威事实：ADR-006（单 Vue 工程三端分区）、ADR-007（Vue 3 + TS + Vite + Router + Pinia + Element Plus + npm + 严格类型 + 生成 Client）、System Design §3.3/§4.1/§5.1、Quality Spec §5.1/§6.3

## 目标
初始化 `apps/web`：Vue 3 + TypeScript + Vite 工程、Vue Router 三端懒加载路由分区（admin/repair/owner）与三端布局骨架、Pinia 登录态 Store 骨架、Element Plus 接入、ESLint + `vue-tsc` 严格类型门禁、登录占位页，可本地启动经 Nginx 同源访问。

## 假设（请用户确认）
1. **npm workspaces**：启用仓库根 `package.json` workspace（`apps/web` + `packages/api-client`），锁文件统一在根目录 `package-lock.json`（ADR-007 的 workspace 选项在此冻结；Agent Spec/System Design 无冲突）。
2. **版本线**（执行时先做最小 Spike 验证兼容性，不通过则记录并请求决策，不擅自更换）：
   - 主选：Vue `3.5.x`、Vite `7.3.x`、vue-router `4.6.x`、pinia `3.x`、Element Plus `2.14.x`、TypeScript `5.9.x`、vue-tsc `3.3.x`、ESLint `10.x` + `eslint-plugin-vue`、`@vitejs/plugin-vue`、Vitest `4.x`（骨架阶段只装不写用例）
   - 不用最新大版本（Vite 8 / vue-router 5 / TS 7 需要额外兼容验证，留给后续按需升级）
3. **Node 基线**：本机 `v24.14.0`（LTS），`package.json engines` 声明 `>=22.12`；CI 用 Node 24 固定版本（P002-M1-5 细化）。
4. **登录占位页**：纯静态占位（页面 + 表单骨架 + 提示），不接真实认证 API（认证属 M2）。
5. **三端布局**：admin 桌面优先（侧边栏 + 顶栏）、repair/owner 手机优先（底部 Tab + 顶部返回），使用项目内响应式样式与设计 Token 骨架（`src/shared/`），Element Plus 按需导入（`unplugin-vue-components` 或手动注册，Spike 决定），不引入第二套 UI 库。
6. **请求基础设施**：`src/shared/api/` 放 fetch/axios 封装骨架（拦截器、错误处理），实际 Client 由 `packages/api-client` 生成（Spec B 接入）。
7. **路由守卫**：只做分区骨架，暂不接认证逻辑（M2 再接 Session 校验）。
8. **不修改 compose/nginx**：Web 开发模式走 Vite dev server（端口 5173），Nginx 静态托管与代理属部署步骤（P002-M1-5/6 或后续）；本步验证以 `npm run dev` + `vue-tsc` + 构建为准。

## 文件清单
- [ ] 创建：`package.json`（根，workspaces + engines + 统一 script）
- [ ] 创建：`apps/web/package.json` - 依赖与 scripts（dev/build/typecheck/lint/test）
- [ ] 创建：`apps/web/vite.config.ts` - Vue 插件、alias `@`、dev server 端口、proxy 占位（`/api` → `http://127.0.0.1:8080`）
- [ ] 创建：`apps/web/tsconfig.json` + `tsconfig.app.json` - 严格模式（`strict`、`noUncheckedIndexedAccess` 等，按 ADR-007）
- [ ] 创建：`apps/web/eslint.config.js` - flat config + vue 插件 + TS 规则（禁止无说明 `any`/非空断言）
- [ ] 创建：`apps/web/index.html`
- [ ] 创建：`apps/web/src/main.ts` - 挂载 App + Router + Pinia + Element Plus
- [ ] 创建：`apps/web/src/App.vue` - 顶层 RouterView
- [ ] 创建：`apps/web/src/router/index.ts` - 三端懒加载路由分区 + 登录占位路由
- [ ] 创建：`apps/web/src/stores/auth.ts` - Pinia 登录态骨架（占位）
- [ ] 创建：`apps/web/src/layouts/AdminLayout.vue`、`RepairLayout.vue`、`OwnerLayout.vue` - 三端布局骨架
- [ ] 创建：`apps/web/src/views/login/LoginPlaceholder.vue` - 登录占位页
- [ ] 创建：`apps/web/src/shared/` - 设计 Token（CSS 变量）、基础组件占位、`api/http.ts` 请求封装骨架
- [ ] 创建：`apps/web/src/{admin,repair,owner}/` - 各端首页占位（替换 `.gitkeep`）
- [ ] 修改：`.gitignore` - 补充前端产物（`apps/web/dist` 已由 `dist/` 覆盖，检查 `node_modules` 已覆盖；补充 `.vite/` 缓存）
- [ ] 创建：`apps/web/.env.example` - VITE_API_BASE_URL 等变量占位（与根 `.env.example` 对齐或引用）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Vue | 3.5.x | ADR-007 + npm dist-tag 主选 |
| Vite | 7.3.x | ADR-007 + npm dist-tag 主选 |
| vue-router | 4.6.x | ADR-007 + npm dist-tag 主选 |
| pinia | 3.x | ADR-007 + npm dist-tag 主选 |
| element-plus | 2.14.x | ADR-007 + npm dist-tag |
| typescript | 5.9.x | ADR-007（TS 7 留待评估） |
| vue-tsc | 3.3.x | ADR-007 |
| eslint + eslint-plugin-vue | 10.x | ADR-007 |
| vitest | 4.x | System Design §4（仅装依赖，用例属后续） |
| @vitejs/plugin-vue | 6.x | Vite 官方 |

## 关键配置
- Vite dev server：端口 `5173`，`/api` 代理到 `http://127.0.0.1:8080`（占位，Nginx 同源部署时经 `VITE_API_BASE_URL` 切换）
- TS：`strict: true`；`verbatimModuleSyntax`；`noUncheckedIndexedAccess`（Spike 验证 vue-tsc 支持度）
- ESLint：禁止 `any`（无说明）、非空断言、双重断言；未使用变量报错
- 路由：`/admin/*`、`/repair/*`、`/owner/*`、`/login` 全部 `() => import()` 懒加载
- Element Plus：按需导入（Spike 决定 unplugin-vue-components vs 手动）

## 执行步骤

### 步骤 1：workspace 与工程初始化
**目的**：建立根 workspace 与 apps/web 骨架。

**操作**：
1. 创建根 `package.json`（`private: true`、workspaces `["apps/*", "packages/*"]`、engines）
2. 在 `apps/web/` 写 `package.json`、`vite.config.ts`、`tsconfig*.json`、`eslint.config.js`、`index.html`
3. 根目录 `npm install`（锁文件落根；走 npmmirror 源）

**验证**：
- [ ] 根 `package-lock.json` 生成且包含 workspace 条目
- [ ] `npm install` 无 peer 冲突

**预期结果**：依赖装齐，lockfile 可重复安装。

### 步骤 2：入口与三端骨架
**目的**：可启动的最小三端页面。

**操作**：
1. `main.ts`/`App.vue`/`router/index.ts` 三端分区路由 + 懒加载
2. 三个 Layout 骨架 + 三个端首页占位 + 登录占位页
3. `src/shared/` 设计 Token 与 `api/http.ts` 请求骨架
4. `stores/auth.ts` 登录态 Pinia 骨架

**验证**：
- [ ] `npm run typecheck`（vue-tsc）无错误
- [ ] `npm run lint` 无错误
- [ ] `npm run build` 成功

**预期结果**：类型/静态检查/生产构建全绿。

### 步骤 3：本地启动验证
**目的**：浏览器可访问登录占位页与三端首页。

**操作**：
1. `npm run dev` 启动
2. 浏览器访问 `http://127.0.0.1:5173/login`、`/admin/`、`/repair/`、`/owner/`

**验证**：
- [ ] 四类路径均渲染对应占位内容，无 404
- [ ] 控制台无类型/运行时错误

**预期结果**：三端分区与登录占位页可访问。

## 验收标准
- [ ] `npm run typecheck && npm run lint && npm run build` 全部通过（Windows 本机）
- [ ] 三端路由懒加载分区 + 登录占位页可访问
- [ ] 未引入未批准依赖（版本按上表与 Spike 结论）
- [ ] `any`/非空断言/双重断言零出现（ESLint 门禁）
- [ ] 锁文件与 workspace 结构可重复安装

## 测试标准
- [ ] 验证命令：`npm run typecheck`、`npm run lint`、`npm run build`
- [ ] 单元测试：无（Vitest 依赖就位，用例后续里程碑）
- [ ] 手动验证：浏览器访问三端分区与登录占位页

## 边界
### Always do（必须做）
- 严格类型 + ESLint 门禁；版本按假设 2 并经 Spike 验证
- 三端分区、懒加载、布局与 ADR-006/007 一致
- Element Plus 按需引入，不整包全量 import（控制移动端体积）
- 请求封装只做骨架，不接真实业务 API

### Ask first（需要确认）
- workspace 启用（假设 1）
- 版本线主选（假设 2）
- Element Plus 按需方案（unplugin-vue-components vs 手动）

### Never do（禁止做）
- 不实现任何业务页面、真实认证、业务 API 调用（属 M2+）
- 不引入第二套 UI 库或状态库（ADR-007）
- 不改 compose/nginx 与 `apps/server`
- 不用 Vite 8 / vue-router 5 / TS 7 大版本（除非 Spike 证明兼容且获确认）

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-3
- System Design：`docs/05-system-design.md` §3.3、§4.1、§5.1、§12
- ADR-006、ADR-007
- Quality Spec：§5.1、§6.3
