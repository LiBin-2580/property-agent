# 任务级 Spec: P002-M1-1 仓库骨架
> 状态：已完成 | 2026-08-10

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-1
- 步骤：P002-M1-1 仓库骨架与本地环境（子任务 A：仓库骨架）

## 目标
按 System Design §5.1 建立 monorepo 目录骨架，补充各子目录 `.gitignore` 规则。本任务只搭目录，不写任何业务代码。

## 假设
1. 空目录使用 `.gitkeep` 占位以便 Git 追踪。
2. `tests/` 按服务目录挂靠（Delivery Plan M1 节）：`apps/server/src/test` 由 M1-2 创建，本任务仅建 `tests/agent-eval/` 占位。
3. `migrations/` 由 `apps/server` 的 Flyway 资源目录管理（Delivery Plan M1 节），不在根目录单独建。
4. 本任务不创建任何目录下的初始化文件内容，只建目录与 `.gitkeep`。

用户确认假设后才能继续。

## 文件清单
- [ ] 创建：`apps/web/src/admin/.gitkeep` - 物业管理端页面、路由与布局
- [ ] 创建：`apps/web/src/repair/.gitkeep` - 维修移动端页面、路由与布局
- [ ] 创建：`apps/web/src/owner/.gitkeep` - 业主移动端页面、路由与布局
- [ ] 创建：`apps/web/src/shared/.gitkeep` - 设计 Token、基础组件和请求基础设施
- [ ] 创建：`apps/server/src/main/java/.gitkeep` - Spring Boot API 与 Worker 共用代码
- [ ] 创建：`apps/server/src/main/resources/.gitkeep` - 配置与 Flyway Migration 资源目录
- [ ] 创建：`apps/server/src/test/.gitkeep` - 服务内测试目录
- [ ] 创建：`agent-runtime/src/orchestrator/.gitkeep` - 顶层 Graph 与路由
- [ ] 创建：`agent-runtime/src/agents/.gitkeep` - 客服、维修和财务追缴 Subgraph
- [ ] 创建：`agent-runtime/src/model_gateway/.gitkeep` - MiMo 统一适配
- [ ] 创建：`agent-runtime/src/tool_client/.gitkeep` - Java Agent Tool API Client
- [ ] 创建：`agent-runtime/src/checkpoints/.gitkeep` - Checkpoint 配置与持久化适配
- [ ] 创建：`packages/api-client/.gitkeep` - OpenAPI 生成的 TypeScript Client
- [ ] 创建：`infra/compose/.gitkeep` - 本地和比赛部署编排
- [ ] 创建：`infra/nginx/.gitkeep` - 反向代理配置
- [ ] 创建：`scripts/.gitkeep` - 统一验证与本地环境脚本
- [ ] 创建：`tests/agent-eval/.gitkeep` - Agent eval 测试目录
- [ ] 修改：`.gitignore` - 补充子目录规则（见关键配置）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| 无 | 无 | 本任务仅建目录 |

## 关键配置
- `.gitignore` 补充规则：
  - `apps/server/target/`（Maven 构建产物）
  - `apps/web/node_modules/` 已有 `node_modules/` 全局规则覆盖
  - `agent-runtime/.venv/` 已有 `venv/`、`.venv/` 全局规则覆盖
  - `infra/compose/.data/`（本地数据卷挂载目录，若采用绑定挂载；采用命名卷则不需要，见 Spec B）
  - `*.local`（本地环境覆盖文件）

## 执行步骤

### 步骤 1：创建目录骨架
**目的**：建立 System Design §5.1 规定的 monorepo 目录结构

**操作**：
1. 创建 `apps/web/src/{admin,repair,owner,shared}` 四个目录
2. 创建 `apps/server/src/main/java`、`apps/server/src/main/resources`、`apps/server/src/test`
3. 创建 `agent-runtime/src/{orchestrator,agents,model_gateway,tool_client,checkpoints}`
4. 创建 `packages/api-client`、`infra/{compose,nginx}`、`scripts`、`tests/agent-eval`

**验证**：
- [ ] 所有目录存在
- [ ] 无业务代码文件被创建

**预期结果**：目录结构与 System Design §5.1 一致，每个空目录含 `.gitkeep`

### 步骤 2：补充 .gitignore
**目的**：为子目录增加针对性忽略规则

**操作**：
1. 在 `.gitignore` 追加 `apps/server/target/`
2. 在 `.gitignore` 追加 `infra/compose/.data/`（若 Spec B 采用绑定挂载）
3. 在 `.gitignore` 追加 `*.local`

**验证**：
- [ ] `git status` 显示新目录与 `.gitkeep` 可追踪
- [ ] 无意外忽略的目录

**预期结果**：`.gitignore` 规则完整，不覆盖现有规则

## 验收标准
- [ ] 目录结构与 System Design §5.1 完全一致
- [ ] 空目录有 `.gitkeep` 占位，Git 可追踪
- [ ] `.gitignore` 无重复或冲突规则
- [ ] 无任何业务代码、配置文件被创建

## 测试标准
- [ ] 验证命令：`git status --short` 显示全部 `.gitkeep` 文件为 untracked
- [ ] 手动验证：目录树与 System Design §5.1 逐项对照

## 边界
### Always do（必须做）
- 严格按 System Design §5.1 目录名创建
- 空目录放置 `.gitkeep`
- 修改 `.gitignore` 保持原有格式与注释

### Ask first（需要确认）
- 目录结构之外的任何文件创建
- `.gitignore` 规则与现有规则冲突时

### Never do（禁止做）
- 不创建任何业务代码、初始化配置、README 或示例文件
- 不创建 `migrations/` 根目录（由 Flyway 资源目录管理）
- 不修改任何 Active 业务文档

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-1
- System Design：`docs/05-system-design.md` §5.1
- Delivery Plan：`docs/09-delivery-plan.md` M1 节（第 106 行）
