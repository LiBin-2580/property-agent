# 任务级 Spec：P012-UI-4a 审批版本冲突恢复

> 状态：已完成 | 2026-09-27

## 来源与问题

- UI-4 独立 Review 发现：审批动作收到 `VERSION_CONFLICT` 时，页面仅提示错误，不会刷新列表和详情。
- 根因：`ApprovalQueuePage.vue` 通过中文错误文案是否包含“状态”判断刷新；`VERSION_CONFLICT` 映射文案不含该词。
- 影响：用户可能继续看到旧审批快照，必须手工关闭或刷新页面后才能取得最新版本。

## 范围

- 新增纯函数 `approvalConflict.ts`，只按稳定错误码识别需刷新的审批冲突。
- `STATE_CONFLICT`、`VERSION_CONFLICT`：刷新列表，并使用冲突前选择项的 ID 重新拉取详情。
- `CanceledError`：继续静默退出；其它错误：只显示错误，不触发刷新。
- 不修改审批角色、状态机、If-Match、Idempotency-Key、请求载荷或后端。

## 回归测试

- `approvalConflict.spec.ts`：两类冲突为 true；普通业务错误、Error、null/undefined 为 false。
- `finance-admin-visual.spec.ts`：页面实际接入稳定错误码判断，并执行 `load()` 与重新 `open()`。
- 测试先行证据：首次运行因 `approvalConflict` 模块不存在失败；实现后同一测试必须转绿。

## 验收标准

1. 不再依赖中文错误文案判断冲突。
2. `STATE_CONFLICT` 与 `VERSION_CONFLICT` 均刷新列表和当前详情。
3. 普通错误和用户取消不产生额外读取请求。
4. 聚焦测试、Web typecheck、Lint、全量测试、生产构建及 `git diff --check` 通过。

## 实施结果

- 首次聚焦测试因 `approvalConflict` 模块不存在失败，确认回归测试能够捕获缺口。
- 新增稳定错误码判断并接入审批页面；`STATE_CONFLICT`、`VERSION_CONFLICT` 均刷新列表，并按冲突前审批 ID 重新读取详情。
- 聚焦测试 19/19、Web 全量 147/147、typecheck、Lint（0 error/59 个存量 warning）、生产构建与 `git diff --check` 通过。
- Luna Max 独立只读 Review 结论 `Ready`，无 P1/P2；raw-source 页面接线测试不等同组件挂载测试，作为非阻塞 P3 保留。
