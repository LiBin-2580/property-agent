---
name: product-doc-driven-design
description: Build, review, and maintain this repository's complete V1 product documentation from project context through coding readiness. Use when requirements, user flows, business rules, state machines, APIs, Agent boundaries, acceptance criteria, traceability, delivery plans, or implementation readiness are missing, inconsistent, or changing.
---

# 产品文档驱动设计

使用仓库内的权威文档，把产品需求逐步推进到可安全编码的状态。不得为了继续实现而自行补全数据库、权限、状态机、外部 API 或 Agent 写操作等高风险事实。

## 工作流

1. 读取仓库根目录 `AGENTS.md`、`docs/00-index.md` 和 `docs/CURRENT.md`。
2. 根据任务类型读取相关 Active 文档。文档职责和依赖见 `references/document-map.md`。
3. 检查当前需求是否具备唯一编号，以及是否能够追踪到相关设计、验收和测试。
4. 识别缺失、冲突和未经确认的假设，按风险分类：
   - `Blocking`：影响数据库、权限、状态机、外部接口、Agent 写操作或核心验收，必须请求项目负责人决策；
   - `Assumption`：不改变业务含义的低风险细节，可以提出保守建议，但必须记录并等待确认。
5. 按权威来源顺序修改文档。需求变化先改 PRD，再传播到产品设计、领域模型、系统设计、API、Agent、质量、追踪矩阵和计划。
6. 使用 `references/coding-readiness.md` 执行编码就绪评审。
7. 只有关联稳定文档为 Active、追踪矩阵为 Ready 且没有阻塞问题时，才允许进入核心实现。
8. 完成后更新受影响文档、追踪矩阵、活跃 ExecPlan 和 `docs/CURRENT.md`。

## 输出要求

每次执行该工作流时给出检查范围、已确认事实、缺失信息、文档冲突、需要项目负责人决策的问题、建议修改的权威文档，以及 `Ready` 或 `Not Ready` 结论。若为 `Not Ready`，列出达到 Ready 的具体条件。

## 编写规则

- 文档内容使用简体中文，常见专业术语保留英文。
- 不复制同一事实到多个文档；通过编号和路径建立引用。
- 稳定文档状态只使用 `Draft`、`Review`、`Active`、`Superseded`、`Archived`。
- 未创建、Draft 或 Review 文档不能作为最终事实。
- 验收标准使用明确输入、操作和可观察结果，不能只描述内部实现。
- 不适用的追踪项明确写“不适用”，不能留空。
- 涉及复杂跨模块实施时，按照 `docs/PLANS.md` 创建或维护 ExecPlan。
