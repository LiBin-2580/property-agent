---
name: admin-api-batch-workflow
description: 管理端 API Candidate 从 P015 Gap Review、P016 Roadmap 进入 Batch Spec、复杂 Child Spec、负责人 Review、按 Phase 编码验证及批次收口时使用。用户说“写 B01/某批 Batch Spec”“拆 Child Spec”“执行已审批 Batch”“关闭 Batch”也使用本 Skill；按请求停在对应阶段，不自动越过 Review 或进入下一批。
---

# 管理端 API Batch 工作流

本 Skill 管理 P015 → P016 → Batch 主 Spec → Child Spec → Review → Execute → Close Batch。每次只推进用户请求的阶段。P016 是批次、波次、Phase 顺序和 Spec 粒度的权威来源；本 Skill 不重新决定路线图。

## 入口与协作

1. 按 AGENTS.md 完成启动与 Git 状态检查；复用本轮已读内容，不重复读取。再读 docs/plans/active/P015-admin-api-gap-review.md 与 docs/plans/active/P016-admin-api-implementation-roadmap.md 中目标 Batch、Candidate、Phase 和必要门槛章节；文档职责不清时读 docs/00-index.md。
2. 用 product-doc-driven-design 核对本 Candidate 实际相关的 Active 文档；涉及 Agent 再读 AI Agent Spec。按 document-map.md 传播真实变化。仅在首次实现或范围/事实变化时执行 Coding Readiness；同一未变化范围复用有效结论。
3. 读取目标前后端代码、生成 Client、测试和必要的 Migration，逐项核实服务端端点、权限、状态、字段、页面接线与运行验证证据。P015 是静态核查基线，不把旧结论或 operationId 存在当成现时可用证明。
4. 写 tasks/*.md 时沿用现有任务，不重复建档。若任务目录提供维护说明则遵循；否则遵循本 Skill 的任务模板和状态规则，不为满足被忽略路径而新建说明或改忽略规则。进入编码阶段使用 coding-execution；用户要求审批 Spec 或正式门禁要求时使用 spec-review。

## 三层就绪状态

| 状态 | 含义 | 允许的动作 |
|---|---|---|
| Gap Ready | 缺口值得继续设计，属于 P015 的核查结论 | 编写 Batch / Child Spec |
| Design Ready | 业务规则、权限、状态、异常及验收已在权威文档确认 | 申请任务级 Spec Review |
| Coding Ready | 负责人已通过 Spec Review，关联稳定文档为 Active，编码就绪检查通过且无 Blocking | 按获批 Phase 实施 |

在 Spec 中逐个子 Candidate 记录三层状态、证据、未满足条件和真实依赖。P015 `Not Ready` 可以留在 Batch 中并继续设计，不能进入代码实施 Phase。不得以整批“Ready”掩盖子项 Not Ready，也不得自行补定业务规则来凑 Ready。

## 一、编写 Batch 主 Spec

目标 Batch 进入 Spec 阶段时，以 `references/batch-spec-template.md` 创建一份主 Spec。先重新核对每个子 Candidate 的分类、当前实现、既有任务、跨批依赖和 P016 波次；D 项只写回归基线，已有任务仅写链接及剩余验收。

按“已有能力接线 → 查询 → API 扩展 → 普通写操作 → 复杂写操作”分析工作类型；**最终 Phase 名称、顺序、进入下一 Phase 的门槛以 P016 目标 Batch 的现有 Phase 表为准**，必要时在 Phase 内细分，不得重排或跳过。一个 Phase 的 Spec Review、Coding Ready、实施与验收完成后才进入下一 Phase；同 Phase 按 P016 行内顺序逐项推进。跨批次只等待真实依赖，不能把整批等待强加给独立子项。

简单接线、简单查询条件、DTO 字段、详情增强、简单聚合统计和已有组件复用，在业务口径已确认且不改变高风险语义时纳入主 Spec。出现新状态机或业务写操作、批量、幂等、并发、部分成功、跨服务、Schema 变化、导入、复杂导出、Agent、策略、审批、权限模型变化、复杂金额或统计口径、复杂事务/审计时，主 Spec 仅登记范围、依赖、阻塞和 Child Spec 链接；按 P016 §5 的逐项粒度拆出 Child Spec。调用已有 API 也要检查实际副作用，不能凭“已有端点”判简单。

主 Spec 至少覆盖：目标、范围、Out of Scope、Candidate 对应关系、当前实现状态与证据、修改模块/文件、Phase 顺序及门槛、OpenAPI/Backend/Frontend/Database 影响、权限、状态机、错误状态、并发、审计、测试、验收标准、回归范围、Child Spec 列表和 Blocker。每项写“既有/计划变化/待确认/不适用”，不能留空，也不能把待确认写成已批准设计。验收采用输入、操作、可观察结果。

复杂项使用 `references/child-spec-template.md` 建档。Child Spec 至少详细设计 Actor、权限、前后状态、批量与部分失败语义、幂等、事务、并发、错误码、审计、重试、Agent 边界、数据与契约影响、测试；不适用项说明原因。规则缺失时写待决问题、权威文档落点和解阻条件，不猜答案。

完成主 Spec 和本次可定义的 Child Spec 后，检查 Candidate 覆盖、Phase 顺序及文件链接，报告待负责人 Review 的范围，然后**停止**。只有负责人明确 Review 通过、状态与文档门禁满足后，才可把对应子项标成 Coding Ready。编写 Spec 的请求本身不授权修改业务代码。

## 二、负责人 Review

同一 Spec、事实和授权范围未变化且有效时，引用已有 Review/Ready 结论，不重复请求同一审批。进入新的 Phase 时仍满足 P016 为该 Phase 明确规定的门槛；范围或高风险语义改变时只重审受影响部分。Coding Ready 与明确实施授权保持分开。


以任务级 `spec-review` 审查主 Spec 和 Child Spec，并核对 P015/P016、Active 文档与实际实现。逐项给出 `Ready` 或 `Not Ready`、证据和解阻条件；结论落实到 Design Ready/Coding Ready 的具体层级。发现产品规则、API 契约、状态机、权限或代码与稳定文档冲突时，记录 Blocker，交负责人决定；不能由 Skill 宣告通过。

## 三、执行已批准的 Batch

仅在用户要求执行、对应 Spec 经负责人 Review 且子项 Coding Ready 后启动。使用 `coding-execution`，一次处理当前 Phase；Phase 内按 P016 顺序连续实施互不冲突的 Ready 项。Not Ready 项及其真实依赖保持阻塞。遇到冲突只停对应子项，独立 Ready 项可继续，但不能越过 P016 的 Phase 门槛。

契约变化按“产品事实 → OpenAPI → 生成 Client → Backend → Frontend → Test”执行；数据库结构先完成权威规则与 Migration 设计。前端不能手写请求绕过生成 Client，不能先改代码后补契约，也不能自行扩角色、字段或原型功能。

每完成一个子项，检查 Git diff、相关单元/集成测试、前端 typecheck/lint/必要 build、角色与 Tenant 范围、loading/empty/error/disabled、成功反馈、冲突处理，并更新任务 Spec 进度。按影响同步权威文档与测试/追踪，不把未跑的验证写成通过。

当前 Batch 验证后，列出已完成/未完成 Candidate、Blocker、修改文件、OpenAPI/数据库变化、测试和回归结果、剩余风险及人工验收步骤；同步 Batch Spec、P016、CURRENT 和必要的 Traceability / Quality Spec。达到交付条件才更新 CHANGELOG。完成当前 Batch 后停止，不自动进入下一批。

## B01 边界示例

按 P016 当前版本，B01 依次是既有闭环与查询基线、工单统计查询、决策证据扩展、单笔普通写、批量写。`32` 沿用 `tasks/P016-API-01-work-order-reopen-confirmation.md` 追踪隔离环境手工验收；`12.a/13.a` 仅回归；`12.b/13.b/22.b` 按 P016 §5 建 Child Spec；`22.a` 仅在完全复用已确认请求、权限及 If-Match 语义时可留主 Spec。每次执行仍须重读 P016 和现有代码，不照此示例认定现时状态。
