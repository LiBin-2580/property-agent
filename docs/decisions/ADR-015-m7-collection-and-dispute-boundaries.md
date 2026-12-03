---
title: M7 催缴与争议模块边界、定时扫描与审批执行器
decision_id: ADR-015
status: Active
date: 2026-08-29
owners:
  - 纵向业务负责人
reviewers:
  - 项目负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/06-api-contract.yaml
  - docs/plans/completed/P008-m7-collection-and-disputes.md
  - docs/05-system-design.md
---

# ADR-015 M7 催缴与争议模块边界、定时扫描与审批执行器

## 问题

M7 需要建立催缴任务、每日扫描、缴费承诺、服务争议、ROLE-003 审批执行器和财务追缴 Agent。需要决策：
1. 每日扫描的调度时机和存储格式
2. 逾期天数的计算口径
3. 提醒模板的版本化策略
4. DAY_30 催缴函的审批边界
5. 通知写入的模块边界
6. 争议恢复的前提条件
7. 缴费承诺与 Bill 余额的关系
8. 跨模块数据访问方式

## 最终决定

1. **每日扫描默认 09:00 Asia/Shanghai，DB 使用 UTC**：availableAt 按 Asia/Shanghai 09:00 → UTC 转换；使用复用 workflow_task 的 `collection_daily_scan` 类型，每 Tenant/Community 稳定 business key。
2. **逾期天数：currentDate(Asia/Shanghai) - dueDate**：到期次日为 DAY_1；使用 `LocalDate.now(ZoneId.of("Asia/Shanghai"))`。
3. **DAY_1/7/15 版本化固定温和模板**：V1 不做 CRUD 管理；模板必须中性提醒，不含停水停电/威胁/法律结论。
4. **DAY_30 仅生成 DRAFT_LETTER + L2 ApprovalRequest**：`COLLECTION_LETTER_SEND`，requires_role003=true；未经 ROLE-003 审批不发送。
5. **提醒通过 customerservice.api 公开端口写入**：禁止 collection 直写 conversation/message 表；稳定 business key 防重复。
6. **有争议仅在工单验收关闭后允许恢复**：OPEN 后暂停该 unit 全部 ACTIVE 任务；同业主其他 unit 不受影响。
7. **承诺不修改 Bill 余额**：只有真实 Payment 使承诺 FULFILLED；Payment 事件由 billing.api 发布。
8. **billing 数据通过 CollectionBillingQueryService 接口读取**：禁止跨模块 Mapper/Repository/直接 JOIN。

## 选择理由

- 复用 workflow_task 避免新增调度表，保持 at-least-once 和 SKIP LOCKED 语义一致。
- Asia/Shanghai 作为业务时间基准避免时区争议；UTC 存储保持 DB 一致性。
- 固定模板 V1 降低复杂度，后续版本迭代可扩展。
- DAY_30 审批门禁确保催缴函发送前有财务确认。
- 公开端口边界确保 Modulith 依赖方向正确（collection → customerservice.api）。
- 房屋级暂停精确控制暂停范围，避免过度影响。
- 承诺不改余额避免账务不一致，Payment 作为唯一 FULFILLED 触发器。
- 接口隔离确保 billing 模块不被 collection 直接穿透。

## 后果与实施门禁

- collection 模块只能依赖 `billing.api`（CollectionBillingQueryService）和 `customerservice.api`（通知端口），不能依赖 billing/customerservice 内部实现。
- approval 模块新增 `COLLECTION_RESUME` 和 `COLLECTION_LETTER_SEND` 两个 actionType，执行器注册为 Spring Bean。
- workflow 模块新增 `CollectionDailyScanTaskHandler`，类型为 `collection_daily_scan`。
- agent-runtime 新增 `agents/collection/` Subgraph，orchestrator 路由切换 COLLECTION → collection subgraph。
- 全部新表 FORCE RLS Policy + 租户维度 FK。

## 验证条件

1. collection 模块 Modulith 依赖检查通过（无跨模块 Repository/Mapper 引用）。
2. 每日扫描按时触发，business key 幂等。
3. DAY_1/7/15 提醒仅发送一次，跳过已暂停/有争议的任务。
4. DAY_30 仅生成 DRAFT_LETTER，审批通过后才发送。
5. 承诺 FULFILLED 仅由真实 Payment 触发。
6. 争议 OPEN 暂停同 unit 所有 ACTIVE 任务。
7. COLLECTION_RESUME/COLLECTION_LETTER_SEND 仅 ROLE-003 可批准。
