# 任务级 Spec: P002-M1-5 统一验证命令
> 状态：已完成 | 2026-08-12

> 状态：已完成 | 2026-08-12（验证证据：evidence/P002-M1-5-verify-evidence.md）

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-5
- 步骤：P002-M1-5（统一验证命令与 CI）——本文件覆盖"统一验证命令"部分，CI 见 `tasks/P002-M1-5-ci-workflow.md`

## 目标
在仓库根目录落地跨平台统一验证入口 `scripts/verify.mjs`（Node 脚本，项目负责人 2026-08-12 已确认形态），覆盖 Quality Spec §5 全部静态检查与构建项、契约测试（TEST-CON-001/002）与扫描命令（verify:security）；写入 README，作为 README、CI、System Design 共同引用的同一组真实命令（System Design §17）。

## 假设（项目负责人 2026-08-12 已确认）
1. **入口形态**：Node 脚本 `scripts/verify.mjs`，根 `package.json` 提供 `verify`（日常：静态/构建/测试/契约）与 `verify:security`（漏洞+密钥扫描）两个 npm script。
2. **TEST-CON-001 工具**：`@redocly/cli`（npm 生态，原生支持 OpenAPI 3.1），锁实际 GA 版本入根 devDependencies，命令为 `redocly lint docs/06-api-contract.yaml`。
3. **扫描工具**：`osv-scanner`（覆盖根 `package-lock.json`、`apps/server/pom.xml`、`agent-runtime/uv.lock` 三生态）+ `gitleaks`（密钥扫描）；本地与 CI 同工具，锁版本。
4. **扫描策略**：`verify` 不跑扫描（本地日常快检），`verify:security` 单独跑；CI 两个都跑。
5. **前端 test 脚本**：`apps/web` 目前无测试用例，`vitest run` 无用例会非零退出；本步骤补一个最小 smoke 测试（不引入测试框架以外的依赖），保证 CI 前端测试步骤真实通过，同时为后续测试层级留钩子。
6. **失败策略**：`verify.mjs` 顺序执行、任一检查失败立即停止并以非零退出（fail-fast），控制台打印失败步骤名与退出码。
7. **Java/Python 调用**：Windows 用 `mvnw.cmd`、Unix 用 `./mvnw`（按 `process.platform` 分支）；Python 固定 `uv run`（项目内隔离环境，`agent-runtime/` 为 cwd）；Java `apps/server/` 为 cwd。
8. **Java verify 依赖 Docker**：`mvnw verify` 内含 Testcontainers 集成测试（TEST-MIG-001/004），本地执行前需 Docker Desktop 已启动；失败时按 `System Design §17` 视为环境问题记录，不修改命令。
9. **不改业务文档**：本步骤不修改任何 Active 业务文档的业务事实；`docs/05-system-design.md` §17 与 `docs/08-quality-spec.md` 的版本/基准回填属于 P002-M1-6 冻结记录范围，本步骤只落地命令与 README。

## 文件清单
- [ ] 创建：`scripts/verify.mjs` - 跨平台统一验证入口（Node，顺序执行各检查，支持 `--security` 模式）
- [ ] 修改：`package.json`（根）- 新增 devDependencies `@redocly/cli`（锁版本）；scripts 新增 `verify`、`verify:security`、`check:openapi`
- [ ] 修改：`apps/web/package.json` - 如需要调整 test 脚本（最小 smoke 测试可免改，视实现）
- [ ] 创建：`apps/web/src/__tests__/smoke.spec.ts` - 最小 smoke 测试（或等价位置，按现有 vitest 配置）
- [ ] 修改：`README.md` - "验证"节改为引用统一命令 `npm run verify` / `npm run verify:security`，保留各服务单独命令说明
- [ ] 修改：`.gitignore` - 如扫描工具产生本地报告/缓存文件，补充忽略项（不产生则不修改）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Node.js | 本机 v24.14.0，engines >=22.12.0；CI 固定 Node 22 LTS（M1-3 已确认） | P002-M1-3 evidence |
| @redocly/cli | 执行时查 npm dist-tags 用实际 GA，锁定精确版本 | 假设 2 |
| osv-scanner | 执行时查 GitHub Releases 用实际 latest，锁定版本 | 假设 3 |
| gitleaks | 执行时查 GitHub Releases 用实际 latest，锁定版本 | 假设 3 |

## 关键配置
- 统一入口：`npm run verify`（日常）、`npm run verify:security`（扫描），实现为 `node scripts/verify.mjs [--security]`。
- TEST-CON-001：`redocly lint docs/06-api-contract.yaml`（OpenAPI 3.1，契约 Active v1.0.0）。
- 既有检查项（已存在，直接编排）：`typecheck:web`（vue-tsc）、`lint:web`（ESLint 10）、`build:web`、`test:web`（vitest）、`check:client`（TEST-CON-002，@hey-api/openapi-ts 0.99.0）。
- 编排顺序（对齐 Quality Spec §18 静态检查与构建 → 单元测试 → 契约顺序）：
  1. 前端：`typecheck:web` → `lint:web` → `build:web` → `test:web`
  2. 契约：`check:openapi`（TEST-CON-001）→ `check:client`（TEST-CON-002）
  3. Java：`./mvnw verify`（apps/server，含编译、JUnit、Modulith 结构验证、Testcontainers 集成与 TEST-MIG-001/004）
  4. Python：`uv run ruff check .` → `uv run mypy src` → `uv run pytest`（agent-runtime，21 个用例）

## 执行步骤

### 步骤 1：编写 `scripts/verify.mjs`
**目的**：落地跨平台统一验证入口。

**操作**：
1. 创建 `scripts/verify.mjs`，用 `node:child_process` spawnSync 顺序执行检查项。
2. 平台分支：`win32` 用 `mvnw.cmd`，否则 `./mvnw`；统一 `shell: true` 不需要，直接 spawn 可执行文件。
3. 每步打印 `[1/8] 步骤名 ...` 与结果；失败打印失败步骤、退出码并以同码退出。
4. 支持 `--security` 参数：执行 osv-scanner（递归扫描根目录锁文件）+ gitleaks（detect），不执行日常检查。
5. 扫描工具未安装时给出明确安装提示（版本锁定），不自动降级为跳过（CI 必须真实执行）。

**验证**：
- [ ] `node scripts/verify.mjs --help`（或等价用法提示）输出可用参数
- [ ] 人为制造失败（如临时改坏一个 lint 规则文件）后 `npm run verify` 非零退出并指明失败步骤，改回后恢复

**预期结果**：日常检查按顺序执行且全部通过；失败路径可检出。

### 步骤 2：根 package.json 编排
**目的**：把 verify 入口接到 npm script，并固化 TEST-CON-001 工具。

**操作**：
1. `npm install -D @redocly/cli@<锁定版本> -w` 装到根（workspaces 根安装方式：`npm install -D -w root @redocly/cli@x.y.z` 或直接根目录 install，执行时按 npm 行为确认，保证进入根 `package-lock.json`）。
2. scripts 新增：
   - `"verify": "node scripts/verify.mjs"`
   - `"verify:security": "node scripts/verify.mjs --security"`
   - `"check:openapi": "redocly lint docs/06-api-contract.yaml"`
3. 验证 `redocly lint docs/06-api-contract.yaml` 通过（TEST-CON-001 正例）。
4. 补充 `apps/web` 最小 smoke 测试（如 `src/__tests__/smoke.spec.ts` 断言 `App.vue` 可渲染），`npm run test:web` 通过。

**验证**：
- [ ] `npm run check:openapi` exit=0
- [ ] `npm run test:web` exit=0（不再因无用例失败）
- [ ] 契约故意破坏（临时改 YAML 一个字段）后 `npm run check:openapi` exit=1，改回恢复

**预期结果**：TEST-CON-001 以真实命令固化；前端测试步骤有真实用例。

### 步骤 3：本地全量验证 + README 更新
**目的**：证明统一命令在本地真实环境全部通过，并写入 README。

**操作**：
1. 确认 Docker Desktop 已启动，执行 `npm run verify`，记录每步结果（Java Testcontainers 用例数、Python 21 个、前端检查项）。
2. 安装并锁定 osv-scanner、gitleaks（版本记录到 evidence），执行 `npm run verify:security`，记录扫描结果（无高危、无密钥）。
3. 更新 `README.md`"验证"节：`npm run verify`、`npm run verify:security` 作为统一入口，注明 Docker 前置；保留各服务单独命令。
4. 检查 `.gitignore` 是否需要补充扫描工具本地产物。

**验证**：
- [ ] `npm run verify` 全绿（含 Docker/Testcontainers）
- [ ] `npm run verify:security` 通过：osv-scanner 无高危、gitleaks 无命中
- [ ] README 验证节与统一命令一致（按 README 可复现执行）

**预期结果**：本地从零可按 README 一键验证。

## 验收标准
- [ ] `npm run verify` 为跨平台单一入口，Windows 本机实测通过
- [ ] 覆盖 Quality Spec §5 全项：vue-tsc、ESLint、vite build、Maven verify（含 Modulith）、ruff、mypy、pytest、TEST-CON-001、TEST-CON-002
- [ ] `npm run verify:security` 覆盖依赖漏洞（osv-scanner：package-lock.json / pom.xml / uv.lock）与密钥扫描（gitleaks）
- [ ] README 与命令真实一致，可按 README 复现
- [ ] 版本（@redocly/cli、osv-scanner、gitleaks）锁定并记录于 evidence

## 测试标准
- [ ] 验证命令：`npm run verify`、`npm run verify:security`
- [ ] 契约正反例：`npm run check:openapi` 正例 exit=0 / 反例 exit=1
- [ ] 前端：`npm run test:web` 有真实用例且通过
- [ ] 手动验证：断网/缺工具时 verify 给出明确错误而非静默跳过

## 边界
### Always do（必须做）
- 统一命令必须真实调用现有检查项，不虚构命令（System Design §17）
- 顺序与 Quality Spec §18 静态检查与构建 → 单元测试 → 契约一致
- 版本锁定记录到 evidence

### Ask first（需要确认）
- osv-scanner / gitleaks 的具体安装方式（winget / go install / release 二进制下载）
- `@redocly/cli` 锁定的具体版本
- 最小 smoke 测试文件的位置与断言内容（按现有 vitest 配置惯例）

### Never do（禁止做）
- 不修改任何 Active 业务文档的业务事实
- 不把扫描/校验工具装进 `apps/*` 生产依赖（仅根 devDependencies / CI 二进制）
- 不跳过或软降级任何检查项
- 不提交 `tasks/`、`evidence/` 到 GitHub

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-5、§10 风险表
- System Design：`docs/05-system-design.md` §15.3、§17
- Quality Spec：`docs/08-quality-spec.md` §5、§18
- Delivery Plan：`docs/09-delivery-plan.md` M1 节（自动检查）
- 既有脚本：根 `package.json` scripts、`apps/web/package.json`、`packages/api-client/package.json`、`agent-runtime/pyproject.toml`、`apps/server/pom.xml`
