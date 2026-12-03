---
title: P016 B04 07.b 会话统计与筛选扩展
plan_id: P016-B04-07B
status: Archived
version: 1.0.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
created_at: 2026-10-04
last_updated: 2026-10-07
related_documents:
  - AGENTS.md
  - docs/PLANS.md
  - docs/CURRENT.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - tasks/P016-B04-customer-service-knowledge.md
  - tasks/P016-B04-07b-conversation-statistics.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/decisions/ADR-021-b04-conversation-statistics-readonly-query.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
---

# P016 B04 07.b 会话统计与筛选扩展

## 1. 目标与最终结果

为客服会话列表补齐可信的全量统计，让 ROLE-001/002 在同一授权范围和显式筛选下看到一致的状态计数、未首响数量、首响中位数/样本数及来源统计。统计按所选上海 `statDate` 的最早 OWNER 入站消息归组；跨日首条人工 STAFF 回复在统一 `asOf` 前发生时回填原日期。Intent 主题在 B04 单独显示不可用，不阻断其他统计。

最终结果包括经负责人确认并 Review 的 API 契约、实现与生成 Client、页面接线、质量用例、追踪映射及负责人验收记录。此 ExecPlan 记录执行顺序，**不授权编码**；编码须待本计划 §8 门禁全部满足并取得该 Phase 单独授权。

## 2. 当前工作区状态

- 2026-10-04：07.b Child Spec 已吸收 D01/D02/D14/D17/D21/D22，业务统计口径已进入 Active PRD、Product Design 与 Quality Spec。
- 2026-10-05：负责人确认独立 `GET /conversations/statistics` 与响应字段集；契约已写入 Active OpenAPI v1.1.35（含 `openCount` 谓词、计数维度正交、`sourceCounts` 全枚举键三个细节），`check:openapi` 通过（既有 69 条 warning 无新增），生成 Client 连续两次 SHA-256 一致；`check:client` 因工作区含 B03 未提交产物改动按其"与 HEAD 无 diff"机制报差异，属脏工作区机制性结果，改用连续生成哈希对比验证。契约 Review 仍未完成。
- `ConversationListPage.vue` 的待处理/人工接管/已解决卡片按当前页 `items` 计算，不能代表全量筛选结果；列表接口自身的 `total` 是全筛选集数量。
- 2026-10-05 Phase 1 定向自动回归：Java 五类测试 57/57（JDK 17 + Testcontainers PostgreSQL 18.4），Web 相关既有测试 12/12；`npm run check:openapi` 通过，报告 69 条 warning。测试尚未覆盖 ROLE-002“本人处理范围”和 PAUSED 列表筛选，Phase 1 负责人验收未完成。
- 独立 Review 曾发现两处列表契约/实现冲突：ROLE-002 无个人指派事实，PAUSED 持久于 `agent_control` 而非 `conversation.control_state`。负责人已通过 D25/D26 明确全客服域角色范围及有效暂停 overlay，并传播至 PRD、Product Design、Domain Model、OpenAPI、Quality、Traceability 与 Child Spec；Coding Readiness 仍须核验可实现的跨模块查询端口和验收证据。
- 2026-10-05：OpenAPI v1.1.36 校验通过，仍为既有 69 条 warning；Client 已按当前契约重新生成，`ConversationControlStateFilter` 与会话响应 `agentPaused` 类型均存在，连续两次生成 SHA-256 一致。未运行 `check:client`（该命令要求生成产物与 Git HEAD 无差异，当前工作区已有 B03/B04 契约与 Client 未提交变更）。
- B04 负责人正式 Review 仍待完成；D15 Nginx 脱敏访问日志配置与样例验证已完成，其他 07.b Coding Readiness 门槛仍开放。
- 2026-10-07：M2 技术方向设计 Review 有条件通过；按负责人采纳的四项修订补充实现约束：快照锚定 `asOf`、回复 `created_at` 上界、禁止无界暂停 ID 物化、负载配置由负责人确认。负责人已确认具体合成测试基准；精确暂停查询形状/SQL 与编码前 EXPLAIN 证据仍开放。k6 P95≤1 秒调整为授权实施后的 M5 门槛。Phase 1 负责人验收、B04 正式 Review 与 Coding Readiness 未完成，不构成 Phase 2 授权。
- 当前工作区有并行任务的未提交改动；修改前后均须保留无关文件，不得据此恢复、重置或覆盖工作区。
- 本计划阶段维护文档、契约生成产物，并按负责人对 D15 的明确授权修改 `infra/nginx/nginx.conf`；未改业务实现、Migration 或测试。该配置授权不构成 Phase 2 业务编码授权。

## 3. 工作范围与明确不包含内容

**范围：**

- 确认统计 API 形态与响应字段；将已确认产品语义落到 OpenAPI，并完成 Spec Review。
- 评估现有 `conversation`/`message` 字段和查询路径能否满足完整统计、统一 `asOf`、权限裁剪和性能要求。
- 达到放行条件后，按单独授权实现服务端统计、生成 Client、页面筛选/加载/错误状态与质量用例。
- 完成自动验证、隔离环境可观察验收、追踪状态更新和 ExecPlan 归档。

**不包含：**

- Intent 写入、枚举冻结或主题统计实现（B04-D22 暂缓）。
- 客服指派、个人排名、消息摘要、Agent 策略修改、检索命中率与 11.b 热门分析。
- 其他 B04 Candidate、数据库 Migration，除非取证发现必要且经单独 Review 与负责人决策。
- 在 Coding Readiness 与单独编码授权前修改业务代码或测试；当前 OpenAPI v1.1.39 与生成 Client 已同步已确认的 D25/D26 语义、asOf 描述澄清及偶数样本中位数规则；其他契约变化仍须按 Active 文档传播规则 Review。

## 4. 权威事实与关键约束

- Active PRD `FR-CS-011`、`BR-034`、`AC-047` 与 Product Design `PAGE-CS-001` 定义统计语义；Quality `TEST-CS-002` 定义最低验证断言；Traceability `FR-CS-011` 当前仍为 Not Ready。
- Cohort 为最早 OWNER 入站 Message 的上海日期 `[statDate 00:00, 次日 00:00)`；没有 OWNER 入站消息的会话不入该日 cohort。各计数反映统一服务端 `asOf` 时状态。无人工 STAFF 回复计入未首响但不进入首响时长样本；跨日回复仅在 `asOf` 前发生时回填原 cohort。
- 统计使用与列表相同的显式 `status`、`controlState`、`keyword` 过滤和当前角色/Tenant/Community 授权范围，不受列表分页影响。按 D25，ROLE-001 为可信 Tenant/Community 全域，ROLE-002 为该范围客服域全量，不按个人指派过滤。按 D26，`controlState=PAUSED` 由适用于会话的客服 Agent/Owner/Conversation 任一 AgentControl scope 的有效 PAUSED 事实决定；`AGENT_ACTIVE`/`HUMAN_TAKEOVER` 按底层状态筛选，会话列表/详情返回底层状态与 `agentPaused`。统计空集计数为 0；首响零样本返回 `null`/0 并显示“暂无样本”；必需统计失败显示 unavailable；Intent 子指标按 D22 独立 unavailable。
- 消息正文、业主明细、客服归属、个人排名不得进入统计响应。`keyword` 不回显、不持久化且不得写入应用或 Nginx 日志；D15 的有效 Nginx 脱敏配置和日志样本核验是放行前置。
- 同一 `asOf` 是响应一致性要求；负责人已同意只读 `REPEATABLE_READ` 方向，2026-10-07 设计 Review 有条件通过。实现必须由建立数据库快照的首个一致性读取锚定唯一数据库 `asOf`，不得用应用层 `now()` 或仅用事务开始时间代替；首响回复等事件须显式满足 `created_at <= asOf`。快照只证明该时点可见的当前事实，不支持从无历史表的数据重建任意过去时点状态。
- **只读组合查询（ADR-021 已定所有权，Coding Readiness 前仍需冻结精确查询形状）：** `customerservice` 专用参数化只读 Mapper 以集合谓词组合 `conversation`、`message`、`agent_control`、Owner 联系人/账号与 Property Unit 的最小事实，完成列表 PAUSED/keyword 过滤、`agentPaused` 计算与全量统计聚合（取代原跨模块端口方向）。不得跨模块访问 Repository/Mapper API/领域对象/DTO，不得将无界 ID/实体装入 Java、截断 ID、逐会话调用 `isPaused` 或先分页再过滤。精确 SQL 形状和 Tenant/Community/RLS 裁剪须在编码前 Review。
- **同一只读快照与唯一 `asOf`（设计方向有条件通过，实现证据仍待）：** Owner/Unit keyword 预查、Conversation 过滤、Message 首响/来源聚合和批量暂停查询须在同一 DataSource/事务管理器、只读 `REPEATABLE_READ` 事务和数据库快照中完成；暂停查询不得使用 `REQUIRES_NEW`、另开连接或远程调用。首个一致性数据库读取同时建立快照并锚定一次 `asOf`，缺省 `statDate` 从该值按 `Asia/Shanghai` 推导，所有事件边界显式使用该值。并发测试须证明提交于快照之后的新消息/暂停事实不会混入本次响应，且回复时间晚于 `asOf` 不计入首响。
- **性能门槛分阶段（测试基准已确认）：** TEST-PERF-001 的 07.b 合成基准为 2,000 个 Conversation/20,000 条 Message，覆盖最近 90 天，其中目标 `statDate` cohort 500 个、其余 1,500 个分布在另 89 天；sender 按全部消息计，channel 按每会话最早 OWNER 入站消息计，状态/controlState/keyword/首响按目标 cohort 计，跨日首响比例按有首响会话计；AgentControl 为 1 条客服 Agent、30 个 Owner、60 个 Conversation PAUSED scope，Owner/Conversation 有 12 个重叠，Agent scope ACTIVE 时去重并集 78、PAUSED 时 500。其余精确比例见 Child Spec §M2 与 Quality §15。该数据仅为测试基准，不代表产品容量。数据构造脚本尚未实现。编码前仍须审查完整统计/筛选 SQL 形状与该数据集上的 `EXPLAIN`，确认无无界 Java 物化；实施获授权后于 M5 用受控 k6 验证 P95≤1 秒。若计划/实测不满足，再提索引或 Migration 并独立 Review。
- **Review/验收证据：** 设计 Review 有条件确认端口依赖方向、同快照方向及性能验证分阶段可行。代码边界复核发现 `agent_control` 与 Owner/Unit 持久事实需数据库内组合，而逐项 Service/ID 列表无法完成全量过滤；负责人已于 2026-10-07 通过 ADR-021 批准 `customerservice` 专用只读组合 Mapper 例外，并将边界写入 System Design §5.2/`coding-conventions.md` §2.2。架构所有权决策已关闭，但精确 pause/keyword SQL、SQL/EXPLAIN、事务/RLS 与唯一 `asOf` 证据仍是 Coding Readiness Blocking；M5 才执行并发用例和 k6。不得把设计 Review 通过或未实施的 k6 结果写成 Coding Ready。
- 若现有实现事实与 Active 文档冲突，先记录并请求负责人决策，不得选择性忽略。

## 5. 目标文件与模块

**文档阶段：**

- `tasks/P016-B04-07b-conversation-statistics.md`
- `tasks/P016-B04-customer-service-knowledge.md`
- `docs/06-api-contract.yaml`
- 必要时更新 `docs/02-v1-prd.md`、`docs/03-product-design.md`、`docs/08-quality-spec.md`、`docs/traceability-matrix.md` 的唯一事实来源（仅当 Review 发现实际不一致时）
- `docs/plans/completed/P016-admin-api-implementation-roadmap.md`、`docs/00-index.md`、`docs/CURRENT.md`
- D15 范围内的 `infra/nginx/nginx.conf`：已按负责人明确授权完成脱敏配置，并以锁定镜像有效配置和带 query 探针的样例日志验证；除发现回归或配置差异外，本计划不再扩大 Nginx 改动范围。

**获得实现授权后：**

- Backend：除 customerservice Controller/Application/Repository/统计响应 DTO 外，还包括 ADR-021 批准的 `customerservice` 专用参数化只读组合 Mapper（组合 `conversation`/`message`/`agent_control`/Owner/Unit 最小事实）；列表/详情 `ConversationSummaryResponse`、`ConversationDetailResponse` 和 `ConversationResponseAssembler` 的 `agentPaused` 组装；最终以设计 Review 和实现 Review 核定文件范围。
- Web：`apps/web/src/admin/customerservice/ConversationListPage.vue` 及必要的统计展示小组件，接入服务端统计并保留筛选、加载、零样本、Intent unavailable、整体失败/重试状态。
- Client：按 Active OpenAPI 生成 `packages/api-client/src/generated/`，不得手工编辑生成产物。
- 自动化与性能：客服集成/统计/暂停筛选与 Tenant/Community 隔离测试（现有 `ConversationIntegrationTest`、`ConversationControlIntegrationTest`、`SecurityIsolationIntegrationTest` 或独立测试类）；Web 客服页面用例；可复现性能数据与查询计划记录。最终文件范围以实际实现 Review 为准。

不预分配 Migration 编号。若方案证明需要新持久化事实，先暂停该实现路径，按 `docs/PLANS.md` §2.1 在 `docs/00-index.md` 登记唯一编号并经负责人 Review。

## 6. 里程碑与执行顺序

1. **M0 契约决策（已完成 2026-10-05）：** 负责人确认独立统计 operation 与 Child Spec 提议的响应字段、秒单位和稳定来源排序规则；契约细节（`openCount` 谓词、维度正交说明、`sourceCounts` 全枚举键）随确认一并冻结。
2. **M1 Active 契约与传播：** 按 M0 结论更新 OpenAPI、错误/安全说明及追踪；只有在产品事实也变化时才改 PRD/Product Design/Quality。运行 OpenAPI 校验并 Review 生成 Client 差异。
3. **M2 设计与编码前就绪 Review：** 2026-10-07 技术方向 Review 有条件通过；07.b 契约/Spec Review 已于 2026-10-07 通过。测试负载配置和 ADR-021 的查询所有权边界已由负责人确认；编码前仍须冻结 pause/keyword 查询形状并审查该基准上的 SQL/EXPLAIN、事务/RLS、唯一 `asOf` 与权限证据。k6 P95≤1 秒移至获授权实施后的 M5。另须完成 B04 正式 Review、Phase 1 负责人验收和 Coding Readiness；各门分别记录，不能以设计 Review 通过代替。
4. **M3 编码放行：** 07.b 独立 Spec Review 已通过；仍须完成 Candidate Coding Readiness 并取得负责人对 Phase 2 的单独编码授权；没有授权则停在本里程碑。
5. **M4 实施：** 服务端按批准契约返回完整聚合；重新生成 Client；页面使用服务端结果，保证筛选变更、加载中、无样本、部分 unavailable 与整体失败状态可区分。
6. **M5 自动验证与 Review：** 按 §10 执行 Java/Web/契约/生成 Client 适用门禁；以负责人确认的负载配置运行受控 k6，验证统计请求 P95≤1 秒；修复问题并完成独立实现 Review。
7. **M6 人工验收与收口：** 在隔离环境完成权限、筛选、跨日 cohort、零样本及错误路径验收；更新追踪、CURRENT、Roadmap 与结果记录后归档计划。不得把自动化通过当作负责人验收。

## 7. 每个里程碑的可验证结果

- M0：✅ 2026-10-05 负责人确认独立 operation 与字段表；无含糊的备选口径（决策日志 §14）。
- M1：当前 Active OpenAPI 定义可被校验，生成 Client 包含 query filter/`agentPaused` 类型差异；Traceability 明确指向 `TEST-CS-002`。
- M2（编码前）：Coding Readiness checklist 中 07.b 项有证据定位；遵循 ADR-021 的只读 Mapper 范围，冻结 pause/keyword 查询形状，证明完整结果集过滤且无 N+1/无界 Java ID 物化；在已确认合成基准上审查候选 SQL 的 `EXPLAIN`；同只读快照、唯一 `asOf` 和 RLS 方案可验证；07.b 契约/Spec Review 已通过，Phase 1、B04 正式 Review 与 D15 证据也须分别记录完成。任何编码前门槛未关闭，保持 Coding Ready：否。
- M3：有明确负责人授权记录，授权范围只包括 B04 Phase 2 / 07.b。
- M4：带不同页码、同一筛选的统计结果一致；页面数字来自统计 API；响应不泄露被禁止字段。
- M5：计划内自动门禁通过，错误场景和权限负例均有测试证据；OpenAPI 与生成 Client 一致；受控 k6 在负责人确认的可复现负载下验证 P95≤1 秒，若未达标则记录已 Review 的优化/Migration 后续门槛。
- M6：负责人在隔离环境确认页面与接口行为；`FR-CS-011` 状态按真实结果更新；ExecPlan 移至 `completed/`，并保持未相关工作区改动不变。

## 8. 编码就绪门禁

进入 M3 前全部满足：

- API operation 形态、请求参数、响应字段/类型/单位、排序与错误语义经负责人确认并写入 Active OpenAPI。
- 07.b 独立 Spec Review 通过，PRD、Product Design、OpenAPI、Quality、Traceability 与 Child Spec 一致；设计方向 Review 不替代 Spec Review。
- P016 Phase 1 既有能力基线已验收；B04 主 Spec 正式 Review 已完成。
- PostgreSQL 查询设计可满足完整筛选结果集、唯一 `asOf`、最早 OWNER 消息与首条人工 STAFF 回复定义；回复事件显式受 `created_at <= asOf` 限制；不承诺重建未持久化的历史状态。
- 批量 pause 端口 API、模块依赖、scope 输入/返回与精确查询形状经独立设计 Review；会话列表仅为当前页取标记，统计在数据库侧过滤/聚合或走有界精确协议；不得无界物化 `pausedConversationIds`、截断结果或使用 N+1。
- 单只读 `REPEATABLE_READ` 快照覆盖 keyword 预查、Conversation/Message 聚合和 pause 查询；所有查询共享同一事务资源，首个一致性读取锚定唯一数据库 `asOf` 与默认 `statDate`，并有事务/RLS/事件边界证据。并发自动化属于获授权实施后的 M5 验收。
- 编码前性能材料记录官方 500/1000/20 NFR 基线与负责人于 2026-10-07 确认的 2,000/20,000 合成基准及全部比例分母，见 Child Spec §M2、Quality §15；在该数据集上提交最终 SQL/查询形状、EXPLAIN、事务与 RLS 证据。M5 在授权实施后运行受控 k6 验证 P95≤1 秒；失败后按独立 Review 决定优化或 Migration。k6 结果不作为编码前置。
- ROLE-001/002 与 Tenant/Community 边界有正负向验收；ROLE-002 不按个人指派过滤；三类适用 AgentControl scope 的 PAUSED 均可筛选，会话项保留底层 `controlState` 并返回 `agentPaused`；无客服个人统计或敏感正文返回。
- `keyword` 不会进入应用/Nginx 日志；D15 的有效 Nginx 配置和脱敏日志样本已验证。
- D25/D26 的 ROLE-002 范围与 PAUSED overlay 语义已传播；实现方案须经 Review 证明列表/统计遵循同一谓词及 Tenant/Community 边界。
- 页面区分全量计数 0、首响零样本、“Intent unavailable”与真实查询失败。
- `TEST-CS-002` 断言和 AC-047 一致；Client 生成策略及执行命令来自仓库当前配置。

任何一项未满足都保持 Coding Ready：否；不得以 ExecPlan 创建、API 草案或 OpenAPI 校验通过替代完整就绪检查。**Coding Ready 与 Phase 2 编码授权分开记录**：本节全部满足后可判 Coding Ready，M3 仍须负责人单独授权才可实施。

## 9. 变更传播规则

- 产品规则以 PRD 为唯一事实来源；页面可见交互传播至 Product Design；HTTP 请求/响应/错误以 OpenAPI 为准；验收断言写 Quality；映射写 Traceability。
- 每次 Active 文档变化更新其自身版本、修订记录及必要引用；只有进度或计划状态变化才更新 Roadmap、`docs/CURRENT.md` 与 `docs/00-index.md`。
- OpenAPI 变更后使用仓库脚本生成 Client，并核对差异；禁止直接改生成代码。
- 不更新与 07.b 无关的其他 B04 Candidate，不将 Intent 暂缓事项重新扩大为门槛。

## 10. 验证与人工验收

**契约阶段：** `npm run check:openapi`；如契约变更，运行 `npm run generate:client` 后检查生成差异。此阶段不运行与文档变更无关的全量测试。

**实现阶段（M3 获授权后）：** 按 `docs/05-system-design.md`、`docs/coding-conventions.md` 和 `package.json` 中当前脚本，至少运行 Java 客服集成用例、Web 定向用例、typecheck/lint/build、`npm run check:openapi`、`npm run check:client`；提交前运行适用的全量验证。执行前再次核对脚本名称及当前工具链。

**行为断言：**

- 相同授权筛选下切换列表页码不改变统计；status/controlState/keyword 变化会刷新统计。
- OWNER 首条消息位于上海日界两侧时，cohort 严格按其上海日期；次日首条人工 STAFF 回复回填原 `statDate`，只计入 `created_at <= asOf` 且快照可见的回复；AGENT 回复不形成首响。
- 无 OWNER 消息的会话不进入 cohort；无 STAFF 首响时未首响数增加、首响样本不增加。
- 空统计计数为 0；首响零样本为 `null`/0 且页面显示“暂无样本”；Intent 单项 unavailable 不影响其余统计；必需查询失败显示整体 unavailable。
- ROLE/Tenant/Community 越权负例被拒绝或裁剪；响应与日志均不含消息正文、业主明细或原始 `keyword`。
- 同一响应只有一个由首个一致性数据库读取锚定的 `asOf`；回复事件满足 `created_at <= asOf`；模拟并发消息/暂停事实时，字段只反映同一快照可见事实，不重建历史状态。

**人工验收：** 在隔离环境以 ROLE-001/002 分别登录，核对日期、筛选、跨日回复、全量卡片、无样本、Intent unavailable、失败重试及角色可见范围；记录操作者、环境、请求/响应摘要（脱敏）和负责人结论。不得使用常驻演示库制造验收数据。

## 11. 风险与恢复方式

- **接口与业务语义已定：** 独立统计 operation、D25 ROLE-002 客服域全量范围和 D26 PAUSED overlay 已冻结进当前 OpenAPI v1.1.39。旧契约冲突已由负责人决策并传播；07.b 契约/Spec Review 已于 2026-10-07 通过；跨模块查询所有权已由 ADR-021 决定，具体查询实现与证据仍待完成。
- **历史数据口径/同时间戳并列：** 查询可能缺稳定首条来源；契约/Spec Review 已确认按 `createdAt` 加不可变 Message ID 排序。若实现事实无法保证唯一，停下请求决策。
- **并发与 `asOf`：** 单独生成时间戳不保证跨查询快照一致；首个一致性读取须同时锚定时间与快照，回复聚合显式限定 `created_at <= asOf`。数据模型无历史状态表，不承诺任意历史时点状态回放。
- **隐私日志：** 锁定镜像主配置默认 `main` 格式包含 `$request` 和 Referer。现已在 `infra/nginx/nginx.conf` 显式用 `property_safe` 覆盖 server 级访问日志，并通过锁定镜像配置检查和带 query 的实际请求样例验证；部署实例须挂载该配置，避免运行时使用旧配置。
- **性能：** 每会话多次消息扫描可能放大查询；编码前冻结暂停与 keyword SQL 形状并审查已确认测试负载上的 EXPLAIN，授权实施后在 M5 运行 k6 P95 门槛。Quality 的 500/1000/20 是基础 NFR；负责人已确认 2,000/20,000 的测试基准、500 条目标 cohort、所有比例分母及 AgentControl 的 12 条跨 scope 重叠（Agent scope 影响按 500 条全量计算）。数据脚本与 SQL/EXPLAIN 仍未完成。若需索引/Migration，先登记编号并独立 Review。
- **并行脏工作区：** 修改前后记录 `git status --short`；只暂存本计划明确的文件，发生冲突时保留两边事实并停止覆盖。
- **恢复：** 文档可用 Git diff 逐文件反向修订；实现若未提交则只撤销本计划确认的文件；已迁移 Schema 仅允许新增 forward-only Migration，不编辑历史 Migration。

### D15 Nginx 脱敏访问日志（负责人批准实施并验证，2026-10-05）

Compose 将 `infra/nginx/nginx.conf` 挂载为 `/etc/nginx/conf.d/default.conf`，由主配置在 `http` 上下文加载。锁定镜像主配置原有 `http` 级 `main` access log 使用 `$request` 和 `$http_referer`；因此 `log_format` 定义在 include 文件的 `http` 上下文，`access_log` 放入实际 `server` 块覆盖继承的默认日志，避免同级新增日志造成双写：

```nginx
log_format property_safe '$time_iso8601 method=$request_method path=$uri status=$status duration=$request_time request_id=$request_id';
```

```nginx
access_log /var/log/nginx/access.log property_safe;
```

`$uri` 为不含 query 的规范化路径。格式不含 `$request`、`$request_uri`、`$args`、`$query_string`、`$http_referer`。按负责人授权更新配置后，使用锁定镜像 `nginx:1.30.4-alpine` 验证：`nginx -t` 成功；`nginx -T` 显示 include 中的安全格式及 server 级覆盖；临时容器向 `/healthz?keyword=07b_log_probe` 发送请求并带 `Referer: https://example.test/07b_referer_probe` 后，容器日志恰有一条安全访问日志：

```text
2026-10-05T10:13:03+00:00 method=GET path=/healthz status=200 duration=0.000 request_id=ac576d680a43907a7ad3216ba9c497c6
```

样例包含方法、无 query 路径、状态、耗时和 32 位请求 ID；探针词、`keyword=`、Referer 均未出现在容器日志中。临时容器已清理。**D15 当前 HTTP 配置与样例验证关闭**；尚未重启常驻 Compose 服务，后续启动/重建时应由其 bind mount 应用此配置。TLS server 仍是注释占位；未来启用时须复制同一 server 级 `access_log` 规则。

## 12. 进度

- [x] 2026-10-04：复核当前实现、Active 产品事实和 Child Spec；确认统计 operation/响应字段仍未冻结。
- [x] 2026-10-04：在 Child Spec 加入独立统计 API 建议稿及显式待确认事项。
- [x] 2026-10-05：负责人确认 API 形态（独立 operation）、字段集、秒单位与并列来源排序规则；契约细节随确认冻结。
- [x] 2026-10-05：契约写入 Active OpenAPI v1.1.35，`check:openapi` 通过，生成 Client 连续 SHA-256 一致；追踪矩阵 FR-CS-011 行与 blocker 同步。
- [x] 2026-10-05：完成 07.b 独立六维 Spec/契约 Review 取证；Phase 1 定向 Java 57/57、Web 12/12，OpenAPI 校验通过；发现两处冲突并登记决策门槛。
- [x] 2026-10-05：负责人确认 D25/D26 并完成 Active 文档传播；OpenAPI 升至 v1.1.36，统计筛选与列表会话行的底层状态/暂停 overlay 契约同步。
- [x] 2026-10-05：OpenAPI 校验通过；重新生成 Client 并核实新 filter/response 类型，连续生成 SHA-256 一致；`git diff --check` 通过。
- [x] 2026-10-05：经负责人明确授权实施 D15 Nginx 脱敏 access log；锁定镜像 `nginx -t`/`nginx -T` 通过，临时容器探针日志仅一条安全格式且不含 query/Referer，临时容器已清理。
- [x] 2026-10-07：按负责人建议将批量 pause 端口、同快照/唯一 `asOf` 与性能验证建议整理进 Child Spec/ExecPlan；仅完成任务文档，不代表设计 Review 通过或编码授权。
- [x] 2026-10-07：完成 M2 技术方向设计 Review（有条件通过）：端口依赖方向、同快照方向与性能分阶段验证可行，附四项实现约束；该结果不代表 Coding Ready。修订后编码前仍需精确暂停查询形状、负责人确认负载配置和 SQL/EXPLAIN 证据；k6 P95≤1 秒转为授权实施后的 M5 门槛，不预批 Migration。
- [x] 2026-10-07：完成 07.b 契约/Spec Review（六维，spec-review 流程）：假设/逻辑/文件清单/顺序/验收/风险全部 ✅；PRD v1.1.30、OpenAPI v1.1.38、Quality v1.4.37、Traceability v1.1.36 口径一致；修正 Child Spec 两处过时 OpenAPI 版本引用；两项建议改进（中位数偶数样本规则、EXPLAIN 通过标准量化）不阻塞，留编码前证据 Review 明确。
- [x] 2026-10-07：按负责人建议落档两项契约/Spec Review 改进：中位数偶数样本取中间两值算术平均并保留小数；EXPLAIN 审查查询计划、隔离条件与无界物化，不预设 planner cost 阈值，P95 归 M5；同步 PRD v1.1.31、OpenAPI v1.1.39、Quality v1.4.38。
- [x] 2026-10-07：负责人确认无脱敏代表性数据时采用测试用合成数据路径；2,000 Conversation/20,000 Message、500 条目标 cohort、sender/channel/state/controlState/keyword/首响的分母与比例，以及 AgentControl 1/30/60 scope 和 12 条 OWNER/CONVERSATION 重叠均已确认，详见 Child Spec §M2 与 Quality §15。此基准不代表产品容量承诺。
- [x] 2026-10-07：负责人通过 ADR-021 批准 07.b 专用只读组合 Mapper 边界，并同步 System Design §5.2 与编码约定 §2.2；不含编码、Migration、索引或其他 Candidate 扩用授权。
- [x] 2026-10-07：按 ADR-021 冻结 pause/keyword/统计精确查询形状，在确认的合成负载（2,000 会话/20,000 消息）上完成 EXPLAIN (ANALYZE, BUFFERS) 取证（统计 4.26/5.10ms、列表 count 3.15ms、分页 0.13ms，对 P95 1s 约 200 倍余量）；FORCE RLS 三态、REPEATABLE READ 快照（快照外插入不可见）、statement_timestamp() asOf 锚定、percentile_cont 偶数样本算术平均均验证通过；证据见 evidence/P016-B04-07b-evidence.md；隔离容器已清理。
- [x] 2026-10-07：负责人拍板通过三道门槛：B04 正式 Review、Phase 1 负责人验收、完整 Coding Readiness；07.b Coding Ready=是，剩余唯一门槛为 Phase 2 单独编码授权。
- [x] 2026-10-07：负责人授权 Phase 2 编码；M4 实施完成（ADR-021 只读组合 Mapper + 统计/列表/详情接线 + Web 统计卡片 + 测试：Java 统计 8/8、回归 42/42、Web 8/8）。
- [x] 2026-10-08：M5 完成：k6 0.57.0 实测五场景 P95 全部 ≤43.55ms（阈值 1s，17,530 请求 checks 100%）；真实 HTTP 七场景验证通过（口径/PAUSED/keyword/缺省日期/历史 cohort/agentPaused/权限矩阵）；独立实现 Review（❌3/⚠️7/💡5）修复后 14/15 关闭（⚠️-7 escapeLike 收敛登记遗留），统计测试 13/13、回归 42/42、Web 11/11；证据 evidence/P016-B04-07b-m5-evidence.md。
- [x] 2026-10-08：M6 负责人决定豁免页面视觉/交互人工验收（P013/P014 验收豁免先例），以 M5 真实 HTTP 七场景验证与全量自动化证据替代；如实记录豁免，不记为验收通过。遗留风险：日期选择器与来源分布新增 UI 未经人眼渲染核验，发现问题可重开 07.b。07.b 收口归档。

**遗留登记（不阻塞 M6）：** ⚠️-7 `escapeLike` 转义逻辑在 4 处重复（ConversationApplicationService 新增 1 处、既有 3 处分属 customerservice/identity/property），收敛到 shared 工具类需改两个他模块既有文件；Reviewer 认可作为遗留，建议随 B04 后续技术债或公共工具整理批次处理。
- [x] 2026-10-07：完整 Coding Readiness 达成（契约/Spec Review、M2 Review、ADR-021、编码前证据、B04 正式 Review、Phase 1 验收全部闭合）。
- [ ] 按授权实施、自动验证、独立实现 Review 与负责人隔离环境验收。
- [x] 2026-10-08：同步追踪与当前状态，07.b 收口归档（M0 契约决策 → M2 设计 → 编码前证据 → M4 实施 → M5 验证/Review 修复 → M6 豁免收口）。

## 13. 发现与意外

- 现有列表 `total` 是完整匹配数量，但页面待处理/接管/已解决卡片由当前页 `items` 计算；不得以现有 `total` 或当前页数据伪造全量统计。
- 现有仓库存在 `/work-orders/statistics`、`/owner-accounts/statistics` 独立统计接口先例，支持独立 operation 作为候选方案，但先例本身不构成业务/API 决策。
- Intent 表没有 Java 写入路径且枚举未冻结；D22 已将 Intent 主题统计从 B04 范围明确暂缓，不再阻断其他统计。
- D15 取证确认默认 `main` access log 会记录完整 request line 和 Referer；负责人随后批准仅修改 Nginx 配置。
- 2026-10-05：按授权修改 `infra/nginx/nginx.conf` 并完成锁定镜像、有效配置及样例日志验证；配置与样例验证完成，常驻 Compose 服务未重启，详见 §11。
- 2026-10-05 取证：`listConversations` 契约将 ROLE-002 描述为“本人处理范围”，代码查询只按可信 Tenant/Community 与筛选裁剪，当前无客服个人指派事实；须由负责人决定统一口径。
- 2026-10-05 取证：OpenAPI 将 PAUSED 纳入 `ConversationControlState`；V10 与 Domain Model 将 PAUSED 作为 `agent_control` 叠加事实，列表 Repository 却用 `conversation.control_state = 'PAUSED'` 过滤。现有 Java 57/57、Web 12/12 均未覆盖该冲突。
- **2026-10-07 M2 独立设计 Review 发现 1（实现约束）：** `asOf` 若取应用 `now()`/事务开始时间，可能早于 REPEATABLE READ 快照建立；首个一致性数据库读取须同时锚定快照和唯一数据库 `asOf`，聚合 SQL 显式带 `created_at <= asOf`，不得依赖时间/快照建立的巧合。没有历史状态表时不支持任意历史状态重建。
- **M2 发现 2（既有缺陷，顺手修）：** 现有 `listConversations` 的 `countForStaff`/`pageForStaff` 两次独立查询在默认 READ COMMITTED 下存在不一致窗口（并发新消息/状态变更时 `total` 与 `items` 漂移）；D26 本批须改列表编排（加 `agentPaused`），应将列表编排一并纳入 REPEATABLE_READ 事务，与统计同源解决。
- **M2 发现 3（设计修正）：** 500 户 NFR 不能推出 Conversation 数或 `pausedConversationIds` 有界；Owner scope 数也不能约束 Agent/Conversation scope 数。统计不得把全量暂停 Conversation ID 无界装入 Java，也不得截断；应以数据库侧过滤/聚合或经 Review 的有界精确协议处理。列表只需为当前页批量取暂停标记。
- **M2 发现 4（实现约束）：** `TenantSqlInterceptor` 仅在活动事务注入 RLS GUC（`set_config(..., true)` 事务局部），无事务查询会被 FORCE RLS 裁成 0 行；统计/列表编排必须显式 `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)`，且 pause 端口不得 `REQUIRES_NEW`（拦截器注释已警告该场景会清空上下文）。
- 当前工作区含 B03 与其他既有并行变更；不得把它们纳入本计划结果或覆盖。

## 14. 决策日志

| 日期 | 决策 | 理由 | 状态 |
|---|---|---|---|
| 2026-10-04 | 建议独立 `GET /conversations/statistics`，与列表共享过滤语义，不接分页参数 | 统计不依赖分页；避免将全量聚合结果重复放入每页列表响应；仓库有独立统计端点先例 | 负责人已确认（2026-10-05） |
| 2026-10-04 | 候选响应为显式计数、首响中位数秒/样本数、来源计数、`statDate`/`timeZone`/`asOf` 与 D22 unavailable | 便于按已确认验收语义进行类型化契约和 UI 状态区分 | 负责人已确认（2026-10-05） |
| 2026-10-05 | 契约按确认冻结进 OpenAPI v1.1.35，并补齐三个细节：`openCount` 仅 `status=OPEN`、接管计数与 status 正交且加和不承诺等于 `totalCount`、`sourceCounts` 显式全枚举键 | 消除契约 Review 阶段歧义；与列表页现有卡片口径对齐；防止误做加和占比 | 已执行 |
| 2026-10-04 | 不在契约冻结前新增数据库查询实现、Client 或测试 | 保持 Candidate Review/授权门禁，不把建议误写为 Active 事实 | 已执行 |
| 2026-10-05 | ROLE-002 范围及 PAUSED 筛选须由负责人决定 | Active 列表契约与实际实现冲突，07.b 声称复用列表规则，不能自行取舍 | 已由 D25/D26 解决并传播 |
| 2026-10-05 | D15 先只写 Nginx 方案，不改配置 | 负责人明确要求先看方案；关键词隐私门槛仍未解除 | 负责人已确认方案阶段边界 |
| 2026-10-05 | D25：ROLE-001 为可信 Tenant/Community 全域，ROLE-002 为该范围客服域全量，不按个人指派过滤 | 当前无可信个人指派事实；列表与统计必须共享授权范围 | 负责人已确认并传播 |
| 2026-10-05 | D26：PAUSED 是 AgentControl overlay；适用客服 Agent、Owner、Conversation scope 任一暂停即匹配；会话项保留底层 controlState 并另返 agentPaused | 与 System Design ControlGate 的有效暂停范围一致；暂停不得覆盖底层接管状态 | 负责人已确认并传播 |
| 2026-10-05 | D15 Nginx access log 显式记录时间、方法、无 query 的 `$uri`、状态、耗时和 request ID；排除完整 request、query 与 Referer | 锁定镜像默认 `main` 格式记录 `$request` 和 Referer；server 级安全格式覆盖默认日志，并以临时容器探针日志验证 | 负责人批准实施；配置与样例验证通过 |
| 2026-10-07 | 按负责人建议将 07.b M2 技术设计按批量暂停端口、同只读快照/唯一 `asOf`、性能基准与验收证据写入任务文档 | 让技术门槛可 Review、可验证；不新增 Active 产品/API 规则，不视为 Review 通过或 Coding Ready/编码授权 | 已记录，待独立设计 Review |
| 2026-10-07 | **M2 技术方向 Review 有条件通过；编码前门槛仍开放** | 端口依赖方向与同快照方向可行，但无界 `pausedConversationIds` 方案不可接受；现有索引不足以证明最终查询形状达标 | 设计方向通过；精确查询形状、SQL/EXPLAIN、事务/RLS/唯一 `asOf` 证据仍待 Review；k6 P95≤1 秒归获授权实施后的 M5 验收，不预批 Migration |
| 2026-10-07 | 负责人批准 ADR-021：P016-B04 07.b `customerservice` 专用只读组合 Mapper 例外 | 现有公开逐项/ID 列表端口无法将 pause/keyword 谓词下推至全量数据库聚合；限定只读 SQL 集合谓词并保留源模块数据所有权、Tenant/Community 与 FORCE RLS 边界 | 架构查询所有权已确认；不代表 Coding Ready 或编码授权，不批准 Migration/索引或其他 Candidate 扩用 |

## 15. 结果与复盘

当前结果为 07.b 统计契约及 D25/D26 语义已传播到 Active 文档，当前 OpenAPI v1.1.39；独立 Review 取证和 Phase 1 定向自动回归（Java 57/57、Web 12/12、OpenAPI 检查记录）已保留；D15 Nginx 脱敏 access log 配置和探针样例验证也已通过。M2 技术方向 Review 有条件通过并已补齐四项实现约束：首读锚定快照/asOf、事件时间上界、暂停查询不得无界物化；负责人已确认完整的测试用合成负载配置并通过 ADR-021 决定 07.b 专用只读组合查询边界，已同步 System Design 与编码约定。精确 SQL/pause/keyword 查询形状、编码前 EXPLAIN、事务/RLS/唯一 `asOf` 证据均未完成。k6 P95≤1 秒移至授权实施后的 M5。07.b 契约/Spec Review 已于 2026-10-07 通过；B04 正式 Review、Phase 1 负责人验收、Coding Readiness 和 Phase 2 单独授权尚未完成；不能将设计 Review 通过、Spec Review 通过或自动回归通过等同于 Coding Ready。

完成后在此记录实际变更文件、验证证据、剩余问题、负责人验收及追踪状态；不以计划预填结果替代实施事实。

## 16. 修订记录

- 2026-10-04：创建 07.b 独立 ExecPlan；纳入 D21/D22 已确认口径，记录待负责人确认的统计接口提案、共享 Phase 1/B04 Review/D15 门槛及单独编码授权边界（v0.1.0）。
- 2026-10-05：负责人确认独立统计接口与字段集；契约写入 OpenAPI v1.1.35 并补齐三个契约细节，Client 生成确定性验证通过；M0 完成，契约 Review 与 B04 正式 Review 仍待完成（v0.2.0）。
- 2026-10-05：完成 07.b 独立六维 Review 与 Phase 1 定向自动回归；发现 ROLE-002 范围和 PAUSED 筛选两处 Active 契约/实现冲突，登记负责人决策门槛；按负责人要求仅写 D15 Nginx 配置与验证方案，不修改配置；把 Coding Ready 与 Phase 2 编码授权分开记录（v0.3.0）。
- 2026-10-05：负责人确认 B04-D25/D26 并传播到 PRD/Product Design/Domain/OpenAPI/Quality/Traceability 与 Child Spec；OpenAPI 升至 v1.1.36，统计过滤和会话行 `agentPaused` 契约明确。Client 重新生成并连续两次 SHA-256 一致，OpenAPI 校验和 `git diff --check` 通过。更新主 Batch Spec、Roadmap、CURRENT 与索引。两项旧冲突关闭，D15、批量 pause 公开端口/同快照性能、契约/Spec Review、B04 正式 Review 与 Phase 1 负责人验收仍阻塞 Coding Readiness（v0.4.0）。
- 2026-10-05：负责人批准 D15 Nginx 配置实施；在 server 级用 `property_safe` 覆盖默认 combined access log，锁定镜像 `nginx -t`/`nginx -T` 与带 keyword 探针的临时容器日志验证通过。同步更新主 Spec、ExecPlan、Traceability、Roadmap、CURRENT 与索引；D15 门槛关闭，其他 07.b/B04 Review、Phase 1 验收和查询设计门槛保持开放（v0.5.0）。
- 2026-10-07：按负责人建议把批量暂停查询端口、单只读 `REPEATABLE_READ` 快照/唯一 `asOf`、基准规模/查询计划/P95 验收和实现文件范围整理进 Child Spec/ExecPlan；同步状态引用，明确仍待独立 Review/实测、Phase 1 负责人验收、B04 正式 Review 与 Coding Readiness；未改业务代码或测试、未授权编码（v0.6.0）。
- 2026-10-07：完成 M2 技术方向 Review，有条件通过：确认 `customerservice.api`/`agentbridge` 依赖方向和 REPEATABLE_READ 同快照方向可行；未证明最终 SQL、Conversation/Message/AgentControl 负载分布或 P95。初始记录中将 500/1000/20 NFR 基线误当成完整压测数据集、并将暂停 ID 视为有界，现按负责人采纳的 Review 建议更正为编码前需确认精确查询形状、负载配置和 SQL/EXPLAIN；k6 P95≤1 秒移至授权实施后的 M5（v0.7.0，口径由 v0.8.0 修订）。
- 2026-10-07：按负责人同意的四项 Review 建议修订 M2：明确快照锚定唯一 `asOf` 和 `created_at <= asOf`、禁止无界 `pausedConversationIds` 物化或截断、将负载分布数值留待负责人确认、把 k6 P95≤1 秒移至授权实施后的 M5。M2 技术方向 Review 保持有条件通过；编码前精确查询形状/负载/SQL-EXPLAIN 证据、07.b 契约/Spec Review、B04 正式 Review、Phase 1 负责人验收及 Coding Readiness 仍未完成；未改业务代码/测试、未授权编码（v0.8.0）。
- 2026-10-07：完成 07.b 契约/Spec Review（六维）：假设合理性/逻辑缝隙/文件清单/执行顺序/验收可测试性/风险识别全部 ✅；PRD v1.1.30、OpenAPI v1.1.38、Quality v1.4.37、Traceability v1.1.36 的 asOf 双条件、cohort、PAUSED 三 scope 语义一致；修正 Child Spec 两处过时版本引用（v1.1.37→v1.1.38）与一处反引号受损文本；两项建议改进（中位数偶数样本规则、EXPLAIN 通过标准量化）不阻塞。07.b 仍 Not Ready（v0.9.0）。
- 2026-10-07：同步 07.b 契约/Spec Review 通过状态到 Child Spec、Batch Spec、Traceability、Roadmap、CURRENT 与索引；更正 M2/结果段中的过期“待契约/Spec Review”表述。07.b 仍 Not Ready，编码前技术证据、B04 正式 Review、Phase 1 负责人验收、Coding Readiness 与单独授权仍未完成（v0.9.1）。
- 2026-10-07：负责人"按照建议来"确认两项改进与负载配置路径：偶数首响样本取中间两值算术平均（保留小数）写入 PRD v1.1.31/OpenAPI v1.1.39/Quality v1.4.38；EXPLAIN 证据标准为查询计划/隔离条件/无界物化审查、不预设 planner cost 阈值，P95 留 M5；无脱敏代表性数据（seed-demo 为演示级），按建议定明确标注的测试用合成负载。07.b 仍 Not Ready（v0.9.2）。
- 2026-10-07：更正 v0.9.2 对负责人指示的范围解释：负责人确认的是“无脱敏代表性数据时采用合成数据”的路径，不代表确认 2,000/20,000 等具体数值。将负载表改为待确认提案，并列出目标 statDate cohort、比例分母、AgentControl 总量/重叠和首响跨日分母等缺口；07.b 负载门槛保持开放，未改业务代码或测试（v0.9.3）。
- 2026-10-07：负责人明确“按推荐方案确认”具体负载值与分母；同步 TEST-PERF-001 专项基准至 Quality §15，明确 2,000/20,000、目标 cohort 500、比例口径、首响跨日分母及 AgentControl 12 条跨 scope 重叠。继续代码边界复核，发现现有逐项 Service/ID 列表 API 无法满足全量聚合的数据库内 pause/keyword 谓词，且跨模块 Mapper 直读与 System Design §5.2 有冲突；将查询所有权/只读组合接口列为负责人待决设计，不授权编码（v0.9.4）。
- 2026-10-07：负责人选择推荐方案并批准 ADR-021，为 P016-B04 07.b 增加专用只读组合 Mapper 架构例外；同步更新 System Design §5.2、编码约定 §2.2、Child Spec、B04 主 Spec、Traceability、Roadmap、CURRENT 与索引。架构决策门关闭；精确 pause/keyword 查询形状、SQL/EXPLAIN、事务/RLS/唯一 `asOf` 证据、B04 正式 Review、Phase 1 负责人验收与 Coding Readiness 仍开放；未改业务代码、Migration 或测试，未授权编码（v0.9.5）。
- 2026-10-07：完成编码前证据取证（ADR-021 边界内）：精确查询形状冻结（asOf 首语句锚定 + LATERAL 索引点查 + PAUSED EXISTS 谓词 + keyword 三段并集），合成基准 EXPLAIN 全部远低于 P95 预算且无无界物化/N+1，RLS/快照/asOf/中位数语义验证通过；不预批 Migration/索引（trigram 与 cohort 反驱动留观察项）。07.b 仍 Not Ready（v0.9.6）。
- 2026-10-07：负责人拍板通过 B04 正式 Review、Phase 1 负责人验收与完整 Coding Readiness；07.b 达到 Coding Ready=是。按项目门禁，Phase 2 编码授权保持独立显式动作，尚未给出、未编码。同步 Child Spec/主 Spec/Traceability/Roadmap/CURRENT/索引（v0.9.7）。
- 2026-10-07：M4 实施与自动验证完成（Phase 2 授权后）：ADR-021 专用只读组合 Mapper（ConversationStatsMapper：统计聚合/asOf 锚定/批量暂停标记）、REPEATABLE_READ 统计与列表编排、agentPaused 组装、PAUSED 筛选谓词下推、Web 全量统计卡片（conversationStats.ts 纯逻辑 + 页面接线）。门禁：Java 全量 `./mvnw -o verify` **910/910**（890 基线 + B03 04.b 12 + 07.b 新增 8）0 failure/error/skip、BUILD SUCCESS、JAR 生成；定向统计 8/8、回归 42/42；Web 全量 262/263（唯一失败为既有 P012 旧 Token 断言，与本任务无关）、typecheck/lint/build 通过、统计 spec 8/8；check:openapi 通过（69 条既有 warning）、Client 连续生成 SHA-256 一致。首轮全量曾受并行构建覆盖 target 干扰（85 NoClassDefFound），定向复验 2/2 通过后重跑全绿。待 M5 独立实现 Review 与 M6 负责人隔离环境验收（v0.9.9）。
- 2026-10-08：M5 自动验证与独立实现 Review 完成：k6 P95 五场景 27.73～43.55ms（1s 阈值全过、17,530 请求 100% 200）；真实 HTTP 七场景通过；独立 Review ❌3/⚠️7/💡5 中 14 项修复关闭（含前端 statDate 选择器/来源分布、asOf 证据如实化、测试时间炸弹、列表 keyword 下推、枚举 400、竞态保护），⚠️-7 escapeLike 收敛登记遗留。证据 evidence/P016-B04-07b-m5-evidence.md。待 M6 负责人隔离环境验收（v0.9.10）。
- 2026-10-08：收口归档 v1.0.0：负责人豁免 M6 页面视觉验收（真实 HTTP 七场景、k6 P95 五场景、全量 923/923 与独立 Review 修复替代），豁免如实记录、不记为验收通过；遗留 ⚠️-7 escapeLike 收敛与新增 UI 渲染核验，均不影响已验证的接口/口径行为。
