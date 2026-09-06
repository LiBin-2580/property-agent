---
title: M8-3 失败任务生命周期独立 Review 记录
plan_id: P009
phase: M8-3
reviewed_at: 2026-09-05
branch: feat/m8-review-completion
base: main d7dc9e3
reviewer: 李彬（项目负责人，代码核对与测试复跑由 ZCode 代执行）
---

# M8-3 失败任务生命周期独立 Review 记录

## 1. Review 范围

M8-3 失败任务生命周期全链路：V24_2 Migration 与状态机约束、失败登记（来源 SPI）、列表查询与角色域授权、人工接管、安全重试与结果回写、幂等与并发防护、审计接线。含 M8-3a～M8-3g 全部子阶段及后续加固提交（`da36c55` harden retry/takeover/write-back/module boundaries）。

## 2. 核对矩阵（代码级，基线 main `d7dc9e3`）

| # | 核对项 | 实现核对 | 结果 |
|---|--------|---------|------|
| 1 | 四态状态机约束 | V24_2 `CHECK (status IN ('FAILED','TAKEN_OVER','RETRY_SUBMITTED','RECOVERED'))` | ✅ |
| 2 | 状态字段一致性 | TAKEN_OVER 必须有 takeover_by/at/work_item_id；RETRY_SUBMITTED/RECOVERED 必须有 retry_task_id（`chk_failed_task_status_consistency`） | ✅ |
| 3 | 接管映射唯一性 | `uq_failed_task_takeover_work_item` 唯一索引（一个 WorkItem 只能承接一次接管） | ✅ |
| 4 | 不可删除兜底 | trigger `trg_failed_task_no_delete` 所有角色 RAISE P0001 | ✅ |
| 5 | RLS 双向校验 | Policy `USING` + `WITH CHECK` 同时校验 tenant_id（V24_2 §10） | ✅ |
| 6 | 旧数据回填 | source_type=AGENT_RUN、business_domain=AGENT、version=0 三条回填 UPDATE | ✅ |
| 7 | 幂等 claim 原子性 | `atomicClaim` INSERT ON CONFLICT DO UPDATE，WHERE 限定 `expires_at < NOW()`（过期才可重 claim；COMPLETED 24h 内不可覆盖，重放返回响应快照） | ✅ |
| 8 | 幂等完成防并发 | `complete` 限定 tenant+key+request_hash+RUNNING，0 行抛 IdempotencyStateException（业务同事务回滚） | ✅ |
| 9 | 异常路径可重试 | BusinessException/RuntimeException 均清理 RUNNING 记录（deleteRunningIfMatch），客户端可重新发起 | ✅ |
| 10 | 重试 12 步链路 | TenantContext → 域授权 → If-Match 必填/解析 → 版本一致 → 状态∈{FAILED,TAKEN_OVER} → retryable → attempts<max → 来源路由 → 来源存在且可重试 → submitRetry 建新任务 → retryWithVersion 条件转换 → 审计 | ✅ |
| 11 | 无幽灵重试任务 | submitRetry（agentbridge 同库）与 retryWithVersion 同一 `@Transactional`；来源状态竞态抛 IllegalStateException → 全事务回滚，新 AgentRun 撤销 | ✅ |
| 12 | 条件转换双/三重防线 | `takeoverWithVersion`：version+FAILED；`retryWithVersion`：version+status IN(FAILED,TAKEN_OVER)+retryable=true；0 行抛 VERSION_CONFLICT 并携带 current 快照 | ✅ |
| 13 | 接管 WorkItem 幂等 | `createWorkItemIfAbsent` 以 businessKey `failed-task:takeover:{id}` 幂等建单，与 takeoverWithVersion 同事务回滚 | ✅ |
| 14 | 结果回写防过期覆盖 | `writeRecovered`/`writeFailed` WHERE：tenant+community+failedTaskId+**retryTaskId**+RETRY_SUBMITTED；重复/过期回调 0 行 noop | ✅ |
| 15 | 角色域授权 | ROLE-001 全域；ROLE-002→CUSTOMER_SERVICE；ROLE-003→BILLING/COLLECTION；越权 403；与 SecurityConfig 路由（仅 001/002/003）一致 | ✅ |
| 16 | 跨租户不泄露 | findById 均携带 tenantId+communityId，越权统一 404 | ✅ |
| 17 | 审计接线 | FAILED_TASK_RETRY_SUBMITTED（STAFF，旧→RETRY_SUBMITTED）、FAILED_TASK_RECOVERED/RETRY_FAILED（SYSTEM，条件更新成功后发布） | ✅ |

## 3. 测试复跑（main `d7dc9e3`，Testcontainers 真实 PostgreSQL）

| 测试类 | 数量 | 结果 | 备注 |
|--------|------|------|------|
| FailedTaskControllerIntegrationTest | 25 | ✅ 0 failures | 含角色域矩阵、Tenant 隔离、幂等重放、STATE/VERSION 冲突、域越权 403 |
| FailedTaskLifecycleIntegrationTest | 20 | ✅ 0 failures | 四态合法/非法转换、版本冲突、DELETE trigger |
| FailedTaskSecurityIntegrationTest | 12 | ✅ 0 failures | TEST-SEC-006 跨 Tenant 响应一致、TEST-REL-002 拒绝路径无副作用、TEST-SM-010 |

合计 57/57 全绿。用例数与 P009 进度段早期记录（14/22/11）存在差异，系 M8-4 独立 Review 与加固阶段扩展用例所致，当前数字为准。

## 4. Review 意见（非 Blocking）

1. **崩溃残留 RUNNING 的回收依赖 TTL**：`atomicClaim` 无主动过期清理（对比 customerservice 的 `deleteExpired` 主动清理风格），进程在 complete 前崩溃时，残留 RUNNING 记录在 24 小时内使同 Key 返回 TASK_IN_PROGRESS，过期后自动可恢复。语义明确、无错账风险，建议后续与 M2/M3 幂等实现风格统一（M9 或技术债清单），不阻塞。
2. **来源状态竞态的极窄窗口**：`findSource` 检查与 `submitRetry` 内部再校验之间来源状态可能变化，此时以 IllegalStateException 冒泡为 500 而非 409。结果安全（全事务回滚、无副作用），窗口极窄，记录为已知行为，不阻塞。

## 5. 结论

**通过，无 Blocking。** M8-3 失败任务生命周期在当前 main 基线满足契约冻结语义（V24_2、business key、来源 SPI、四态状态机）、幂等与并发防护、角色域授权、跨租户隔离与审计接线要求。两条非 Blocking 意见转入技术债跟踪。
