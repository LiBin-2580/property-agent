---
title: M8-1 审计基础全量验证证据
plan_id: P009
phase: M8-1
verified_at: 2026-09-02
branch: feat/m8-agent-governance-operations
head: 4886f5f
verifier: Claude Opus 5 (independent verification)
---

# M8-1 审计基础全量验证证据

## 1. 验证环境

| 项目 | 值 |
|------|-----|
| 分支 | feat/m8-agent-governance-operations |
| HEAD | 4886f5f |
| JDK | 17.0.12 |
| PostgreSQL | 18.4 (Testcontainers) |
| Python | 3.13.12 |
| Node | (system) |

## 2. Java clean verify（两次连续）

### 第一次

| 项目 | 值 |
|------|-----|
| 测试总数 | 401 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 退出码 | 0 (BUILD SUCCESS) |

### 第二次

| 项目 | 值 |
|------|-----|
| 测试总数 | 401 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 退出码 | 0 (BUILD SUCCESS) |

## 3. Java 专项测试

| 测试类 | 数量 | 结果 |
|--------|------|------|
| AuditIntegrationTest | 34 | ✅ 0 failures |
| AuditEventConcurrencyIntegrationTest | 2 | ✅ 0 failures |
| ToolPipelineTest | 3 | ✅ 0 failures |
| ToolPipelineAuditIntegrationTest | 15 | ✅ 0 failures |
| AgentToolContractIntegrationTest | 23 | ✅ 0 failures |
| AgentToolE2EIntegrationTest | 22 | ✅ 0 failures |
| AgentControlIntegrationTest | 10 | ✅ 0 failures |
| ApprovalIntegrationTest | 12 | ✅ 0 failures |
| WorkItemServiceTest | 3 | ✅ 0 failures |
| WorkItemPostgreSQLIntegrationTest | 4 | ✅ 0 failures |
| SecurityIsolationIntegrationTest | 15 | ✅ 0 failures |
| MigrationTest | 10 | ✅ 0 failures |
| ModulithStructureTest | 1 | ✅ 0 failures |

## 4. Python 验证

| 工具 | 结果 | 退出码 |
|------|------|--------|
| ruff check src tests | All checks passed | 0 |
| mypy src | Success: no issues found in 49 source files | 0 |
| pytest -W error::RuntimeWarning | 89 passed | 0 |

## 5. 前端验证

| 检查 | 结果 | 退出码 |
|------|------|--------|
| typecheck:web | PASS | 0 |
| lint:web | 0 errors, 41 warnings | 0 |
| test:web | 10 files, 73 tests passed | 0 |
| build:web | PASS | 0 |

### typecheck 说明

worktree 通过 `npm install --ignore-scripts` 安装后，npm workspace 解析当前分支 `@property-agent/api-client`，typecheck 通过（exit 0）。

### lint warnings

41 个 `vue/mustache-interpolation-spacing` 和 1 个 `vue/attributes-order`，全部来自 `WorkOrderDetailPage.vue` 和 `WorkOrderListPage.vue`，属于 pre-existing 代码风格 warnings。

## 6. 契约和仓库验证

| 检查 | 结果 |
|------|------|
| check:openapi | 71 warnings (info-license, operation-4xx-response 等既有规则) |
| check:client | 0 drift (exit 0) |
| git diff --check | exit 0 |
| git diff --check origin/main...HEAD | exit 0 |
| git status | clean |
| M8 独有 commits | 27 (origin/main..HEAD) |

## 7. application_role 权限矩阵

| 操作 | application_role | superuser (postgres) |
|------|-----------------|---------------------|
| SELECT | ✅ 允许 | ✅ 允许 |
| INSERT | ✅ 允许 | ✅ 允许 |
| UPDATE | ❌ SQLState 42501 (REVOKE) | ❌ SQLState P0001 (trigger) |
| DELETE | ❌ SQLState 42501 (REVOKE) | ❌ SQLState P0001 (trigger) |

### 验证方式

- `has_table_privilege('application_role', 'audit_event', 'SELECT/INSERT/UPDATE/DELETE')` 确认权限矩阵。
- 真实 application_role 连接 INSERT 成功，返回 1 行，event_hash 为合法 64 位 hex，context 为 JSON object。
- application_role UPDATE/DELETE 断言 SQLState = `42501`（insufficient_privilege）。
- superuser UPDATE/DELETE 断言 SQLState = `P0001`，message 包含 `audit_event is append-only`，且 SQLState ≠ 42501。

## 8. append-only trigger 结果

| 操作 | 触发者 | SQLState | 原因 |
|------|--------|----------|------|
| UPDATE | superuser | P0001 | PL/pgSQL RAISE EXCEPTION: audit_event is append-only |
| DELETE | superuser | P0001 | PL/pgSQL RAISE EXCEPTION: audit_event is append-only |

## 9. ToolPipeline 审计闭环

| 场景 | 结果 | 审计 |
|------|------|------|
| 成功调用 | SUCCESS | 1 条 |
| Bean Validation 失败 | REJECTED / INVALID_TOOL_ARGUMENT | 1 条 |
| BusinessException | REJECTED / {errorCode} | 1 条 |
| RuntimeException | FAILURE / INTERNAL_ERROR | 1 条 |
| Agent 暂停 | REJECTED / AGENT_PAUSED | 1 条 |
| 人工接管 | REJECTED / (gate) | 1 条 |
| 缺 Idempotency-Key | REJECTED / MISSING_IDEMPOTENCY_KEY | 1 条 |
| Agent 类型不允许 | REJECTED / AGENT_TYPE_NOT_ALLOWED | 1 条 |
| precondition 失败 | REJECTED / VALIDATION_FAILED | 1 条，0 idempotency_record |

## 10. 上下文隔离

| 场景 | 结果 |
|------|------|
| 成功后恢复原 Authentication | ✅ |
| 成功后恢复原 TenantContext | ✅ |
| 业务异常后恢复 | ✅ |
| 系统异常后恢复 | ✅ |
| RLS 失败后恢复 | ✅ |
| 清除 SecurityContext 后无 ThreadLocal 泄漏 | ✅ |

## 11. 幂等并发

| 场景 | 结果 |
|------|------|
| 同一 eventId 重放 | 1 行（幂等） |
| 不同 businessKey | 不同行 |
| 并发同 businessKey | 1 行（INSERT ON CONFLICT DO NOTHING） |

## 12. 可信业务域

| Agent Type | WorkItem business_domain | 来源 |
|------------|-------------------------|------|
| CUSTOMER_SERVICE | CUSTOMER_SERVICE | trustedBusinessDomain(ctx) |
| WORK_ORDER | WORK_ORDER | trustedBusinessDomain(ctx) |
| COLLECTION | COLLECTION | trustedBusinessDomain(ctx) |
| 未知类型 | 403 FORBIDDEN (AGENT_TYPE_NOT_ALLOWED) | ToolWhitelist |
| 客户端注入 businessDomain | 忽略（DTO 无此字段） | Jackson @JsonIgnore |

### Approval 审计域

| actionType | business_domain |
|------------|----------------|
| WORK_ORDER_ASSIGNMENT | WORK_ORDER |
| COLLECTION_RESUME | COLLECTION |
| COLLECTION_LETTER_SEND | COLLECTION |
| 其他 | APPROVAL |

## 13. 未完成人工验收项

| 项目 | 状态 |
|------|------|
| PAGE-AGT-002 管理端 Agent 控制页 | 未开始 |
| PAGE-AUDIT-001 审计查询页 | 未开始 |
| PAGE-HOME-001 运营看板 | 未开始 |
| PAGE-OWN-001 业主端状态完善 | 未开始 |
| TEST-E2E-001 黄金场景 | 未开始 |
| TEST-UAT-001 人工脚本 | 未开始 |

## 14. M8-2 未开始确认

M8-2 AgentControl 全范围管理未开始。本轮仅完成 M8-1 自动验证与证据收口。

## 15. 最终状态

M8-1 AuditEvent/Operations 审计基础、ToolPipeline 审计闭环、可信业务域和数据库权限验证已完成，等待项目负责人 Review；M8-2 未开始。

## 16. 项目负责人 Review 记录（补记，2026-09-05）

| 项目 | 值 |
|------|-----|
| Reviewer | 李彬（项目负责人，代码核对与测试复跑由 ZCode 代执行） |
| Review 基线 | main `d7dc9e3`（含 M8-3/M8-5/M8-6 后续演进后的最终实现） |
| 结论 | **通过** |

### 核对方式与结果

原证据基于 2026-09-02（HEAD `4886f5f`）基线。本次 Review 在当前 main 基线（审计实现经 M8-3 加固、M8-5 授权收紧演进后）逐项代码级核对并复跑测试：

| 核对项 | 声明 | 当前实现核对 | 结果 |
|--------|------|-------------|------|
| append-only trigger | superuser UPDATE/DELETE 拦截 | V23 `audit_event_immutable()` RAISE EXCEPTION 'audit_event is append-only'，INSERT/UPDATE 触发器均在 | ✅ 一致 |
| application_role 最小权限 | UPDATE/DELETE REVOKE | V23 `REVOKE UPDATE, DELETE ON audit_event FROM application_role` | ✅ 一致 |
| 独立事务 + RLS 上下文 | appendIsolated REQUIRES_NEW + 手动 RLS GUCs | `AuditEventServiceImpl` `@Transactional(REQUIRES_NEW)`，内 `set_config('app.tenant_id'/'app.community_id', ?, true)` | ✅ 一致 |
| event_hash 幂等 | 17 业务字段 canonical JSON + SHA-256 | `AuditEventCanonicalizer` 全字段 root、key 递归排序、SHA-256；`AuditEventMapper` `ON CONFLICT (id) DO NOTHING` | ✅ 一致 |
| ToolPipeline 统一审计出口 | SUCCESS/REJECTED/FAILURE 每场景 1 条 | `ToolPipeline` 各出口单一 append，REJECTED 带 riskLevel/reason | ✅ 一致 |
| 可信业务域 | businessDomain 服务端派生、DTO 不可注入 | `trustedBusinessDomain` 于 ToolController/SourceHandler 派生 | ✅ 一致 |

### 测试复跑（main `d7dc9e3`，Testcontainers 真实 PostgreSQL）

| 测试类 | 数量 | 结果 |
|--------|------|------|
| AuditIntegrationTest | 34 | ✅ 0 failures |
| AuditEventConcurrencyIntegrationTest | 2 | ✅ 0 failures |
| ToolPipelineAuditIntegrationTest | 15 | ✅ 0 failures |
| MigrationTest（含 V23 迁移断言） | 12 | ✅ 0 failures |

### Review 意见

- 无 Blocking。M8-1 审计基础在后续阶段（M8-3 加固、M8-5 授权收紧、M8-6 前端接入）演进后，全部安全声明与幂等语义保持成立。
- 本阶段遗留的人工验收项（PAGE-AGT-002 等，见 §13）不在 M8-1 范围内，由 M8-6（已过独立 Review）与人工 UAT 承接。
