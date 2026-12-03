# 27.c 设计与 Spec Review

日期：2026-10-16。审查者：独立 reviewer 子智能体（受项目负责人委托，只读审查）。审查对象：`tasks/P016-B05-27c-manual-collection-task.md`、负责人 2026-10-16 的 27.c 决策、传播后的 Active 文档与 OpenAPI。基线 `origin/main 87d4a33`，分支 `codex/p016-b05-27c-manual-collection-task`。本记录为长期保留的精简审查证据，不替代实现 Review 或负责人最终验收。

结论：**PASS；Blocking=0，Major=0，可实施。** 负责人本轮授权覆盖 Readiness、设计、编码、验证与 Review，不需要再次阶段批准。

## 事实前提（为什么本轮才可实施）

P015 gap review 将 27.c 记为 **Not Ready：确认是否允许人工建任务及来源、状态转换**。核对后确认 Active 文档此前只规定 Agent 每日扫描创建（FR-COL-001）、FR-COL-002 同账单同阶段唯一有效任务、FR-COL-010 的「人工任务」指 L3 WorkItem、Domain STATE-COL-001 无创建入口、权限矩阵无该行、OpenAPI 无 POST。唯一提到「新建催缴任务」的是 P014 原型条目。缺口属真实业务决策，不是实现细节。

负责人 2026-10-16 决策：仅 ROLE-003；以已逾期欠费账单为对象、来源 MANUAL；已有有效任务 409；有未关闭争议则初始 PAUSED(DISPUTE)。未答项按与 Active 文档一致的保守方案执行（对象绑定已逾期欠费账单；有争议即暂停，人工创建不得绕过争议暂停）。

## 六维审查

| 维度 | 结果 | 依据 |
|---|---|---|
| 假设合理性 | PASS | FR-COL-001/002/006、STATE-COL-001、ROLE-003 资金写权限、V21 表与 `uq_collection_task_active`、既有扫描/房屋锁/幂等表均支持该能力；只加 `source` 列，不改状态机 |
| 逻辑缝隙 | PASS | 授权、对象资格、404/409 区分、初态与争议、去重与并发、幂等、审计原子性均有明确判定；补查只为区分 404/409 |
| 文件清单 | 非阻塞建议 | 实施结果已补真实类与测试路径；模块范围（billing 读端口、collection、web、契约、Active 文档）完整 |
| 执行顺序 | PASS | Active 传播 → V32 → Java → Client/Vue → 自动化 → 实现 Review，与仓库既有 Phase 5 顺序一致 |
| 验收可测性 | PASS | 权限、双域、资格、重复、并发、幂等重放、审计回滚、RLS 均可执行验证；AC-054 逐条可映射 |
| 风险识别 | PASS | Migration forward-only 且默认回填 SCAN；与扫描/争议/跳过共用同一房屋锁，无新增锁序；无新增生产依赖 |

## 关键核验

- **角色边界**：仅 ROLE-003，且 Service 层独立校验，不单靠 SecurityConfig；与 INV-004「无 ROLE-003 不得批准恢复催缴或发送催缴函」的资金边界一致。
- **去重语义**：人工创建不新增阶段概念，仍以「同账单唯一 ACTIVE/PAUSED」为准，与 FR-COL-002、STATE-COL-001 一致；终态后可新建符合「有效任务」定义。
- **争议暂停**：复用 `findOpenByUnitId`（含 OPEN/SERVICE_RESOLVED/RECOVERY_PENDING），与每日扫描判定一致，符合 FR-COL-006 与 STATE-COL-001 的「不得绕过争议暂停」。
- **不越界**：人工创建只建任务留档，不发送提醒、不生成草稿、不触发审批，后续节点由每日扫描按既有规则处理；不涉及 27.d 批量提醒、催缴策略或 Agent 写操作。
- **契约增量**：新增 `createCollectionTask`、`CollectionTaskCreateRequest`、`CollectionTaskSource`，`CollectionTaskResponse` 增可选 `source`，均为向后兼容增量。

## 已知限制（如实保留）

- 欠费清单 `ArrearsItemResponse.collectionStatus/disputeStatus` 在真实后端恒为 null（M6 遗留未接线）。因此页面不据该字段隐藏入口或提示争议，重复判定以后端 409 为准；Product Design 文案已按此修订。接线该字段属独立任务，不在本轮范围。
- `CollectionTaskResponse.version` schema 为 string 而 Java 为 long，属既有偏差，本轮不修以免影响生成 Client 类型与其他页面。

## Coding Readiness（Planner）

**通过。** 已核查：最新 main 基线 `87d4a33`（PR #69 已合并）、独立分支、工作区干净、负责人决策明确、Active 需求/领域/页面/契约/质量/追踪已传播、V21 与 V32 Migration 可用、既有扫描/锁/幂等可复用、独立设计 Review 完成、实施期测试安排明确。没有未决业务或安全 Blocking。自动化和实现 Review 结果随后记录，未运行项不预记通过。
