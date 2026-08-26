---
name: coding-execution
description: 编码阶段的任务执行管理。当执行任何 ExecPlan（如 P002、P003...）的步骤时使用此 skill。确保先写任务级 spec，用户确认后再执行，验证通过后更新文档并提交。适用于所有涉及代码创建、修改或删除的任务。
---

# 编码执行管理

## 概述

本 skill 管理编码阶段的执行纪律：先写任务级 spec，用户确认后再执行，验证通过后更新文档并提交。确保代码变更始终有据可查、有迹可循。

## 适用场景

- 执行 ExecPlan（如 P002、P003...）的任何步骤
- 涉及代码创建、修改或删除的任务
- 需要与团队文档保持同步的变更

## 文件路由

### 目录结构

```
项目根目录/
├── tasks/                           ← 任务级 spec（从 ExecPlan 拆出来）
│   ├── [ExecPlan]-[步骤]-[简述].md  ← 单个任务 spec
│   └── ...
├── evidence/                        ← 验证证据（完成记录）
│   ├── [ExecPlan]-[步骤]-evidence.md ← 单个任务证据
│   └── ...
├── docs/
│   └── plans/
│       └── active/
│           └── [ExecPlan].md        ← 团队级 ExecPlan
└── docs/
    └── CURRENT.md                   ← 当前进度
```

### 文件命名规则

| 类型 | 路径 | 命名格式 | 示例 |
|---|---|---|---|
| 任务 spec | `tasks/` | `[ExecPlan]-[步骤]-[简述].md` | `P002-M1-1-docker-compose.md` |
| 验证证据 | `evidence/` | `[ExecPlan]-[步骤]-evidence.md` | `P002-M1-1-evidence.md` |
| ExecPlan | `docs/plans/active/` | `[ExecPlan]-[名称].md` | `P002-m1-engineering-foundation.md` |
| 当前进度 | `docs/` | `CURRENT.md` | `CURRENT.md` |

### 文件用途

| 文件 | 读者 | 用途 | 是否上交 GitHub |
|---|---|---|---|
| `tasks/*.md` | 你 + coding agent | 任务级 spec，从 ExecPlan 拆出来的小任务 | ❌ 不上交 |
| `evidence/*.md` | 你 + coding agent | 验证证据，记录完成过程和测试结果 | ❌ 不上交 |
| `docs/plans/active/*.md` | 团队 | 里程碑规划，进度追踪 | ✅ 上交 |
| `docs/CURRENT.md` | 团队 | 当前状态，进行中/下一步 | ✅ 上交 |
| `docs/CHANGELOG.md` | 团队 | 用户可见变化 | ✅ 上交 |

## 工作流

### 阶段 1：SPEC（写 spec + 确认）

#### 1.1 读取上下文

读取以下文档，理解任务背景：
- 当前 ExecPlan（如 `docs/plans/active/Pxxx-short-description.md`，无活跃计划时为 `docs/plans/completed/` 中最近归档的 ExecPlan）
- 相关 Active 文档（根据任务类型读取，参见 `AGENTS.md` 任务路由）
- 编码约定与视觉基线：编码类任务必须读取 `docs/coding-conventions.md`；前端任务另读 `docs/design-system.md`
- `tasks/` 目录下已有的 spec（避免重复）

#### 1.2 领取任务并拆分

从 ExecPlan 中领取要执行的步骤，拆分成可执行的小任务：

```
ExecPlan 步骤：P002-M1-2 Java 后端骨架与数据库基线
    ↓ 拆分
tasks/P002-M1-2-spring-boot.md
tasks/P002-M1-2-flyway-baseline.md
tasks/P002-M1-2-rls-policy.md
```

每个小任务应该：
- 可在一个会话内完成
- 有明确的验收标准
- 不超过 5 个文件

#### 1.3 写任务级 spec

保存到 `tasks/[ExecPlan]-[步骤]-[简述].md`，使用 `references/task-spec-template.md` 模板。

内容包括：
- 目标（引用 ExecPlan 步骤）
- 假设（等用户确认）
- 文件清单
- 依赖版本
- 关键配置
- 编码约定与视觉基线（引用的 Active 文档与遵循项；前端任务列明 token 取值规则）
- 验收标准
- 测试标准
- 边界

#### 1.4 用户确认

将 spec 内容展示给用户，等待确认：
- 用户确认 → 进入阶段 2
- 用户打回 → 修改 spec 后重新确认
- 用户拒绝 → 停止执行

### 阶段 2：EXECUTE（执行 + 验证 + 提交）

#### 2.1 按 spec 执行

逐个任务执行，遵循：
- 按 spec 的文件清单操作
- 遵循 spec 的依赖版本和关键配置
- 不做 spec 范围外的修改
- 遇到与 Active 文档冲突，立即停止并报告

#### 2.2 验证（Review + 测试）

执行完成后，进行验证：

**Review 检查：**
- 代码结构是否符合 spec
- 是否遵循 Active 文档的规则
- 是否引入未批准的依赖
- 是否有明显的代码质量问题

**测试验证：**
- 运行 spec 中定义的验证命令
- 运行单元测试
- 运行集成测试（如有）
- 记录测试结果

#### 2.3 写验证证据

测试全部通过后，写入 `evidence/[ExecPlan]-[步骤]-evidence.md`，使用 `references/evidence-template.md` 模板。

**evidence 文件夹的核心作用：**

evidence 是每个任务步骤的**可追溯完成凭证**，用于：
1. **证明任务已完成**：记录实际执行的步骤、测试结果和验证命令输出，证明 spec 中的验收标准已达成。
2. **跨会话接手**：当任务跨越多个会话时，新会话可通过 evidence 快速了解已完成的工作、遗留风险和未验证内容。
3. **审计与复盘**：保留假设确认、文件变更清单、依赖版本和审查修订落实情况，便于后续审计或问题复盘。
4. **与 spec 对照**：evidence 逐项对照 spec 的验收标准，明确标注哪些已验证、哪些未验证、哪些有遗留风险。

**evidence 不是**：
- 不是代码注释或文档（不替代 CHANGELOG、CURRENT.md）
- 不是测试报告（不替代 pytest/ruff/mypy 的输出）
- 不是提交信息（不替代 git commit message）

**写入时机**：spec 全部验收标准达成后、更新团队层文档前。

内容包括：
- 执行摘要（一句话说明完成了什么）
- 假设确认（spec 中的假设逐项确认/否认）
- 文件变更（新增/修改文件清单，含行数统计）
- Review 检查（ruff/mypy/pytest 结果）
- 测试结果（用例数、通过率、关键用例说明）
- 审查修订落实（spec review 的建议逐项对照落实情况）
- 遗留风险（未验证内容、已知限制、后续版本待办）

#### 2.4 更新团队层文档

证据写入后，更新团队层文档：

| 更新哪里 | 内容 | 条件 |
|---|---|---|
| 当前 ExecPlan | 勾选完成步骤，记录验证证据摘要 | 每步完成后 |
| CURRENT.md | 更新"进行中"和"下一步" | 每步完成后 |
| CHANGELOG.md | 用户可见变化 | 仅里程碑完成时 |

**更新 ExecPlan 进度示例：**
```markdown
- [x] P002-M1-2：Java 后端骨架与数据库基线
  - 验证：空库 Flyway 升级成功，application_role RLS 生效，Modulith 结构验证通过
  - 任务 spec：`tasks/P002-M1-2-spring-boot.md`
  - 验证证据：`evidence/P002-M1-2-evidence.md`
```

**更新 CURRENT.md 示例：**
```markdown
## 进行中
- M1 工程底座：P002-M1-2 已完成，下一步 P002-M1-3
```

#### 2.5 提交

文档更新后，执行 Git 提交：
- 提交信息格式：`feat(scope): 简短描述`
- 包含代码变更
- 包含团队层文档更新
- **不包含** `tasks/` 和 `evidence/`（已在 .gitignore 中排除）

## 禁止事项

- 不写 spec 就开始执行
- 用户未确认就进入阶段 2
- 测试未通过就写验证证据
- 测试未通过就更新团队层文档
- 测试未通过就提交
- 做 spec 范围外的修改
- 遇到与 Active 文档冲突时自行决定
- 将 tasks/ 或 evidence/ 提交到 GitHub

## 与其他 skill 的关系

- `product-doc-driven-design`：编码前的文档管理
- `coding-execution`：编码中的执行管理（本 skill）

两个 skill 互不重叠，衔接点是"编码就绪评审通过"。

## 参考文件

- 任务级 spec 模板：`references/task-spec-template.md`
- 验证证据模板：`references/evidence-template.md`
