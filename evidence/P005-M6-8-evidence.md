# P005-M6-8 验收证据

日期：2026-08-22  
分支：`feature/m6-billing-and-payments`

## 1. 交付范围

- V16：收费标准、账单预览、bill 扩展、账单号序列、有效账单部分唯一索引、RLS 与查询索引。
- V17：Payment、PaymentAllocation、PaymentAdjustment、金额约束、RLS 与统计索引。
- API：收费标准 4 个、账单预览/生成/查询/取消、缴费登记/详情/调整、欠费清单、收缴率、业主账单列表/详情。
- 页面：PAGE-BILL-001/002/003、PAGE-OWN-002，管理端与业主端导航接线。
- 权限：财务写操作仅 ROLE-003；经理只读及收费标准停用；业主仅本人绑定房屋；敏感缴费字段仅主要缴费责任人返回。

## 2. 自动验证

| 检查 | 结果 |
|---|---|
| `npm run typecheck:web` | 通过 |
| `npm run lint:web` | 通过 |
| `npm run build:web` | 通过，四个 M6 页面产物生成 |
| `npm run test:web` | 45/45 通过（4 个 spec 文件） |
| `npm run check:openapi` | 通过（契约有效，既有 warning 不阻塞） |
| `npm run check:client` | 通过，生成 Client 无漂移 |
| `mvnw.cmd verify` | 166/166 通过，JAR 打包成功 |
| `BillingIntegrationTest` | 6/6 通过 |
| `BillingSecurityIntegrationTest` | 17/17 通过（跨 Tenant + 业主安全 + 终止绑定 + 审计隔离） |
| `BillingPaymentIntegrationTest` | 8/8 通过 |
| `BillingChargeStandardIntegrationTest` | 9/9 通过 |
| `BillingPreviewGenerateIntegrationTest` | 8/8 通过 |
| `BillingArrearsStatsIntegrationTest` | 6/6 通过 |
| `BillingIdempotencyIntegrationTest` | 5/5 通过 |
| `CustomerServiceBillSummaryIntegrationTest` | 6/6 通过 |
| `MigrationTest` | 6/6 通过，V1→V17、V11→V17、RLS、回滚/重放通过 |
| `ModulithStructureTest` | 通过，billing 仅经 property.api 跨模块查询 |
| `uv run ruff check .` | 通过 |
| `uv run mypy src` | 通过 |
| `uv run pytest` | 23/23 通过（Windows 环境需 `NO_PROXY=127.0.0.1,localhost` 避免回环请求走系统代理） |

`BillingIntegrationTest` 覆盖：

1. 收费标准创建、物业费面积×单价×自然月数预览、人工确认生成；
2. Idempotency-Key 重放不重复生成；
3. ROLE-001 登记缴费被拒，ROLE-003 登记部分缴费成功；
4. 分配总额不等时整笔 400，Payment 与账单余额均不产生部分写入；
5. REVERSAL 形成关联轨迹、原 Payment 保留、账单余额重算；
6. 有缴费轨迹账单取消 409；无缴费账单取消成功且从收缴率分母排除；
7. 缺失收费标准预览分类为 MISSING_STANDARD，异常项不落 DRAFT_PREVIEW；
8. 主要缴费责任人响应包含付款方式/凭据/更正备注，非责任人响应键中不包含敏感字段。

## 3. 真实本地环境冒烟

- Docker 本地库增量迁移：`12.1 → 16 → 17` 成功；数据库当前版本 V17。
- 页面经 Nginx：`/admin/billing/standards`、`/admin/billing/generate`、`/admin/billing/bills`、`/owner/bills` 均 HTTP 200。
- 登录后 API：`listChargeStandards`、`listBills`、`getCollectionRateStats` 均 HTTP 200。
- 创建 M6 演示数据：`M6-101`（100㎡）、主要缴费责任人、物业费 1.50 元/㎡·月、2026-08 账单、银行转账部分缴费 50 元。
- 可观察结果：账单号 `BILL-20260822-000001`，状态 `PARTIALLY_PAID`，已缴 `50`、未缴 `100`，详情含 1 条 Payment；主要缴费责任人可见 `paymentMethod` 与 `voucherReference`。

## 4. AC/FR 验收结论

- AC-013/014：预览展示计算依据，异常阻断，人工确认后形成正式账单——通过。
- AC-015/029：线下缴费、部分缴费、多账单明确分配、原子拒绝——通过。
- AC-016：冲销/更正关联原记录且轨迹保留——通过。
- AC-028：业主账单字段按主要缴费责任人裁剪——通过。
- AC-034：账期收缴率、取消账单、部分缴费、未到期金额和现金收款口径分离——通过。
- FR-BILL-001~014：追踪矩阵映射保持 Ready；FR-BILL-009 继续无 Agent 缴费工具端点——通过。

## 5. 顺延边界

- `cancelBill` 的 PENDING ApprovalRequest 失效接线等待 M5 approval 模块合入；代码保留 P005 决策 1 TODO。
- 取消账单后的催缴终止等待 M7 collection 表与状态机接线；M6 不建立催缴实体，符合 Delivery Plan 假设 4。

