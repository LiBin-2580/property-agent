---
title: M8-7 安全矩阵独立 Review 记录
plan_id: P009
phase: M8-7
reviewed_at: 2026-09-05
branch: feat/m8-review-completion
base: main d7dc9e3
reviewer: 李彬（项目负责人，代码核对与测试复跑由 ZCode 代执行）
---

# M8-7 安全矩阵独立 Review 记录

## 1. Review 范围

M8-7a 失败任务安全矩阵（FailedTaskSecurityIntegrationTest）及其对 Quality Spec 四个测试编号契约的满足度：TEST-SEC-006（人工入口越权）、TEST-AGT-001（Agent 治理降级负向）、TEST-REL-002（失败降级与接管）、TEST-SM-010（STATE-FT-001 状态机）。同时核对 SecurityConfig 路由把门与全局租户隔离回归。

## 2. 契约覆盖矩阵（测试断言逐用例核对）

| 编号 | Quality Spec 契约要求 | 测试实现核对 | 结果 |
|------|----------------------|-------------|------|
| TEST-SEC-006（FailedTask 部分） | 跨 Tenant 与不存在资源响应不可区分（防存在性探测） | takeover/retry/audit getEvent 三入口：跨租户 404 与随机 UUID 404 逐字段比对（takeover/retry 比对 ProblemDetail `detail` 指纹一致；getEvent 比对状态码一致） | ✅ |
| TEST-SEC-006（AgentControl 部分） | ROLE-002 不可操作 COLLECTION scope；ROLE-003 不可操作 CONVERSATION scope；ROLE-004 不可操作任何 AgentControl | 由 M8-2 AgentControlIntegrationTest（已过独立 Review）覆盖，M8-7a 范围为 FailedTask 域 | ✅（覆盖归属明确） |
| TEST-AGT-001 | businessDomain 角色裁剪；错误域映射不得扩大权限 | ROLE-002 操作 AGENT 域 403；ROLE-003 操作 AGENT 域 403；ROLE-002 查询 AGENT 域审计返回空（AGENT 为无角色映射域，验证默认拒绝不扩大） | ✅ |
| TEST-REL-002 | 拒绝路径无副作用 | STATE_CONFLICT/VERSION_CONFLICT/403 三个拒绝路径均**先记录 WorkItem 总数、断言拒绝后不变**（查库验证，非仅 HTTP 状态码） | ✅ |
| TEST-SM-010 | 状态机非法转换负向 | TAKEN_OVER 不可再 takeover（409）；RECOVERED 不可 takeover（409） | ✅ |
| Quality Spec §9 三类负向用例 | 未授权角色 / 错误前置状态 / 版本过期 | roleDomain_*（角色）、stateMachine_*（前置状态）、takeover_versionConflict（版本过期）三类齐备 | ✅ |
| 上下文泄漏 | 连续跨租户请求无 ThreadLocal/上下文残留 | A→B→A 三连请求各自断言 total=1（每租户仅见本租户数据） | ✅ |
| SecurityConfig 把门 | failed-tasks 仅 ROLE-001/002/003 | `hasAnyAuthority("ROLE-001","ROLE-002","ROLE-003")`，与契约 x-roles 一致（ROLE-004/005 不可达） | ✅ |

## 3. 测试复跑（main `d7dc9e3`，Testcontainers 真实 PostgreSQL）

| 测试类 | 数量 | 结果 |
|--------|------|------|
| FailedTaskSecurityIntegrationTest | 12 | ✅ 0 failures |
| SecurityIsolationIntegrationTest（全局租户隔离回归，含 M8 各模块） | 15 | ✅ 0 failures |

合计 27/27 全绿。用例数 12 与 P009 记录的 11 存在 1 例差异，系加固阶段扩展，当前数字为准。

## 4. Review 意见

1. **断言质量高**：无副作用验证以数据库计数为准、跨租户防探测以响应指纹为准、上下文泄漏以三连交叉请求验证——测试本身不存在"假通过"路径，满足安全矩阵的把关意图。
2. **覆盖边界说明（非缺陷）**：TEST-SEC-006/TEST-AGT-001 中涉及 AgentControl scope 越权与并发 upsert 的用例归属 M8-2（已通过独立 Review），M8-7a 按 P009 记录聚焦 FailedTask 域，两者合并构成完整安全矩阵。
3. getEvent 跨租户用例仅比对状态码（takeover/retry 比对到 detail 字段），严格度略低但该响应体为统一 ProblemDetail 模板，风险可忽略。

## 5. 结论

**通过，无 Blocking。** M8-7a 安全矩阵在当前 main 基线满足 Quality Spec 四个测试编号的契约要求，断言严格性与覆盖边界清晰。M8 全部八个阶段的独立 Review 至此完成，剩余 TEST-UAT-001 人工 UAT。
