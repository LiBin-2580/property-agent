# 任务级 Spec: P002-M1-6 Python 3.13.12 版本基线同步修订
> 状态：已完成 | 2026-08-12

> 状态：已完成 | 2026-08-12

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §11 P002-M1-4 发现（Python 3.13.14 不可用，uv standalone 最高 3.13.12）
- 步骤：P002-M1-6（冻结记录与里程碑验收）——`docs/CURRENT.md` 已登记"ADR-004 的 3.13.14 待 M1-6 冻结记录同步修订"

## 目标
把 Agent Runtime 实际采用的 Python 3.13.12（uv standalone 最高支持版本）同步到权威文档，消除"文档写 3.13.14、实现用 3.13.12"的版本基线不一致，确保开发、CI 与文档描述一致（ADR-004 验证条件第 3 条：CI 版本不匹配立即失败）。

## 假设（项目负责人 2026-08-12 已确认）
1. **事实**：`agent-runtime/.python-version` 已锁定 `3.13.12`（P002-M1-4 已确认采用，uv standalone 最高支持 3.13.12，3.13.14 不可用）。
2. **ADR-004 修订方式**：ADR 记录基线变更。本次在 ADR-004 内把 Python 版本从 3.13.14 修订为 3.13.12，说明变更原因（uv standalone 最高支持 3.13.12），保留决策历史（原文在修订记录中留痕），`status` 仍为 Active、bump ADR 修订版本。
3. **受影响文档清单**（全仓库 grep `3.13.14` 命中）：
   - `docs/decisions/ADR-004-runtime-version-baseline.md`（标题、正文、验证条件）
   - `docs/05-system-design.md`（§3.1 概览、§4.2 表、`BLK-SYS-001` 关闭表、外部参考、ADR 汇总、修订记录）
   - `docs/07-ai-agent-spec.md`（§2 Agent Runtime 描述）
   - `docs/00-index.md`（ADR-004 摘要行）
   - `README.md`（已确认架构边界、技术栈两处）
   - `docs/plans/active/P002-m1-engineering-foundation.md`（§2 目标 2、§6 P002-M1-4 步骤 1——已完成步骤的"目标/步骤"描述随正文同步；已完成记录与发现保持原文并标注实际采用 3.13.12）
   - `docs/plans/active/P001-full-project-documentation-system.md`（历史决策记录——保持原文，不篡改历史，不修订）
   - `docs/decisions/ADR-003-langgraph-agent-runtime.md`（§"最终决定"第 2 条——执行时补发现，同步修订正文并追加修订记录）
4. **变更传播**：只改"当前期望状态"描述（Active 文档正文/摘要），不篡改已完成的进度记录与历史发现（P001、P002 已勾选步骤保留历史原文）。
5. **无代码改动**：`agent-runtime/pyproject.toml` 的 `requires-python = ">=3.13,<3.14"` 与 `.python-version` 已是 3.13.12，本次只同步文档。

## 文件清单
- [ ] 修改：`docs/decisions/ADR-004-runtime-version-baseline.md` - 标题与正文 Python 版本改为 3.13.12，说明原因，修订记录留痕
- [ ] 修改：`docs/05-system-design.md` - 正文/表格/汇总中 Python 3.13.14 → 3.13.12（4 处正文描述 + 1 处 ADR 汇总 + 修订记录补一条），外部参考链接同步改为 3.13.12
- [ ] 修改：`docs/07-ai-agent-spec.md` - §2 Agent Runtime 描述 Python 3.13.14 → 3.13.12
- [ ] 修改：`docs/00-index.md` - ADR-004 摘要行 Python 3.13.14 → 3.13.12
- [ ] 修改：`docs/decisions/ADR-003-langgraph-agent-runtime.md` - §"最终决定"第 2 条 Python 3.13.14 → 3.13.12，追加修订记录
- [ ] 修改：`README.md` - 已确认架构边界与技术栈两处 Python 3.13.14 → 3.13.12
- [ ] 修改：`docs/plans/active/P002-m1-engineering-foundation.md` - §2 目标 2、§6 P002-M1-4 步骤 1 描述同步为 3.13.12（已完成记录原文保留）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Python（Agent Runtime） | 3.13.12 | P002-M1-4 evidence、`agent-runtime/.python-version` |

## 关键配置
- 版本基线唯一事实：Agent Runtime Python = 3.13.12（uv standalone）。
- 所有 Active 文档描述与 `agent-runtime/.python-version` 一致，无遗留 3.13.14。

## 执行步骤

### 步骤 1：修订 ADR-004
**目的**：决策记录反映实际采用版本。

**操作**：
1. 标题：`采用 JDK 17 与 Python 3.13.12 作为 V1 运行时基线`。
2. 正文"最终决定"第 2 条：`Python Agent Runtime 使用 CPython 3.13.12`。
3. 第 5 条：`Python 精确固定到 3.13.12`。
4. "选择理由"补一条：`uv standalone 构建器最高支持 3.13.12（3.13.14 不可用），本地/CI 均以 uv 锁定 3.13.12 保持可复现`。
5. 验证条件第 2 条：`Python 3.13.12 可以安装锁定的 Agent 依赖……`。
6. **修订记录方式（已确认）**：ADR-004 采用"文末追加修订记录"（2026-08-12：Agent Runtime 实际采用 3.13.12，同步修订本文档），更新 frontmatter `last_updated`，不新增 frontmatter version 或独立修订版本号。

**验证**：
- [ ] ADR-004 全文档不再出现 3.13.14（除修订记录历史原文引用）
- [ ] 修订记录有本条变更

**预期结果**：ADR-004 与实现一致，状态仍 Active。

### 步骤 2：同步 System Design / Agent Spec / 00-index / README
**目的**：所有 Active 文档版本描述统一。

**操作**：
1. `docs/05-system-design.md`：正文 3 处（§3.1 概览、§4.2 表、§BLK-SYS-001 关闭表）+ §外部参考链接（python-31314 → python-31312）+ §ADR 汇总行 + 修订记录追加一条，全部同步 3.13.12。
2. `docs/07-ai-agent-spec.md`：§2 描述同步 3.13.12。
3. `docs/00-index.md`：ADR-004 摘要行同步 3.13.12。
4. `README.md`：两处同步 3.13.12。
5. 全局 grep 确认 Active 文档（docs/ 下非历史记录）无遗留 3.13.14。

**验证**：
- [ ] `grep -rn "3.13.14" docs/ README.md` 仅命中历史记录（P001、P002 已完成步骤原文）与 ADR-004 修订记录原文
- [ ] 各文档 frontmatter `last_updated` 更新、版本/修订记录同步

**预期结果**：文档与实现版本基线一致。

### 步骤 3：P002 步骤描述同步
**目的**：P002 的"目标/步骤"正文描述与事实一致。

**操作**：
1. P002 §2 目标 2、§6 P002-M1-4 步骤 1 描述中的 3.13.14 → 3.13.12。
2. P002 已完成记录（§11 P002-M1-4 结果）已写明 3.13.12，保持原文不动。

**验证**：
- [ ] P002 目标/步骤正文无 3.13.14，已完成记录保留历史

**预期结果**：P002 正文与实现一致。

## 验收标准
- [ ] 全仓库 `3.13.14` 仅存在于不可修改的历史记录（P001/P002 已完成步骤、ADR-004 修订记录引用）
- [ ] ADR-004、System Design、Agent Spec、00-index、README、P002 目标/步骤正文全部为 3.13.12
- [ ] `agent-runtime/.python-version` = 3.13.12 与文档一致
- [ ] 未改动 `agent-runtime` 代码与依赖锁文件

## 测试标准
- [ ] 验证命令：`npm run verify`（含 Python ruff/mypy/pytest，确认代码仍全绿）
- [ ] 手动验证：`grep -rn "3.13.14"` 全仓库输出符合验收标准

## 边界
### Always do（必须做）
- 只同步"当前期望状态"描述，不篡改历史记录
- 修订记录留痕，不静默替换

### Ask first（需要确认）
- 无（ADR-004 版本号 bump 方式已确认：采用"文末加修订记录"，bump `last_updated` 至 2026-08-12，不新增 frontmatter version 字段或新增独立修订版本号）

### Never do（禁止做）
- 不改 `agent-runtime/pyproject.toml` 的 `requires-python`（已是 3.13 区间）
- 不修改 P001 历史决策记录
- 不提交 `tasks/`、`evidence/` 到 GitHub

## 参考文档
- ADR：`docs/decisions/ADR-004-runtime-version-baseline.md`
- System Design：`docs/05-system-design.md` §3.1、§4.2、§14（ADR 汇总）
- Agent Spec：`docs/07-ai-agent-spec.md` §2
- 索引：`docs/00-index.md`
- CURRENT：`docs/CURRENT.md`（登记修订待办）
