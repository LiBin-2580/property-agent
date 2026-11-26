# Issue Tracker：本地 Markdown

本仓库的工程任务票与过程追踪文件以 Markdown 形式存放在 `.scratch/` 目录中。

## 命名与目录约定

- 每个功能/阶段使用独立目录：`.scratch/<feature-slug>/`
- 正式功能 Spec 继续维护在本仓库既有的 `docs/plans/active/`（仅临时探索草稿可放 `.scratch/<feature-slug>/spec.md`）
- 实施任务票采用**一票一文件**：`.scratch/<feature-slug>/issues/<NN>-<slug>.md`，按依赖顺序从 `01` 开始编号，绝不把多张票合并写进单个文件
- 分诊/就绪状态记录在每张票顶部的 `Status:` 行（标准状态值见 `docs/agents/triage-labels.md`）
- 评论、验证补充与协作记录追加在文件末尾的 `## Comments` 标题下

## 当 Skill 要求“发布到 Issue Tracker”时

在 `.scratch/<feature-slug>/` 下创建对应文件（目录不存在时自动创建）。

## 当 Skill 要求“读取指定任务票”时

直接读取目标路径文件；用户通常会传入票文件路径或票编号（如 `01`）。

## Wayfinder 探索地图约定

供 `/wayfinder` 使用。**地图（Map）** 为单个文件，每张子决策票为独立子文件：

- **地图文件**：`.scratch/<effort>/map.md`（包含 Destination / Notes / Decisions so far / Not yet specified / Out of scope）。
- **子决策票**：`.scratch/<effort>/issues/NN-<slug>.md`，从 `01` 编号；顶部使用 `Type:` 记录类型（`research` / `prototype` / `grilling` / `task`），使用 `Status:` 记录状态（`claimed` / `resolved`）。
- **阻塞依赖**：顶部使用 `Blocked by: NN, NN` 声明前置依赖；当所列全部前置票均为 `resolved` 时，本票解除阻塞进入可领取前沿（Frontier）。
- **前沿扫描（Frontier）**：扫描 `.scratch/<effort>/issues/` 中未关闭、无未完成阻塞且未认领的票，按编号优先选取。
- **认领（Claim）**：开始工作前先将 `Status:` 改为 `claimed` 并保存。
- **结单（Resolve）**：在票末尾追加 `## Answer` 结论、将 `Status:` 改为 `resolved`，再将一句话摘要与链接追加到 `map.md` 的 `Decisions so far`。
