---
title: P016 B03 04.b 台账最近编辑时间实施计划
plan_id: P016-B03-04B
status: Archived
version: 0.1.2
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-10-07
last_updated: 2026-10-07
scope:
  - B03 Phase 3 第 1 项：在 PAGE-ADM-002 展示可信台账记录的最近编辑时间
  - 实现前端、后端、权限和 no-op/并发规则，不新增数据库结构
out_of_scope:
  - 入住率、楼栋/房屋分类统计（Deferred）
  - 联系人/绑定/业主账号活动、编辑历史、操作者/来源追踪
  - B03 05.b、18、19.b 与 B04 并行工作
entry_gate: 04.b Spec Review 通过、Active 文档和契约同步、Coding Readiness=Ready、负责人单独编码授权
---

# P016 B03 04.b 台账最近编辑时间实施计划

## 1. 目标与最终结果

ROLE-001/002 在社区台账页看到当前可信 Tenant/Community 下 Community、Building、PropertyUnit 台账记录 `updatedAt` 的最大值。手工与导入造成的新增/实际字段变化计入；no-op、联系人、绑定和业主账号活动不计入。时间以 API 的 ISO 8601 UTC 返回，页面按 Asia/Shanghai 显示；查询失败显示 unavailable 且可重试。此计划是实施准备，不构成编码授权。

## 2. 当前工作区状态

- 本计划建立时：B03 10.b/10.c 和分页缺陷已有未提交改动；B04 需求文档、OpenAPI、Client 等并行改动也在工作区。实施前再次核对 `git status --short` 与目标文件 diff，不覆盖并行变更。
- 04.b Child Spec 已经 Spec Review 通过并达 Design Ready；PRD FR-ADM-013/AC-052、PAGE-ADM-002、OpenAPI `getCommunityLastEdit`、Client、Quality、Traceability 已同步。
- Coding Readiness 当前结论与编码授权状态写回本计划 §8；即使 Ready，仍需负责人单独授权才能编码。

## 3. 工作范围与明确不包含内容

**包括：** 台账聚合读取 API、精确权限 matcher、手工更新路径 no-op 处理、前端时间卡片和失败重试、对应 API/页面/权限/租户/并发测试及文档收口。

**不包括：** Migration/新列/索引；改变导入状态机；联系人运营字段；入住率/分类统计；编辑历史、操作者、来源或审计查询；其他 Batch 的端点、代码或文档语义。

## 4. 权威来源

- `docs/02-v1-prd.md`：FR-ADM-013、AC-052。
- `docs/03-product-design.md`：PAGE-ADM-002 最近编辑时间卡片、角色与错误状态。
- `docs/04-domain-model.md`：现有 Community、Building、PropertyUnit 及可信 Tenant/Community 边界；无新实体或状态。
- `docs/05-system-design.md`：可信 Session 上下文、RLS、ISO 8601 UTC 与 Asia/Shanghai 展示约定。
- `docs/06-api-contract.yaml`：`getCommunityLastEdit` / `CommunityLastEditResponse`。
- `docs/08-quality-spec.md`：TEST-PROP-001、TEST-SEC-014、TEST-CON-006、TEST-UAT-004。
- `docs/traceability-matrix.md`：FR-ADM-013 → AC-052 / `getCommunityLastEdit` / 测试映射。
- `tasks/P016-B03-04b-ledger-occupancy-and-updates.md`：已 Review 的实施规则、文件清单与验收。

## 5. 目标文件与模块

- `apps/server/src/main/java/com/propertyagent/server/property/controller/PropertyLedgerController.java`
- `apps/server/src/main/java/com/propertyagent/server/property/application/PropertyLedgerApplicationService.java`
- `apps/server/src/main/java/com/propertyagent/server/property/repository/PropertyLedgerRepository.java`（若需增加聚合读取）
- `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`（精确 GET matcher 必须先于更宽规则）
- `apps/server/src/test/java/com/propertyagent/server/property/PropertyLedgerIntegrationTest.java`
- `apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java`
- `apps/web/src/admin/community/CommunityLedgerPage.vue`
- `apps/web/src/__tests__/community-ledger.spec.ts`（或实施前确认的对应页面测试文件）
- 生成文件仅通过 `npm run generate:client` 更新：`packages/api-client/src/generated/{types.gen.ts,sdk.gen.ts,index.ts}`。

## 6. 关键实现约束

- API：`GET /api/v1/community/last-edit`，operationId `getCommunityLastEdit`，200 仅返回 `lastEditedAt`；ROLE-001/002 可读，未认证 401，ROLE-003/004 403。
- 服务端 Tenant/Community 只从可信认证上下文取得，不接受客户端范围参数；聚合仅读三类既有台账记录。
- `updateCommunity`、`updateBuilding` 同值 no-op 跳过 UPDATE，不刷新 `updatedAt`。
- `updateUnit` 同值 no-op 仍执行带读取 version 条件的 UPDATE，SET 不包含 `updated_at`/`updated_by`；成功按现有机制递增 version、时间不变，并发修改仍返回 409 `VERSION_CONFLICT`。
- 手工新增、手工实际变更、导入新增与实际字段更新各自取记录实际写入的 `updatedAt`；无变化重复导入不刷新。
- 页面只呈现批准字段与本地化时间；loading/unavailable/重试明确；不能以 0、旧值或当前客户端时间伪装查询失败。
- 不新增 Migration、生产依赖、Agent 工具或审计副作用。

## 7. 里程碑与实施顺序

1. 重新确认 Coding Readiness、授权、Git 状态和并行 diff；JDK 17 环境确认。
2. 后端先完成聚合读取与 matcher，再改写路径 no-op 规则；复用现有可信 Tenant/Community 和 repository 边界。
3. 扩展后端集成测试：聚合来源/最大值、创建与修改、no-op、导入变化与重复、`updateUnit` no-op 并发 409、失败与角色/租户隔离。
4. 页面使用生成 Client 接线，实现加载、成功、错误/不可用和重试；补页面测试。
5. 运行针对性 Java/Web 检查，再按 Quality/仓库命令执行适用全量门禁；逐项记录真实结果。
6. 更新本计划、Child/Batch Spec、Roadmap、`docs/CURRENT.md`、Quality/Traceability；负责人完成隔离环境功能/视觉验收后才收口本 Candidate。

## 8. 编码或实施就绪门禁

- [x] 需求与页面事实来自 Active PRD/Product Design。
- [x] 领域对象、无 Migration 边界和可信 Tenant/Community 事实明确。
- [x] OpenAPI、生成 Client、Quality、Traceability 已同步；OpenAPI `check:openapi` 成功，Client 连续生成 SHA-256 一致（2026-10-07）。
- [x] 任务级 Spec Review 通过，no-op/乐观锁规则经负责人短复核。
- [x] 本 ExecPlan 已创建，修改范围、顺序、验证与恢复要求明确。
- [x] Coding Readiness 最终核查：Ready。Active 产品事实、领域约束、OpenAPI/Client、Quality/Traceability、验收/测试责任与 ExecPlan 均齐备，无未解决 Blocking。
- [x] 负责人单独授权编码（2026-10-07，仅限 04.b；授权链与退回修正见 §12/§16）。

**当前状态：已完成并计交付（2026-10-07）。** 实施含一轮退回修正（Java 全量 902/902）；隔离环境验收完整通过——HTTP 验证步骤 1/2/3/5 与服务端失败响应验证 + 负责人浏览器页面确认（不可用态/重试/恢复显示）。

## 9. 变更传播规则

产品行为以 PRD 为源，页面交互以 Product Design 为源，HTTP 字段以 OpenAPI 为源，测试责任以 Quality 为源，映射以 Traceability 为源。编码中若发现稳定文档与现状冲突，先停止相关变更并记录证据、请求负责人决策；不因实施方便猜测产品语义。

## 10. 验证与人工验收方案

- 契约：`npm run check:openapi` 与生成 Client 确定性核对；当前 OpenAPI 检查已通过（69 条既有 warning）。
- Java：PropertyLedger 与 SecurityIsolation 定向集成测试；按仓库门禁执行 Maven `verify`。
- Web：目标页面测试、typecheck、lint、build 和相关视觉契约回归。
- 隔离环境：按 TEST-UAT-004 验证 ROLE-001/002 显示时间和上海时区、查询故障 unavailable/重试、ROLE-003/004 不展示且 API 403；另验证最近时间确实随获准写入变化。
- 不触碰常驻演示库；需要数据库验证时使用 Testcontainers 或一次性隔离库。

## 11. 风险与恢复方式

- 并行 B04/既有 B03 未提交内容：实施前逐文件比较基线和 diff，仅做目标 hunk；禁止 `git reset`、整树暂存或覆盖生成产物。
- `updateUnit` no-op 若跳过 UPDATE 会丢失乐观锁检测：必须保留条件 UPDATE，并用并发 409 测试证明。
- 聚合若使用客户端 Tenant/Community 或未设置 RLS 上下文会越权：只读取可信上下文并做跨 Tenant/Community 负向测试。
- Client 生成必须从最新契约开始；若生成结果含无关并行契约变更，先保留现状、核对生成前状态并精确处理，不回滚其他团队改动。
- 恢复时按契约、后端、前端、测试顺序继续；已通过步骤不重复改写，所有失败门禁如实记录。

## 12. 进度

- [x] 2026-10-07：OpenAPI、Client、Quality、Traceability 同步；OpenAPI 校验有效，Client 连续生成哈希一致。
- [x] 2026-10-07：核对已有 SecurityConfig、台账写路径和页面接线范围，确认实施需要精确 matcher 与三个手工更新 no-op 改造。
- [x] 2026-10-07：完成 Coding Readiness 评估，结论 Ready；编码单独授权仍待负责人明确指示。
- [x] 2026-10-07：负责人单独授权编码（仅限 04.b）；实施前复核确认台账 `updatedAt` 仍零读消费者、零契约暴露、既有测试零断言。
- [x] 2026-10-07：负责人代码核查退回（no-op 响应滞后版本、并发测试 RLS 假阳性、缺跨 Tenant 负向、文档过期措辞）；同日修正并重跑：定向 35/35、Java 全量 902/902 BUILD SUCCESS；新增 `PropertyLedgerApplicationServiceTest` 4 项。
- [x] 2026-10-07：编码与自动验证完成：后端聚合端点/精确 matcher/三方法 no-op、前端卡片四态、新增 Java 7 项与 Web 4 项测试；Java 全量 897/897，Web 253/254（唯一失败为既有 P012 旧 Token 断言）、typecheck/lint/build 通过；证据 `evidence/P016-B03-04b-evidence.md`。
- [x] 2026-10-07：负责人委托 agent 完成隔离环境真实 HTTP 验证（步骤 1/2/3/5 通过；步骤 4 服务端 500 已验证但错误体为 Tomcat HTML 非 Problem Details，全局缺口待决策；首轮 599 计通过口径作废）。
- [x] 2026-10-07：负责人浏览器手动确认页面通过（不可用态/重试/恢复显示）——TEST-UAT-004 完整通过，04.b 交付。

## 13. 发现与意外

- 现有 SecurityConfig 对 `/api/v1/community` 使用精确 matcher；新 `/community/last-edit` 必须增加更精确的 GET 角色 matcher，不能依赖泛化认证规则。
- 现有页面读取 `getCommunity`、楼栋和房屋列表；最近编辑字段尚未接线。
- 工作区含 B04 契约/Client 等并行修改；此次生成后与现行 OpenAPI 连续两次一致，实施阶段继续逐文件保护这些改动。
- 实施中：直接调用导入 upsert 的测试需在事务内以 `set_config` 设置 RLS 可信上下文（与 ToolPipeline/Billing 同机制），否则 SELECT 空、误判新建且 INSERT 被 FORCE RLS 拒绝（首次运行即暴露，已修）。
- `updateUnit` no-op 采用"仅含 id+version 的干净实体"执行 `updateById`：MyBatis-Plus 乐观锁拦截器生成 `SET version=读取值+1 WHERE version=读取值`，天然不含 `updated_at`/`updated_by`；整实体写回会把读出的时间原值放回 SET，不采用。

## 14. 决策日志

- 2026-10-05：负责人批准 FR-ADM-013/AC-052 窄范围及 D1–D6；详情见 04.b Child Spec。
- 2026-10-05：负责人确认 `updateUnit` no-op 仍执行带版本条件的 UPDATE，不刷时间；community/building no-op 跳过 UPDATE。
- 2026-10-07：负责人要求按 API 契约规范定名；确定 `GET /api/v1/community/last-edit` / `getCommunityLastEdit`，响应仅 `lastEditedAt`。
- 2026-10-07：编码仍未授权；本计划仅完成到 Coding Readiness/实施准备。

## 15. 结果与复盘

- 2026-10-07：编码与自动验证完成（未提交）。接口行为与契约一致：200 仅返回 `lastEditedAt`（ISO 8601 UTC）；ROLE-001/002 可读、ROLE-003/004 403、未认证 401；范围只取可信上下文。no-op 语义经自动化验证：community/building 同值跳过写入；unit 同值版本递增且时间不变，过期版本影响 0 行（并发 409 保留）。导入 upsert 无变化不刷新、实际更新/新增刷新，与既有实现一致未改代码。
- 2026-10-07 退回修正轮：no-op 成功后响应 version 同步为库内新版本（服务层+集成双向断言）；并发验证改为事务内 set_config + 双连接确定性方案（READ COMMITTED 与应用一致，0 行只能来自版本条件）；`SecurityIsolationIntegrationTest` 补 2031 哨兵跨 Tenant 负向断言；文档过期措辞改历史记录。修正后 Java 全量 902/902；前端未改动沿用首轮 Web 记录。
- 遗留：负责人隔离环境验收（TEST-UAT-004）待执行；验收前 04.b 不计交付。

## 16. 修订记录

- 2026-10-07：创建实施计划，登记契约/质量/追踪同步、目标模块、验收范围及编码前门禁；不含业务代码修改。
- 2026-10-07：负责人授权编码后实施完成并记录验证证据；等待隔离环境人工验收。
- 2026-10-07：按负责人代码核查退回修正（响应版本同步、并发验证去 RLS 假阳性、隔离负向补齐、文档历史化）；验证升级至 Java 全量 902/902。
- 2026-10-07：复核确认代码无新阻塞；对齐 §8 当前状态与门禁勾选（实施完成、待隔离环境验收 TEST-UAT-004）。
- 2026-10-07：隔离环境验收 10/10 通过，04.b 收口；页面视觉抽查由负责人在演示环境自行复核。
- 2026-10-07：负责人复核确认 HTTP 验证口径修正（599 不计通过）；补充停库 60 秒真实服务端 500 专项验证，发现错误体为 Tomcat HTML 非 Problem Details（全局异常处理缺口，登记待决策）与前端无请求超时（挂起时页面停留 loading，登记待决策）。
- 2026-10-07：负责人页面检查通过，TEST-UAT-004 完整通过，04.b 计交付；B03 剩余 Deferred（05.b/18/19.b）不计交付。
- 待决策（另行登记，不阻塞 04.b）：①全局异常处理对基础设施异常返回 Tomcat HTML 非 Problem Details（影响所有 API，含 Spring Session JDBC filter 路径）；②前端 API 请求无统一超时（挂起时页面停留 loading）。

## 17. 归档说明

- 2026-10-07：随 B03 批次关闭归档至 `docs/plans/completed/`。04.b 已交付并经隔离环境验收（TEST-UAT-004 完整通过）；遗留的 API 韧性事项见 `tasks/P016-API-RES-api-resilience.md`（不在本 ExecPlan 范围）。
