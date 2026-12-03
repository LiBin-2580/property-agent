---
title: 工单批量分派 reason 暂存与清理
decision_id: ADR-018
status: Active
date: 2026-09-29
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - tasks/completed/P016-B01-C03-batch-work-order-assignment.md
---

# ADR-018 工单批量分派 reason 暂存与清理

## 问题

异步工单批量派单必须把每项必填 `reason` 提供给 Worker。WorkflowTask 失败后的既有 Retry 会复制源任务完整 payload。与此同时，批次表/进度响应不得保存或展示 reason，RUNNING 批次不按年龄清理且不设完成 SLA。必须明确任务载荷的 reason 范围、清理触发点和可能保留时长。

## 背景与约束

- 负责人已确认批次内逐项处理及既有 FailedTask Retry 恢复；最终 Worker 失败时批次保持 RUNNING、未完成项保持 PENDING。
- 负责人已确认 RUNNING 批次不清理，COMPLETED 后保留结果 24 小时；不设置批次完成 SLA，也不因耗时自动失败。
- 当前 `assignWorkOrderForBatch` 成功路径会按既有业务语义把 reason 写入 WorkOrderAssignment 和 WorkOrderEvent。
- 当前 `WorkflowTaskSourceHandler.submitRetry` 从源 WorkflowTask 复制完整 payload 到 Retry WorkflowTask。
- 本决定不改变角色、业务状态机、工单主状态或既有 Retry API。

## 可选方案

### 方案 A：任务 payload 暂存直至批次完成

- 优点：保留已确认的异步逐项执行和既有 FailedTask Retry；不新增 API、角色或重试交互。
- 缺点：未完成批次无固定期限，任务 payload 中的 reason 也无固定期限保留。
- 风险：失败任务可长期保留敏感文本；必须阻止普通运维响应、日志和错误面暴露 payload，并监控长期 FAILED 任务。

### 方案 B：任务 payload 不保存 reason，恢复时由操作人重新提交

- 优点：不在异步任务记录中保留 reason。
- 缺点：需要改变既有 FailedTask Retry 语义，增加 reason 重新提交交互/API 契约和审计流程。
- 风险：与当前批准的复用 Retry 方案不一致，扩大本次交付范围。

## 最终决定

负责人于 2026-09-29 接受方案 A：

1. 批次头、批次项、批次进度/结果响应、FailedTask 摘要、`lastError`、AuditEvent context、应用日志和错误文本均不得包含逐项 reason 原文。
2. 为 Worker 执行和既有 FailedTask Retry，逐项 reason 原文允许暂存在 WorkflowTask JSONB payload；Retry 依现有行为复制该 payload。
3. 批次所有项均进入终态并转为 COMPLETED 时，在同一数据库事务内清除同一 `correlationId=batchId` 的所有原始和 Retry WorkflowTask payload 中的 reason。完成重放只使用请求摘要和持久化逐项结果，不依赖已清理 payload。
4. 批次尚未 COMPLETED 时不得因年龄清理任务 payload；因无完成 SLA，未完成批次中的 reason 可能无固定期限保留。
5. 成功派单继续按既有业务规则将 reason 写入 WorkOrderAssignment 和 WorkOrderEvent；本决定只规范批次协调副本和异步任务副本。

## 选择理由

方案 A 保持负责人已批准的异步受理、人工 Retry 与长期可恢复语义。它将持久化限制在执行必需的 WorkflowTask payload，并在业务批次结束后清除该副本；其未完成记录可能长期保留的后果由负责人明确接受。

## 代价与后果

- Worker 执行前，数据库中的 WorkflowTask payload 含原始 reason。不得宣称该字段不持久化或已加密；它沿用 workflow_task 的既有数据库访问边界。
- 长时间未处理的 FAILED WorkflowTask 会使 reason 保留时间延长，且当前没有最大保留时长。
- 清理必须覆盖关联 batchId 的原任务和所有 Retry 任务，并与批次完成原子提交。
- 既有工单派单记录保留 reason，不属于批次临时副本清理范围。

## 影响范围

PRD FR-WO-014/BR-028/AC-037、Product Design `PAGE-WO-001`、Domain Model `INV-016`/批次生命周期、System Design §8.2、批量 OpenAPI 描述、Quality Spec TEST-WO-009、Traceability FR-WO-014 和 P016-B01-C03。

## 验证与复审条件

- 测试证明首次受理和 WorkflowTask Retry payload 保留逐项 reason，处理业务项时准确传给既有单笔派单逻辑。
- 测试证明未完成/FAILED 批次 payload 不被年龄清理，且管理端任务详情、FailedTask 摘要、日志、错误和 AuditEvent context 均不泄漏 reason。
- 批次 COMPLETED 的事务清除同一 batchId 下原任务和 Retry 任务的 reason；事务回滚时不得只清理部分任务。
- workflow.api 的窄范围清理服务不跨模块直连 Repository；清理后每个 payload 保留 batchId tombstone。模拟批次完成事务提交后 Worker 尚未标记成功即重投，Handler 根据 tombstone 查询到 COMPLETED 并无副作用返回。
- 批次完成状态、`expires_at` 和所有原始/Retry payload 清理处于同一事务；事务回滚时三者全部保留原状。
- 运维监控可按任务年龄、批次 correlationId 和 FailedTask 状态观察长期保留积压，不记录 reason 内容。
- 实施发现的 `C03-BLK-RETRY-001` 与 reason 暂存决定相互独立：当前通用 Retry 在 `attempts >= maxAttempts` 时拒绝任务，因此本 ADR 的 payload 生命周期设计不代表该重试路径已实现或验收通过；解阻前不得把最大尝试后的人工恢复标为通过。
- 若未来要设置未完成任务最长保留期、允许取消/放弃，或改为操作人重新提交 reason，须重新评审本 ADR、FR-WO-014、批次/任务状态和 Retry 契约。
