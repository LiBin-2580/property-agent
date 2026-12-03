# 任务级 Spec: P002-M1-5 CI 流水线
> 状态：已完成 | 2026-08-12

> 状态：已完成 | 2026-08-12（验证证据：evidence/P002-M1-5-verify-evidence.md）

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-5
- 步骤：P002-M1-5（统一验证命令与 CI）——本文件覆盖"CI 流水线"部分，统一验证命令见 `tasks/P002-M1-5-verify-commands.md`（须先完成）

## 目标
创建 GitHub Actions 流水线 `.github/workflows/ci.yml`，按 Quality Spec §18 顺序编排（静态检查与构建 → 单元测试 → 契约与 Migration 测试 → 前端测试 → 依赖与密钥扫描），任一阻塞失败阻止合并；CI 与本地共用同一组统一验证命令（System Design §17），首个构建绿色。

## 假设（项目负责人 2026-08-12 已确认）
1. **平台**：GitHub Actions，runner `ubuntu-latest`（Testcontainers 需要 Docker，runner 自带）。
2. **运行时**：Node 22 LTS（M1-3 已确认 CI 固定版本）；JDK 17（temurin）；Python 3.13 + uv（`uv sync` + `uv run`，agent-runtime 锁文件 `uv.lock`）。
3. **共用命令**：CI 主 job 直接执行 `npm ci` 后 `npm run verify`（静态/构建/测试/契约，含 `mvnw verify` 与 Testcontainers），不另写一套命令；扫描 job 执行 `npm run verify:security`（osv-scanner + gitleaks）。
4. **失败策略**：任一 job 失败即整体失败（阻塞合并）；CI 不做软降级。
5. **触发**：`pull_request`（所有分支 PR）与 `push` 到 `main` 均运行。
6. **缓存放行**：`actions/setup-node` 缓存 npm；`setup-java` 缓存 Maven；`uv` 缓存（astral-sh/setup-uv）按官方 action 行为配置，不作为验收硬性条件。
7. **workflow 名与权限**：单 workflow 命名 `ci`；`permissions: contents: read` 最小权限（gitleaks/osv-scanner 为第三方 release 二进制时走 `actions/checkout` 后的直接下载，不使用额外 secrets）。
8. **扫描工具获取方式**：执行时确认官方 release 二进制下载路径（osv-scanner `vX.Y.Z` 与 gitleaks `vX.Y.Z` 的 linux amd64 asset），锁定版本；如 GitHub 官方 Action 无维护风险则优先官方 Action，选择记录到 evidence。
9. **契约文件路径**：OpenAPI 契约在 `docs/06-api-contract.yaml`，校验命令 `redocly lint`（见 verify-commands spec）。
10. **M1 阶段无集成权限/状态机/端到端测试**：这些阶段按 Quality Spec §18 属于"资源允许时"与后续里程碑（Playwright 等 M3+ 引入），本 workflow 不编排空步骤，注释标明 M2+ 扩展点。

## 文件清单
- [ ] 创建：`.github/workflows/ci.yml` - GitHub Actions 流水线
- [ ] 修改：`README.md` - CI 状态徽章（可选，私有仓库 badge 不公开则不添加）
- [ ] 修改：`.github/CODEOWNERS` - 如需要把 workflow 变更纳入 code review 归属（可选，按现有 CODEOWNERS 风格）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| ubuntu-latest | 最新 | 假设 1 |
| Node | 22 LTS（actions/setup-node node-version 22） | P002-M1-3 evidence |
| JDK | 17（temurin，actions/setup-java） | ADR-008、System Design §4.2 |
| Python | 3.13（uv standalone 实际 3.13.12） | P002-M1-4 evidence、ADR-004 |
| osv-scanner | 执行时锁定 GitHub Release latest（linux amd64） | 假设 8 |
| gitleaks | 执行时锁定 GitHub Release latest（linux amd64） | 假设 8 |

## 关键配置
- 路径：`.github/workflows/ci.yml`。
- Job 划分（对齐 Quality Spec §18 且可并行）：
  - `verify` job：checkout → setup-node(22)+npm ci → setup-java(17) → setup-uv + `uv sync`（agent-runtime）→ `npm run verify`（内部顺序即 Quality Spec §18：静态检查与构建 → 单元测试 → 契约与 Migration → 前端测试；Testcontainers 用 runner 自带 Docker）。
  - `security` job：checkout → 下载 osv-scanner + gitleaks（锁版本）→ `npm run verify:security`（osv-scanner 扫三生态锁文件 + gitleaks detect）。
- 触发：`on: pull_request:`、`on: push: branches: [main]`。
- 结果：job 失败时 PR 显示 ❌，阻止合并（配合现有 pre-push hook 与 CODEOWNERS，服务端分支保护为 GitHub 免费私有仓库限制，按现状说明）。
- `concurrency`：`group: ci-${{ github.ref }}` 取消同分支冗余运行（可选）。

## 执行步骤

### 步骤 1：编写 `.github/workflows/ci.yml`
**目的**：落地 Quality Spec §18 顺序的 CI 流水线。

**操作**：
1. 创建 workflow 文件，定义 `pull_request` + `push(main)` 触发。
2. `verify` job：按假设 2 配置 Node/JDK/uv；`npm ci` 安装根 workspace；`npm run verify`。
3. `security` job：`actions/checkout` 后下载锁版本 osv-scanner/gitleaks 二进制，执行 `npm run verify:security`。
4. 添加 M2+ 扩展注释：集成/权限、状态机、端到端（Playwright）阶段在对应里程碑加入，不提前建空 job。
5. 按假设 6 配置缓存（setup-node cache npm、setup-java cache maven、setup-uv 缓存）。

**验证**：
- [ ] YAML 语法可解析（本地 `docker compose config` 不适用，用 yaml 解析或直接推送后看 Actions 解析结果）
- [ ] 首次推送后 Actions 页面 `verify` 与 `security` 两个 job 均开始运行（首个绿色构建）

**预期结果**：PR 上出现 CI 检查，绿色通过；push main 同样运行。

### 步骤 2：首个绿色构建
**目的**：验证 CI 与本地共用命令真实可跑。

**操作**：
1. 创建功能分支（如 `feat/m1-verify-ci`），提交 workflow 与 verify 命令相关变更。
2. 推送并观察 GitHub Actions：先看 job 启动/依赖安装，再确认 `npm run verify` 全绿、`npm run verify:security` 全绿。
3. 如失败：逐项修复（环境差异、命令路径、版本问题），记录发现到 evidence；不通过降级手段掩盖失败。
4. 按 CONTRIBUTING.md 走 PR 流程，项目项目负责人或受委托 Review 后合入。

**验证**：
- [ ] CI 首个构建绿色（两个 job 均通过）
- [ ] 失败样本验证：故意在分支上破坏一项检查（如 lint 错误），CI 红，确认阻塞语义，修复后恢复绿

**预期结果**：CI 成为可复用的质量门禁；红/绿行为符合 Quality Spec §18"任一阻塞失败阻止合并"。

### 步骤 3：README 与文档同步
**目的**：让 README 与 CI 引用同一组命令（System Design §17）。

**操作**：
1. `README.md` 验证节注明 CI 入口（PR 自动运行同一组 `npm run verify` / `verify:security`）。
2. 如新增 workflow 归属到 `.github/CODEOWNERS`，按现有格式补充（保持 项目负责人/纵向业务负责人 共同评审）。
3. 不修改 Active 业务文档；冻结记录（Quality Spec 回填、浏览器兼容性/性能基准）留待 P002-M1-6。

**验证**：
- [ ] README 与 `.github/workflows/ci.yml` 引用命令一致
- [ ] workflow 变更可被 CODEOWNERS 覆盖（如需）

**预期结果**：README、CI、System Design 共同引用同一组真实命令。

## 验收标准
- [ ] `.github/workflows/ci.yml` 存在且触发规则正确（PR + push main）
- [ ] CI 首个构建绿色：`verify`（静态检查与构建 → 单元测试 → 契约与 Migration → 前端测试）与 `security`（osv-scanner + gitleaks）均通过
- [ ] CI 任一 job 失败 = PR 检查失败（阻塞合并语义）
- [ ] CI 与本地共用 `npm run verify` / `npm run verify:security` 同一组命令
- [ ] 工具版本（osv-scanner、gitleaks、Node/JDK/Python 运行时）锁定并记录于 evidence

## 测试标准
- [ ] 验证命令：本地 `npm run verify`、`npm run verify:security`（同 CI）
- [ ] CI：首个构建绿色 + 人为破坏样本变红
- [ ] 手动验证：PR 页面显示检查状态；push main 也触发

## 边界
### Always do（必须做）
- 严格按 Quality Spec §18 顺序编排，不调换静态检查与测试的先后
- 任一失败阻止合并，不做 allow_failure/continue-on-error 降级
- 与本地共用同一组命令，不复制一份 CI 专用命令

### Ask first（需要确认）
- osv-scanner / gitleaks 官方 release 下载的具体 URL 与版本
- 是否使用 GitHub 官方扫描 Action（`google/osv-scanner-action`、`gitleaks/gitleaks-action`）替代二进制下载（涉及第三方 Action 供应链，需确认）
- workflow 是否需要 `concurrency` 取消策略

### Never do（禁止做）
- 不提交真实密钥/Token 到 workflow（扫描所需密钥一律走 secrets 且本步骤无此需求）
- 不添加未获批准的生产依赖
- 不修改任何 Active 业务文档的业务事实
- 不提交 `tasks/`、`evidence/` 到 GitHub

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-5、§10 风险表
- Quality Spec：`docs/08-quality-spec.md` §5、§18
- System Design：`docs/05-system-design.md` §15.3、§16、§17
- Delivery Plan：`docs/09-delivery-plan.md` M1 节（自动检查、CI 骨架）
- 治理：`CONTRIBUTING.md`（PR 流程）、`.githooks/pre-push`（main 直推软约束）、`.github/CODEOWNERS`
- 前置：`tasks/P002-M1-5-verify-commands.md`
