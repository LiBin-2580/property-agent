# AGENTS.md

## 1. 项目目的

本仓库开发“物业 Agent”：面向 200—500 户住宅小区，通过多个 Agent 自动处理低风险重复工作，并协助 3—8 人物业团队审批或接管高风险业务，完成业主沟通、报修信息收集、维修派单和物业费追缴的 Web 系统。

项目在 2026 年 9 月 5 日前用于比赛交付和演示，之后继续用于商务推广。项目采用完整 V1 文档驱动开发，不以一次性演示原型为目标。

已确认的技术边界：前后端分离、多租户逻辑底座、V1 单 Tenant 单小区、小米 `mimo-v2.5`。具体前后端框架、数据库、ORM、包管理器、测试框架和部署平台必须在 `docs/05-system-design.md` 评审确认，确认前不得由 AI 自行选择并固化。

## 2. 每次任务的基础读取顺序

开始任何任务前必须：

1. 读取本文件。
2. 读取 `docs/CURRENT.md`，确认当前里程碑、阻塞和活跃计划。
3. 执行 `git status --short`，保护用户已有修改。

随后按需读取：

- 涉及文档状态、权威范围或陌生任务时，读取 `docs/00-index.md`。
- 继续复杂任务、修改活跃计划范围或 `docs/CURRENT.md` 明确要求时，读取对应 ExecPlan。
- 根据任务类型读取相关 Active 文档；无关文档不做固定前置加载。

不得把其他聊天会话中的记忆当作项目事实。聊天中的新结论必须写回对应的权威文档并完成 Review，才能替代 Active 文档。

## 3. 权威来源与任务路由

| 任务涉及的事实 | 必须读取的权威来源 |
|---|---|
| 文档状态、职责和依赖 | `docs/00-index.md` |
| 产品背景与长期边界 | `docs/01-project-context.md` |
| 完整 V1 范围和产品验收目标 | `docs/02-v1-prd.md` |
| 页面、用户流程和交互状态 | `docs/03-product-design.md` |
| 实体、状态机、权限和业务规则 | `docs/04-domain-model.md` |
| 架构、模块、依赖、存储和部署 | `docs/05-system-design.md` |
| HTTP API 字段和协议 | `docs/06-api-contract.yaml` |
| Agent 行为、模型、工具权限和降级 | `docs/07-ai-agent-spec.md` |
| 测试、质量门禁和人工验收 | `docs/08-quality-spec.md` |
| 编码细则（命名、分层、组件、状态） | `docs/coding-conventions.md` |
| 视觉基线（色彩、字体、主题映射） | `docs/design-system.md` |
| 里程碑、分工和交付顺序 | `docs/09-delivery-plan.md` |
| 需求覆盖情况 | `docs/traceability-matrix.md` |
| 当前进度 | `docs/CURRENT.md` |
| 当前复杂任务实施状态 | `docs/CURRENT.md` 指向的活跃 ExecPlan |
| 历史决策原因 | `docs/decisions/*.md` 中的相关 Decision |
| 当前实际实现 | 代码、自动化测试和 Migration |
| 已交付用户变化 | `CHANGELOG.md` |

任务跨越多类事实时，读取全部相关权威来源；无法确定路由时，先读取 `docs/00-index.md`，不得猜测。涉及需求、流程、业务规则、状态机、API、Agent 边界、验收、追踪或交付文档的创建、评审和变更时，必须使用项目级 `product-doc-driven-design` Skill，并按其 `references/document-map.md` 补齐依赖文档。

缺失、未创建或非 Active 文档不得被假定为已经确认。

稳定文档描述经过确认的期望行为；代码、测试和 Migration 描述当前实际实现。两者冲突时必须停止扩大修改范围、记录冲突并请求项目负责人决策，不得默认为任意一方正确。

## 4. 文档状态与编码门禁

稳定文档状态只允许 `Draft`、`Review`、`Active`、`Superseded`、`Archived`，只有 Active 文档可以驱动核心业务编码。

核心功能实现前，必须使用 `.agents/skills/product-doc-driven-design/references/coding-readiness.md` 检查需求、流程、领域规则、权限、API、Agent、验收、测试、追踪矩阵、ExecPlan 和 Blocking 问题。

涉及数据库结构、权限、状态机、外部 API 或 Agent 写操作的信息不完整时，禁止自行猜测并开始核心实现。低风险展示细节可以提出明确假设，但必须记录并等待确认，不能改变业务含义。

Agent 动作采用 `L1 自动执行 / L2 人工审批 / L3 人工处理` 的风险分级。具体动作归属必须在 PRD、Domain Model 和 AI Agent Spec 中共同确认；未完成分级的写操作不得进入 L1 自动执行。

## 5. ExecPlan 与变更传播

复杂任务是否需要 ExecPlan 以及如何维护，以 `docs/PLANS.md` 为准。预计超过半天、修改三个及以上模块，或涉及 Migration、状态机、权限、外部服务、Agent 工具调用、重大重构、并行协作或跨会话接手时，必须创建或维护 ExecPlan。

变更传播按 `.agents/skills/product-doc-driven-design/references/document-map.md` 执行。只更新实际受影响的唯一事实来源：需求先改 PRD，API 先改 OpenAPI，数据结构通过 Migration 实施，重大选择创建 Decision；进度或计划发生变化时才更新 ExecPlan 和 `docs/CURRENT.md`，达到交付条件的用户可见变化才写入 `CHANGELOG.md`。

## 6. 工作边界与技术约束

- 不修改与当前任务无关的模块。
- 不覆盖用户已有修改。
- 不擅自更换技术栈、包管理器、数据库或部署平台。
- 不添加未获批准的生产依赖。
- 不删除 `.claude/`、`temp/` 或其他用途未确认的目录。
- 不把密钥、Token、真实账号或生产数据写入仓库。
- 不在 System Design 评审前擅自确定具体技术框架。
- 不把“多租户底座”扩大为 V1 多小区管理功能。

当前仅确认前后端分离、Web 形态、小米 `mimo-v2.5` 和多租户逻辑底座。具体技术栈和统一验证命令延后到 System Design 阶段确认；确认前不得虚构安装、运行、测试或构建命令。模型调用必须经过统一 Model Gateway 和 Agent Orchestrator。

## 7. 外部方案检索与成熟实践复用

遇到仓库内文档和现有实现无法直接解决的技术难题、架构问题或业务设计难题时，应主动检索 GitHub 上成熟的开源项目、官方仓库、Issue、Discussion 和设计文档，优先借鉴已经经过实际项目验证的方案，避免重复造轮子。

1. 优先参考官方仓库、持续维护且有真实使用案例的项目；Star 数只能作为线索，不能代替技术判断。
2. 借鉴思路和实践前评估其与 Active 文档、V1 范围、技术边界和交付周期的兼容性，不得未经评估直接复制代码或照搬设计。
3. 外部业务逻辑不能替代本项目需求事实；涉及权限、状态机、计费、数据结构、外部 API 或 Agent 写操作时，必须由项目负责人确认并写入权威文档。
4. 引入第三方代码或依赖前检查许可证、维护状态、安全风险、版本兼容性和替换成本；未经批准不得增加生产依赖。
5. 关键方案应记录来源、版本或 Commit、适配改动和选择理由，并通过测试、集成验证或最小可行实验验证。与 Active 文档或已确认决策冲突时，停止修改并请求决策。

## 8. 完成定义

任务完成前必须：

1. 按当前技术栈运行全部适用检查；
2. 验证用户可观察行为；
3. 更新受影响的唯一事实来源；
4. 按影响范围更新追踪矩阵、ExecPlan、`docs/CURRENT.md` 和 `CHANGELOG.md`，不做无关同步；
5. 说明已验证内容、未验证内容、遗留风险和人工验收步骤。
