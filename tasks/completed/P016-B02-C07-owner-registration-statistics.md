# 任务级 Child Spec：P016-B02-C07 业主账号本周新增统计
> 状态：已完成 | 2026-10-02

> 业务口径已获负责人确认，C04 前置已验收。负责人于 2026-10-02 通过 Spec Review 并授权开始编码，之后确认 C07 功能/视觉验收通过；C07 已关闭，B02 仍未关闭。

## 目标、范围与关联

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](../P016-B02-identity-and-operations-audit.md) / Phase 3 第二项（W2）/ P014-API-06.d、FR-ADM-011（依赖 FR-ADM-006 的 OwnerAccount 实体）。
- **目标：** 在业主账号管理页提供可复核的本周新增账号汇总，不泄露账号明细。
- **当前事实：** `OwnerAccount` Java 实体有 `createdAt`；V6 的 `owner_account.created_at` 为 `NOT NULL DEFAULT now()`；当前 `OwnerAccountResponse` 不包含该字段；没有注册/新增统计 operation。手工创建路径和导入确认路径都能创建 OwnerAccount；PRD 未将首次登录/激活定义为注册。
- **Out of Scope：** 推断注册转化率、微信绑定率、未激活用户定义或渠道漏斗；复制/回填未经确认的历史事件。

## 已确认业务与安全语义

| 项目 | 已确认事实 / 不适用 | 待决问题与解阻条件 |
|---|---|---|
| Actor / 数据域 | ROLE-001/002 可查看汇总；Tenant/Community 必须来自可信服务端上下文；不提供账号明细 | 无；复用既有 `PAGE-ADM-005` 角色域 |
| 指标与时间 | “本周新增”定义为 `OwnerAccount.createdAt` 账号创建；手工创建与导入确认均计入；首次激活/微信绑定不另计；停用账号仍按创建事实计数 | 无；服务端统一 `asOf`，区间 `[Asia/Shanghai 本周周一 00:00, asOf)` |
| 字段 / Schema | V6 已定义 `created_at NOT NULL DEFAULT now()`，实体也映射 `createdAt`；响应未暴露该值 | 实际部署数据约束和查询计划在实施前核验；是否新增索引按查询计划评估，不能预设需要 Migration |
| 状态 / 并发 / 幂等 | 预期只读统计 | 不新增状态/写入；若查询由多个来源合并，明确一致性时点 |
| 错误/空值 | 无符合账号返回 0；查询失败返回不可用，不能伪装为 0 | 无 |
| 审计/Agent | 只读汇总，不新增 Agent 行为、业务写入或审计副作用 | 不适用 |

## 已确认规则（负责人 2026-09-30 授权采用推荐方案）

1. 将“新增账号”定义为 `OwnerAccount.createdAt` 对应的账号记录创建；手工创建与导入确认创建的账号都计入，因为两者都创建同一 OwnerAccount 实体。首次激活与微信身份绑定不是创建时间，不计作注册。
2. 将“本周新增”定义为当前 Asia/Shanghai 自然周（周一 00:00 含至下周一 00:00 不含），以单次请求 `asOf` 固定边界；停用账号仍计入其创建周，因为停用不抹除创建事实。
3. 沿用 `PAGE-ADM-005` 现有 ROLE-001/002 页面权限，只返回社区范围汇总数，不扩展为账号明细。无记录返回 0；查询失败呈现不可用，不伪装为 0。

如未来需求改为按首次激活或排除导入统计，必须先建立对应权威业务事实并重新 Review；本 Spec 不推断或回填该数据。

## 作者六维 Spec Review（2026-09-30；不替代负责人 Review）

| 维度 | 评级 | 复核结论 |
|---|---|---|
| 假设合理性 | ✅ | 创建事实对应既有 `OwnerAccount.createdAt`；手工与导入路径创建同一账号实体。激活和微信身份明确排除。 |
| 逻辑缝隙 | ✅ | 时间使用同一 `asOf` 和上海自然周左闭右开区间；按当前 Tenant/Community 中唯一 OwnerAccount 记录计数；停用不回溯；不混入导入行、联系人或房屋绑定数量。 |
| 文件清单 | ✅ | Active PRD/Product Design/OpenAPI/Quality/Traceability 已更新；候选实施文件在下方列明，代码路径须在 Coding Ready 核查时复验。 |
| 执行顺序 | ✅ | 已按产品事实 → OpenAPI → Client → Backend → Frontend → Test 更新设计；仍按 P016 先完成 C04 再实施 C07。 |
| 验收标准 | ✅ | AC-039 明确边界样本、来源、停用、角色、Tenant、合法零值、失败不可用和汇总不含明细，可自动判定。 |
| 风险识别 | ✅ | 未把首次登录、激活或微信关联推断为注册；未承诺无需 Migration；明确统计失败不能伪装成 0，也不返回账号明细。剩余部署数据/查询计划核验是实现前检查，不是产品规则 Blocker。 |

**作者六维 Review 结论：Ready / Design Ready。** 负责人已授权采用上述口径并完成 Active 文档传播。C04 前置依赖已完成。2026-10-02 技术就绪核查发现并补齐安全规则文件、测试用例定义和精确实施文件清单，详见下文；当前仍待负责人 Spec Review。

## 契约、测试与放行

- **依赖文档：** FR-ADM-011/PAGE-ADM-005、OpenAPI、Quality 与 Traceability 已按确认规则同步；Domain Model/System Design 无实体或架构变化。
- **编码实现结果：** 经核对，生成 Client 已包含 `getOwnerAccountStatistics` 且文件与 HEAD 一致；按既有命令重生成后稳定。新增只读后端聚合端点和页面统计卡片。服务端一次取得 `asOf`，按上海自然周一取起点；SQL 同时限制上下文 Tenant/Community 和 `[weekStart, asOf)`，不按账号状态过滤。统计精确角色 matcher 在通配规则前，ROLE-003/004 拒绝。统计卡片仅 ROLE-001/002 可见；ROLE-003 原账号概览保留；查询异常独立显示不可用。
- **精确实施文件清单：**
  - OpenAPI：`docs/06-api-contract.yaml` 已有 GET `/owner-accounts/statistics`、`getOwnerAccountStatistics`、ROLE-001/002、无客户端筛选参数及三个汇总响应字段；实施先复核契约，再生成 Client。
  - 生成 Client：`packages/api-client/src/generated/sdk.gen.ts`、`packages/api-client/src/generated/types.gen.ts`、`packages/api-client/src/generated/index.ts`；按仓库既有生成命令更新，不手写生成文件。
  - Backend：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`、`identity/controller/OwnerAccountController.java`、`identity/application/OwnerAccountApplicationService.java`、`identity/repository/OwnerAccountRepository.java`、`identity/repository/OwnerAccountRepositoryImpl.java`、`identity/repository/OwnerAccountMapper.java`；新增 `identity/dto/OwnerAccountStatisticsResponse.java`。聚合查询显式同时使用上下文 `tenantId`/`communityId`，并保留 RLS 限制；使用单次服务端 `asOf` 计算 `[weekStart, asOf)`，停用状态不参与过滤。
  - 安全规则：`SecurityConfig` 当前 GET `/api/v1/owner-accounts/**` 允许 ROLE-001/002/003。新增精确 GET `/api/v1/owner-accounts/statistics` 的 ROLE-001/002 matcher，且必须放在该通配 matcher 前；不能依赖前端隐藏卡片代替服务端授权。
  - Web：`apps/web/src/admin/owner/OwnerAccountsPage.vue` 复用现有 `PrototypeStatGrid`/`summaryStats` 增加统计卡片，统计单独维护 loading/success/unavailable 状态，失败不覆盖列表状态，重新加载/进入页面可再次查询。卡片对 ROLE-001 和 ROLE-002 均可见，不得套用当前只供 ROLE-001 操作列使用的 `canManage` 门禁；按 PAGE-ADM-005 显示 `asOf`、`weekStart` 与合法 0，不显示账号明细。
  - 测试：新增 `apps/server/src/test/java/com/propertyagent/server/identity/OwnerAccountStatisticsIntegrationTest.java` 覆盖端点、SQL 统计与权限/Tenant/Community 隔离；新增 `apps/web/src/__tests__/owner-account-statistics.spec.ts` 覆盖 ROLE-001/002 均能看到卡片、成功、0、失败态、无明细和只读行为。按 TEST-IDN-004 明确断言，复用 `SecurityIsolationIntegrationTest` 现有隔离夹具方式；不把未执行的测试写成通过。
- **数据库：** 不计划新增实体或 Migration。已有 `idx_owner_account_community` 与 RLS；执行时检查聚合查询计划和现有索引效果。只有查询证据显示必要且设计经负责人 Review 后，才另行修订 Spec/ExecPlan 决定 Migration；不能在本任务里临场加索引。
- **契约与错误：** GET `/api/v1/owner-accounts/statistics` 无查询参数；200 返回 `asOf`、上海本周 `weekStart`、`thisWeekCreatedCount`；ROLE-001/002 可用，其他已认证角色 403，未认证 401；聚合失败按 Problem 500，Web 显示 unavailable；重新加载/进入页面可再次查询。响应不得出现 ID、手机号、联系人或账号明细。
- **验证结果（2026-10-02）：** Java 全量 `clean verify` 771/771、0 failure/error/skip，JAR 生成；最终微调后定向 `OwnerAccountStatisticsIntegrationTest` + `OwnerAccountApplicationServiceTest` 6/6；Web 全量 32 文件、191/191，typecheck/lint/build 通过；OpenAPI lint 有效（71 条警告）；Client 二次生成稳定且 `check:client` 通过；`git diff --check` 通过。负责人随后确认 C07 功能/视觉验收通过。
- **负责人验收（2026-10-02）：** 负责人确认 C07 功能/视觉验收通过；本任务关闭。C08 维持 Deferred，B02 下一项按路线进入 Phase 4 C03 Spec 解阻，不自动开始 C03 编码。
- **Phase/计划：** 严格保持 P016 B02 Phase 3 顺序 C04 → C07 → C08。因实施触及 Backend、生成 Client 和 Web 三个模块，已按 `docs/PLANS.md` 准备并获批 ExecPlan：[C07 实施计划](../../docs/plans/completed/P016-B02-C07-owner-registration-statistics-implementation.md)。计划已归档；Client operation 已存在于 HEAD，生成稳定性与 `check:client` 均通过。

## 2026-10-02 Coding Ready 核查与独立 Spec Review

| Coding readiness 项 | 结论 | 证据/处理 |
|---|---|---|
| Active 需求、角色、场景与范围 | ✅ | PRD FR-ADM-011/AC-039、Product Design PAGE-ADM-005 均 Active；计数事实、角色、周边界、异常/空值与 Out of Scope 已确认。 |
| API、数据、状态、副作用 | ✅ | OpenAPI operation/schema 已 Active；实体与 V6 字段已存在；只读、无状态机/审计副作用，Agent 不适用；Tenant/Community 使用可信上下文和 RLS。 |
| 安全实现边界 | ✅（已补入计划） | 发现现有 GET 通配权限含 ROLE-003；Spec 现明确新增精确路由 matcher 且排在通配规则前，并要求负向 403 集成测试。 |
| 页面状态与错误语义 | ✅ | 复用当前 PrototypeStatGrid/summaryStats；统计与列表请求状态隔离；ROLE-001/002 都能看到统计，不复用仅 ROLE-001 的 canManage 操作列门禁；成功、合法 0、loading、unavailable 和重新加载后再查询已明确。 |
| 文件、契约生成与执行顺序 | ✅ | 具体到 Controller、Service、Repository/Mapper、DTO、SecurityConfig、Client SDK/types、页面与两类测试；按 OpenAPI → Client → Backend → Frontend → Test。 |
| 测试与追踪 | ✅ | Traceability FR-ADM-011 行已映射 AC-039/TEST-IDN-004；Quality §9 已补 TEST-IDN-004 的具体边界和断言。 |
| ExecPlan | ✅ | 三模块影响已准备专属 ExecPlan 并提交 Review；负责人通过后转 Active，未提前启动实施。 |
| 未决业务 Blocking | 无 | 当前没有待确认的业务规则、字段、权限或状态语义。 |
| Coding Ready 放行门槛 | ✅ | 负责人于 2026-10-02 回复“通过review开始编码”，Spec Review 与实施授权均完成；B02 整体仍未关闭。 |

**独立六维 Review 结论：Ready（可提交负责人 Review）。** 假设合理性、逻辑链路、文件清单、执行顺序、验收可测试性和风险识别均通过。已修正 Candidate 的追踪编号、补足 `SecurityConfig` 角色覆盖风险和 `TEST-IDN-004` 详细用例定义。

**Coding Ready：Ready。** 负责人已于 2026-10-02 通过 Spec Review 并明确授权编码。定向自动化实现完成；Java 全量门禁和负责人功能/视觉验收尚待完成。B02 仍未关闭。
