---
title: M6 账单与缴费落地计划
plan_id: P005
status: Completed
version: 1.1.0
owner: 纵向业务负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-08-21
last_updated: 2026-08-22
scope:
  - billing 模块扩展（收费标准、批量预览与确认生成、账单查询、缴费登记与多账单分配、冲销与更正、账单取消、欠费清单、收缴率与现金收款统计）
  - workflow 模块（账单取消跨聚合动作：审批失效接线与催缴终止框架）
  - 业主端账单查询与主要缴费责任人字段裁剪（AC-028）
  - 页面：PAGE-BILL-001/002/003、PAGE-OWN-002
out_of_scope:
  - 催缴任务/提醒/承诺/争议（M7 建立 collection 模块；M6 只实现取消校验与催缴终止框架，M7 接线）
  - 在线真实支付、银行对账、电子发票（PRD Out of Scope）
  - 复杂阶梯计费、分摊、滞纳金、优惠、退款、预存款、自动跨账单核销（PRD Out of Scope）
  - 欠费清单页面（PAGE-COL-001 属 M7；M6 只交付 listArrears API 与测试）
  - Agent 缴费工具（FR-BILL-009：不存在工具端点，TEST-CON-005 负向断言）
  - 契约变更（按 Active 契约 v1.0.3 实现，不修改 docs/06-api-contract.yaml）
governing_document: docs/09-delivery-plan.md（M6 里程碑）
---

# M6 账单与缴费落地计划

## 1. 目标与最终结果

本计划执行 Delivery Plan 的 M6 里程碑，完成 US-005（账单生成与查询）与 US-006（人工登记缴费与更正）：收费标准、批量预览与人工确认、线下缴费登记与多账单分配、冲销与更正、欠费清单与收缴率统计。全部为人工专属财务功能（`FR-BILL-009`：Agent 无缴费写工具）。

完成后应当达到以下可观察结果：

1. 财务可以维护物业费（月单价 × 面积）与停车费（周期固定金额）收费标准并设置生效期间；经理可以查看与停用，修改/停用不得追溯改变已确认账单（`FR-BILL-001/002/003`、`BR-022`）。
2. 财务可以选择费用类型、计费期间与房屋范围生成预览，预览展示计算依据与异常项（重复计费/缺失面积/缺失标准/无缴费责任人），异常项不得确认；人工确认后才形成正式账单（`FR-BILL-004/005`、`AC-013`、`AC-014`、`STATE-BILL-001`）；同一房屋同一费用类型同一账期最多一张有效正式账单（`INV-008`）。
3. 财务依据线下凭据登记缴费，支持部分缴费与一笔收款按明确金额分配到多张账单；分配总额必须等于收款金额且每张不超过未缴余额，否则整笔拒绝且不产生部分核销（`FR-BILL-008/012/013`、`AC-015/029`、`BR-024`）；Payment 与其全部 Allocation 原子提交，账单余额与状态（PARTIALLY_PAID/PAID）原子转换。
4. 错误缴费通过关联原记录的冲销/更正轨迹修正，原记录与修改轨迹不可删除（`FR-BILL-010`、`AC-016`、`INV-009`）。
5. 未缴正式账单（无任何缴费/分配/更正记录）可由 `ROLE-003` 取消；取消同步失效相关待审批（workflow 接线，M5 approval 交付后）并预留催缴终止框架（M7 接线）；`CANCELLED` 不进入收缴率分母（`STATE-BILL-001`、`INV-013`、Delivery Plan 假设 4）。
6. 欠费清单按房屋、业主、费用类型、账期与欠费时长筛选（`FR-BILL-011`）；账期收缴率与按收款日期统计的现金收款金额两个口径分开展示（`FR-BILL-014`、`BR-026`、`AC-034`）。
7. 业主端可查看本人绑定房屋账单金额与状态；付款方式、凭据与更正备注仅当前主要缴费责任人可见（`BR-023`、`AC-028`），服务端按责任人裁剪而非返回 null 占位（System Design §6.3）。
8. 契约测试证明不存在 Agent 缴费工具端点（`TEST-CON-005`、`FR-BILL-009`）。
9. `FR-BILL-001~014` 矩阵行满足，`AC-013/014/015/016/028/029/034` 通过，功能完成级 DoD（Quality Spec §3.2）满足。

## 2. 当前工作区状态

- M3 已完成（P004，2026-08-21 归档）：knowledge/customerservice 模块、客服账单摘要字段级授权（`BillSummaryApplicationService` + 白名单裁剪 + Money stripTrailingZeros 格式）、**Migration V11 最小 bill 表已建立**（id/tenant_id/community_id/unit_id/fee_type/amount/paid_amount/unpaid_amount/period_start/period_end/due_date/status/arrears_days/version/created_at/updated_at，FORCE RLS + 文件头注释声明 M6 扩展点）。
- `apps/server`：`billing` 模块已有五层骨架（domain/Bill.java、repository/BillMapper+BillRepository+BillRepositoryImpl、application/BillSummaryApplicationService、dto/CustomerServiceBillSummaryResponse、controller/CustomerServiceBillController）；identity/property/importjob/knowledge/customerservice 已实现；`workflow`（WorkerDispatcher/TaskHandler/WorkflowTask）与 `approval`/`workorder`/`agentbridge`/`operations` 为骨架或并行计划实现中。
- `property_unit.area`（面积，FR-ADM-004）与绑定/主要缴费责任人服务已随 M2 落地（`OwnerUnitQueryService` 等 property.api 只读能力）；ownerMe 返回绑定房屋与 isPrimaryPayer（M2-4）。
- 契约现状：`docs/06-api-contract.yaml` Active v1.0.3；M6 相关 16 个操作已定义（billing 14 个：listChargeStandards/createChargeStandard/updateChargeStandard/disableChargeStandard/previewBills/generateBills/listBills/getBill/cancelBill/registerPayment/getPayment/createPaymentAdjustment/listArrears/getCollectionRateStats，其中 getCustomerServiceBillSummary 已实现；owner-billing 2 个：listOwnerBills/getOwnerBill）；`packages/api-client` 已按契约生成（M2-5），含全部 M6 操作类型，**本计划无需重新生成**。
- 契约关键 Schema：`BillStatus`（DRAFT_PREVIEW/CONFIRMED_UNPAID/PARTIALLY_PAID/PAID/CANCELLED）、`PaymentMethod`（CASH/BANK_TRANSFER/WECHAT/ALIPAY/OTHER，API-ASM-001 已确认）、`BillPreviewItem.errorCode`（DUPLICATE_BILL/MISSING_AREA/MISSING_STANDARD/NO_PAYER）、`BillPreviewResponse`（previewId/items/errorCount/summary/expiresAt 30 分钟，API-ASM-002 已确认）、`PaymentCreateRequest`（amount/paidAt/method/reference/note/allocations）、`PaymentAdjustmentCreateRequest`（type REVERSAL/CORRECTION/amount/reason）、`OwnerBillDetailResponse`（paymentMethod/voucherReference/adjustmentNotes 仅主要缴费责任人可见，非责任人响应不包含字段）、`CollectionRateStats`（confirmedAmount/collectedAmount/rate/cashReceivedAmount/cancelledAmount/notDueAmount）。
- 并行计划：P006（M4，V12~V13）与 P007（M5，V14~V15）为 Draft 待确认；本计划 Migration 占 **V16~V17**（P007 决策 3 编号纪律）。**跨模块交叉点：customerservice 的 `BillSummaryApplicationService`（M3 交付）在 bill 表扩展后需回归验证（13 字段白名单不变、新增列不进摘要、金额格式不变，M6-7 断言）；P006（M4）的 agentQueryContext 账单摘要复用同一服务，M6 不修改该服务（§3.2）**。
- 测试基线：Java 97 测试全绿、前端 4 项、TEST-CON-001/002/003、Python 23；`selectOne` 清零校验通过（P004 纪律）；幂等三态复用共享表（M2-3）、乐观锁插件已注册（M2-1）。
- Git 分支：当前 `feat/m5-repair-and-dispatch`；本计划建议新建 `feat/m6-billing-payments`（与 M4/M5 分支并行，按 `CONTRIBUTING.md` 分别合入 main）。

## 3. 工作范围和明确不包含内容

### 3.1 包含

- `apps/server` `billing` 模块扩展：
  - 收费标准：`charge_standard` 表 + 创建/更新/停用/列表（`FR-BILL-001/002/003`、`BR-022`；停用代替删除，修改不得追溯已确认账单）；
  - 批量预览与确认生成：`bill_preview` 表（30 分钟有效期，API-ASM-002）+ DRAFT_PREVIEW 账单行 + 异常识别 + 人工确认（`FR-BILL-004/005`、`STATE-BILL-001`、`INV-008` 部分唯一索引兜底）；
  - 账单查询：账单列表（房屋/费用类型/账期/状态筛选）与详情（含缴费、分配、更正轨迹关联；collectionTaskId/disputeId 恒 null，M7 接线）；
  - 缴费登记：`payment` + `payment_allocation` 表，Payment 与全部 Allocation 原子提交，余额与状态原子转换（`FR-BILL-008/012/013`、`AC-015/029`、`BR-024`）；
  - 冲销与更正：`payment_adjustment` 表（REVERSAL/CORRECTION），重算账单余额，原记录不可删除（`FR-BILL-010`、`AC-016`、`INV-009`）；
  - 账单取消：仅 `ROLE-003`、CONFIRMED_UNPAID 且无任何缴费/分配/更正记录（`INV-013`），workflow 跨聚合动作（审批失效接线 + 催缴终止框架，Delivery Plan 假设 4）；
  - 欠费清单（`listArrears`）与收缴率/现金收款双口径统计（`getCollectionRateStats`，`FR-BILL-011/014`、`BR-026`、`AC-034`）；
  - 业主端：`listOwnerBills`/`getOwnerBill`（`BR-002`/`BR-023`、`AC-028`：金额与状态全部绑定业主可见，付款方式/凭据/更正备注按主要缴费责任人裁剪）。
- `workflow`：账单取消跨聚合动作（BillCancellationWorkflowService：同事务取消 + 失效相关 PENDING ApprovalRequest（approval.api，M5 交付后接线）+ 催缴终止框架占位）。
- Migration（`BLK-DEL-003` M6 部分，表名与关键字段见 §6）：`charge_standard`、`bill_preview`、`payment`、`payment_allocation`、`payment_adjustment`、bill 表扩展列与部分唯一索引；全部新表 FORCE RLS Policy + 租户维度外键 + 索引 + `TEST-MIG-001~005` 回归；**不建立催缴表（M7）**。
- 页面：PAGE-BILL-001（收费标准）、PAGE-BILL-002（账单生成向导）、PAGE-BILL-003（账单详情与缴费）、PAGE-OWN-002（业主账单）；AdminLayout 收费菜单接线、OwnerLayout 账单卡片接线。
- 测试：`TEST-BILL-001~006`、`TEST-SM-005`、`TEST-SEC-009`（责任人可见性，M6 补账单字段部分）、`TEST-CON-005`（M6 部分：Agent 无缴费工具负向）、`TEST-REL-001`（生成/缴费/取消幂等）、`TEST-MIG-001~005`；`SecurityIsolationIntegrationTest` 扩展 billing 端点跨 Tenant 负向。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（M6 完成标记、`BLK-DEL-003` M6 部分关闭）、本文件。

### 3.2 明确不包含

- 催缴任务/提醒/承诺/服务争议（collection 模块，M7）：M6 只实现账单取消的催缴终止**框架**（Delivery Plan §10.2 假设 4：M6 完成定义不要求该联动）与 BillDetailResponse/ArrearsItem 的 collectionStatus/disputeStatus 恒 null。
- 在线真实支付、银行流水对账、电子发票、复杂阶梯计费、分摊、滞纳金、优惠、退款、预存款、自动跨账单核销（PRD §6.2 Out of Scope）。
- 欠费清单页面（PAGE-COL-001 属 M7，M6 只交付 API 与测试）；管理看板（M8）。
- Agent 缴费写工具（`FR-BILL-009` 负向断言；billing 无 agent-tools 端点）。
- `cancelBill` 的审批失效接线依赖 M5（P007）approval 模块：M5 未合入 main 前该子项顺延（§7 门禁 2）；催缴终止接线依赖 M7 collection 表。
- **跨里程碑接口边界（不预留专用接口）**：M7 催缴模块直接查询 bill 表获取欠费信息（status IN (CONFIRMED_UNPAID/PARTIALLY_PAID) AND unpaid_amount > 0 AND due_date < now()），M6 不建专用查询接口；M8 管理看板直接调用 M6 的 `getCollectionRateStats`/`listArrears` 接口，不建专用统计接口；P006（M4）agentQueryContext 的账单摘要返回由 M3 `BillSummaryApplicationService` 提供，M6 不修改该服务（bill 扩展仅影响 M6 新端点与摘要回归断言）。
- 契约变更（按 Active 契约 v1.0.3 实现）；如实现中发现契约冲突，按 §8 变更传播规则处理。
- 性能压测执行（M9）；M6 只保证查询带索引、无全表无分页读取。

## 4. 关键约束和权威事实来源

- 需求与场景：PRD `US-005/006`、`FR-BILL-001~014`、`AC-013/014/015/016/028/029/034`、`BR-004/014/022/023/024/026`、`INV-003/004/008/009/013`、风险基线（账单生成确认、缴费登记、缴费更正为人工专属）、异常与降级 6/7。
- 领域：Domain Model `ENTITY-BILL-001~005`、`STATE-BILL-001`（DRAFT_PREVIEW → CONFIRMED_UNPAID → PARTIALLY_PAID → PAID，CANCELLED 终止；预览不参与应缴；有缴费记录不可取消；取消同事务终止催缴并失效审批；CANCELLED 不进分母）、§7 幂等并发审计（账单确认/缴费登记/付款分配/审批执行必须幂等标识；Payment 与其全部 PaymentAllocation 原子成功或整体失败）、§8 删除与归档（Payment/PaymentAdjustment/已确认 Bill 不允许直接删除或覆盖）。
- 流程与页面：Product Design `FLOW-005`（账单生成、缴费与更正 6 步）、`PAGE-BILL-001/002/003`、`PAGE-OWN-002`、§6 通用页面状态、§7 页面与状态机校准规则。
- 架构与工程：System Design §8.1（金额固定精度十进制、version 乐观锁、UTC）、§8.2（Payment 与全部 PaymentAllocation 原子提交；账单取消、有效催缴终止和待审批失效由 workflow 在同一事务完成）、§9.1（幂等：账单确认、缴费登记与分配、审批执行要求 Idempotency-Key）、§9.3（业务唯一键：有效正式账单 = Tenant + Community + 房屋 + 费用类型 + 计费期间）、§6.3（字段级授权：主要缴费责任人账单详情使用不同响应 Schema，无权字段不返回 null 占位，跨 Tenant 不泄露存在性）。
- 决策：ADR-009（RLS）、ADR-011（MyBatis-Plus）、ADR-012（服务端 Session/CSRF）。
- API：`docs/06-api-contract.yaml` v1.0.3 tag `billing`/`owner-billing`（16 个操作，其中 getCustomerServiceBillSummary 已实现）；`API-ASM-001`（PaymentMethod 枚举）、`API-ASM-002`（预览有效期 30 分钟）、`API-ASM-003`（offset/limit 稳定分页）为已确认口径；Controller 与前端类型不得手写重复契约，一律用生成 Client。
- 质量：Quality Spec §3.2（功能完成级 DoD）、§8（TEST-CON-005：人工专属动作无 Agent 工具端点）、§9（TEST-SM-005 账单状态机责任：预览不参与应缴、部分缴/缴清原子、有缴费记录不可取消、取消同步终止催缴并失效审批、CANCELLED 不进分母）、§10（TEST-SEC-009 责任人可见性、INV-004 财务边界）、§13（幂等重放、并发冲突）、§19（AC-013→TEST-BILL-001、AC-014→TEST-BILL-002、AC-015→TEST-BILL-003/TEST-CON-005、AC-016→TEST-BILL-004、AC-029→TEST-BILL-005、AC-034→TEST-BILL-006、AC-028→TEST-SEC-009）、§21（TEST 编号）。
- 编码与视觉：`docs/coding-conventions.md`（分层、命名、审计结构化日志、跨模块经 Application Service）、`docs/design-system.md`（token 取值）；金额展示惯例 `BigDecimal.stripTrailingZeros().toPlainString()`（P004-M3-4 已建立）。
- 交付：Delivery Plan M6 节（范围、交付物、自动检查、人工验收、回归范围、完成定义）、§6.2 并行安排（M6 与 M3—M5 并行被完全吸收）、§10.2 假设 4（M6 取消的催缴联动延后到 M7）。
- 分支：本计划建议在 `feat/m6-billing-payments` 执行（与 `feat/m4-agent-runtime`/`feat/m5-repair-and-dispatch` 并行），按 `CONTRIBUTING.md` 通过 PR 合入 main。

## 5. 目标目录或受影响文件

- 新增/实现：`apps/server/src/main/java/com/propertyagent/server/billing/**`（domain/ChargeStandard.java、Payment.java、PaymentAllocation.java、PaymentAdjustment.java、Bill.java 扩展；repository/ChargeStandardMapper、PaymentMapper、PaymentAllocationMapper、PaymentAdjustmentMapper；application/ChargeStandardApplicationService、BillGenerationApplicationService、PaymentApplicationService、PaymentAdjustmentApplicationService、BillCancellationApplicationService（或 workflow）、ArrearsQueryService、CollectionRateStatsService、OwnerBillQueryService；controller/ChargeStandardController、BillGenerationController、BillQueryController、PaymentController、ArrearsStatsController、OwnerBillController）、`workflow`（BillCancellationWorkflowService、审批失效接线）、`apps/server/src/main/resources/db/migration/V16~V17`、`apps/server/src/test/**`（ChargeStandardIntegrationTest、BillGenerationIntegrationTest、PaymentIntegrationTest、PaymentAdjustmentIntegrationTest、BillCancellationIntegrationTest、ArrearsStatsIntegrationTest、OwnerBillIntegrationTest）。
- 前端：`apps/web/src/admin/billing/ChargeStandardPage.vue`（PAGE-BILL-001）、`apps/web/src/admin/billing/BillGenerationPage.vue`（PAGE-BILL-002）、`apps/web/src/admin/billing/BillsPage.vue`（PAGE-BILL-003，含详情与缴费登记/更正/取消）、`apps/web/src/owner/bills/OwnerBillsPage.vue`（PAGE-OWN-002）；路由与菜单接线 `apps/web/src/router/index.ts`、`apps/web/src/layouts/AdminLayout.vue`（收费菜单：收费标准/账单生成/账单与缴费）、`apps/web/src/layouts/OwnerLayout.vue` 与 `OwnerHome.vue`（账单卡片接线）；`apps/web/src/shared/api/errors.ts`（billing 错误码映射扩展）。
- 依赖：**无新增生产依赖**；前端实现遵循现有 `docs/design-system.md`（token 取值），**不新增设计 token——账单状态标签色（DRAFT_PREVIEW info/CONFIRMED_UNPAID warning/PARTIALLY_PAID primary/PAID success/CANCELLED info）复用现有 Element Plus 主题映射**。
- 文档：`docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`、`docs/09-delivery-plan.md`（M6 完成标记与 `BLK-DEL-003` 状态随 M6-8 执行）、本文件；`docs/traceability-matrix.md` 仅当矩阵行状态需要更新时同步（预期保持 Ready）。
- 不修改：`docs/06-api-contract.yaml`（除非按 §8 触发变更传播）、`infra/**`、任何其他 Active 文档的业务事实。

## 6. 里程碑与实施顺序

每步必须满足 §7 门禁；涉及 Migration 的步骤通过 `TEST-MIG-001`（空库）与 `TEST-MIG-004`（RLS）；涉及 API 的步骤通过 `TEST-CON-001/002`；每步完成执行 `npm run verify` 并保持全绿。

api-client 已按契约 v1.0.3 生成且含 M6 全部 16 个操作类型（M2-5 重新生成过，遗漏修复 S1 升级 v1.0.3），**本计划无需重新生成**；若实现触发契约变更，按 §8 先改 `docs/06-api-contract.yaml`、重新生成 Client 并提交产物，再经 `TEST-CON-002` 回归。

**Migration 编号**：本计划占 V16~V17（P007 决策 3 全局分配纪律：P006→V12~13、P007→V14~15、P005→V16~17）；并行分支合入顺序不影响 Flyway 单调性。

**与 M4/M5 的并行关系**：M6 与 M4（P006）/M5（P007）为并行窗口（Delivery Plan §6.2），模块路径不重叠（billing/workflow 取消服务 vs agentbridge/operations vs workorder/approval）；唯一交叉点：`cancelBill` 的审批失效接线依赖 M5 approval 模块（§7 门禁 2 顺延机制）。

所有步骤的代码与样式实现遵循 `docs/coding-conventions.md` 与 `docs/design-system.md`（均 Active）；金额一律 `BigDecimal`（numeric(12,2)），展示 `stripTrailingZeros().toPlainString()`。

### P005-M6-1 收费标准（Migration V16 + charge_standard CRUD + PAGE-BILL-001）

1. Migration `V16__billing_charge_standard_and_bill_extensions.sql`：
   - `charge_standard`（id、tenant_id、community_id、name varchar(64)、fee_type PROPERTY_FEE/PARKING_FEE、unit_price numeric(12,2)（PROPERTY_FEE 为月单价元/㎡·月、PARKING_FEE 为周期固定金额）、billing_period MONTH/QUARTER/YEAR、effective_from date、effective_to date 可空、status ACTIVE/DISABLED、version 乐观锁、created_at、updated_at）；索引（tenant_id+fee_type+status）；FORCE RLS Policy；
   - `bill_preview`（id、tenant_id、community_id、fee_type、period_start date、period_end date、unit_ids jsonb 可空（请求房屋范围快照）、items jsonb（预览结果快照，BillPreviewItem[]）、error_count int、summary jsonb 可空、expires_at timestamptz（created_at + 30 分钟，API-ASM-002）、status ACTIVE/CONSUMED/EXPIRED、created_by uuid、created_at）；FORCE RLS Policy；
   - `bill` 表扩展（M3 V11 扩展点，P004 决策 1 声明）：`no` varchar(32)（账单号，**数据库唯一约束 UNIQUE (tenant_id, no) 兜底，应用层序列生成器保证唯一（假设 2）**）、`basis` varchar(500) 可空（计算依据）、`confirmed_at` timestamptz 可空、`cancelled_at` timestamptz 可空、`preview_id` uuid 可空（关联 bill_preview）；**部分唯一索引 `(tenant_id, unit_id, fee_type, period_start, period_end) WHERE status IN ('CONFIRMED_UNPAID','PARTIALLY_PAID','PAID')`（INV-008 兜底；DRAFT_PREVIEW 与 CANCELLED 不占唯一键，允许重复预览与取消后重建；**索引省略 community_id 说明：V1 单 Community 规则下 tenant_id 已足够唯一性约束，与 System Design §7.3 一致**）**；**查询支撑索引（性能，System Design §15.1）：`(tenant_id, status, period_start)`（收缴率统计与账单列表账期筛选）、`(tenant_id, status, due_date)`（欠费清单查询）；V1 500 户数据量不需要物化视图，M9 性能压测验证（TEST-PERF-001）**；FORCE RLS 已有，补索引；
   - `TEST-MIG-001/003/004`。
2. 实现契约操作（tag `billing`）：`createChargeStandard`（ROLE-003；effectiveFrom 必填、effectiveTo 可空）、`updateChargeStandard`（ROLE-003；`If-Match` 必填，修改不追溯已确认账单——生成时按快照 basis，标准修改只影响未来生成）、`disableChargeStandard`（ROLE-001；`If-Match` 必填，停用代替删除，不影响已确认账单）、`listChargeStandards`（ROLE-001/003，feeType/status 筛选、分页）。**生效期间重叠校验口径（假设 3）：允许同 feeType 多条 ACTIVE 标准（生成时取生效期间覆盖目标账期的标准）；后端不阻断不返回 warning（契约 ChargeStandardResponse 无 warning 字段，不加契约字段）；重叠提示由前端基于 listChargeStandards 数据自查实现（创建表单提示"与现有标准生效期间重叠"）**。
3. 前端 `PAGE-BILL-001`（收费标准，路由 ROLE-001/003，管理端）：列表（feeType/status 筛选、状态标签、生效期间展示）、创建/编辑对话框（名称/费用类型/单价/周期/生效期间）、停用操作（confirm；ROLE-001）；AdminLayout 收费菜单接线（收费 → 收费标准）。
4. 验证：`TEST-BILL-001` 前半（收费标准 CRUD：创建/更新/停用/列表筛选；ROLE-003 写、ROLE-001 停用、ROLE-002/004/005 403；生效期间必填校验；停用幂等；**重叠期间标准可创建（200，后端不阻断，假设 3）且生成时按生效期间取用正确标准**）；MigrationTest 补 V16 断言（charge_standard/bill_preview 表、bill 新列、部分唯一索引与 UNIQUE (tenant_id, no) 存在）；手工冒烟：创建物业费标准 → 列表可见 → 停用。

### P005-M6-2 批量预览与确认生成（STATE-BILL-001 DRAFT_PREVIEW→CONFIRMED_UNPAID + PAGE-BILL-002）

1. 实现 `previewBills`（ROLE-003，BillPreviewRequest：feeType/periodStart/periodEnd/unitIds 缺省=全部房屋）：对每间房屋计算——物业费 = area × 月单价 × 计费月数（假设 4：计费月数 = periodStart 所在月到 periodEnd 所在月的自然月数）、停车费 = 周期固定金额（假设 5：V1 无停车位实体，收费标准按房屋应用）；生成 BillPreviewItem（basis/amount/ok/errorCode/errorMessage）；**basis 格式（假设 8）：人类可读计算式字符串——物业费 `"120.0㎡ × 1.50元/㎡·月 × 3月"`、停车费 `"周期固定金额 300.00元/季"`，契约字段为展示型 string，前端直接展示不解析**；异常识别（FR-BILL-005）：`DUPLICATE_BILL`（同房屋同 feeType 同账期已有有效正式账单，INV-008）、`MISSING_AREA`（property_unit.area 为空）、`MISSING_STANDARD`（无生效期间覆盖该账期的标准）、`NO_PAYER`（无有效主要缴费责任人，经 property.api 只读能力查询）；创建 bill_preview（items 快照、errorCount、expiresAt=+30 分钟）+ **DRAFT_PREVIEW 状态 bill 行落库（带 preview_id；异常项 ok=false 不落库）**；返回 BillPreviewResponse。
2. 实现 `generateBills`（ROLE-003，BillGenerateRequest.previewId，Idempotency-Key）：校验 preview 存在/未过期（过期 409 PREVIEW_EXPIRED，API-ASM-002）、errorCount=0、全部 item ok；**批量将 DRAFT_PREVIEW → CONFIRMED_UNPAID（confirmed_at=now()、no 生成（假设 2：PostgreSQL 序列 `bill_no_seq` + 应用层拼接 `BILL-yyyyMMdd-{6位序列}`，全局序列不按 tenant 隔离——唯一约束为 (tenant_id, no)，全局递增序列在并发下天然唯一）、basis 快照），同事务校验 INV-008 部分唯一索引（冲突 409 code=BILL_GENERATION_CONFLICT 并返回冲突明细）**；preview 标记 CONSUMED；幂等键重放返回首次结果（TEST-REL-001）；生成结果 201 BillResponse[]。
3. 前端 `PAGE-BILL-002`（账单生成向导，路由 ROLE-003）：选费用类型/账期/房屋范围 → 调用预览（展示汇总：房屋数/总金额/错误数 + 异常项分类表格与错误信息）→ 存在异常时确认按钮禁用并展示原因 → 确认生成（409 冲突提示与刷新）；AdminLayout 收费菜单接线（收费 → 账单生成）。
4. 验证：`TEST-BILL-001` 后半（预览计算依据 AC-013：面积×单价×月数、周期固定金额、basis 展示；预览不形成正式账单）、`TEST-BILL-002`（AC-014：同房屋同 feeType 同账期已有有效账单 → DUPLICATE_BILL 且确认被拒 409；MISSING_AREA/MISSING_STANDARD/NO_PAYER 各异常分类；**预览过期后确认生成 → 409 PREVIEW_EXPIRED；并发确认同一预览 → 第二个请求 409 BILL_GENERATION_CONFLICT（部分唯一索引兜底）**）、`TEST-SM-005` 前半（DRAFT_PREVIEW→CONFIRMED_UNPAID 转换、预览不参与应缴统计、非法前置负向：非 ROLE-003 确认 403、预览过期确认 409、重复确认幂等）、`TEST-REL-001`（生成幂等）；手工冒烟：预览（含 1 个异常房屋）→ 修正 → 确认 → 落库 CONFIRMED_UNPAID。

### P005-M6-3 缴费登记与账单查询（Migration V17 + Payment 原子写入 + PAGE-BILL-003）

1. Migration `V17__billing_payments.sql`：
   - `payment`（id、tenant_id、community_id、amount numeric(12,2)、paid_at timestamptz、method CASH/BANK_TRANSFER/WECHAT/ALIPAY/OTHER、reference varchar(128) 可空（凭据标识）、note varchar(500) 可空、operator_id uuid、created_at、version）；FORCE RLS Policy + 索引（tenant_id+paid_at——现金收款口径查询）；
   - `payment_allocation`（id、tenant_id、community_id、payment_id FK、bill_id FK（tenant 维度）、amount numeric(12,2)、created_at）；索引（tenant_id+bill_id）；FORCE RLS Policy；
   - `payment_adjustment`（id、tenant_id、community_id、payment_id FK、bill_id uuid（更正目标账单）、type REVERSAL/CORRECTION、amount numeric(12,2)、reason varchar(500)、operator_id、created_at、version）；FORCE RLS Policy；
   - `TEST-MIG-001/003/004`；金额精度约束（numeric(12,2) CHECK amount >= 0）。
2. 实现 `registerPayment`（ROLE-003，PaymentCreateRequest，Idempotency-Key）：
   - 校验：allocations 非空；**Σ allocations.amount == payment.amount（否则 400 code=ALLOCATION_MISMATCH，AC-029）**；每张账单存在且归属本 Tenant（404 不泄露）、状态为 CONFIRMED_UNPAID/PARTIALLY_PAID、**分配金额 ≤ 账单未缴余额（否则 400 code=ALLOCATION_MISMATCH，BR-024）**；
   - **单事务原子写入 Payment + 全部 PaymentAllocation（System Design §8.2）**，对目标账单行锁（SELECT FOR UPDATE）防并发超缴（INV-013 边界、BR-024），更新 bill.paid_amount/unpaid_amount 与状态（unpaid=0 → PAID，否则 PARTIALLY_PAID）；任一失败整笔回滚；
   - 幂等键重放返回首次结果（TEST-REL-001）；**Agent 无本工具端点（FR-BILL-009，TEST-CON-005 负向断言）**；**操作审计（结构化日志，M8 审计表前口径）：tenant_id、payment_id、amount、method、operator_id、paid_at、allocations（bill_id + amount 数组）**。
3. 实现 `getBill`（ROLE-001/003，含 payments（PaymentSummary[]：method/reference/allocations）、adjustments（AdjustmentSummary[]：REVERSAL/CORRECTION/amount/reason/operatorName）、collectionTaskId/disputeId 恒 null（M7 接线））与 `listBills`（ROLE-001/003，feeType/status/unitId/periodStart/periodEnd 筛选、分页）。
4. 前端 `PAGE-BILL-003`（账单与缴费，路由 ROLE-001/003，管理端）：账单列表（筛选、分页、状态标签）；账单详情（基础信息 + basis + 缴费记录与分配 + 更正轨迹 + 取消入口（ROLE-003 且 CONFIRMED_UNPAID 无缴费记录时可用））；登记缴费对话框（金额/收款日期/方式/凭据/备注 + **多账单分配表格（每行选择账单与金额；前端实时校验：总额≠收款金额时禁用提交按钮并提示差额、单行>未缴余额时该行标红并提示最大可分配金额；后端仍以 400 code=ALLOCATION_MISMATCH 兜底，前端校验不替代服务端校验）**）；AdminLayout 收费菜单接线（收费 → 账单与缴费）。
5. 验证：`TEST-BILL-003`（AC-015：缴费登记 201 + 账单余额更新与状态转换（部分缴 PARTIALLY_PAID/缴清 PAID）+ 凭据与操作者保留；Agent 无写工具端点断言）、`TEST-BILL-005`（AC-029：分配总额≠收款金额 400、超余额 400、整笔拒绝无部分核销、并发双请求不超缴）、`TEST-SM-005` 中部（PARTIALLY_PAID/PAID 原子转换、负向：非 ROLE-003 登记 403、CANCELLED 账单登记 400）、`TEST-REL-001`（登记幂等重放不重复扣减）、MigrationTest 补 V17；手工冒烟：登记一笔缴费分配到 2 张账单 → 详情可见分配与余额变化。

### P005-M6-4 更正冲销与账单取消（TEST-BILL-004 + TEST-SM-005 + workflow 接线）

1. 实现 `createPaymentAdjustment`（ROLE-003，PaymentAdjustmentCreateRequest type/amount/reason，Idempotency-Key）：REVERSAL（冲销：关联原 Payment 部分或全部，重算其分配账单余额）与 CORRECTION（更正：调整金额，重算目标账单余额）；**原 Payment 与 Allocation 记录不删除、不覆盖（INV-009），调整轨迹关联原记录（AC-016）**；单事务写入 payment_adjustment + 重算 bill.paid_amount/unpaid_amount/status（unpaid=0 → PAID 等）；**金额校验精确化：冲销/更正后目标账单 paid_amount 不得为负（否则 400 code=ADJUSTMENT_EXCEEDS_PAID），校验与重算在同一事务内完成（System Design §8.2 单命令单事务）**；幂等键；**操作审计（结构化日志）：tenant_id、adjustment_id、payment_id、bill_id、type（REVERSAL/CORRECTION）、amount、reason、operator_id**。
2. 实现 `getPayment`（ROLE-003/001，含分配明细）。
3. 实现 `cancelBill`（ROLE-003，BillCancelRequest.reason，Idempotency-Key + If-Match）：
   - 前置校验：状态 CONFIRMED_UNPAID（INV-013）、**无任何 payment/payment_allocation/payment_adjustment 记录（存在任何缴费相关记录禁止取消，仅能更正轨迹修正）**、reason 必填；
   - 同事务：bill → CANCELLED + cancelled_at + version 校验（If-Match）；
   - **workflow 跨聚合（BillCancellationWorkflowService）**：失效目标为该账单的 PENDING ApprovalRequest（approval.api，**M5 approval 模块合入后接线；未合入时本子项顺延，TODO 标记方式：代码注释 `// TODO: M5 approval 合入后接线审批失效（P005 决策 1）` + GitHub Issue 追踪**）；催缴终止框架（M7 collection 表建立后接线，M6 无表无动作，Delivery Plan 假设 4）；
   - 幂等键重放；ROLE-001 无 ROLE-003 时 403（INV-004）。
4. 验证：`TEST-BILL-004`（AC-016：冲销/更正后原 Payment 保留、调整轨迹可见、账单余额重算正确、重算不覆盖原记录；**冲销金额超过已缴金额 → 400 code=ADJUSTMENT_EXCEEDS_PAID 且余额不变**）、`TEST-SM-005` 后半（**INV-013：有缴费记录取消 409；无记录 CONFIRMED_UNPAID 取消 → CANCELLED；CANCELLED 不进入收缴率分母；取消后同账期可重建（部分唯一索引 WHERE 排除 CANCELLED）**；非 ROLE-003 取消 403）、`TEST-REL-001`（取消幂等）；M5 合入后补审批失效用例（PENDING ApprovalRequest 在取消后 INVALIDATED）；手工冒烟：取消无缴费账单 → 状态 CANCELLED；有缴费账单取消被拒。

### P005-M6-5 欠费清单与收缴率统计（TEST-BILL-006 + AC-034）

1. 实现 `listArrears`（ROLE-001/003）：status IN（CONFIRMED_UNPAID/PARTIALLY_PAID）且 unpaid_amount > 0 且 due_date < 当前日期；筛选 feeType/unitId/ownerAccountId（当前主要缴费责任人）/periodStart/periodEnd/minArrearsDays；arrearsDays = 当前日期 - due_date（>=0）；collectionStatus/disputeStatus 恒 null（M7）；分页。
2. 实现 `getCollectionRateStats`（ROLE-001/003，periodStart/periodEnd 必填）：
   - **账期收缴率口径（FR-BILL-014、BR-026）**：confirmedAmount = period 区间内（账单 period_start/period_end 与查询区间相交）的 CONFIRMED_UNPAID/PARTIALLY_PAID/PAID 账单 amount 总和（**CANCELLED 不进分母、DRAFT_PREVIEW 不参与**）；collectedAmount = 上述账单 paidAmount 总和（**部分缴费进分子**）；rate = collectedAmount / confirmedAmount × 100（百分数）；notDueAmount = 上述账单中 due_date > 当前日期者金额（未到期不参与计算）；cancelledAmount 单独展示；
   - **现金收款口径（独立展示，BR-026）**：cashReceivedAmount = payment.paid_at 落在 [periodStart, periodEnd] 的 Payment amount 总和（按实际收款日期统计，与账期口径不混称）。
3. 验证：`TEST-BILL-006`（AC-034：构造含已缴/部分缴/取消/未到期账单的样本 → rate 与两个口径分别正确；取消不进分母、部分缴进分子、未到期不参与；现金口径按 paid_at 统计）、`TEST-SM-005` 回归（CANCELLED 不进分母）；手工冒烟：构造样本 → 统计接口输出核对。

### P005-M6-6 业主端账单（PAGE-OWN-002 + 责任人字段裁剪 + TEST-SEC-009）

1. 实现 `listOwnerBills`（ROLE-005）：仅本人绑定房屋账单（BR-002、AC-005），返回 OwnerBillResponse（金额与状态，**不含付款方式/凭据/更正备注**）。
2. 实现 `getOwnerBill`（ROLE-005）：仅本人绑定房屋（非本人 403 code=FORBIDDEN）；**非主要缴费责任人访问时响应不包含 paymentMethod/voucherReference/adjustmentNotes 字段（BR-023、AC-028、System Design §6.3 不返回 null 占位）**；主要缴费责任人判断经 property.api 只读能力（M2 绑定服务：有效主要缴费责任人 = 当前账号）。
3. 前端 `PAGE-OWN-002`（业主账单，路由 ROLE-005，owner 分区）：我的账单列表（状态筛选、状态标签、分页）、账单详情（basis、金额/已缴/未缴/到期日；**付款方式/凭据/更正备注仅主要缴费责任人可见，非责任人不展示该区域**）；OwnerLayout 与 OwnerHome 账单卡片接线。
4. 验证：`TEST-SEC-009`（AC-028：非主要缴费责任人 getOwnerBill 响应键集合 == OwnerBillDetailResponse 公共字段（白名单断言，无敏感字段）；主要缴费责任人响应含敏感字段；切换责任人后可见性变化；**业主访问非本人绑定房屋账单 → 403 code=FORBIDDEN 不泄露存在性**；跨 Tenant 同样 403）、`TEST-CON-001/002` 回归；手工冒烟：绑定双业主 → 非责任人登录看不到凭据 → 切换责任人后可见。

### P005-M6-7 安全隔离与回归收口

1. `SecurityIsolationIntegrationTest` 扩展：billing 新端点跨 Tenant 越权负向（收费标准 4、预览/生成 2、账单查询 2、缴费 2、调整 1、取消 1、欠费/统计 2、业主账单 2 随机 UUID 全部 404/403 逐字段一致，写 `security_event` 结构化安全日志断言；Tenant A/B 账单与缴费夹具）。
2. `TEST-MIG-002/005` 增量升级与回滚演练：V11 → V17 增量升级成功（种子保留）；V16/V17 expand/contract 回滚验证（drop 新表/回滚新列不伤数据、脚本可完整重放、Flyway 重复执行保护）。
3. 前端通用状态抽查：PAGE-BILL-001/002/003/PAGE-OWN-002 四页加载/空/成功/校验失败/系统失败/无权限/状态冲突七类状态抽查；Nginx 同源代理下全链路 200（沿用 M2-5/P004-M3-5 冒烟模式）。
4. 全量回归：`npm run verify`（含 CI 触发）全绿；`TEST-CON-001/002/003/005`、`TEST-MIG-001~005`、Java 全量（含 M1~M3 回归）、前端 4 项、Python 全量全绿；selectOne 清零校验通过。**`getCustomerServiceBillSummary` 回归断言（bill 扩展后）：响应字段白名单保持 M3 交付的 13 字段精确相等（不含 no/basis/confirmed_at/cancelled_at 等新增列）、金额 stripTrailingZeros 格式不变（128.50→"128.5"）、paymentPromise/disputeStatus 仍恒 null（M7 接线）**。

### P005-M6-8 M6 人工验收与文档传播

1. 按 Delivery Plan M6 人工验收执行并记录证据（`evidence/P005-M6-8-evidence.md`）：
   - US-005 完整链路（HTTP 层真实执行）：维护收费标准（物业费 + 停车费）→ 选账期/房屋范围预览（含异常房屋展示）→ 修正后确认生成 → 账单列表/详情核对；
   - US-006 完整链路：登记线下缴费（一笔分配到 2 张账单）→ 部分缴费状态变化 → 错误缴费冲销/更正轨迹 → 原记录保留 → 收缴率统计核对；
   - AC-013/014/015/016/029/034 验收记录；AC-028（业主端责任人可见性切换演示）；
   - 业主端手机浏览器查看账单（NFR-UX-002 抽查）。
2. 验收记录：`AC-013/014/015/016/028/029/034`；`FR-BILL-001~014` 矩阵行状态核对。
3. 文档传播：`docs/CURRENT.md`（M6 完成、下一步 M7）、`docs/00-index.md`（活跃计划 P005 状态）、`CHANGELOG.md`（M6 用户可见变化）；Delivery Plan M6 节标记完成、`BLK-DEL-003` 记录 M6 部分关闭（实现门禁随对应 ExecPlan 细化）；**追踪矩阵核对：FR-BILL-001~014 行状态保持 Ready、TEST 映射（TEST-BILL-001~006/TEST-SM-005/TEST-SEC-009/TEST-CON-005）与 Quality Spec §19/§21 双向一致（预期无需修改，仅当实现发现映射缺口时更新）**；本文件归档 `docs/plans/completed/`。
4. 独立复核（按 CONTRIBUTING 规则执行；无其他协作者时由项目负责人安排替代复核人）。

## 7. 编码或实施就绪门禁

1. 关联 Active 文档全部就绪：PRD（US-005/006、FR-BILL-001~014、AC-013/014/015/016/028/029/034、BR-004/014/022/023/024/026）、Product Design（FLOW-005、PAGE-BILL-001/002/003、PAGE-OWN-002）、Domain Model（ENTITY-BILL-001~005、STATE-BILL-001、INV-003/004/008/009/013）、System Design（§8.1/§8.2/§9.1/§9.3/§6.3）、API Contract v1.0.3（16 个操作）、Quality Spec（TEST-BILL-001~006/TEST-SM-005/TEST-SEC-009/TEST-CON-005 映射），追踪矩阵相关行 Ready。
2. 前置依赖：M2（已完成：房屋面积、绑定与主要缴费责任人）；并行窗口：M6 与 M4/M5 无模块冲突；`cancelBill` 审批失效接线依赖 M5（P007）approval 模块合入 main（未合入时该子项顺延，M6 其余交付不受阻）；催缴终止框架接线依赖 M7（Delivery Plan 假设 4，M6 完成定义不要求）。
3. 本 ExecPlan 经项目负责人确认（2026-08-21 批准）；§13 决策 1/2 与假设 1~8 经项目负责人确认。
4. 每步完成满足 Quality Spec §5 门禁与 `npm run verify` 全绿；Migration 步骤通过空库/增量/RLS 测试；契约步骤通过 `TEST-CON-001/002`。

## 8. 变更传播规则

- 实现中发现契约与 Active 文档冲突：停止扩大修改，按 document-map 先更新权威文档（API 先改 `docs/06-api-contract.yaml` 再重新生成 Client），经项目负责人确认后继续。
- 状态机/权限/数据范围与 Domain Model 冲突：改 Domain Model → Product Design → API → 测试，顺序传播。
- 本计划范围调整：经项目负责人确认后修订本文件并更新 `docs/CURRENT.md`。
- 新依赖：本计划无新增生产依赖；任何追加依赖必须先记录决策并经项目负责人批准。

## 9. 验证和人工验收方案

- 自动：`TEST-BILL-001~006`、`TEST-SM-005`、`TEST-SEC-009`、`TEST-CON-001/002/005`、`TEST-REL-001`、`TEST-MIG-001~005`、SecurityIsolationIntegrationTest 扩展；`npm run verify` 全绿；CI 绿色。
- 人工（Delivery Plan M6 人工验收 + Quality Spec §16）：
  1. 按 PRD `US-005/006` 走查：生成预览 → 确认 → 登记缴费 → 部分缴费 → 更正轨迹 → 收缴率统计；
  2. 业主端账单金额/状态可见，敏感信息按主要缴费责任人规则展示（AC-028）；
  3. 手机浏览器业主端账单页抽查（NFR-UX-002）。
- 回归范围：M1 全部（登录会话/RLS/验证命令/CI）；M2 登录与台账基础查询、房屋面积/绑定/责任人；M3 客服账单摘要字段（getCustomerServiceBillSummary 在 bill 扩展后回归：字段白名单与金额格式不变）。

## 10. 风险与恢复方式

| 风险 | 影响 | 应对 |
|---|---|---|
| V11 最小 bill 表与 M6 扩展冲突 | 迁移复杂化 | V16 按 expand 演进（ALTER 加列 + 部分唯一索引），不加历史脚本改动（P004 决策 1 声明）；TEST-MIG-002 增量升级覆盖 V11 → V17 |
| Payment 并发超缴（两笔并发登记同一账单） | 余额为负/超缴 | 目标账单行锁（SELECT FOR UPDATE）+ 分配金额 ≤ 未缴余额校验 + 单事务原子；TEST-BILL-005 并发双请求用例 |
| 预览确认与重复生成竞态（INV-008） | 重复有效账单 | 部分唯一索引兜底 + generate 前校验 + 409 BILL_GENERATION_CONFLICT；TEST-BILL-002 覆盖 |
| 冲销/更正重算余额错误 | 账单状态错乱 | 单事务重算 + 金额非负校验（不得使已缴为负）+ TEST-BILL-004 轨迹断言 |
| cancelBill 与审批/催缴联动缺失 | 已取消账单仍被审批执行 | workflow 同事务失效 PENDING 审批（M5 合入后接线）；催缴终止框架 M7 接线；M6 完成定义不要求（Delivery Plan 假设 4） |
| 收缴率口径混淆（账期 vs 现金） | BR-026 违规 | 两个口径独立计算独立展示；TEST-BILL-006 断言（取消不进分母、部分缴进分子、未到期不参与、现金按 paid_at） |
| 责任人可见性漏裁（AC-028） | 敏感信息泄露 | getOwnerBill 按主要缴费责任人白名单裁剪（不返回 null 占位）；TEST-SEC-009 响应键集合断言 |
| 金额精度（float 隐患） | 余额误差 | 全程 BigDecimal + numeric(12,2)；展示 stripTrailingZeros（P004 惯例）；TEST-BILL-003/005 金额断言 |
| selectOne RLS 陷阱（P003 发现 1/10、P004 §10 纪律） | 新端点查询 0 行/崩溃 | 仓库查询禁用 selectOne 一律 selectList 覆盖；本计划完成后 grep 校验清零 |

## 11. 进度

（执行过程中使用带日期的复选框，任务部分完成时拆成"已完成"和"剩余"。）

- [x] 2026-08-22：项目负责人确认 P005 全部待确认决策与假设；编码就绪复核结论 Ready，计划转为 Active v1.0.0；在既有分支 `feature/m6-billing-and-payments` 执行。
- [x] 2026-08-22 P005-M6-1：收费标准（Migration V16 + CRUD + PAGE-BILL-001）完成。
- [x] 2026-08-22 P005-M6-2：批量预览与确认生成（异常识别 + PAGE-BILL-002 + 幂等）完成。
- [x] 2026-08-22 P005-M6-3：缴费登记与账单查询（Migration V17 + 原子分配 + PAGE-BILL-003）完成。
- [x] 2026-08-22 P005-M6-4：更正冲销与账单取消完成；M5 approval/M7 collection 接线按计划顺延。
- [x] 2026-08-22 P005-M6-5：欠费清单与收缴率/现金收款统计完成。
- [x] 2026-08-22 P005-M6-6：业主端账单与责任人字段裁剪完成。
- [x] 2026-08-22 P005-M6-7：Migration、Modulith、契约、前后端与全量回归收口完成。
- [x] 2026-08-22 P005-M6-8：本地真实 HTTP 验收、证据与文档传播完成。
- [ ] P005-M6-8 剩余：项目负责人 Review；通过后转 Archived 并移动到 `docs/plans/completed/`。
- [x] 2026-08-22 PR #30 Review 修复：完成幂等过期接管、adjustment 批量有序加锁、批量序列、强类型 DTO、统计日期参数化与前端整数分金额校验；累计冲销与 409 刷新提示补边界测试；`npm run verify` 全绿，待项目负责人复审。
- [x] 2026-08-23 PR #30 遗漏审计修复：
  - [x] S1：OpenAPI v1.0.3（欠费筛选 + 收费标准 If-Match）与生成 Client。
  - [x] S2：幂等作用域、乐观锁、欠费日期/筛选、操作者展示与批量 SQL。
  - [x] S3：房屋范围、账单筛选、逐行金额提示与取消入口前端行为。
  - [x] S4：TEST-BILL/SM/SEC/REL/CON 缺失用例与前端组件测试。
  - [x] S5（已完成部分）：针对性/全量验证通过（Java 166/前端 45/Python 23/Modulith 16 全绿）、证据校准。
  - [ ] S5（待推送）：推送到远端（等待复审后 `git push`）。
- [x] 2026-08-24 PR #30 遗漏修复收口（4 项）：
  - [x] A：BillingSecurityIntegrationTest（17 个跨 Tenant + 业主安全测试，Tenant A/B 全夹具，覆盖收费标准/预览/账单/缴费/调整/取消/欠费/统计/业主账单 9 端点矩阵，Problem Details 逐字段一致性，跨 Tenant 拒绝路径输出 security_event 结构化安全日志）。
  - [x] B：TEST-SEC-009 业主安全（主要缴费责任人敏感字段可见、非责任人字段完全不含、非绑定 403、跨 Tenant 403、切换责任人可见性立即变化、listOwnerBills 仅绑定房屋）。
  - [x] C：前端测试重构（billingLogic.ts 生产模块提取，BillsPage/BillGenerationPage 导入生产函数，billing-logic.spec.ts 从生产模块导入，新增 buildBillListQuery/buildPreviewBody 测试，45/45 通过）。
  - [x] D：文档与证据收口（本次提交）。

## 12. 发现与意外

1. Spring JDBC 不能直接推断 `Instant` 的 PostgreSQL 参数类型；Repository 统一转换为 `Timestamp` 后真实写入与测试通过。
2. bill.preview_id 外键要求先插入 bill_preview 再插入 DRAFT_PREVIEW bill；调整同事务写入顺序后通过。
3. 既有 MigrationTest 固定断言 13 个迁移且回滚 V11 时直接 DROP bill；升级为 15 个迁移，并在回滚演练前按依赖顺序移除 V17 表。
4. Windows 系统代理会把 Python 回环 mock HTTP 请求转为 502；验证环境设置 `NO_PROXY=127.0.0.1,localhost` 后 23/23 通过，未修改运行时代码。
5. Redocly 在一次验证退出阶段触发 libuv `UV_HANDLE_CLOSING`，单独重试契约仍有效且 exit 0，属于工具偶发退出问题。
6. 两份 Review 中“多次冲销会因未减历史 adjustment 使 paid_amount 为负”和“未限制累计冲销超过原 Payment”不成立：`bill.paid_amount` 每次调整后已持久化为净额，且 available 按 allocation 减历史 adjustment 计算；新增“先冲销 80、再冲销 30”集成测试证明第二次返回 400、余额保持 20。
7. 幂等记录已有 `expires_at`，但冲突分支原先不会接管过期 RUNNING；改为单条 `INSERT ... ON CONFLICT ... DO UPDATE ... WHERE expires_at <= now` 原子接管并补恢复测试。
8. adjustment 原先循环内逐账单加锁，已改为循环外提取去重 billId 后按 Repository 的 `ORDER BY id FOR UPDATE` 一次性加锁；预览确认路径也统一按 id 排序。
9. 前端金额风险不需要新增 decimal.js/big.js：在 `numeric(12,2)` 范围内转为安全整数分即可精确求和、比较并规范化 API 提交字符串。
10. billing 跨 Tenant 拒绝路径（收费标准/账单/缴费/调整/取消/欠费/统计/业主账单）通过 `notFound()`/`forbidden()` 输出 `security_event` 结构化安全日志（`log.warn("security_event operatorId={} targetType=billing ... result=DENIED")`），与 identity 模块 `denied()` 模式一致；跨 Tenant 安全测试同时断言 Problem Details 逐字段一致与 `security_event` 日志输出。
11. 停车费跨多个 billingPeriod 的倍增语义仍不够明确（V1 按周期固定金额，每房屋同一标准），需项目负责人确认具体规则；不阻塞本次安全和测试收口。
12. `charge_standard` 无单条 GET 端点（仅有 list/create/update/disable），跨 Tenant 安全矩阵用 PUT 端点做 Problem Details 逐字段一致性对比。
13. Testcontainers PostgreSQL 18.4 中 `bill_preview.items` 为 JSONB NOT NULL 列，Spring JdbcTemplate `?::jsonb` 语法会被 JDBC driver 解析为额外参数，需使用 `PGobject` 显式设置类型绕过。

## 13. 决策日志

（决策需项目负责人确认后生效；假设不改变业务含义，记录并等待确认。）

- **决策 1（项目负责人已确认，2026-08-21）**：**M6 由纵向业务负责人独立执行**（原 Delivery Plan §2.5/§6.2 记载项目负责人负责 M6 账单与缴费；团队调整后由纵向业务负责人执行，与 P004 决策 3 同模式）；**同步动作在 ExecPlan 批准时立即执行（更新 `docs/09-delivery-plan.md` §2.5 分工、§6.2 并行表与 M6 节负责人），不等 M6-8**。执行窗口与依赖：M6 与 M4（P006，项目负责人）/M5（P007，项目负责人）并行推进（Delivery Plan §6.2：M6 与 M3—M5 并行被完全吸收）；`cancelBill` 的审批失效接线依赖 M5 approval 模块合入 main（未合入前该子项顺延并登记 TODO，M6 其余交付不受阻）；催缴终止接线依赖 M7（Delivery Plan 假设 4，M6 完成定义不要求该联动）。理由：M6 前置依赖仅 M2（已完成），与 M4/M5 无模块路径重叠，并行不产生冲突；审批失效属 workflow 跨聚合接线，以 approval 表存在为前提。
- **决策 2（项目负责人已确认，2026-08-22）**：并行计划 Migration 编号全局分配（与 P007 决策 3 同一纪律）——P006（M4）V12~V13、P007（M5）V14~V15、P005（M6）**V16~V17**；各分支编号互不重叠，合入 main 顺序不影响 Flyway 单调性；后续 ExecPlan 创建时先登记编号占用；若未来出现乱序合入，由合入 PR 重命名低版本文件保持单调，不启用 flyway outOfOrder。
- **假设 1（项目负责人已确认，2026-08-22）**：账单到期日（dueDate）生成规则 = periodEnd + 15 天固定宽限期（V1 不提供配置）。
- **假设 2**：账单号（no）格式 `BILL-<yyyymmdd>-<6 位序列>`（tenant 维度唯一）；**唯一性由数据库约束 UNIQUE (tenant_id, no) 兜底（V16 Migration 落地，System Design §7.3），应用层序列生成器（Redis 不存在，用 PostgreSQL 序列或日期+随机/计数）保证生成期唯一，冲突时数据库约束拒绝并重试**。
- **假设 3**：V1 允许同 feeType 多条 ACTIVE 收费标准（按生效期间区分，生成时取生效期间覆盖目标账期的标准）；生效期间重叠仅提示不阻断（展示级）。
- **假设 4**：计费月数 = periodStart 所在月到 periodEnd 所在月的自然月数（含首尾月）；停车费按周期固定金额整周期计费。
- **假设 5（项目负责人已确认，2026-08-22）**：V1 领域无停车位实体（PRD/领域模型无定义），FR-BILL-002"停车费按已绑定停车收费项"简化为收费标准按房屋应用周期固定金额（每房屋同一标准）。
- **假设 6**：`BillDetailResponse.collectionTaskId/disputeId` 与 `ArrearsItemResponse.collectionStatus/disputeStatus` M6 恒 null（M7 接线）；`cashReceivedAmount` 口径 = payment.paid_at 落入查询区间的 Payment amount 总和（与分配无关）。
- **假设 7**：预览确认后的 DRAFT_PREVIEW 行在 generate 失败（409）时保留待重新确认/重建，不自动清理（preview 过期由 30 分钟有效期约束，过期后 generate 拒绝并允许重新预览）；CANCELLED 账单允许同账期重建（部分唯一索引 WHERE 排除）。
- **假设 8**：basis（计算依据）格式 = 人类可读计算式字符串——物业费 `"120.0㎡ × 1.50元/㎡·月 × 3月"`、停车费 `"周期固定金额 300.00元/季"`（契约 basis 为展示型 string，前端直接展示不解析；金额不嵌入 basis 避免冗余）。

## 14. 结果与复盘

M6 实现、自验与 PR #30 Review 修复与遗漏收口已完成：V16/V17、收费标准、预览/确认、缴费分配、冲销/更正、取消、欠费与双口径统计、业主字段裁剪、四个页面和导航全部交付；Review 与遗漏审计成立项均已修复。自动验证为前端 45 测试、Java 166 测试（含 BillingSecurityIntegrationTest 17 个跨 Tenant + 业主安全 + 审计隔离测试）、Python 23 测试全绿；Modulith 16 模块结构验证通过；本地库增量迁移到 V17，四个页面和登录后 API 均 200。验收证据见 `evidence/P005-M6-8-evidence.md`，修复结论见本计划 §11/§12/§15。TEST-CON-005（Agent 无缴费工具负向断言）等待 M4-2 Tool API 落地后补跑；M5 approval 与 M7 collection 的跨里程碑接线按既定范围顺延。停车费倍增语义（假设 4/5）待项目负责人确认。当前等待项目负责人复审，未提前归档。

## 15. 修订记录

- 2026-08-21：创建初版计划，作为 Delivery Plan M6 里程碑的实施 ExecPlan（P005）；完成编码就绪检查（无未解决 Blocking）并登记决策 1/2（并行窗口与依赖、Migration 编号纪律）与假设 1~7 待项目负责人确认；与 M4（P006）/M5（P007）的并行关系、Migration 编号全局分配（V16~V17）登记在 §2/§6/§13。
- 2026-08-21：审查修正（4 项建议全部采纳）：假设 2 账单号唯一性明确为数据库约束 UNIQUE (tenant_id, no) 兜底 + 应用层序列生成（V16 落地）；M6-4 冲销/更正金额校验精确化（调整后 paid_amount 不得为负，否则 400 code=ADJUSTMENT_EXCEEDS_PAID，单事务内校验重算）；M6-7 补 getCustomerServiceBillSummary 回归断言（13 字段白名单不变、金额格式不变、新增列不进摘要、承诺/争议恒 null）；V16 部分唯一索引补 community_id 省略说明（V1 单 Community，与 System Design §7.3 一致）。
- 2026-08-21：第三轮深度审查修正（21 项全部采纳）：§2/§3.2 补跨模块交叉点（customerservice 摘要服务回归、agentQueryContext 复用不修改、M7 直接查 bill 表/M8 直接调统计接口不预留专用接口）；生效期间重叠校验口径明确（后端不阻断不加契约字段，前端基于 listChargeStandards 自查提示）；basis 格式明确为可读计算式字符串（假设 8）；分配 UI 交互精确化（前端实时校验禁用/标红 + 后端 400 兜底）；账单号生成器明确（PostgreSQL 序列 bill_no_seq 全局序列 + 应用层拼接，假设 2）；测试补五场景（重叠标准 200 且按生效期间取用、预览过期 409 PREVIEW_EXPIRED、并发确认 409 BILL_GENERATION_CONFLICT、冲销超已缴 400 ADJUSTMENT_EXCEEDS_PAID、非本人房屋 403）；M6-8 补追踪矩阵 TEST 映射核对；Design System 不新增 token（状态标签色复用 EP 映射）；TODO 标记规范（代码注释 + GitHub Issue）；V16 补查询支撑索引（tenant_id+status+period_start、tenant_id+status+due_date，M9 压测验证）；缴费登记与冲销/更正操作审计字段清单明确。
- 2026-08-21：**M6 负责人变更登记（项目负责人确认 2026-08-21）：M6 由纵向业务负责人独立开发（原记载项目负责人）；M4/M5 由项目负责人独立开发（P006 决策 1/P007 决策 1 已确认）**；本文件 owner 同步为纵向业务负责人；Delivery Plan §2.5/§6.2/M6 节负责人同步随 ExecPlan 批准时执行（决策 1）。
- 2026-08-22：项目负责人确认 P005 全部待确认决策与假设；编码就绪复核 Ready，计划转为 Active v1.0.0，并确认在 `feature/m6-billing-and-payments` 分支持续实施至 M6 完成。
- 2026-08-22：M6-1~M6-8 实现与自验完成，计划升级 v1.1.0、状态转 Review；按项目负责人“稍后 Review”要求保留在 active，Review 通过后再归档。
- 2026-08-22：完成 PR #30 两份 Code Review 的逐项裁定与修复：过期幂等接管、批量有序加锁/序列申请、统计日期参数化、场景化强类型 DTO、前端整数分金额校验与 409 提示测试；累计冲销边界用例锁定争议结论；`npm run verify` 全绿（Java 113、前端 20、Python 23），进入复审。
- 2026-08-23：PR #30 遗漏审计修复 S1~S4（commit 7831e47）：幂等作用域按 operator+operation 隔离、收费标准 If-Match 乐观锁、缺少必填请求头 400 VALIDATION_FAILED、EXPIRED 使用 REQUIRES_NEW 独立持久化、generateBills N+1 查询移除、批量 SQL 与 version 条件更新、并发生成/缴费精确验证、收缴率 PARTIALLY_PAID 保留、前端金额/筛选/取消入口修复、Java 23/23 定向测试通过。
- 2026-08-24：PR #30 遗漏修复收口（commit d8c4a2a，4 项）：A BillingSecurityIntegrationTest（15 个跨 Tenant + 业主安全测试，覆盖 9 端点安全矩阵 + 6 TEST-SEC-009 用例）；B 业主安全（主要责任人敏感字段可见/非责任人完全不含/非绑定 403/跨 Tenant 403/切换责任人可见性变化/listOwnerBills 范围）；C 前端测试重构（billingLogic.ts 生产模块，BillsPage + BillGenerationPage 导入，billing-logic.spec.ts 从生产模块导入，45/45 通过）；D 文档与证据收口。`npm run verify` 全绿（Java 164、前端 45、Python 23、Modulith 16 模块）；API Contract v1.0.3。TEST-CON-005 待 M4-2 补跑；M5/M7 顺延；停车费倍增语义假设 4/5 待确认。
- 2026-08-24：PR #30 遗漏修复收口（commit f1ce490，5 项）：A BillingApplicationService `notFound()`/`forbidden()` 输出 `security_event` 结构化安全日志，ThreadLocal AuditContext（后改为显式传递）；B 跨 Tenant 调整测试检查 BILL_B 余额不变；C 取消测试补 BILL_B 状态与版本断言；D listOwnerBills 精确断言 + 终止绑定测试（16/16）；E 文档收口（P005 v1.0.3×6 处、CURRENT.md Java 165、§14 Java 165/Security 16、S5 拆分）。
- 2026-08-24：PR #30 安全日志修复（commit b5c817a）：移除 ThreadLocal，改为显式上下文传递（`notFound(ctx,targetType,targetId,action,message)`），消除跨请求串线风险；新增连续请求审计隔离测试；修正 P005 commit 归属（d8c4a2a=15 测试、f1ce490=16+ThreadLocal）。Java 166/166。
