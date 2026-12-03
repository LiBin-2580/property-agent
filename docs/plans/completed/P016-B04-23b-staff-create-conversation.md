---
title: P016-B04 Phase 4 23.b 员工新建客服会话实施准备
status: Archived
version: 1.0.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-10-10
source_of_truth_for:
  - 23.b 实施顺序、文件边界和验收证据规划
related_documents:
  - tasks/P016-B04-23b-staff-create-conversation.md
  - docs/reviews/P016-B04-23b-design-review.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - docs/PLANS.md
---

# P016-B04 Phase 4 23.b 员工新建客服会话 ExecPlan

## 1. 元数据

本计划于 2026-10-09 创建并历经 Changes Required 定向修订与负责人二轮独立 Review。负责人正式确认 Child Spec v0.4.0、Design Review v0.4.0、ExecPlan v0.3.0、B04-D07/D08/D20/D30～D36 均获批准，Design Ready=Yes、Coding Ready=Yes、负责人独立 Review=Pass，并授权 Phase 4 **仅限 23.b** 进入编码。**Archived v1.0.0（2026-10-10 归档）：M1～M5 全部完成——M4 完整质量门禁与独立代码 Review PASS、M5 负责人功能与视觉验收 PASS（均记录于 2026-10-10）；PR #56 已合入 main（merge commit `3932957`，功能提交 `cdc0501`）。23.b 交付完成，本计划按 docs/PLANS.md §7 归档。**

本版同步修正 D33/D34/D35 的少数交叉引用，不改变已批准语义：D33=小程序 WAITING_HUMAN 文案；D34=customerservice 快照清理；D35=在线数据库清理目标边界及可信双域上下文。不得提前实施 21.b 或 23.c；不自动 Commit、Push、建 Pull Request、Merge 或归档。

编号交叉：本计划及 Child Spec 中的"23.b-D21/D22"（口头编号）在 B04 主 Spec 决策表登记为 **B04-D30/D31**，不与 07.b 的 D21/D22（statDate cohort / Intent 暂缓）混用。

前置事实：Phase 3（11.b）已于 2026-10-09 收口归档并经负责人视觉/功能验收，Phase 4 前置满足；D07/D08/D20/D30～D36 已传播至 Active 文档；OpenAPI 已有 `createStaffConversation` 契约（v1.1.42 已补 D30 重放语义）；M2/M3 与真实 PostgreSQL 专项验证均已完成。2026-10-10 完成 M4 自动化、安全扫描、浏览器交互、真实 HTTP/RLS 与默认 60 秒调度下 5,000 条快照清理 SLA 验证；独立代码 Review 已复核清理范围/跨社区告警修正与 V1 单社区依据，结论 PASS；负责人同日确认功能与视觉验收通过。

## 2. 目标与最终结果

在已批准授权内，ROLE-001/002 可从管理端为当前可信 Tenant/Community 下 ACTIVE OwnerAccount 新建 Conversation 与首条 STAFF Message（PHONE/WECHAT/OFFLINE/OTHER），同事务写入初始化控制事实（HUMAN_TAKEOVER→HUMAN_TAKEOVER）与脱敏审计，四字段初态 WAITING_STAFF/HUMAN_TAKEOVER/WAITING_HUMAN/hasUnreadForOwner=false（B04-D32），不触发 Agent。幂等：同键同载荷重放首次快照（D30 授权顺序）、同键异载荷 409、并发唯一、24 小时保留期；创建者可再次接管、他人冲突、归还 Agent 正常（D31）。快照清理按 D34/D35（envelope/60 秒/1000 行/SKIP LOCKED/5 分钟在线 DB 目标及可信双域配置边界）；小程序 WAITING_HUMAN 文案按 D33 改"等待物业人员处理"。

本计划已获负责人批准并进入执行；当前只推进 23.b。Ready 状态来自负责人指定版本的独立 Review 与 Coding Readiness，不将实施期 C8/C9/R1～R6 运行结果提前标记通过。

## 3. 当前工作区状态

- cwd：`D:\Development\summer_holiday\项目二`；branch：`codex/p016-b04-23b-staff-create-conversation`（本轮全程停留，不切 main）。
- 实施前核对分支为 `codex/p016-b04-23b-staff-create-conversation`，保留现有文档与证据改动；基于负责人批准的 v0.4.0 Spec/Review 与 v0.3.0 ExecPlan 启动 M2。
- 2026-10-09 修正 D33/D34/D35 引用、记录正式授权并把计划状态从 Draft 改为 Active；M2 完成 OpenAPI/Client 与后端事务链。M3 完成 Vue/小程序入口及文案，真实 PostgreSQL 18.4 定向套件最终 65/65、前端测试共 8/8；R4 测试时序曾失败，调整为先持锁再过期后全套通过；新增 C8 全 writer Key 形态矩阵与 C9 资格失效后过期 Key 零写入断言。无 Migration；M4 自动化、真实 HTTP/RLS 与默认调度清理 SLA 已完成，独立 Review PASS，M5 验收 PASS，当前进入最终 Git 交付（Commit/Push/PR 经负责人 2026-10-10 明确授权）。

## 4. 工作范围与明确不包含内容

范围：`POST /conversations`（createStaffConversation）服务端事务创建链（Conversation + STAFF Message + 初始化控制事件 + 审计 + 幂等完成）、identity/property 资格持锁端口、幂等物理键/指纹/claim/重放、管理端新建表单与接线、测试与验收证据。

不包含：业主端代登录/冒充、未知客户实体、短信/微信外发、23.c 工单关联、21.b 文件导入、Agent 触发/Run/Outbox、控制事件查询 API、新 Migration/索引/扩展/生产依赖、既有11组Key派生路径（7个业务模块，12条写路径核查） 的改造、OwnerConversationApplicationService 变更、ADR-021 例外扩大。不自动 Commit/Push/PR/Merge。

## 5. 关键约束与权威事实

- PRD v1.1.33 FR-CS-014/BR-037/AC-050、Product Design PAGE-CS-001/002、Domain Model v1.1.17 INV-020/STATE-CS-001、System Design v1.1.27 §5.2/§7/§9.1、OpenAPI v1.1.42 createStaffConversation、Quality v1.4.45 TEST-CS-003/TEST-SEC-013/TEST-REL-004、Traceability v1.1.46 FR-CS-014。
- 幂等物理键 `createStaffConversation:v1:` + SHA-256(canonicalJson(["v1",tenantId,communityId,"STAFF",actorId,"createStaffConversation",rawKey])) hex64（前缀27+hex64=91字符）；指纹 ["v1",ownerAccountId,unitId|null,channel,content]；claim 与业务/审计/快照同事务，ON CONFLICT 原子抢占/回收；重放顺序：指纹→角色/双域→会话可见性→快照；新 Key/过期 Key 重新校验 ACTIVE/绑定；首次/重放均 201 + Idempotency-Replayed。
- 锁序：幂等记录 → OwnerAccount（FOR SHARE）→ PropertyUnit（有 unit 时）→ 有效绑定；同一 DataSource/事务，不用 REQUIRES_NEW；资格端口走 TenantSqlInterceptor 双域 RLS 链路；统一 404 隐藏。
- 初始化字段方案（B04-D32 已批准）：processingState=WAITING_HUMAN、hasUnreadForOwner=false，仅员工补录初建；后续真实回复/已读规则不改。管理/业主详情读实际值，Web 不 PROCESSING 轮询；小程序 conversationDomain.ts 文案按 B04-D33 改"等待物业人员处理"（实施时改，本轮不改前端）。
- 初始化控制事件：HUMAN_TAKEOVER→HUMAN_TAKEOVER、operator=创建员工、reason='STAFF_CONVERSATION_INIT'；不伪造 AGENT_ACTIVE 前态；humanTakeoverCount 不受影响（按 control_state 计）。
- 跨模块只用公开端口（identity.api/property.api 新增资格端口），不引用他模块 Repository/domain；不扩角色、不新增 Migration。

## 6. 目标目录与准确文件清单

| 文件 | 实施影响 |
|---|---|
| `docs/06-api-contract.yaml` | 本轮已修订 D30 语义（v1.1.42）；实施阶段如需微调须再走契约 Review |
| `packages/api-client/src/generated/*` | 仅契约生成产物，禁止手改；M2 按仓库命令生成并验证确定性 |
| `apps/server/src/main/java/com/propertyagent/server/customerservice/controller/ConversationController.java` | 根 POST 接线、协议校验、Idempotency-Replayed 头 |
| `.../customerservice/dto/StaffConversationCreateRequest.java`（新增） | 请求 DTO（additionalProperties=false 语义） |
| `.../customerservice/application/StaffConversationCreateApplicationService.java`（新增） | 独立创建事务服务：资格校验→创建→初始化事件→审计→幂等完成 |
| `.../customerservice/application/StaffConversationIdempotencyCodec.java`（新增） | 物理键/指纹规范化（27+64=91及所有前缀固定测试向量） |
| `.../customerservice/application/StaffConversationIdempotencyRetentionService.java`、`StaffConversationIdempotencyRetentionScheduler.java`（新增，B04-D34/D35 已批准） | 本模块独立定时清理、受信 V1 双域上下文（配置缺失安全失败）、短事务/严格命名空间与 envelope、期限/告警；Mapper 扩展，禁止跨 writer 清理 |
| `.../customerservice/StaffConversationIdempotencyRetentionIntegrationTest.java`、`StaffConversationInitializationIntegrationTest.java`（新增，待编码授权） | R1～R6 / I1～I5；包含无后续请求仍物理删除、故障恢复、并发reclaim、未读/响应/统计 |
| `apps/miniapp/src/shared/conversationDomain.ts`及其定向测试（B04-D33 已批准纳入 23.b 实施范围） | WAITING_HUMAN 文案改为"等待物业人员处理"，不虚构 Agent 已转交；本轮只改 Spec，实施时改代码 |
| `.../customerservice/repository/ConversationIdempotencyMapper.java` | 23.b 专属 claim/reclaim/complete/清理 SQL；不改通用 writer 语义 |
| `.../identity/api/StaffConversationOwnerEligibilityPort.java`（新增） | 资格持锁端口（公开摘要，不含 domain 实体） |
| `.../identity/application/OwnerAccountApplicationService.java`、`.../identity/repository/OwnerAccountMapper.java`、`OwnerAccountRepository.java`/`Impl.java` | 应用服务实现新增资格端口，FOR SHARE + ACTIVE + 显式双域 |
| `.../property/api/StaffConversationPropertyEligibilityPort.java`（新增） | 房屋/绑定资格持锁端口 |
| `.../property/application/StaffConversationPropertyEligibilityService.java`（新增）、`.../property/repository/PropertyBindingMapper.java`、`PropertyUnitMapper.java` | FOR SHARE + effective_to IS NULL + 显式双域 |
| Conversation/Message/ControlEvent 既有 Repository | 复用 insert；如需行数断言再列并重新 Review |
| `.../config/SecurityConfig.java` | 原则上不改（matcher 已覆盖），只补测试 |
| `apps/web/src/admin/customerservice/ConversationListPage.vue` | 角色可见新建入口 |
| `apps/web/src/admin/customerservice/StaffConversationCreateDialog.vue`（新增） | 表单：业主/可选房屋/来源/内容；加载/空/失败/禁用/409 保留/重试 |
| `apps/web/src/__tests__/staff-conversation-create.spec.ts`（新增） | 前端行为测试 |
| `apps/server/src/test/java/com/propertyagent/server/customerservice/ConversationIntegrationTest.java` | M2 创建、初始化、审计、重放/冲突、未知字段和零 Agent 回归 |
| `.../customerservice/StaffConversationCreatePostgreSQLConcurrencyTest.java`（新增） | 并发矩阵 C1～C12（真实 PostgreSQL） |
| `.../customerservice/StaffConversationIdempotencyCodecTest.java`（新增） | 91 字符 Key、scope 与请求指纹覆盖字段 |
| `.../customerservice/ConversationControlIntegrationTest.java` | 扩展 D31 回归 |
| identity/property 资格端口定向测试（新增） | 显式 community、RLS（application_role）、锁持有 |
| `evidence/P016-B04-23b-*.md`（实施后） | 真实证据；与设计 Review 分开 |
| Child/Batch、Traceability、P016/CURRENT、CHANGELOG | 只同步实际进度；达交付才 CHANGELOG |

## 7. 里程碑与顺序（按已批准授权执行）

| 里程碑 | 内容 | 退出条件 |
|---|---|---|
| M1 独立 Review、Coding Readiness 与实施授权（**已完成**） | v0.4.0 Child/Review 与 v0.3.0 ExecPlan；D07/D08/D20/D30～D36 | 负责人独立 Review=Pass、Design/Coding Ready=Yes、正式授权仅限 23.b；记录于 2026-10-09 |
| M2 契约/Client 与后端事务链（**已完成**） | OpenAPI 核对→Client 生成/确定性检查→identity/property 资格持锁端口→幂等 codec/Mapper→创建事务服务、控制事件、审计、envelope 清理与 Controller | PostgreSQL 定向测试通过，未新增 Migration。Client 可重复生成且 SHA-256 稳定；`check:client` 与 HEAD 比较因批准中的 OpenAPI/生成 SDK 工作区差异退出 1，差异仅为预期契约生成文件，详见 manifest。 |
| M3 前端与专项验证（**已完成**） | Vue 新建入口/表单/状态/详情跳转；小程序 WAITING_HUMAN 文案；初始化 I1～I5、幂等/权限回归及真实 PostgreSQL C1～C12、R1～R6 | Web/小程序定向测试与类型检查通过；真实 PostgreSQL 18.4 定向套件 65/65，含 C1～C12、I1～I3/I5、R1～R6（R4 reclaim 竞争另加一例）；I3 明确断言无 AgentRun、workflow_task/Outbox 与自动跟进消息；I4 小程序文案/不轮询测试通过。证据：`docs/reviews/P016-B04-23b-m3-evidence-manifest.json`。R5 使用加速调度验证 5001 行补偿排空/超期告警，默认 60 秒调度下的在线时限观测与完整门禁留 M4。 |
| M4 独立代码 Review 与完整质量门禁（**已完成**） | 定向/全量测试、`npm run verify`、`npm run verify:security`、契约检查、一次性隔离库真实 HTTP、RLS/角色/回滚/零重复副作用、5 分钟清理与恢复告警核验 | 保存真实退出码和证据；失败不记 PASS；独立实现 Review 关闭必改项。2026-10-10：Java 981/981、Web 287/287、Python 130/130、小程序 38 通过、Playwright 5/5、安全扫描 PASS；独立 Review 复核清理边界与 Mapper 修复结论 PASS。 |
| M5 负责人功能/视觉验收与收口（**已完成**） | 页面验收清单（新建、重试、失效选择、详情渠道、创建者/他人接管、归还）；证据归档 | 负责人确认后收口；不自动 Push/PR/Merge。2026-10-10：负责人确认功能验收通过、视觉验收通过、无修改问题。 |

M2 未过针对性测试不进 M3；性能/安全不达标报告并停止收口。维持 Phase 4→5→6 原顺序，不进入 21.b/23.c。

## 8. 验收标准（输入、操作、可观察结果）

详见 Child Spec「验证与放行」：功能正反例、D30重放与D31控制事件回归、初始化I1～I5、清理R1～R6、真实PostgreSQL矩阵C1～C12（C9为同Key于24h前/等于/后的精确行为）、新增清理/初始化测试文件。真实 HTTP 用一次性隔离 PostgreSQL 与真实 Session；负责人页面验收提供地址/账号与检查清单。自动验证通过不代替负责人视觉/功能验收。

## 9. 风险与遗留

- 高风险：共享幂等表跨 writer 碰撞（三层隔离 + C8 交叉测试缓解）；停用/解绑竞态（FOR SHARE 锁序 + C1～C4）；响应快照含首消息原文（内部 envelope、不进日志/审计、customerservice 独立定时清理；60 秒/批 1000 行/过期后 5 分钟在线 DB 目标，R1～R6 验收；B04-D34/D35 已批准，5 分钟≠WAL/备份擦除）。
- 遗留：Agent searchPublished 反斜杠技术债（11.b，不在本计划）；escapeLike 四处重复（07.b 技术债）；21.b/23.c 门槛独立不变。
- 未知 JSON 字段拒绝（additionalProperties=false）防止指纹绕过。

## 10. v0.1.0历史记录（已被Changes Required覆盖）

- 2026-10-09：创建 Draft v0.1.0。此前同日完成 D30/D31 决策记录、Child Spec v0.2.0 修订、幂等 writer旧统计（9项，现修订见§15）、identity/property 锁序核查、初始化控制事件消费者核对（8 项）、六维 Review 重跑（✅）与 Coding Readiness 检查（设计与门禁维度全部满足，程序条件待独立 Review）。未修改业务代码/Migration/生成 Client/前端，未运行测试，未 Commit/Push/PR。本计划不构成实施授权。

## 11. Coding Readiness 与授权状态（2026-10-09）

负责人指定 Child Spec v0.4.0、Design Review v0.4.0、ExecPlan v0.3.0，并确认 D07/D08/D20/D30～D36 已批准，Design Ready=Yes、Coding Ready=Yes、独立 Review=Pass，正式授权 Phase 4 23.b 编码。M1～M5 已全部完成（M4 独立 Review PASS、M5 负责人验收 PASS，2026-10-10）。Commit/Push/PR 由负责人 2026-10-10 单独明确授权，仅限 23.b 交付；该授权不含 21.b、23.c、Migration、Merge 或归档。

## 12. 定向清理与同 Key 边界执行设计（B04-D34/D35/D36 已批准方向）

责任customerservice，具体算法/上下文/DELETE并发约束与SQL证据要求以Child v0.4.1「响应快照物理清理方案」为唯一任务级定义：启动立即清理、fixedRate60秒、批1000行、FOR UPDATE SKIP LOCKED、COMPLETED且expires_at<=数据库cutoff，严格91字符命名空间与schemaVersion/operationId/community envelope；删除前复核created_at/request_hash/expires_at，不删RUNNING/他域/其他writer/未过期reclaim新记录。V1配置app.seed双域，不扩多租户枚举；配置缺失安全失败不绕RLS（B04-D35）。逻辑重放[claim,expiresAt)严格24h，物理过期后5分钟目标（正常运行及代表性积压≤5000；B04-D35：在线DB记录清理目标，不代表WAL/备份彻底擦除）；停机不可假删，恢复立即执行并在5分钟内消化代表性积压，超目标报警并判验收失败。清理责任模块为 `customerservice`，验收由 R1～R6 的数据库前后计数、数据库时间、调度周期、影响行数/退出码、故障恢复与告警证据确认；不得只记录逻辑过期或依赖后续请求触发清理。

C9用同一原始Key/actor/operation/双域：t<expiresAt同载荷重放/异载荷409；t=expiresAt及t>expiresAt走首次路径，资格有效建立新会话，失效404零新增；过期后变载荷不冲突旧指纹，旧会话保留。不改成新Key测试替代。必须覆盖清理前后、停用解绑、reclaim竞争；claim SQL/回读均重取数据库语句时间，避免唯一锁等待跨过expiresAt后使用过时事务NOW()。未过期行若等待到已过期，按最新时间重走有限claim，不返回已清理响应。

## 13. 文档传播及证据管理

仅受影响文档。保持 ignored tasks 为 canonical，不改 `.gitignore`、不 force-add；Review/PR 用 `docs/reviews/` 的只读 snapshot、定向 diff、tracked 工作区 diff 和 SHA-256 manifest。本次保留 v0.4.0 审批快照及 v0.4.1 定向修订材料，并刷新 canonical Child 快照/diff、记录 M2 实施证据；快照不是重复可编辑 Spec。未来 PR 必须包含这些受跟踪证据；本计划不授权当前提交或建 PR。

## 14. 验证与恢复

M2 验证仍按 v0.4.2 历史记录保留。M3 最终验证：Web 新建会话定向测试 6/6、类型检查 0、Lint 0（16 条既有 warning）；小程序定向测试 2/2、类型检查 0；Java 真实 PostgreSQL 18.4 定向套件 65/65（`ConversationIntegrationTest` 32、`ConversationControlIntegrationTest` 11、`ConversationStatisticsIntegrationTest` 13、codec 2、retention 7），最终 Maven 退出 0。覆盖 C1～C12、I1～I3/I5、R1～R6；I4 由小程序测试验证。R5 在测试调度周期 100ms 下验证 5001 行批次排空、5 分钟等待上限及超期告警；默认 60 秒调度的真实墙钟 SLA、双域 RLS 与真实 HTTP 仍属 M4。此前全套一次因 R4 测试先插入已过期行、调度器抢先删除而失败（退出 1）；改为先持锁后过期，最终全套重跑通过。另一次 C8 测试编译因缺少静态断言导入退出 1，补齐后最终编译/套件通过。详细每项命令及退出码见 M3 evidence manifest。M4 执行 `npm run verify`、`npm run verify:security`、契约一致性、一次性隔离 PostgreSQL 的真实 HTTP 和独立代码 Review；按默认调度配置与 5 分钟在线清理目标保存运行、计数、告警证据。失败保存原始退出码，不写 PASS。任何实现若需要 Migration、改变权限或业务规则，暂停受影响部分并重新 Review。

## 15. 发现、进度、结果与复盘

- [x] 2026-10-09：长度错误86→91；所有命名空间实算；6模块→7模块，漏列retry及Agent回复内层已补，按11组Key派生与12写路径记账。
- [x] 初始化消费静态核对：Web已有等待人工；小程序存在“Agent已转人工”事实冲突；未读false是补录语义方案，非已验收功能。
- [x] 替换被动清理为明确定时清理方案及R1～R6；C9改为同Key边界；六维Review与Coding Readiness重跑。
- [x] 2026-10-09：负责人独立 Review=Pass、Design Ready/Coding Ready=Yes，正式授权仅限 Phase 4 23.b；Child v0.4.0 / Review v0.4.0 / ExecPlan v0.3.0 与 D07/D08/D20/D30～D36 为批准依据；M1 完成。
- [x] 2026-10-09：D33/D34/D35 引用勘误，仅文档编号变化；保留 v0.4.0 审批快照并追加 v0.4.1 只读快照/差异/授权 manifest；ExecPlan Draft→Active。
- [x] M2 契约/Client/后端事务链：OpenAPI 0 errors/68 warnings；SDK 可重复生成且 SHA-256 稳定（`check:client` 因预期未提交生成差异退出 1）；Java compile 0；Testcontainers PostgreSQL 定向套件 15/15、最新焦点回归 3/3；无 Migration。
- [x] 2026-10-09 M3 前端与专项验证：Web 6/6 + typecheck/lint、miniapp 2/2 + typecheck；Testcontainers PostgreSQL 18.4 65/65，C1～C12、I1～I3/I5、R1～R6 通过，含 owner 停用、绑定终止/重绑竞态、同 Key 24h 边界、调度物理清理、锁/reclaim 竞争、5001 行积压和故障告警/恢复。R5 加速调度结果不等同默认 60 秒调度的真实墙钟目标测量；该观测、跨 Tenant/Community RLS、真实 HTTP 与完整门禁进入 M4。
- [x] 2026-10-10 Review finding 定向修正：V1 单 Tenant/Community 权威范围与 `application.yml` 单一 `app.seed` 配置一致；`countMalformedExpiredStaffConversationSnapshots` 不再把其他 Community 的合法 envelope 计为本域畸形。真实 PostgreSQL 18.4 retention integration 8/8、全量 `npm run verify`（Java 981/981）退出 0、security gate 首次缺工具退出 1，使用 SHA-256/版本已核验的固定工具重跑退出 0；`git diff --check` 0。
- [x] 2026-10-10 M4 完成并放行：`npm run verify`、`npm run verify:security`、契约检查、隔离 PostgreSQL 真实 Session HTTP、跨域 RLS 与 Playwright 浏览器 E2E 5/5 全部通过；独立代码 Reviewer 复核 V1 单社区清理边界与 Mapper 修复，结论 PASS。
- [x] 2026-10-10 M5 负责人功能/视觉验收 PASS：管理端功能验收通过、视觉验收通过、无修改问题。23.b 实施与验收完成，进入最终 Git 交付（Commit/Push/PR）。

## 16. 决策与修订记录

D30/D31 继续引用已批准记录。**v0.4.4（2026-10-10）：**记录 M4 自动化/安全、真实浏览器与隔离 PostgreSQL/HTTP/RLS/默认调度清理结果；不改变获批业务语义。5,000 条过期快照以 1,000 条/分钟清零，最后一批于过期后约 4 分 58 秒删除；独立实现 Review 尚待执行，故不标记 M4 出口或 M5 放行。继续遵守 23.b 独立范围、21.b/23.c 不提前实施、无 Migration/Push/PR/Merge/归档约束。

**v0.4.5（2026-10-10）：**处置独立代码 Review 清理范围发现。权威文档和运行配置确认 V1 单 Tenant/单 Community，沿用 D34/D35 已批 `app.seed` 可信双域单范围，不添加 Community 枚举或扩大清理权限；畸形计数排除社区标识为其他 Community 的行，新增真实 PostgreSQL 调度回归证明异社区合法快照保留且不误告警。完整 verify/security 结果与 Reviewer 复核待办记入统一 acceptance report；M4 仍待独立复核，不进入 M5。

**v0.4.6（2026-10-10）：**M4 独立代码 Review 复核 PASS（单社区清理边界与 Mapper 修复确认），M5 负责人功能与视觉验收 PASS，23.b 实施与验收完成；负责人明确授权本次 Commit/Push/创建 PR（目标 main，不 Merge、不归档）。M4/M5 状态与最终 Git 交付登记入本计划、CURRENT 与 P016 Roadmap；不改已批准 Spec/PRD/System Design，无新增 Migration，21.b/23.c 状态不变。

**v1.0.0（2026-10-10 归档）：**PR #56 已合入 main（merge `3932957` / 功能提交 `cdc0501`，59 files +7078/−63），按 docs/PLANS.md §7 归档至 `docs/plans/completed/`。

- **结果复盘：**M1～M5 按批准范围串行完成，全程无新增 Migration、无 21.b/23.c 越界实施。M3 真实 PostgreSQL 专项 65/65 与前端定向 8/8；M4 首轮独立 Review 提出 C8 真实 writer 与静态矩阵未区分、C11 缺同 Key 并发重放、C12 缺真实死锁证据三项，经定向补证（C8 拆分+真实入口、C11 并发竞争、C12b 数据层死锁回滚）与第二轮 Review 的 V1 单社区清理边界/跨社区误告警修正后复核 PASS；M4 全量门禁 Java 981/981、Web 287/287、Python 130/130、小程序 38 通过、Playwright E2E 5/5、安全扫描 PASS、隔离真实 HTTP/RLS 与默认 60 秒调度 5,000 行清理 SLA（4 分 58 秒）通过；M5 负责人功能/视觉验收一次通过。
- **剩余风险与遗留：**①快照清理依赖 `app.seed` 单一可信双域配置，多社区扩展须先变更 System Design/PRD 边界并重新 Review 清理器作用域（V1 单社区约束如实记录）；②5 分钟在线 DB 清理目标不代表 WAL/备份擦除；③21.b 恶意扫描选型/依赖审批与 23.c 幂等映射/建单端口/事务设计仍各自未就绪、未授权，门槛不因 23.b 完成而变化；④既有技术债（11.b Agent searchPublished 反斜杠、07.b escapeLike 重复）不在本计划。
