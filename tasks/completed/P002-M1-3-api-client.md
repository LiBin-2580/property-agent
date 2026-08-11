# 任务级 Spec: P002-M1-3-B OpenAPI 生成 Client（packages/api-client）
> 状态：已完成 | 2026-08-10

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-3（第 2、4 条）
- 权威事实：ADR-007（OpenAPI 生成 TS 类型与 Client，页面不手工维护重复接口定义）、System Design §4.1/§12（契约唯一事实来源、生成 Client 与契约无差异）、Quality Spec §5.4/§8.2（`TEST-CON-002` 生成 Client 一致性）

## 目标
在 `packages/api-client` 建立基于 `docs/06-api-contract.yaml`（OpenAPI 3.1）的 TypeScript Client 生成管线：生成脚本、生成产物与校验命令；Web 端接入生成 Client 并在骨架页做最小引用验证；`vue-tsc` 类型检查可捕获契约变化（`TEST-CON-002` 前置）。

## 假设（请用户确认）
1. **生成工具**：`@hey-api/openapi-ts`（npm 最新 `0.99.x`，支持 OpenAPI 3.1 + TypeScript 5.x，生成类型 + client 函数）；Spike 验证失败则评估 `openapi-typescript` + 手写薄封装，记录后请求决策。
2. **生成策略**：初始全量生成（123 路径/140 操作），生成物提交 Git（CI 差异检查以 Git diff 为准）；若生成体积/耗时不可接受，按 P002 §10 风险预案改为按 tag 分区并记录。
3. **生成物形态**：TypeScript 源码（`src/`）经 `vue-tsc` 编译检查，不输出 JS 产物；`packages/api-client` 作为 workspace 包被 `apps/web` 依赖。
4. **base URL 与鉴权占位**：Client 支持运行时注入 base URL（默认 `/api/v1`）；凭据注入（Session Cookie）无需在 Client 显式处理（同源 Cookie 自动携带），仅预留 `credentials: 'include'` 配置位。
5. **契约体积**：初始生成若包含全部 140 操作，先验证构建时长；超过可接受阈值（如 60 秒）再分区生成。
6. **OpenAPI 校验**：沿用 P001 已建立的 OpenAPI 3.1 规范校验基线（`TEST-CON-001`），本任务不重复实现，只做生成管线。

## 文件清单
- [ ] 创建：`packages/api-client/package.json` - workspace 包声明、生成 script、`@hey-api/openapi-ts` 依赖
- [ ] 创建：`packages/api-client/openapi-ts.config.ts` - 输入 `docs/06-api-contract.yaml`、输出目录、client 生成选项
- [ ] 创建：`packages/api-client/scripts/generate.sh/.ps1` 或 npm script - 生成命令（幂等、可重复）
- [ ] 创建：`packages/api-client/src/` 或 `dist/` - 生成产物（提交 Git）
- [ ] 创建：`packages/api-client/src/index.ts` - 导出入口（若生成工具不自动产出）
- [ ] 修改：`apps/web/package.json` - 添加 workspace 依赖 `@property-agent/api-client`（或等价名）
- [ ] 修改：`apps/web/src/shared/api/http.ts` 或骨架页 - 引用生成 Client 做最小类型验证（如 `HealthApi`/`AuthApi` 登录占位）
- [ ] 修改：根 `package.json` - 增加统一 script（`generate:client`、`check:client`），供 P002-M1-5 统一验证命令合并
- [ ] 修改：`docs/08-quality-spec.md` 或 README - 记录生成命令与校验方式（`TEST-CON-002` 落地说明）——若质量门禁要求文档同步

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| @hey-api/openapi-ts | 0.99.x | npm dist-tag + 支持 OpenAPI 3.1 |
| typescript | 5.9.x | 与 apps/web 一致 |

## 关键配置
- 输入契约：`docs/06-api-contract.yaml`（唯一事实来源，只读）
- 输出：`packages/api-client/src/`（生成物入 Git）
- Client 模式：`@hey-api/client-fetch`（fetch-based，轻量、无额外依赖）
- 生成命令：`npm run generate:client`（根 workspace 执行）
- 校验：`npm run check:client`（重新生成后 `git diff --exit-code` 无差异 → `TEST-CON-002`）

## 执行步骤

### 步骤 1：生成管线初始化
**目的**：可重复生成 Client 的工程骨架。

**操作**：
1. 写 `packages/api-client/package.json`（workspace 包 + scripts）
2. 写 `openapi-ts.config.ts`（输入/输出/client 配置）
3. 根目录安装 `@hey-api/openapi-ts` 与 `@hey-api/client-fetch`

**验证**：
- [ ] `npm run generate:client` 成功，产物出现在 `src/`
- [ ] 重复执行两次结果一致（`git diff` 无差异）

**预期结果**：生成管线幂等。

### 步骤 2：Web 端接入与类型验证
**目的**：页面引用生成 Client，验证类型链闭合。

**操作**：
1. `apps/web` 添加 workspace 依赖
2. 在登录占位页或 `shared/api/http.ts` 引用生成类型/Client（最小用例，如导入 `AuthApi` 类型）
3. `npm run typecheck`（vue-tsc）通过

**验证**：
- [ ] `vue-tsc` 编译通过且能解析 `api-client` 类型
- [ ] 契约中登录/健康检查相关 DTO 类型可被页面引用

**预期结果**：契约变化可在类型检查阶段暴露。

### 步骤 3：TEST-CON-002 校验落地
**目的**：生成物与契约无差异的门禁脚本。

**操作**：
1. 根 `package.json` 加 `check:client`（重新生成 + `git diff --exit-code`）
2. 本地验证正反例（改契约文件 → 生成 → diff 应检出差异 → 还原）

**验证**：
- [ ] `npm run check:client` 干净仓库返回 0
- [ ] 人工改动契约后能检出差异（验证后还原）

**预期结果**：`TEST-CON-002` 门禁可用，供 CI 接入。

## 验收标准
- [ ] 生成 Client 与 `docs/06-api-contract.yaml` 无差异（`npm run check:client` 通过）
- [ ] `apps/web` 类型检查通过且引用生成 Client
- [ ] 生成管线幂等、可重复
- [ ] 未引入未批准依赖（仅 `@hey-api/openapi-ts` + `@hey-api/client-fetch`）
- [ ] 生成产物提交 Git（CI 差异检查基础）

## 测试标准
- [ ] 验证命令：`npm run generate:client`、`npm run check:client`、`npm run typecheck`
- [ ] 契约测试：`TEST-CON-002`（生成一致性）
- [ ] 手动验证：改契约 → 检出差异 → 还原

## 边界
### Always do（必须做）
- 契约 `docs/06-api-contract.yaml` 是唯一输入，页面不手写重复 DTO（ADR-007）
- 生成物入 Git、幂等、check 命令可进 CI
- 生成结果提交前必须过 `vue-tsc` 类型检查

### Ask first（需要确认）
- 生成工具选型（假设 1）
- 生成策略：全量 vs 分区（假设 2/5）
- base URL 注入方式（假设 4）

### Never do（禁止做）
- 不手改生成产物（改契约后重新生成）
- 不引入 axios/其他 HTTP 库替代 fetch client（除非 Spike 证明必要并获确认）
- 不生成 Java/其他语言的 Client（当前仅前端需要）
- 不改动 `docs/06-api-contract.yaml` 的契约内容（契约变更是产品变更流程）

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-3
- System Design：`docs/05-system-design.md` §4.1、§12
- ADR-007
- Quality Spec：§5.4、§8.2（`TEST-CON-002`）
- API Contract：`docs/06-api-contract.yaml`（只读输入）
