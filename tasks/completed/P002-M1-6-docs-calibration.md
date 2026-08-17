# 任务级 Spec: P002-M1-6 文档校准收口（归档 P001 前）
> 状态：已完成 | 2026-08-12

> 状态：已完成 | 2026-08-12

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-6、§8 变更传播
- 步骤：P002-M1-6（冻结记录与里程碑验收）——本文件覆盖"M1 完成、P001 归档前对 docs 的全面校准"，收口 P002 落实后产生的文档与实现证据偏差。校准清单见本文件「目标」第 1—8 条（此前评审中称为"B 部分 6—11 项"，不依赖聊天上下文，以本文件目标清单为准）。
- 关系：本 spec 是校准总收口，依赖 `browser-perf-freeze.md`、`python-version-sync.md` 先完成；验收/归档见 `m1-acceptance.md`（其执行必须在本 spec 之后）。

## 目标
在 P001 归档前，按 product-doc-driven-design 的 document-map 变更传播链，把 P002 落实产生的"文档描述与实现证据不符"全部校准：
1. SecurityContext 决策（A 方案）登记到 P002 §13 决策日志；
2. 精确版本"待锁定→已锁定"回填（System Design、ADR-007/009/011）；
3. System Design §17 统一命令从"不虚构命令"回填为已落地命令；
4. README"待冻结"清单更新；
5. CURRENT.md API Contract 版本表述校准（v1.0.0 → v1.0.1）；
6. Delivery Plan M1 节标记完成；
7. 00-index 活跃计划与 ADR-004 摘要更新；
8. 全仓库一致性终检（无遗留 3.13.14、"待冻结但已冻结"表述）。

## 假设（项目负责人 2026-08-12 已确认）
1. **校准范围**：本文件「目标」第 1—8 条全部纳入（即此前评审的"B 部分 6—11 项"完整转录，不依赖聊天记录）。
2. **Delivery Plan M1 标记**：M1 完成状态写进 Delivery Plan M1 节（`已完成 2026-08-12`），同时 CURRENT/CHANGELOG 同步体现。
3. **System Design §17 回填方式**：补一句"已落地 `npm run verify` / `verify:security`，README、CI、Quality Spec §18.4 与本文件共同引用"即可，不展开命令细节。
4. **ADR 修订边界**：ADR-007/009/011 是 Active 决策记录，正文决策不改，只在"验证条件"或修订记录中补"已于 2026-08-10/12 锁定具体版本"；ADR-008 为 Superseded，不改。
5. **SecurityContext 决策**：选 A 方案（filter 验签后写认证），登记到 P002 §13 决策日志（含理由、日期、影响），代码实现延后 M2，本里程碑不改代码。
6. **精确版本事实**（来自 P002-M1-1~5 evidence）：PostgreSQL 18.4、MinIO RELEASE.2025-09-07、Nginx 1.30.4-alpine、Spring Boot 4.1.0、MyBatis-Plus 3.5.17、Maven Wrapper 3.9.9、Vue 3.5.41、Vite 7.3.6、TS 5.9.3、Python 3.13.12、LangGraph 1.2.10、Node 22（CI）/24.14.0（本地）。
7. **一致性终检标准**：`grep -rn "3.13.14"` 仅命中历史记录（P001/P002 已完成步骤原文、ADR-004 修订记录引用）；无"待初始化 Spike/待初始化时锁定"但实际已锁定的表述残留。

## 文件清单
- [ ] 修改：`docs/05-system-design.md` - §4.2 技术栈表 Node.js 行回填 npm workspaces + Node 版本已锁定；§5 版本规则句补充已锁定版本引用；§17 补统一命令；修订记录
- [ ] 修改：`docs/decisions/ADR-007-frontend-stack.md` - 验证条件补 Node.js/npm 已锁定（Node 22 CI / npm workspaces）
- [ ] 修改：`docs/decisions/ADR-009-postgresql-multitenancy.md` - 验证条件补 PostgreSQL 18.4 已锁定
- [ ] 修改：`docs/decisions/ADR-011-mybatis-plus-data-access.md` - 验证条件补 MyBatis-Plus 3.5.17 / Spring Boot 4.1.0 已锁定
- [ ] 修改：`README.md` - "待后续冻结"清单中"精确依赖 patch 与锁文件"更新为已冻结；技术栈精确版本（可选，按 README 现有风格）
- [ ] 修改：`docs/CURRENT.md` - API Contract 版本表述 v1.0.0 → v1.0.1（§"当前验证状态" API Contract 行）；其他 M1 完成校准
- [ ] 修改：`docs/09-delivery-plan.md` - M1 节头部标记"已完成 2026-08-12"，交付物/完成定义逐项勾选
- [ ] 修改：`docs/00-index.md` - 活跃计划更新（P001 归档、P002 完成）；ADR-004 摘要行 Python 版本（若 python-version-sync 未覆盖则补）
- [ ] 修改：`docs/plans/active/P002-m1-engineering-foundation.md` - §13 决策日志登记 SecurityContext A 方案；§12 发现补充校准清单（若需要）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| PostgreSQL | 18.4 | P002-M1-1 evidence |
| Spring Boot | 4.1.0 | P002-M1-2 evidence |
| MyBatis-Plus | 3.5.17 | P002-M1-2 evidence |
| Maven Wrapper | 3.9.9 | P002-M1-2 evidence |
| Node.js | 22（CI）/24.14.0（本地） | P002-M1-3/5 evidence |
| Vue / Vite / TS | 3.5.41 / 7.3.6 / 5.9.3 | P002-M1-3 evidence |
| Python | 3.13.12 | P002-M1-4 evidence（python-version-sync 覆盖文档） |

## 关键配置
- 校准顺序遵循 document-map 变更传播：Decision（ADR）→ System Design → ExecPlan → README/CURRENT/CHANGELOG。
- 只改"当前期望状态"描述，不篡改历史记录（P001、P002 已完成步骤原文保留）。
- 每处文档修改都走修订记录留痕，不静默替换。

## 执行步骤

### 步骤 1：ADR 精确版本回填
**目的**：ADR-007/009/011 的"待锁定"表述更新为已锁定事实。

**操作**：
1. `ADR-009`：验证条件补一条"PostgreSQL 18.4 已于 2026-08-10 锁定（P002-M1-1）"。
2. `ADR-011`：验证条件第 1 条补"已锁定 Spring Boot 4.1.0 + MyBatis-Plus 3.5.17（P002-M1-2）"。
3. `ADR-007`：验证条件第 5 条补"已启用 npm workspaces，CI 固定 Node 22（P002-M1-3/5）"。

**验证**：
- [ ] 三个 ADR 均有"已锁定具体版本"记录且与 evidence 一致
- [ ] 未改动 ADR 正文决策条款

**预期结果**：Active ADR 验证条件反映已锁定版本。

### 步骤 2：System Design 回填（版本规则 + §17 统一命令）
**目的**：System Design 从"待初始化"表述更新为"已初始化并锁定"。

**操作**：
1. §4.2 表 Node.js 行：`npm 已确认；Node.js 精确版本和 workspace 布局待初始化 Spike` → `npm workspaces 已启用；Node.js CI 固定 22（本地 24.14.0）已锁定（2026-08）`。
2. §5 版本规则句（line 153）：补一句"精确版本已随 P002 初始化锁定（见 evidence/P002-M1-*）"。
3. §17：补一行`统一验证命令已落地：npm run verify（日常）/ npm run verify:security（扫描），README、CI、Quality Spec §18.4 与本文件共同引用（2026-08）`。
4. 修订记录追加一条。

**验证**：
- [ ] System Design 无"待初始化 Spike/待锁定"表述残留（grep 确认）
- [ ] §17 出现已落地命令引用

**预期结果**：System Design 反映已锁定的工程基线。

### 步骤 3：README / CURRENT / Delivery Plan / 00-index 校准
**目的**：入口文档、进度文档与计划文档与实现一致。

**操作**：
1. `README.md`："待后续冻结"清单中"精确依赖 patch 与锁文件"删除或标注"已冻结（2026-08）"；技术栈精确版本按需补充（保持现有简洁风格）。
2. `docs/CURRENT.md`：API Contract 行版本 v1.0.0 → v1.0.1；补齐 M1 完成相关"当前验证状态"表述（与技术栈已冻结一致）。
3. `docs/09-delivery-plan.md`：M1 节标题后标记`已完成（2026-08-12）`；交付物/完成定义清单逐项勾选；修订记录留痕。
4. `docs/00-index.md`：活跃计划列表改为 P002（进行中/完成态）、P001 归档注释；ADR-004 摘要行 Python 版本与 python-version-sync 结果一致。

**验证**：
- [ ] README 不再把已冻结项列为"待冻结"
- [ ] CURRENT API Contract 版本为 v1.0.1
- [ ] Delivery Plan M1 节标记完成且逐项勾选
- [ ] 00-index 活跃计划与实际一致

**预期结果**：四个入口/计划文档与实现、CURRENT 一致。

### 步骤 4：P002 决策日志 + 全仓库一致性终检
**目的**：登记 SecurityContext 决策并确认无遗漏偏差。

**操作**：
1. `P002 §13 决策日志`登记：`SecurityContext 决策（2026-08-12）：M1-5 遗留问题，HmacServiceAuthFilter 验签通过后不建立 SecurityContext。采用 A 方案（验签后写服务身份到 SecurityContext），/internal/* 授权层按已认证放行；实现随 M2+ /internal/* 端点落地，本里程碑不改代码。理由：默认拒绝更安全、支持后续基于主体的细粒度授权`。
2. 终检：`grep -rn "3.13.14" docs/ README.md` 仅命中历史记录；`grep -rn "待初始化 Spike\|待初始化时锁定\|在代码初始化时锁定" docs/` 无已过期表述（ADR-008 Superseded 除外）。
3. `npm run verify` 全量回归（文档改动不影响，但确认无意外破坏）。

**验证**：
- [ ] P002 §13 有 SecurityContext 决策记录
- [ ] 终检 grep 结果符合假设 7
- [ ] `npm run verify` 全绿

**预期结果**：文档与实现证据完全一致，P001 可安全归档。

## 验收标准
- [ ] B 部分 6—11 项全部落地（ADR 版本、System Design §17、README、CURRENT、Delivery Plan、00-index、P002 决策日志）
- [ ] 全仓库无"已实现但文档仍标待定"的偏差
- [ ] 所有修改有修订记录留痕，历史记录未篡改
- [ ] `npm run verify` 全绿

## 测试标准
- [ ] 验证命令：`npm run verify`；`grep -rn "3.13.14" docs/ README.md`
- [ ] 手动验证：逐文件 diff 检查只改目标行；修订记录齐全

## 边界
### Always do（必须做）
- 遵循 document-map 变更传播顺序
- 只改当前期望状态，不篡改历史
- 每处修订留痕

### Ask first（需要确认）
- 是否需要在 README 技术栈列出精确版本（默认只在待冻结清单标注"已冻结"，不展开全量版本表）
- SecurityContext 决策是否同时建议同步到 ADR-013 验证条件（默认只登记 P002 决策日志，ADR-013 契约不受影响不改）

### Never do（禁止做）
- 不修改 P001 历史记录
- 不修改已 Superseded 的 ADR-008
- 不因校准改业务事实、阈值或契约
- 不提交 `tasks/`、`evidence/` 到 GitHub

## 参考文档
- Skill：`.agents/skills/product-doc-driven-design/references/document-map.md`（变更传播）
- System Design：`docs/05-system-design.md` §4、§5、§17、§18
- ADR：`docs/decisions/ADR-007/009/011`（Active）
- 入口与计划：`README.md`、`docs/CURRENT.md`、`docs/09-delivery-plan.md`、`docs/00-index.md`
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §13
- 前置：`tasks/P002-M1-6-browser-perf-freeze.md`、`tasks/P002-M1-6-python-version-sync.md`
- 后续：`tasks/P002-M1-6-m1-acceptance.md`
