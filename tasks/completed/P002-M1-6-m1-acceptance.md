# 任务级 Spec: P002-M1-6 M1 人工验收与里程碑文档同步
> 状态：已完成 | 2026-08-12

> 状态：已完成 | 2026-08-12

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-6 步骤 4、§9 验证和人工验收方案、§11 进度、§14 结果与复盘
- 步骤：P002-M1-6（冻结记录与里程碑验收）——本文件覆盖"M1 人工验收执行 + 团队层文档同步（CURRENT / P002 / P001 / CHANGELOG）"。冻结记录见 `tasks/P002-M1-6-browser-perf-freeze.md`、`tasks/P002-M1-6-python-version-sync.md`，MiMo 验证见 `tasks/P002-M1-6-mimo-connectivity.md`。

## 目标
按 Delivery Plan M1 完成定义与人工验收清单执行 M1 验收（opencode 代执行并记录、纵向业务负责人独立复核），并同步更新 `docs/CURRENT.md`、`docs/plans/active/P002-*.md`、`docs/plans/active/P001-*.md` 进度与 `CHANGELOG.md`，正式关闭 `BLK-QS-002/003` 并宣布 M1 工程底座里程碑完成。

## 假设（项目负责人 2026-08-12 已确认）
1. **验收执行方式**：opencode（本仓库协作使用的 AI 编码工具，沿用"受项目负责人委托执行独立 Review"的既有惯例）在当前环境代执行验收步骤：真实运行命令并记录输出作为证据，不凭空声明"理论上通过"。项目负责人确认证据有效，纵向业务负责人独立复核验收记录（GitHub Review 或当面确认），复核结论记入 evidence。
2. **人工验收清单**（P002 §9 与 Delivery Plan M1 人工验收合并）：
   - A. 两名成员各自从零按 README 启动 local 环境成功（本次由 opencode 代执行启动流程并留存命令输出，纵向业务负责人独立复核）；
   - B. 浏览器打开 Web 骨架页，确认 Nginx 同源代理与登录占位页可访问；
   - C. 数据库侧检查 Flyway 迁移历史与 RLS Policy 生效；
   - D. Agent Runtime 健康检查与 serviceAuth 验签演示。
3. **完成定义**（Delivery Plan M1）：交付物全部可验证、`BLK-QS-002/003` 关闭、未引入未批准生产依赖、精确依赖与锁文件已提交、README 安装运行节与实际命令一致。
4. **CI 首个绿色构建**：本分支推送后触发 GitHub Actions，verify 与 security 两个 job 均绿色即为首个构建确认（P002-M1-5 evidence 遗留项）。CI 变红时处理：**先修复再验收**（修到绿，不得降级绕过），但 CI 状态不阻塞验收记录本身——验收证据照常留存，修复后再补一次全量验证；push main 触发路径在 PR 合入 main 后观察。
5. **SecurityContext 决策（已确认 A 方案）**：`HmacServiceAuthFilter` 验签通过后不建立 SecurityContext 的问题，项目负责人 2026-08-12 已拍板采用 **A 方案（filter 验签后写认证）**，由 `docs-calibration` spec 登记到 P002 §13 决策日志，实现随 M2+ `/internal/*` 端点落地（本里程碑不改代码）。本文件不再作为待决策项。
6. **P001 归档**：P001 里程碑 7 已完成，CURRENT 已登记"待 M1 实施后归档"；M1 验收通过后将 P001 移出活跃计划并归档（`docs/plans/archived/`）。项目负责人 2026-08-12 已确认：**本次同步归档**（与 M1-6 文档更新一起提交合入）。

## 文件清单
- [ ] 修改：`docs/CURRENT.md` - "进行中/下一步/当前阻塞/活跃计划/当前验证状态"更新：M1 完成、关闭 `BLK-QS-002/003`、P002 完成、P001 归档（或注明下一步）、新增 M1 验收记录
- [ ] 修改：`docs/plans/active/P002-m1-engineering-foundation.md` - §11 勾选 P002-M1-6 并记录验证摘要；§14 结果与复盘；如含 SecurityContext 决策则写 §13 决策日志
- [ ] 修改：`docs/plans/active/P001-full-project-documentation-system.md` → 归档到 `docs/plans/archived/`（本次同步归档，2026-08-12 已确认）- 标记完成并移出活跃计划
- [ ] 修改：`CHANGELOG.md` - 记录 M1 工程底座完成（用户可见变化汇总：三服务、统一验证、CI、冻结记录）
- [ ] 创建：`evidence/P002-M1-6-m1-acceptance-evidence.md` - 验收执行记录（清单 A—D、复核结论、CI 首个构建、遗留决策）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Docker Compose / PostgreSQL 18.4 / MinIO / Nginx | 现状（P002-M1-1） | infra/compose |
| Node 24.14.0（本地）/ CI Node 22 | 现状 | P002-M1-3/5 |
| JDK 17 / Python 3.13.12 | 现状 | ADR-004（同步后） |

## 关键配置
- local 启动命令与 README 一致：`docker compose -f infra/compose/docker-compose.yml up -d`、`uv run uvicorn main:app --app-dir src --port 8081`（agent-runtime/）、`mvnw.cmd spring-boot:run`（apps/server/，注入 POSTGRES_* 环境变量）。
- 健康检查：Java `http://127.0.0.1:8080/actuator/health`、Agent Runtime `http://127.0.0.1:8081/healthz`、Nginx `http://127.0.0.1/healthz`。
- Web 骨架页：Nginx 同源代理 `http://127.0.0.1/`，登录占位页路径 `/admin`、`/repair`、`/owner`（按 M1-3 骨架四路径）。
- 数据库检查：`psql` 查询 `flyway_schema_history`（V1~V3 已执行）与 `application_role` 下 RLS Policy 生效（`pg_policies` / 跨 Tenant 负向）。
- serviceAuth 验签演示：无签名请求 → 401 `UNAUTHENTICATED`；Python 签名客户端 → Java `/internal/healthz` 200；错误密钥 → 401。

## 执行步骤

### 步骤 1：执行人工验收清单 A—D（opencode 代执行）
**目的**：按 Delivery Plan M1 人工验收逐项验证。

**操作**：
1. **A 从零启动**：检查 Docker Desktop，`docker compose up -d` 等全部 healthy；启动 Agent Runtime 与 Java API 至健康检查通过（按 README 命令）。
2. **B Web 骨架页**：浏览器/HTTP 请求确认 `http://127.0.0.1/`（Nginx 同源代理）与 `/admin`、`/repair`、`/owner` 登录占位页返回 200 且内容为占位页。
3. **C 数据库检查**：连接 `property_app`，查 `flyway_schema_history`（V1~V3 success）；以 `application_role` 连接确认 RLS 生效（未设置上下文查询返回 0 行 / 跨 Tenant 负向被拒）。
4. **D serviceAuth 演示**：Agent Runtime `/healthz` 200；`/internal/healthz` 无签名 401；Python 签名客户端 → Java `/internal/healthz` 200；错误密钥 401。

**验证**：
- [ ] 四项清单均有可复现命令与输出（记录到 evidence）
- [ ] 任一失败项记录缺陷并修复后重验，不得跳过

**预期结果**：A—D 全部通过。

### 步骤 2：全量验证 + CI 首个构建确认
**目的**：确认完成定义"交付物可验证"与 CI 门禁。

**操作**：
1. `npm run verify` 与 `npm run verify:security` 本地全绿（含 Python 新增 MiMo 用例）。
2. 提交本分支变更并推送，观察 GitHub Actions `verify`/`security` 两个 job 首个构建绿色。
3. 若 CI 红：逐项修复、重跑到绿，记录发现到 evidence，不得降级绕过；CI 修复不阻塞验收记录留存，但 PR 合并必须等 CI 绿。
4. push main 触发路径：PR 合入 main 后观察一次（trigger 已配置 `push: branches: [main]`），结果记入 evidence。

**验证**：
- [ ] 本地 verify / verify:security 全绿
- [ ] CI 首个构建（verify + security）绿色

**预期结果**：本地与 CI 双绿，完成定义"交付物全部可验证"成立。

### 步骤 3：团队层文档同步
**目的**：进度、阻塞、活跃计划与变更日志反映 M1 完成。

**操作**：
1. `docs/CURRENT.md`：新增完成记录（P002-M1-6，2026-08-12）；"进行中"改为 M2 前置（待启动）；"下一步"改为启动 M2 创建独立 ExecPlan；"当前阻塞"中 `BLK-QS-002/003` 关闭、更新实现门禁表述；"活跃计划"中 P001 归档、P002 标记完成；"当前验证状态"补 M1 验收结果。
2. `P002`：§11 勾选 P002-M1-6（完成时间、结果、证据引用）；§14 结果与复盘填 M1 复盘；如确认 SecurityContext 决策写入 §13 决策日志。
3. `P001`：按假设 6 标记完成并归档到 `docs/plans/archived/`（本次同步归档）。
4. `CHANGELOG.md`：M1 工程底座完成汇总（三服务可启动、Flyway/RLS 基线、统一验证命令与 CI、浏览器/性能冻结记录、serviceAuth 与 Model Gateway mock 验证）。

**验证**：
- [ ] CURRENT/P002/P001/CHANGELOG 四处一致（M1 完成、阻塞关闭、下一步 M2）
- [ ] 链接与版本号有效（沿用文档既有修订习惯）

**预期结果**：团队文档与实现状态一致。

## 验收标准
- [ ] Delivery Plan M1 人工验收清单 A—D 全部通过并有记录
- [ ] `BLK-QS-002`、`BLK-QS-003` 关闭（Quality Spec 与 CURRENT 同步）
- [ ] CI 首个构建绿色（verify + security）
- [ ] CURRENT / P002 / P001 / CHANGELOG 同步完成
- [ ] 遗留决策（SecurityContext）已登记、真实密钥 MiMo 延后 M4 已注明
- [ ] 纵向业务负责人独立复核验收记录（结论记入 evidence）

## 测试标准
- [ ] 验证命令：`npm run verify`、`npm run verify:security`；Docker `docker compose ps` 全部 healthy
- [ ] CI：首个构建绿色 + push main 路径观察
- [ ] 手动验证：A—D 清单逐项输出记录于 evidence

## 边界
### Always do（必须做）
- 验收必须真实执行并记录，不得仅凭"理论上通过"宣称通过
- 失败项先修复再验收，不降级、不跳过
- 团队文档四处同步一致

### Ask first（需要确认）
- 真实 MiMo 密钥是否可在本次提供（默认延后 M4）

### Never do（禁止做）
- 不编造验收结果或 CI 状态
- 不把 mock 验证/延后项写成已完成
- 不提交 `tasks/`、`evidence/` 到 GitHub
- 不扩大范围（不改业务代码、不启动 M2 编码）

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6、§9、§11、§13、§14
- Delivery Plan：`docs/09-delivery-plan.md` M1 节（人工验收、完成定义）
- CURRENT：`docs/CURRENT.md`
- CHANGELOG：`CHANGELOG.md`
- Quality Spec：`docs/08-quality-spec.md` §3.3、§16
- 前置：`tasks/P002-M1-6-browser-perf-freeze.md`、`tasks/P002-M1-6-python-version-sync.md`、`tasks/P002-M1-6-mimo-connectivity.md`
