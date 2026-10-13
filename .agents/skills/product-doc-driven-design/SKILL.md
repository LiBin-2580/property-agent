---
name: product-doc-driven-design
description: 需求、流程、业务规则、API、Agent 边界、验收或追踪事实缺失、冲突或变化时，使用本 Skill 维护唯一事实来源并判断实施就绪度。
---

# 产品文档驱动设计

用项目权威文档确定产品事实，阻止实现阶段猜测高风险语义。本 Skill 管理产品/工程事实和实际受影响的文档，不要求每个小修复都重走完整文档链。

## 工作方式

1. 遵循 AGENTS.md 启动流程。复用本轮已读的 CURRENT.md、Git 状态和权威来源；只有缺失或内容可能变化时才重读。
2. 文档职责或传播关系不明确、涉及多份权威文档时，读取 references/document-map.md。只按任务类型读取相关 Active 文档和精确章节；不默认全量加载 PRD、设计、Domain Model、System Design、OpenAPI 和 Quality Spec。
3. 先确认变化属于需求、流程、领域规则、API、Agent、质量/验收、追踪、架构还是治理规则，找到唯一事实来源。只补齐真实依赖与传播，不为文字修订创建重复编号、Spec 或计划。
4. 把未解决问题分为：
   - Blocking：会改变权限、数据库/隔离、状态机、外部接口、Agent 写操作、资金语义或核心验收，必须先取得负责人决定。
   - 低风险实现假设：不改变产品含义、权限和范围；可给出保守做法并记录，不为此重复请求确认。
5. 仅传播实际受影响的唯一事实来源：需求变化更新 PRD，并按实际影响同步页面、Domain Model、System Design、API、Agent 或 Quality；只有需求、验收或测试覆盖关系改变才更新 Traceability；仅在焦点、阻塞、范围或下一步变化时更新 CURRENT。Bug 修复符合原有契约时只改代码和测试；公开 API 变化同步 OpenAPI、生成 Client、实现和相关测试；其他规则按 document-map.md 落点维护。无语义影响的文档不改。
6. 就绪核查按 references/coding-readiness.md 分级：Level A 不走完整检查，Level B 只确认目标、既有规则/权限/契约、实际范围和验证，Level C 核查适用的高风险事实与门禁。范围未变且结论有效时复用原证据；纯文案/治理规则或 Spec 评审不机械重走功能级检查。
7. Coding Ready 只说明设计与门禁满足，不等同于用户授权实施、Commit、Push、建 PR 或 Merge。用户只要求分析、设计或 Spec Review 时，停在该阶段。
8. 不因文件数、接口数、耗时或普通文案/字段变化自动新建 Spec、ExecPlan、Review、evidence 或启动完整 Coding Readiness。复用用户请求、既有 Batch/ExecPlan 和未变化的有效证据；按 docs/PLANS.md 与风险只补足确有独立设计、交接或审计价值的记录。

## 输出

仅在就绪度、文档冲突或负责人决策会影响下一步时，给出检查范围、已确认事实、缺口/冲突、需要决定的具体问题、受影响文档及 Ready/Not Ready 结论。普通文档修订简要说明实际改动即可。

稳定文档使用 Draft、Review、Active、Superseded、Archived。只有 Active 文档可驱动核心业务编码；验收写成输入、操作和可观察结果。追踪项不适用时明确注明“不适用”。复杂跨模块工作是否需要 ExecPlan 按 docs/PLANS.md 判断。

## 相关 Skill

- 任务级 Spec Review：仅在用户要求或正式门禁要求时使用 spec-review。
- 已授权代码实施：使用 coding-execution；P015/P016 管理端 API 另使用 admin-api-batch-workflow。
