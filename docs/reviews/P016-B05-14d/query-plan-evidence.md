---
title: P016 B05 Phase 3 14.d ADR-023 查询计划证据
status: Active
date: 2026-10-13
scope: 14.d 催缴任务列表关键词/日期组合筛选 count/page 查询计划与耗时
related_documents:
  - docs/decisions/ADR-023-b05-arrears-task-readonly-query.md
  - docs/05-system-design.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - apps/server/src/main/java/com/propertyagent/server/collection/repository/CollectionTaskSearchRepository.java
---

# 14.d ADR-023 查询计划证据

独立 Review（`docs/reviews/P016-B05-14d/implementation-review.md`）指出：ADR-023 要求适用的查询计划验证，但此前未取得代表性数据量上的 `EXPLAIN`/耗时证据。本文件补齐该门禁，仅针对 14.d 的任务列表组合查询，不覆盖 15.b 或其他 Candidate。

## 方法

- 环境：真实 PostgreSQL 18.4（Testcontainers，`postgres:18.4`），JDK 17。
- 用例：`CollectionIntegrationTest#listCollectionTasks_explainOnFiveHundredSyntheticTasks`，为当前可信 Community 造 500 套房屋、500 张未缴账单、500 条 ACTIVE 催缴任务（模拟 V1 单小区 200～500 户上限），以关键词 `PLAN-` 命中全部分页集。
- 计划采集：先对该 Community 的三张表执行 `ANALYZE` 刷新统计（避免 stale 统计把行数估算压成 1 而得出误导性计划形状），再用 `application_role`（非 superuser，避免 RLS 假阳性）在同一事务内 `set_config` 设置可信 `app.tenant_id`/`app.community_id`，对 count 与 page 两条 SQL 执行 `EXPLAIN (ANALYZE, BUFFERS)`。
- SQL 与 `CollectionTaskSearchRepository.search` 的谓词一致：`collection_task t JOIN bill b ON b.id=t.bill_id JOIN property_unit u ON u.id=t.unit_id`，`t.tenant_id/community_id` + `t.status` + `(b.no ILIKE :kw ESCAPE '!' OR u.name ILIKE :kw ESCAPE '!')`，page 追加 `ORDER BY t.created_at DESC, t.id DESC LIMIT/OFFSET`。

原始日志为本地临时产物 `temp/P016-B05/phase3/explain-test-analyzed.log`（本次，含 ANALYZE）与 `explain-test.log`（首次，未 ANALYZE）；二者默认不跟踪、已随任务清理。下方已完整摘录计划与耗时，复现命令见文末。

## 采集结果（ANALYZE 后）

count（`SELECT count(*)`）：

```
Aggregate  (cost=73.12..73.13 rows=1 width=8) (actual time=0.568..0.569 rows=1.00 loops=1)
  Buffers: shared hit=34
  ->  Result  (cost=50.66..73.12 rows=2 width=0) (actual time=0.286..0.553 rows=500.00 loops=1)
        One-Time Filter: ((NULLIF(current_setting('app.tenant_id', true), ''))::uuid = '...'::uuid)
                       AND ((NULLIF(current_setting('app.community_id', true), ''))::uuid = '...'::uuid)
        ->  Hash Join  (cost=50.66..73.12 rows=2 width=0) (actual time=0.283..0.528 rows=500.00 loops=1)
              Hash Cond: (t.unit_id = u.id)
              Join Filter: (((b.no)::text ~~* '%PLAN-%'::text) OR ((u.name)::text ~~* '%PLAN-%'::text))
              Rows Removed by Join Filter: 3
              ->  Hash Join  (cost=27.83..48.97 rows=503 width=63) (actual time=0.130..0.220 rows=503.00 loops=1)
                    Hash Cond: (t.bill_id = b.id)
                    ->  Seq Scan on collection_task t  (rows=503)  Filter: tenant_id/community_id/status='ACTIVE'
                    ->  Hash  (rows=503) -> Seq Scan on bill b  Filter: tenant_id/community_id
              ->  Hash  (rows=502) -> Seq Scan on property_unit u  Filter: tenant_id/community_id
Planning Time: 0.988 ms
Execution Time: 0.637 ms
```

page（`SELECT t.id, b.no, u.name` + `ORDER BY t.created_at DESC, t.id DESC LIMIT 20 OFFSET 0`）：

```
Limit  (cost=73.13..73.13 rows=2 width=49) (actual time=0.604..0.607 rows=20.00 loops=1)
  ->  Sort  Sort Key: t.created_at DESC, t.id DESC  Sort Method: top-N heapsort  Memory: 29kB
        ->  Result  One-Time Filter: 同上的 app.tenant_id/community_id RLS 谓词
              ->  Hash Join (t.unit_id = u.id)  Join Filter: (b.no ~~* '%PLAN-%' OR u.name ~~* '%PLAN-%')  Rows Removed by Join Filter: 3
                    ->  Hash Join (t.bill_id = b.id)
                          ->  Seq Scan on collection_task t (rows=503)
                          ->  Hash -> Seq Scan on bill b (rows=503)
                    ->  Hash -> Seq Scan on property_unit u (rows=502)
Planning Time: 0.246 ms
Execution Time: 0.628 ms
```

## 分析与结论

- 双域隔离生效：两条 SQL 的计划顶层都是 `One-Time Filter: current_setting('app.tenant_id'/'app.community_id') = <可信值>`，即 FORCE RLS 策略在 `application_role` 下真实参与执行；同时 Repository 显式绑定 `t.tenant_id`/`t.community_id`，与 RLS 形成双重约束。跨 Tenant/Community 不可见由 `CollectionSecurityIntegrationTest#collectionTask_newFiltersKeepTenantScopeAndRoles` 另行断言。
- 全表扫描是当前数据规模下的正确选择，不是缺陷：关键词 `%...%` 子串匹配无法使用 btree 索引（未启用 pg_trgm），`ILIKE` 只能作为过滤谓词；500 行规模下三张表 Seq Scan + Hash Join 的 count/page 均在 1 ms 内（0.637 ms / 0.628 ms）。ADR-023 明确不授权新增索引/View/扩展，故不引入 `pg_trgm`。
- 分页稳定且无放大：`ORDER BY created_at DESC, id DESC` 使用 top-N heapsort（29 kB），20 行结果只物化必要行；count 与 page 共用同一谓词与同一 `REPEATABLE_READ` 快照，`total`/`items`/阶段计数口径一致（另见 `listCollectionTasks_combinesShanghaiDateKeywordAndStablePagination` 的分页一致性断言）。
- 统计信息敏感性（如实记录）：首次未 `ANALYZE` 时，规划器把行数估算压成 1，退化为嵌套循环 + Join Filter，实测 count 30.2 ms / page 29.7 ms（仍在可接受范围，但计划形状次优）。生产由 autovacuum 维护统计，正常不会长期处于该状态；`ANALYZE` 后计划与耗时显著改善。此为计划形状观察，不构成 14.d 的功能或正确性缺陷。
- 边界：本证据只证明 V1 单 Tenant 单小区、200～500 户量级下的计划与耗时，不外推到多小区/十万级数据；如需扩展来源表、候选项或加索引，须按 ADR-023 重新决策，不在本轮范围。

## 复现命令

```
cd apps/server
JAVA_HOME=D:/JAVA/JDK_17 ./mvnw.cmd -o \
  -Dtest='CollectionIntegrationTest#listCollectionTasks_explainOnFiveHundredSyntheticTasks' test
```

退出码 0，`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，计划以 `TEST-COL-14D count/page 500-task EXPLAIN` 前缀打印。
