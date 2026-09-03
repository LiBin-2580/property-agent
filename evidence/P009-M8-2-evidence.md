---
title: M8-2 AgentControl 全范围管理验证证据
plan_id: P009
phase: M8-2
verified_at: 2026-09-03
branch: feat/m8-agent-governance-operations
head: 58d1056
verifier: Claude Opus 5
review_status: approved
---

# M8-2 AgentControl 全范围管理验证证据

## 1. V24 Migration

| 项目 | 值 |
|------|-----|
| 文件 | V24__agent_control_current_state.sql |
| 全量唯一约束 | uq_agent_control_scope(tenant_id, community_id, scope_type, scope_id) |
| CHECK 约束 | scope_type ∈ {AGENT,OWNER,CONVERSATION,COLLECTION}, state ∈ {ACTIVE,PAUSED}, reason IS NULL OR 1~500 chars, version >= 0 |
| RLS | USING + WITH CHECK (Tenant/Community 双条件) |
| 列表索引 | idx_agent_control_list(tenant_id, community_id, scope_type, updated_at DESC, id DESC) |
| 旧数据迁移 | DISTINCT ON 保留最新一行 |
| MigrationTest | 10/10 pass, 24 migrations executed |

## 2. 四 Scope 验证

| Scope | pause | resume | 审计域 |
|-------|-------|--------|--------|
| AGENT | ✅ | ✅ | AGENT |
| OWNER | ✅ | ✅ | AGENT |
| CONVERSATION | ✅ | ✅ | CUSTOMER_SERVICE |
| COLLECTION | ✅ | ✅ | COLLECTION |

## 3. 角色权限矩阵

| 角色 | AGENT | OWNER | CONVERSATION | COLLECTION |
|------|-------|-------|--------------|------------|
| ROLE-001 | ✅ | ✅ | ✅ | ✅ |
| ROLE-002 | ❌ | ❌ | ✅ | ❌ |
| ROLE-003 | ❌ | ❌ | ❌ | ✅ |
| ROLE-004 | ❌ | ❌ | ❌ | ❌ |
| ROLE-005 | ❌ | ❌ | ❌ | ❌ |
| ROLE-002+003 | ❌ | ❌ | ✅ | ✅ |

SecurityConfig: `/api/v1/agent-controls/**` restricted to ROLE-001/002/003.

## 4. pause 幂等三态

| 状态 | 行为 | version | reason | 审计 |
|------|------|---------|--------|------|
| 无记录 | 插入 PAUSED | 0 | 用户输入 | ✅ PAUSED |
| ACTIVE | 条件更新 → PAUSED | +1 | 用户输入 | ✅ PAUSED |
| PAUSED | 幂等返回现有行 | 不变 | 不变 | ❌ 不重复 |

## 5. resume If-Match

| 条件 | 结果 |
|------|------|
| 缺 If-Match | 400 |
| 格式错误 | 400 |
| 版本不匹配 | 409 VERSION_CONFLICT + current |
| 无控制项 | 404 |
| PAUSED + 正确版本 | ACTIVE, version +1, 审计 |
| ACTIVE + 正确版本 | 幂等返回, 不改版本, 不审计 |

## 6. 并发

| 场景 | 结果 |
|------|------|
| 4 线程并发 pause | 1 行, ≥1 审计 |
| 2 线程并发 resume | 1 成功 + 1 VERSION_CONFLICT, 1 审计 |

使用 CyclicBarrier 同步，CountDownLatch 无 sleep。

## 7. AuditEvent 映射

| 事件 | action | businessDomain | actorType |
|------|--------|----------------|-----------|
| 暂停 | AGENT_CONTROL_PAUSED | 按 scope 映射 | STAFF |
| 恢复 | AGENT_CONTROL_RESUMED | 按 scope 映射 | STAFF |

## 8. ControlGate

| 场景 | 结果 |
|------|------|
| AGENT pause 后写工具 | 拒绝 (AgentPausedException) |
| resume 后写工具 | 恢复 |
| 只读工具不受暂停影响 | ✅ |

## 9. 测试数量

| 测试类 | 数量 |
|--------|------|
| AgentControlManagementIntegrationTest | 26 |
| AgentControlIntegrationTest | 10 |
| MigrationTest | 10 |
| ModulithStructureTest | 1 |
| clean verify 总数 | 492 |

## 10. OpenAPI / Client / Frontend

| 检查 | 结果 |
|------|------|
| check:openapi | 71 warnings |
| check:client | 0 drift |
| typecheck:web | exit 0 |
| git diff --check | exit 0 |

## 11. 未完成人工验收

PAGE-AGT-002, PAGE-AUDIT-001, PAGE-HOME-001, PAGE-OWN-001, TEST-E2E-001, TEST-UAT-001 均未开始。

## 12. Review Blocking 修复

| 问题 | 修复 |
|------|------|
| 客户端提供 Tenant/Community | 删除 Header，使用 TenantContext.current() |
| 权限在 Controller | 移入 Service 层 |
| 目标未校验 | OwnerAccountQueryService/ConversationContextQueryService/CollectionControlQueryService |
| DTO 用 String | ScopeType 枚举 + @Valid |
| business_key 幂等 | 改用 idempotency_record + AgentControlPauseIdempotencyService |
| 裸 INSERT | INSERT ON CONFLICT DO NOTHING |
| MockMvc 无认证 | SecurityMockMvcRequestPostProcessors.securityContext |
| 21 tests | 26 tests（+角色矩阵、目标校验、DTO 校验、伪造 Header） |

## 13. 同 key 并发测试（commit 58d1056）

| 项目 | 值 |
|------|-----|
| 测试类 | AgentControlConcurrentIdempotencyTest |
| Mapper Mock/Spy | 无（真实 PostgreSQL） |
| 线程数 | 4（完全对称，CyclicBarrier 同步） |
| rawKey | 4 线程完全相同 |
| requestHash | 4 线程完全相同 |
| supplier 执行次数 | 1（AtomicInteger 验证） |
| DB 最终记录 | 1 条 COMPLETED |
| response 反序列化 | AgentControlResponse，id/state/reason/version 精确断言 |
| RUNNING 残留 | 0 |

## 14. M8-2 Review 通过确认

M8-2 已通过独立 Review（2026-09-03）。

## 15. M8-3 未开始确认

M8-3 未开始。
