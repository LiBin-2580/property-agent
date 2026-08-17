# 任务级 Spec: P002-M1-6 浏览器兼容性版本与性能基准冻结
> 状态：已完成 | 2026-08-12

> 状态：已完成 | 2026-08-12

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-6 步骤 1—2、§8 变更传播
- 步骤：P002-M1-6（冻结记录与里程碑验收）——本文件覆盖"浏览器兼容性版本（NFR-UX-003）"与"性能测试工具/数据集基准（TEST-PERF-001/002）"两项冻结记录，关闭 `BLK-QS-002`、`BLK-QS-003`。MiMo 验证见 `tasks/P002-M1-6-mimo-connectivity.md`，验收与文档同步见 `tasks/P002-M1-6-m1-acceptance.md`。

## 目标
把浏览器兼容性冻结版本与性能测试工具/数据集基准写入 `docs/08-quality-spec.md` 对应位置并更新版本与修订记录，关闭 `BLK-QS-002`、`BLK-QS-003` 两个实现门禁（Delivery Plan M1 完成定义：`BLK-QS-002`、`BLK-QS-003` 关闭）。

## 假设（项目负责人 2026-08-12 已确认）
1. **浏览器冻结策略**：Chrome 与 Edge 采用"冻结时最新稳定版及上一稳定版"。2026-08-12 最新稳定 Chrome 151、上一稳定版 150（150 已 EOL），Edge 同 Chromium 内核同步演进。版本号来源：2026-08-12 经 endoflife.date/chrome 查证（151 于 2026-07-28 发布，150 于 2026-06-30 发布、2026-07-28 EOL）；本数据已核对，非估算。冻结记录写为：`Chrome/Edge 支持冻结日（2026-08）当前最新稳定版及其上一稳定版（Chromium 内核 151 / 150 基线）`，兼容性人工验收（TEST-UAT-001）以冻结日当时的最新版 Chrome 和 Edge 执行（Quality Spec §16.1 第 4 条）。
2. **性能测试工具**：Grafana k6（脚本化、CI 可集成、跨平台）。**版本锁定时机**：M1 只冻结"工具选型 + 数据集/阈值基准"，不锁定 k6 具体版本、不安装不运行（M1 无业务 API，无法压测）；k6 版本在首次实际压测时（预计 M5+，按 Delivery Plan 性能里程碑）锁定 GitHub Releases latest 并记录当次 evidence。本次 evidence 明确记录"版本待压测时锁定"，避免误读为已锁定版本。
3. **数据集与阈值基准**（来自 Quality Spec §15、System Design §15.1、NFR-PERF-001/002/003）：
   - 数据集：500 户、1000 名业主联系人、20 个内部账号（NFR-PERF-001）。
   - 非 AI 操作 P95 服务端响应 ≤ 1 秒、可见结果 ≤ 2 秒（TEST-PERF-001、AC-025）。
   - Agent 请求 10 秒内首个可见状态（TEST-PERF-002、AC-026）。
4. **回填位置**：`docs/08-quality-spec.md` §15（性能与容量测试）补工具与数据集细则、§16.1（兼容性验收）补冻结版本、§22.1 Blocking 表将 `BLK-QS-002/003` 标记 Closed，并 bump 版本、补修订记录。
5. **不修改业务事实**：本次只回填冻结记录与 Blocking 状态，不改动 PRD/System Design 的验收口径与阈值本身。
6. **README 同步**：如 README"待后续冻结"清单含浏览器/性能项，同步补一句"已在 Quality Spec 冻结"；如未列则不改。

## 文件清单
- [ ] 修改：`docs/08-quality-spec.md` - §15 补性能测试工具（k6）与数据集/阈值细则；§16.1 第 4 条补冻结版本；§22.1 关闭 `BLK-QS-002`、`BLK-QS-003`；版本 bump（v1.0.1 → v1.1.0）、`last_updated`、修订记录
- [ ] 修改：`README.md` - （可选）"待后续文档或实现阶段冻结"清单中浏览器兼容性与性能基准项标注"已冻结于 Quality Spec"

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Grafana k6 | M1 只冻结工具与数据集/阈值基准，**不锁定具体版本、不安装不运行**；k6 版本在首次实际压测（预计 M5+，按 Delivery Plan 性能里程碑）时锁定 GitHub Releases latest 并记录到当次 evidence。本次 evidence 只记录"工具冻结为 k6、数据集/阈值基准、版本待压测时锁定" | 假设 2 |

## 关键配置
- 浏览器冻结版本基线：Chromium 151 / 150（2026-08 冻结）。
- 性能工具：Grafana k6；阈值口径不变（P95 服务端 ≤1s、可见 ≤2s；Agent 10s 状态）。
- 数据集构造口径：500 户 / 1000 名业主联系人 / 20 个内部账号。

## 执行步骤

### 步骤 1：回填 Quality Spec 冻结记录
**目的**：把冻结版本与性能基准写入唯一事实来源并关闭门禁。

**操作**：
1. §15"性能与容量测试"新增小节（或并入现有条目）：性能测试工具冻结为 Grafana k6（脚本化，CI 可集成）；数据集按 NFR-PERF-001 构造（500 户、1000 名业主联系人、20 个内部账号）；阈值保持 P95 服务端 ≤1 秒、可见结果 ≤2 秒（TEST-PERF-001）与 Agent 10 秒状态反馈（TEST-PERF-002）。
2. §16.1 第 4 条（兼容性验收）在"冻结版本在代码初始化时记录"处补具体冻结版本：`2026-08 冻结：Chrome 与 Edge 采用冻结时最新稳定版及上一稳定版（Chromium 151/150 基线）；验收时以冻结日当时最新版执行`。
3. §22.1 Blocking 表：`BLK-QS-002`、`BLK-QS-003` 状态改 Closed，注明关闭日期（2026-08-12）与依据（本冻结记录）。
4. frontmatter：`version: 1.0.1` → `1.1.0`；`last_updated` 改 2026-08-12；修订记录追加一条（2026-08-12：M1/P002 冻结浏览器兼容性版本与性能测试工具/数据集基准，关闭 `BLK-QS-002/003`）。

**验证**：
- [ ] Quality Spec 中浏览器冻结版本、k6 工具、数据集与阈值均可检索且与假设 3 一致
- [ ] `BLK-QS-002`、`BLK-QS-003` 两行状态为 Closed
- [ ] frontmatter 版本 bump 且修订记录有本条

**预期结果**：Quality Spec v1.1.0 包含冻结记录，两个实现门禁关闭。

### 步骤 2：README 同步（可选）
**目的**：README"待冻结清单"与 Quality Spec 保持一致。

**操作**：
1. 检查 README"待后续文档或实现阶段冻结"清单是否含浏览器兼容性/性能基准。
2. 若含，标注"已冻结：见 docs/08-quality-spec.md（2026-08）"。

**验证**：
- [ ] README 不再把浏览器兼容性与性能基准列为"待冻结"

**预期结果**：README 引用与 Quality Spec 一致。

## 验收标准
- [ ] `docs/08-quality-spec.md` 含浏览器冻结版本（Chromium 151/150 基线）、性能工具（k6）与数据集/阈值基准，版本 bump 至 v1.1.0
- [ ] `BLK-QS-002`、`BLK-QS-003` 在 Quality Spec 中标记 Closed
- [ ] README 待冻结清单与 Quality Spec 一致
- [ ] 未改动 PRD/System Design 的验收口径与阈值

## 测试标准
- [ ] 验证命令：`npm run verify`（全量回归，含 `check:openapi`——不涉及契约，预期无变化）
- [ ] 手动验证：检索 Quality Spec 关键字段；grep `BLK-QS-002`/`BLK-QS-003` 状态为 Closed

## 边界
### Always do（必须做）
- 冻结记录回填到 Quality Spec 唯一事实来源，不散落多处
- 只改 Quality Spec 冻结项与 Blocking 状态，不放大修改范围

### Ask first（需要确认）
- k6 具体版本号（执行时锁定，记录 evidence）
- 浏览器冻结基线若需写死 vs 滚动表述（已按假设 1 采用滚动表述）

### Never do（禁止做）
- 不虚构压测结果或声称已实际压测（M1 只冻结记录）
- 不修改 PRD/System Design 的 P95/2 秒/10 秒阈值口径
- 不提交 `tasks/`、`evidence/` 到 GitHub

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-6、§8 变更传播、§10 风险表
- Quality Spec：`docs/08-quality-spec.md` §15、§16.1、§22.1
- PRD：`docs/02-v1-prd.md` §11（NFR-UX-003）、§12（AC-025/026）
- System Design：`docs/05-system-design.md` §15.1
- Delivery Plan：`docs/09-delivery-plan.md` M1 节（冻结记录、完成定义）
