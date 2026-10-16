# 27.b 独立设计 Review

日期：2026-10-16。审查者：独立 reviewer 子智能体 `design_review_27b`。审查对象：本地任务 Spec `tasks/P016-B05-27b-skip-reminder.md`，基线 `7996cbe`。本记录为长期保留的精简审查证据，不替代实现 Review 或负责人最终验收。

结论：**PASS；Blocking=0，Major=0，可以实施。** 用户本轮授权覆盖 Readiness、设计、编码、验证和 Review，不需要再次阶段批准。

| 维度 | 结果 | 依据 |
|---|---|---|
| 假设合理性 | PASS | FR-COL-003、AI Agent Spec §8.4、既有 collectionPermissions 支持财务跳过 PENDING/DRAFT_LETTER；无新状态或 Schema |
| 逻辑缝隙 | PASS | 条件更新、终态拒绝、事务审批失效/审计、发送竞争和 SKIPPED 防复活均有方案 |
| 文件清单 | 非阻塞建议 | 实施结果补充真实类与测试路径，模块范围已完整 |
| 执行顺序 | PASS | 依据/设计/Readiness → OpenAPI/Client → Backend/Frontend → 自动化 → 实现 Review |
| 验收可测性 | PASS | 权限、隔离、非法参数、重复/并发、审计回滚与前端迟到响应可执行验证 |
| 风险识别 | PASS | 无破坏性 Migration/新增依赖；明确状态、锁顺序与回滚 |

关键核验：

- STATE-APR-001 明确目标前置条件变化立即 INVALIDATED，INV-014 禁止执行失效审批；草稿跳过后精确失效同 task/双域/LETTER_SEND 的 PENDING 请求符合既有规则。
- claimAndSend 和 CollectionLetterSendExecutor 均先获取 unit 事务锁。现有 letter approve 初次读取不锁审批（仅 COLLECTION_RESUME 使用 FOR UPDATE）；实施保持此前提，避免 approval → unit 与 unit → approval 形成反向锁。
- createLetterDraftAndApprove 原来可能覆盖 SKIPPED/SENDING，扫描也未将 SKIPPED 当已处置节点；修复属于“跳过后该节点不再自动发送”的必要闭环。

实施注意：新增精确审批失效端口，不能直接复用过滤过宽的 invalidatePendingByTargetIds；并发测试须控制屏障并验证实际发送调用；Unicode 长度验证应覆盖 Java/前端/PostgreSQL。

Coding Readiness（Planner）：**通过**。Phase 4 已关闭、最新 main 干净独立分支、用户授权、Active 业务/角色/隔离/状态/审批/审计/契约、V21 约束、独立设计 Review 和实施期测试安排均已核查；没有未决业务/安全 Blocking。自动化和实现 Review 结果随后记录，未运行项不预记通过。
