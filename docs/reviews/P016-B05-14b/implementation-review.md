# P016 B05 Phase 2 — 14.b 实施与 Review 入口

## 范围和依据

- 基线：远端 main `c44994f1b2386f9e96db1d2b87f355988ef35d6c`；独立分支 `codex/p016-b05-14b-billing-trend`。
- 负责人 2026-10-13 明确授权仅 14.b，并确认上海自然月默认六个月/最多十二个月、原始收款与当前净额并列、独立账期收缴率；不含 14.d/15.b、历史批次收口资料或 Git 发布。
- Phase 1 的 Java 99/99、Web 53/53 对应业务源码与本基线一致；原日志无单独源码哈希，适用性依据执行工作区 HEAD 27e51cf 与 main 的业务源码/Client 零差异核对，未重跑 Phase 1。
- 必要业务传播在 FR-BILL-014、PAGE-BILL 14.b、Domain 14.b、OpenAPI getBillTrend、TEST-BILL-14B 与增量追踪中。执行计划复用 P016 Roadmap 最后“B05 Phase 2 — 14.b 执行记录”，不另建完整 Spec。

## 实际实现

实际修改文件（25 个，含新增，均位于本独立 worktree）：

- Backend：`apps/server/src/main/java/com/propertyagent/server/billing/application/BillingApplicationService.java`、`billing/controller/BillingController.java`、`billing/dto/BillingDtos.java`、`billing/repository/BillingRepository.java`；`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`。
- Java 测试：`apps/server/src/test/java/com/propertyagent/server/billing/BillingArrearsStatsIntegrationTest.java`、`BillingSecurityIntegrationTest.java`。
- Web：`apps/web/src/admin/billing/BillsPage.vue`、`BillTrendPanel.vue`、`billTrend.ts`；`apps/web/src/__tests__/bill-trend.spec.ts`。
- 生成 Client：`packages/api-client/src/generated/index.ts`、`sdk.gen.ts`、`types.gen.ts`。
- 直接相关文档：`docs/02-v1-prd.md`、`03-product-design.md`、`04-domain-model.md`、`06-api-contract.yaml`、`08-quality-spec.md`、`traceability-matrix.md`、`CURRENT.md`、`docs/plans/completed/P016-admin-api-implementation-roadmap.md`；为保留主工作区最新 CURRENT 结构及引用，另纳入 `docs/history/2026-10-12-current.md` 与 `docs/reviews/README.md` 原样副本（SHA-256 与主工作区一致）。B02/B04 Roadmap 段落与主工作区逐节一致，Phase 1 记录保留。
- Review 入口：本文件。

- 新增 `GET /api/v1/billing/stats/trend`，有界月度数组及五渠道汇总，无分页。
- 服务端只读 REPEATABLE READ；可信角色 ROLE-001/003、Tenant/Community 显式过滤与 FORCE RLS。先合计每笔 PaymentAdjustment，再聚合 Payment；不连接 payment_allocation 计算总金额，避免多账单放大。
- Payment.paid_at 按上海自然月归桶；原始登记金额不变，当前净额扣除截至 asOf 的全部冲销/更正；调整归原付款月份/渠道，不代表历史月末余额。金额用 BigDecimal/十进制字符串。
- 页面使用生成 Client，独立月份范围、月度/渠道表与独立账期汇总；BigInt 分金额格式及渠道比例，失败清空旧数据，latest-request 机制避免旧请求覆盖。
- 无 Migration、新依赖、计费/状态机/写权限修改；B02/B04 历史文件未修改。

## 自动验证（2026-10-13）

| 命令 | 实际结果 |
|---|---|
| JDK 17：`apps/server/mvnw.cmd -o -Dtest=Billing*Test,CustomerServiceBillSummaryIntegrationTest test` | 退出 0，8 类 73/73，failure/error/skip=0；真实 PostgreSQL 18.4/Testcontainers |
| `npm.cmd run test:web --registry=https://registry.npmmirror.com` | 退出 0，46 文件 336/336 |
| Web 五文件定向测试（含 bill-trend.spec.ts） | 退出 0，55/55 |
| `npm.cmd run typecheck:web --registry=https://registry.npmmirror.com` | 最终退出 0 |
| `npm.cmd run lint:web --registry=https://registry.npmmirror.com` | 最终退出 0，0 error/16 既有 warning |
| Web build：首次 npm build:web 及最终 Node 24.19 同主版本复验 | 最终退出 0；最后复验用桌面 bundled Node 执行 npm-cli.js 的 `run build --workspace @property-agent/web --registry=https://registry.npmmirror.com` |
| `node node_modules/@redocly/cli/bin/cli.js lint docs/06-api-contract.yaml` | 最终退出 0，0 error/68 既有 warning |
| `npm.cmd run generate:client --registry=https://registry.npmmirror.com` | 两次退出 0，生成目录 SHA-256 一致 |
| `git diff --check` | 退出 0 |

测试覆盖：上海月界（左含右不含）、缺端/逆序/格式/13 月拒绝、1/12 月、默认六个月、零月/五渠道补零、小数、多分配/多调整、跨期调整、asOf 后记录排除、独立账期口径、ROLE-001/003 正向及 002/004/005/未登录拒绝、跨 Tenant 和同 Tenant 异 Community 的付款/调整不计入、连续财务/经理请求。

## 失败与恢复

- 首轮 Java 34 项有 3 项失败：SQL 使用保留词 month 作隐式别名；测试尝试登录不属于 V1 当前种子 Tenant 的 b-finance。改为 month_key 和既有真实 finance/manager Session，并保留异域恶意样本负向断言。
- 二轮 Java 34 项有 1 项失败：测试误把已有夹具 CORRECTION=100 写成 50，期望净额应为 400，已按原始夹具修正；最终账务模块 73/73。
- 首轮 typecheck 因测试 channels 空数组不满足生成契约的固定五项元组失败，修为五渠道合法样本后通过；首轮 lint 因新增 TypeScript 非空断言失败，改为显式默认值后通过。
- 首次 npm OpenAPI 校验已显示 valid，但 Node 在退出时触发 Windows libuv assertion，实际退出 -1073740791，不能记 PASS；直接运行同版本 Redocly CLI 复验退出 0。
- 最终构建复验曾在 Vite transforming 阶段以 3221225477（Windows 原生访问冲突；无代码诊断）退出；此前构建已成功。使用桌面 bundled Node 24.19.0 临时调整本命令 PATH，同一 lockfile/依赖与源码复验构建退出 0，未修改项目运行时配置。原失败日志与成功日志分别为 build-final.log、build-node2419.log，环境偶发退出仍需后续 CI 核实。
- 完整日志仅保留在 `temp/P016-B05-14b/`，不复制敏感上下文到本记录。

## 独立 Review

负责人明确授权独立子 Agent `/root/review_14b` 完成只读代码审查。审查覆盖完整 diff、新增前端文件/测试、契约/Client、领域规则、既有 FORCE RLS Migration 和实际测试报告；未运行测试、修改文件、执行 Git 写操作或重做 Spec Review。审查核对：

1. 月度/渠道/调整与收缴率口径是否符合本轮确认；API/DTO/生成 Client 是否一致。
2. 同快照、BigDecimal、联表倍增、上海时区、时间与范围边界。
3. 角色及双域显式条件/RLS，负向测试是否避免假阳性。
4. 页面请求竞态、错误/空数据、范围校验、金额精度及测试有效性。
5. 无越界到 14.d/15.b、无历史收口文件改动。

**独立代码 Review 结论（2026-10-13）：PASS，无实现阻断问题。** 审查确认先合计每笔调整避免金额倍增、付款和调整显式双域过滤/RLS、上海月界与有界补零、REPEATABLE READ 同快照、BigDecimal 金额、独立账期收缴率、Client/DTO 一致和前端竞态处理有效；实际报告支持 Java 73/73、Web 336/336 与定向 55/55。

审查指出一项非阻断覆盖建议：原测试只直接断言 asOf 后付款排除，未直接断言 asOf 后调整排除。执行者仅补强 `BillingArrearsStatsIntegrationTest.trendUsesInclusiveShanghaiStartAndExcludesRecordsAfterAsOf`：在区间内原付款上插入查询后一天的调整，直接断言 adjustedAmount=0、netAmount=0.01，生产代码未改。独立审查者完成差量复核，结论 PASS；随后该测试类在真实 PostgreSQL 18.4 重跑 **11/11，退出 0，failure/error/skip=0**（16:34:18，日志 `temp/P016-B05-14b/java-review-followup.log`）。不是新增十一项用例，也不与原 73 项重复相加。

保留的非阻断限制：前端测试覆盖逻辑层，不能代替 Vue 真实渲染、窄屏及负责人视觉验收；本 Review 不替代合并前完整门禁、远端 CI 或 CONTRIBUTING 要求的另一名成员 PR Review。

## 未完成门禁及负责人验收

- 负责人于 2026-10-13 确认隔离环境功能/视觉验收通过，未提出修复项。临时 Vite、Java 与 PostgreSQL 环境现已停止，专用容器已清理。
- 验收后正在运行全仓 verify/verify:security；远端 CI、另一名成员 PR Review 与 Git 发布尚未完成。
- 未做部署 JAR 的真实 HTTP、目标容量/P95 测量，现有功能证据为 MockMvc + 真实 PostgreSQL。
- 负责人验收环境记录：本分支 Vite `http://127.0.0.1:5173`、Java `http://127.0.0.1:8080`、仅本机映射端口 55432 的 PostgreSQL 18.4 容器 `p016-b05-14b-uat-pg`；数据库没有挂载持久卷，不连接常驻演示库。Vite `/api` 代理指向上述 Java 服务。
- 页面入口：`http://127.0.0.1:5173/admin/billing/bills`，登录 `demo-finance` / `Demo@2026`（ROLE-003，现有演示账号）。隔离库使用虚构演示数据：2026-08 CASH 100 元、2026-09 WECHAT 150 元，前者有 10 元 CORRECTION；查询 2026-08 至 2026-10 时 API 冒烟返回 3 个月、5 个渠道，总登记 250 元、调整 10 元、净额 240 元。当前账期样本对该范围返回“无到期应缴”，可检查零分母提示。此登录/API 连通检查只证明环境可用，未代替负责人页面验收。
- 验收检查项：页面登录及权限；默认最近六个月和可选月份；月度原始额/调整额/净额；五渠道金额/占比；独立收缴率及“无到期应缴”；空月份补零/空态；窄屏表格布局。负责人已明确确认通过；自动化错误/重试用例仍按已有定向测试证据复用。
- 14.d 仅在后续授权下启动，先确认风险字段、筛选阈值/来源、权限和契约；本轮未实施。
