---
title: P016 B05 Phase 3 14.d 实施独立 Review
status: Active
date: 2026-10-13
reviewer: Codex 独立只读子任务 review_14d
scope: 14.d 契约、生成 Client、Java 查询与权限、Vue 交互、自动化测试
---

# 14.d 实施独立 Review

审查基于 `codex/p016-work` 对原始 `3687e46` 的未提交改动；未审查 15.b。Reviewer 只读，未修改代码或运行测试。负责人确认了业务口径，并于 2026-10-13 批准 ADR-023 对 14.d 专用只读跨模块查询的窄例外；负责人页面视觉验收另行完成。

## 发现及处理

1. P2：Vue 非法范围未作废在途请求，旧数据可误显。已先递增请求序号，清空任务/欠费数据和阶段统计，显示错误；正常查询开始时也清空上次结果。
2. P2：页面缺房屋及欠费费用类型、主要缴费责任人、账期筛选。已补控件、查询参数、重置和分页。财务角色不能读取业主账号列表，责任人暂以账号 ID 输入，不扩大身份权限。
3. P3：后端 `trim()` 与页面去首尾空白行为不一致。已改 `strip()` 并增加全角空格用例。
4. 权限发现：原任务列表路径落入通用已认证规则。已给 `GET /collection-tasks` 加 ROLE-001/003 门禁，并补未认证/无权、跨 Tenant、同 Tenant 异 Community 的列表和聚合测试；异 Community 样本为 INACTIVE，符合 V1 单 Tenant 最多一个 ACTIVE Community 的数据库约束。
5. 架构边界：ADR-021 仅覆盖 07.b。已由负责人另行批准 ADR-023，System Design §5.2 与编码约定同步限定 14.d；本项不推广至 15.b。

## 验证与剩余门禁

- 定向 Java 四类 `BillingArrearsStatsIntegrationTest`、`BillingSecurityIntegrationTest`、`CollectionIntegrationTest`、`CollectionSecurityIntegrationTest`：PostgreSQL 18.4 Testcontainers，95/95，失败/错误/跳过均为 0。
- Web 筛选及既有写保护测试：6/6；typecheck、OpenAPI lint、生成 Client 确定性检查通过。
- 本地完整 `npm.cmd run verify` 退出码 0：Web 338/338、小程序 38 通过与 4 项既有跳过、Java 1039/1039、Python 130/130；OpenAPI/Client、静态检查与构建通过。安全扫描所需的锁定版 `osv-scanner` 与 `gitleaks` 当前未安装，远端 CI/负责人页面视觉验收/PR 与合并未执行。
- Reviewer 已对修复后的 P2/P3 做差量复审。页面加载、失败、空态及请求竞态尚无组件级自动化测试，已通过代码差量检查，但不以此替代人工功能验收。
- ADR-023 要求适用的查询计划验证；本轮未取得代表性数据量上的 `EXPLAIN`/耗时证据，不能推断 200～500 户规模的查询性能，合并前应补证或由负责人明确调整该门槛。

## 后续独立补证（2026-10-13 20:37）

- 该记录由接手续办者补充，**不是上述独立 Reviewer 新一轮签字或负责人页面验收**。修正 500 条模拟数据的唯一账期冲突后，使用本机 `D:/JAVA/JDK_17`、隔离 PostgreSQL 18.4 Testcontainers 执行 `CollectionIntegrationTest#listCollectionTasks_explainOnFiveHundredSyntheticTasks`，退出码 `0`，1/1 PASS；API 筛选结果 `total=500`、第一页 `items=20`。
- 使用测试 `application_role` 和 Tenant/Community 会话域执行 `EXPLAIN (ANALYZE, BUFFERS)`：500 条任务场景的 `count` 执行 `28.712 ms`，分页 `28.838 ms`，记录了 Nested Loop/Index Scan、buffers 与 RLS 条件。完整原始记录为本地临时日志 `temp/P016-B05/phase3-explain-jdk17.log`（默认不跟踪，已随任务清理）。这是一次隔离合成数据测量，不等于生产 SLO、并发负载或更大规模保证；若后续实测数据量或延迟不达标，应单独做执行计划优化评估。
- 一次中间重试因终端默认 JDK 8 而编译失败，改用 JDK 17 后通过；首次 SQL 样本失败为同一房屋重复账期触发 `uk_bill_active_period`，已通过给每张账单使用不同模拟房屋避免。此项属于测试数据/执行环境问题，不作为产品回归缺陷。

### 20:50 追加（实施方，同一 14.d 范围，非 Reviewer 结论）

- 上条 `28.712ms`/`28.838ms` 是未刷新统计（stale）下的计划：规划器把行数估算压成 1，退化为 Nested Loop + Join Filter。已在该用例插入数据后对三张表执行 `ANALYZE`，再取 `EXPLAIN (ANALYZE, BUFFERS)`：count `0.637ms`、page `0.628ms`（Hash Join + Seq Scan，RLS 以 One-Time Filter 生效）。完整证据与解读见 `docs/reviews/P016-B05-14d/query-plan-evidence.md`。
- `npm.cmd run verify:security` 已用本地临时安装的锁定版 `osv-scanner` v2.5.0 与 `gitleaks` v8.30.1 执行通过（退出码 0；osv-scanner 790 包无新增漏洞、仅保留 ADR-017 限时例外，gitleaks 483 commits 无泄漏；工具仅置于 `temp/`，未新增生产依赖、未放宽规则）。
- 新增 `apps/web/src/__tests__/collection-task-filter-safety.spec.ts`（请求竞态抑制、非法范围清空、重置、分页与空/错误/重试态），collection 相关 Web 测试 10/10；定向 Java 四类复跑 96/96。负责人已于 2026-10-13 完成页面功能/视觉验收（清单见 `docs/reviews/P016-B05-14d/page-acceptance-checklist.md`）；15.b 未授权、未实施。
