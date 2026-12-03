---
title: 双人协作规范
status: Active
version: 1.1.3
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-11-19
last_reviewed: 2026-08-05
source_of_truth_for:
  - 双人职责和协作方式
  - 分支、提交、PR 和 Review 规则
  - API、Migration 和文档协作规则
related_documents:
  - AGENTS.md
  - docs/09-delivery-plan.md
---

# 双人协作规范

## 1. 成员职责

| 角色 | 成员 | 主要职责 | 必须共同确认 |
|---|---|---|---|
| 产品与技术负责人 | 项目负责人 | 产品方向、架构、领域模型、Agent 治理、里程碑、最终验收和合并决策 | V1 范围、核心流程、核心工程边界 |
| 纵向业务功能负责人 | 纵向业务负责人 | 独立业务模块的页面、API、业务逻辑、测试、核心 PR Review 和回归验证 | 状态机、API、数据库、Agent 权限 |

实际开发优先按业务纵向模块分工，避免长期固定为“一个人只写前端、一个人只写后端”。

两人技术能力接近。项目负责人承担总体责任，但纵向业务负责人应独立负责分配到的完整纵向模块，不作为单纯辅助角色。

## 2. 分支与合并策略

- 禁止直接提交到 `main`。
- 功能使用 `feature/<scope>-<description>` 分支。
- 修复使用 `fix/<scope>-<description>` 分支。
- 文档使用 `docs/<scope>-<description>` 分支。
- Codex 桌面任务使用 `codex/<scope>-<description>` 分支，并保持一个分支只服务一个明确任务。
- 所有代码改动通过 Pull Request 合并。
- API、Migration、状态机、权限、Agent 和核心文档变更必须由另一名成员 Review。
- Review 通过且全部必需检查通过后，允许 PR 作者自行合并。
- 不得在 Review 意见尚未解决、文档尚未同步或检查失败时合并。

当前仓库为 GitHub 免费账号下的私有仓库，GitHub 不提供可用的服务端 Branch Protection 或 Repository Ruleset。仓库使用以下软约束，待账号能力允许后再升级为服务端强制规则：

1. `.github/CODEOWNERS` 为全部变更自动请求项目负责人和纵向业务负责人 Review。
2. `.github/pull_request_template.md` 统一 PR 的影响、验证、风险和验收信息。
3. `.githooks/pre-push` 在本地拒绝直接推送 `main`。

每位协作者首次克隆仓库后必须执行：

    git config core.hooksPath .githooks

并使用以下命令确认输出为 `.githooks`：

    git config --get core.hooksPath

本地 Hook 可以被人为绕过，因此不能替代另一名成员 Review。发现绕过行为时，应停止合并并在 PR 中记录原因。

## 3. 提交信息

提交信息使用简体中文，专业术语可以保留英文。建议格式：

    <类型>(<范围>): <中文说明>

建议类型：

- `feat`：新增功能；
- `fix`：修复问题；
- `docs`：文档变化；
- `test`：测试变化；
- `refactor`：不改变外部行为的重构；
- `chore`：工具和维护任务。

每个提交只包含一个明确目的，不把无关格式化、重构和功能修改混在一起。

## 4. 任务开始规则

1. 阅读 `AGENTS.md`、`docs/CURRENT.md`；仅在任务路由、文档职责或状态不明确时读取 `docs/00-index.md`。
2. 按任务风险读取相关 Active 文档；仅在 CURRENT 指向、现有任务使用或复杂交接需要时读取活跃 ExecPlan。
3. 检查 `git status --short`，识别他人未完成修改。
4. 确认任务负责人、允许修改范围和不可修改范围。
5. 通过编码就绪门禁后再开始核心实现。

## 5. PR 最低要求

普通 Bug、样式和治理 PR 可使用简化描述，只写目标、主要变化、实际验证结果和已知风险；没有风险可简要说明。下列专项信息仅在实际涉及或合并门禁要求时展开，可删除无关章节，或用一句话说明不涉及，不要求填满空表。

核心业务与高风险 PR 按实际影响补充：

- 背景和目标；
- 关联 `FR/BR/AC` 编号；
- 主要修改；
- 明确不包含内容；
- API、数据库、权限、状态机和 Agent 影响；
- 自动化验证结果；
- 人工验收步骤；
- 文档更新清单；
- 已知风险和回滚方式。

简化描述不取消 §2/§6 的核心事实与代码 Review、权限/隔离/安全验证或现有 CI 完整门禁。API PR 的合并 Review 与编码前是否新建独立 Spec 是两个要求；普通 API 可在核对既有规则并获授权后直接实施。

## 6. 关键文件协作

以下内容不能由一名成员在无 Review 的情况下单方面定稿：

- 完整 V1 范围；
- 核心用户流程；
- 业务状态机；
- 权限模型；
- API 契约；
- 数据库关键结构；
- Agent 工具权限和人工确认点；
- Definition of Done。

## 7. API 变更

1. 先更新 `docs/06-api-contract.yaml`。
2. Review 请求、响应、权限、错误码、幂等和兼容性。
3. 契约确认后再更新生成类型、Mock 和实现。
4. 增加或更新契约测试。
5. 仅当需求、验收或测试覆盖关系改变时更新追踪矩阵；同步其他实际受影响的权威文档。

## 8. Migration 协作

- 数据库结构变化必须通过 Migration。
- 创建 Migration 前检查其他成员正在进行的 Migration。
- Migration 必须说明前向执行、回滚或恢复方案、数据兼容性和部署顺序。
- 禁止修改已经在共享环境执行过的历史 Migration；需要纠正时创建新 Migration。

Migration 使用 Flyway `V<编号>__<描述>.sql` 命名，编号全局唯一且单调递增；并行占用登记与乱序合入纪律见 `docs/PLANS.md` §2.1，实施前重查最新 main 与并行占用。

## 9. 文档责任

- 提出需求变化的人先更新对应权威文档。
- 当前任务负责人维护 ExecPlan 和 `docs/CURRENT.md`。
- 实现负责人维护受影响的 API 和测试；需求、验收或测试覆盖映射变化时维护追踪矩阵。
- Review 人检查文档和代码是否一致。
- 用户可见功能达到完成定义后，由实现负责人更新 `CHANGELOG.md`。

## 10. 冲突处理

文档之间或文档与代码发生冲突时：

1. 停止扩大修改范围；
2. 明确冲突的事实类型和权威来源；
3. 记录当前实现、期望行为和影响范围；
4. 请求对应负责人决策；
5. 决策后先更新权威文档，再继续实现。
