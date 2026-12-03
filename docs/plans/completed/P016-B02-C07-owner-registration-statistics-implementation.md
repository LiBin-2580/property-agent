---
title: P016-B02-C07 业主账号本周新增统计实施计划
status: Archived
version: 0.4.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-10-02
last_reviewed: 2026-10-02
source_of_truth_for:
  - C07 业主账号本周新增统计的实施范围、顺序与验证计划
related_documents:
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - tasks/P016-B02-C07-owner-registration-statistics.md
  - tasks/P016-B02-identity-and-operations-audit.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - docs/CURRENT.md
---

# P016-B02-C07 业主账号本周新增统计实施计划

## 1. 目标与最终结果

在业主账号管理页展示当前 Tenant/Community 的本周新增账号数。统计依据 `OwnerAccount.createdAt`，遵守上海自然周和单次服务端 `asOf`，仅 ROLE-001/002 可查看，只返回汇总。统计失败显示不可用，不得伪装成 0。

## 2. 当前工作区状态

- 2026-10-02：C04 已验收关闭，C07 为 P016 B02 Phase 3 下一项。
- C07 业务口径已获负责人授权并同步到 Active 文档；负责人于 2026-10-02 明确回复“通过review开始编码”，Spec Review 通过并授权实施。
- 已完成负责人验收并关闭 C07；B02 保持未关闭，下一项转 Phase 4 C03。
- 本工作区已有 C07 文档修改，本次在其上继续；不覆盖无关或既有修改。

## 3. 范围与排除项

**范围：** 复核并生成 OpenAPI Client；在 `identity` 模块增加统计 GET、只读聚合查询和统计 DTO；在 `SecurityConfig` 为统计路径添加 ROLE-001/002 精确权限；在业主账号页展示卡片和状态；增加 API 集成测试和 Web 组件测试，覆盖 TEST-IDN-004。

**排除：** 账号明细、注册转化率、首次激活统计、微信绑定统计、账号状态变更、审计写入、Agent 行为、数据回填、未经 Review 的 Migration/索引。若查询计划证明需要新索引，先停止并更新 Spec/计划，另行 Review。

## 4. 权威事实与约束

- Active 需求：PRD `FR-ADM-011/AC-039`；页面：Product Design `PAGE-ADM-005`；契约：`getOwnerAccountStatistics`；测试：Quality `TEST-IDN-004`；追踪：Traceability `FR-ADM-011`。
- 计数区间为 `[weekStart, asOf)`；`weekStart` 是 `asOf` 所在 Asia/Shanghai 自然周周一 00:00 对应时点。手工创建、导入确认创建以及后来停用的账号均按 `createdAt` 计入。
- API 不接受客户端 Tenant/Community 或时间参数；使用可信 `TenantContext` 并同时按 Tenant/Community 限定查询，数据库 RLS 继续生效。
- `SecurityConfig` 当前 GET `/api/v1/owner-accounts/**` 规则包含 ROLE-003。必须在通配 matcher 前增加 `/api/v1/owner-accounts/statistics` 精确 matcher，仅 ROLE-001/002 可访问。
- V6 已创建 `owner_account.created_at TIMESTAMPTZ NOT NULL DEFAULT now()`，并有社区索引和 FORCE RLS；不预设需要 Migration。

## 5. 目标文件

- OpenAPI：`docs/06-api-contract.yaml`（已有 operation/schema，实施前确认未漂移）。
- Client：`packages/api-client/src/generated/sdk.gen.ts`、`packages/api-client/src/generated/types.gen.ts`、`packages/api-client/src/generated/index.ts`。
- Backend：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`；`identity/controller/OwnerAccountController.java`；`identity/application/OwnerAccountApplicationService.java`；`identity/repository/OwnerAccountRepository.java`、`OwnerAccountRepositoryImpl.java`、`OwnerAccountMapper.java`；新增 `identity/dto/OwnerAccountStatisticsResponse.java`。
- Web：`apps/web/src/admin/owner/OwnerAccountsPage.vue`。
- 测试：新增 `apps/server/src/test/java/com/propertyagent/server/identity/OwnerAccountStatisticsIntegrationTest.java` 和 `apps/web/src/__tests__/owner-account-statistics.spec.ts`。
- 过程同步：C07 Child Spec、B02 主 Spec、P016 Roadmap、`docs/CURRENT.md`、`docs/00-index.md`。

## 6. 实施顺序与里程碑

1. **放行门禁：** [x] 负责人 Spec Review 通过并明确授权实施；本计划转 Active，Child Spec 转入实施。
2. **契约 Client：** [x] 核对 Active OpenAPI；发现 SDK/types/index 已含该 operation 且与 HEAD 一致；按既有命令重生成，二次结果稳定，无 Client 文件差异。
3. **Backend：** [x] 增加统计 DTO、只读应用服务方法、SQL 聚合和 Controller 路由；按单次 `Clock` 计算 `asOf`/上海周一起点；SQL 显式限制 Tenant/Community 且不按 status 过滤；统计精确角色 matcher 排在通配规则前。
4. **Backend 测试：** [x] 覆盖区间边界、停用账号、空结果 0、角色 200/403、未认证 401、跨 Tenant/Community、响应不含明细、聚合失败 Problem 500。手工与导入共用 `OwnerAccount.createdAt` 创建事实由契约和现有路径支持。
5. **Web：** [x] 接入生成 Client 和汇总卡片，统计请求独立于列表；新卡片仅 ROLE-001/002 可见，ROLE-003 原有概览不变；实现 unavailable 与时间区间展示。
6. **验证：** [x] Java 全量 `clean verify` 771/771，0 failure/error/skip，JAR 生成；随后最终代码微调后的 Java 定向集成/单测 6/6、Web 全量 191/191、typecheck/lint/build、OpenAPI lint（有效，71 条警告）、Client 重复生成稳定性与 `check:client` 均通过；`git diff --check` 通过。
7. **验收与同步：** [x] 自动门禁通过；负责人于 2026-10-02 确认 C07 功能/视觉验收通过，按 AC-039/TEST-IDN-004 关闭 C07；同步任务归档、Roadmap、CURRENT、索引与 CHANGELOG。C08 保持 Deferred，Phase 4 下一项 C03 尚待解阻。

## 7. Coding Ready 门禁

当前结论：**Coding Ready。**

- Active 需求/设计/API/质量/追踪已就绪，彼此口径一致。
- 统计口径、只读语义、状态、空值和失败行为已确定；无未决业务 Blocking。
- 实际数据实体/字段、Controller/Service/Repository/Mapper、SecurityConfig、生成 Client、页面及测试路径均已核实。
- ROLE-003 通配 matcher 风险已落实为明确的实现要求和负向测试。
- TEST-IDN-004 已在 Quality Spec 中补成可执行断言，前端状态与跨 Community 覆盖明确。
- 负责人 Spec Review 与开始编码授权已于 2026-10-02 明确通过；无未决业务 Blocking。

## 8. 变更传播规则

业务规则不变；不修改 PRD、Product Design、Domain Model 或 System Design。OpenAPI 已含所需契约；只有复核发现契约差异时才先改 API 权威文档，再生成 Client。TEST-IDN-004 细化同步到 Quality Spec。若实现证据要求 Migration 或新权限语义，停止并回到负责人 Review。

## 9. 验证与人工验收

- 自动：TEST-IDN-004；重点检查角色精确路由 matcher 的优先顺序，ROLE-003 对统计路径必须 403；Tenant 与 Community 隔离双测；`asOf` 等值排除。
- 页面：ROLE-001/002 均看到本周统计、周起点和 `asOf`；0 明确显示 0；查询失败明确显示 unavailable，统计失败不影响列表；重新加载/进入页面重新查询；无账号身份字段或详情入口。
- 人工 Review：核对统计口径符合 FR-ADM-011，验证不同角色页面权限、加载/失败视觉状态和小屏布局。
- 本计划编写阶段不运行测试、不记录测试通过证据。实际执行后只记录当轮真实结果。

## 10. 风险与恢复

- **角色越权风险：** 通配 GET 规则使 ROLE-003 可访问统计子路由；以精确 matcher 前置和角色负向集成测试缓解。前端已有 `canManage` 仅包含 ROLE-001；统计展示不能错误复用该门禁，否则会漏掉已批准的 ROLE-002。
- **统计边界风险：** 使用 UTC 日期而非上海自然周，或将 `asOf` 等值计入；用固定时点边界样本验证。
- **租户风险：** 只按 Tenant 或信任客户端参数；SQL 显式传入可信 Tenant/Community 并由 RLS 双重限制。
- **性能/schema 风险：** 大表 count 计划不佳；先查看查询计划，未经 Review 不新增 Migration/索引。
- 所有变更在 Git 中可回退；若实现暴露规则或 Schema 与 Active 文档冲突，停止并保留已验证的契约/文档状态，先请求负责人决策。

## 11. 进度

- [x] Coding Ready 证据与目标文件核对
- [x] TEST-IDN-004 定义补齐
- [x] 负责人 Spec Review 与开始实施授权（2026-10-02）
- [x] Backend、Web 与定向自动化验证；核验现有 Client 并确认重生成稳定
- [x] Java 全量 `clean verify` 771/771，0 failure/error/skip，JAR 生成；最终微调后定向 Java 6/6 与 Web 全量 191/191 通过；最终差异复核、`git diff --check` 通过
- [x] 2026-10-02 负责人确认 C07 验收通过；C07 关闭
- [x] 同步 B02/P016/CURRENT/索引/CHANGELOG；C08 Deferred，转入 Phase 4 C03 Spec 解阻

## 12. 发现与意外

- `SecurityConfig` 中 `/api/v1/owner-accounts/**` 对 GET 同时授权 ROLE-001/002/003；统计路径若不设更精确规则，会超出已批准 PAGE-ADM-005 权限。`OwnerAccountsPage.vue` 现有 `canManage` 又仅含 ROLE-001；统计若沿用它会漏掉 ROLE-002。两项均纳入实施与 TEST-IDN-004。
- Quality v1.4.18 仅在 AC 映射和变更记录中引用 TEST-IDN-004，缺少 §9 详细断言；已在 v1.4.19 补齐。

## 13. 决策日志

- 2026-10-02：只读统计不新增实体/Migration；角色规则在统计路径精确匹配且优先于通配规则；理由是现有读取通配路由包含 ROLE-003，而批准需求仅 ROLE-001/002。该实现细节不改变产品规则。
- 2026-10-02：负责人回复“通过review开始编码”，记录 Spec Review 通过和实施授权，状态转 Active。

## 14. 结果与复盘

自动化实现、Java 全量门禁、最终差异 Review 和负责人功能/视觉验收均通过。全量 Java `clean verify` 771/771，最终微调后定向 Java 6/6；Web 191/191 且 typecheck/lint/build 通过。C07 已关闭；C08 Deferred，B02 保持打开，下一项为 Phase 4 C03 Spec 解阻。

## 15. 修订记录

- 2026-10-02：创建 Review 版；记录 C07 已核实的 Active 事实、精确实现路径、角色通配风险、测试方案与编码前门槛（v0.1.0）。
- 2026-10-02：负责人批准 Spec 并授权开始编码；计划转 Active，启动 C07 Phase 3 实施（v0.2.0）。
- 2026-10-02：完成 Backend、Web 实现；Client operation 已在 HEAD，重生成稳定且无产物差异；定向 Java 6 项与 Web 191 项通过，OpenAPI 有效、Web typecheck/lint/build 通过；等待 Java 全量门禁及负责人功能/视觉验收（v0.2.0）。
- 2026-10-02：Java `clean verify` 771/771、0 failure/error/skip，JAR 生成；最终差异检查修正 Mapper 参数为 UUID 并按统计卡片可见权限适配四/五列布局，之后 Java 定向 6/6、Web 191/191、`git diff --check` 通过；负责人功能/视觉验收待执行（v0.3.0）。
- 2026-10-02：负责人确认 C07 功能/视觉验收通过，C07 关闭；C08 仍 Deferred，下一项为 Phase 4 C03 Spec 解阻；计划归档（v0.4.0）。
