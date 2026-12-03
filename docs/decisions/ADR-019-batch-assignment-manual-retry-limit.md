---
title: 批量派单人工重试上限
status: Active
version: 1.0.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-09-29
last_reviewed: 2026-09-29
source_of_truth_for:
  - 批量派单最终失败后的人工 Retry 次数及隔离规则
  - 自动尝试与人工 Retry 的计数边界
related_documents:
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - tasks/completed/P016-B01-C03-batch-work-order-assignment.md
---

# ADR-019：批量派单人工重试上限

## 状态

Active。项目负责人于 2026-09-29 确认：批量派单可以在 WorkflowTask 达到自动尝试上限后，继续通过既有 FailedTask Retry 操作进行人工恢复；人工 Retry 上限为 3 次。

## 背景

P016-B01-C03 复用现有 WorkflowTask Worker 和 FailedTask Retry 恢复批量派单。Worker 的自动尝试上限通常为 10；最终失败后 FailedTask 当前会变为不可重试，既有 Retry API 也会拒绝 `attempts >= maxAttempts`。这使已批准的批次续跑路径不可达。放宽通用策略会改变 AgentRun 和其他后台任务的可靠性边界，不能顺手扩大。

## 决定

1. 仅 `taskType=batch_work_order_assignment` 且 `sourceType=WORKFLOW_TASK` 的 FailedTask 可超过自动 attempts 上限使用既有 Retry。
2. 每条 FailedTask 重试链最多允许提交 3 次人工 Retry；计数在服务端独立于 `attempts` 维护。创建新 WorkflowTask、FailedTask 状态更新、人工次数递增、If-Match 条件校验和幂等结果在同一数据库事务中完成。
3. V27 在 `failed_task` 增加 `manual_retry_count` 与 `manual_retry_limit`。批量派单最终失败时 limit=3；所有其他失败任务均为 0。既有 attempts 仍满足 `attempts <= max_attempts`，人工次数不得通过修改通用 attempts 模拟。
4. 批量派单任务每次仍按既有 maxAttempts 自动运行。人工 Retry 创建的新 WorkflowTask 仍有既有自动 attempts 上限；一次人工提交只消耗一个人工名额。
5. 每次人工 Retry 使用现有 ROLE-001 授权、If-Match、幂等和 AuditEvent。并发提交只能有一个请求成功递增计数并创建任务；冲突继续沿用既有 409。
6. 前端展示 `manualRetryCount/manualRetryLimit`。名额耗尽后禁用 Retry，并由服务端将 FailedTask 标为不可重试。
7. 第三次人工 Retry 若最终失败，批次保持 `RUNNING`、未完成项保持 `PENDING`，无自动取消、终态转换或按年龄清理。其他任务类型的自动及人工 Retry 规则不变。

## 考虑过的方案

- 放宽所有 FailedTask 的 maxAttempts：拒绝，会改变 AgentRun/其他任务策略。
- 把 `attempts` 设为上限以上的人工计数：拒绝，违反现有数据库 CHECK 且混淆自动与人工计数。
- 新建批次专用 Retry API：拒绝，已有 Retry 的权限、If-Match、幂等和审计可以复用。

## 后果与验证

- 需使用 forward-only V27 Migration；不得修改 V24_2、V25 或 V26。
- API FailedTaskResponse 增加 `manualRetryCount` 和 `manualRetryLimit`，同步生成 Client。
- 测试验证自动尝试耗尽后的 3 次提交、第四次拒绝、失败回退、并发计数、审计、权限，以及 AgentRun/其他 WorkflowTask 仍被 maxAttempts 拒绝。
- 批次无完成 SLA；人工次数用尽后持续 RUNNING/PENDING 是已接受状态，不自动清理。
