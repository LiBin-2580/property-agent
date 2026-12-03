---
title: P016-B04 Phase 4 23.b 设计审查与编码就绪准备
status: Review
version: 0.4.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-10-09
---

# 23.b 设计审查与编码就绪准备

本报告审查 `tasks/P016-B04-23b-staff-create-conversation.md`，限 B04 Phase 4。**v0.4.0：负责人二轮独立 Review 结论为"设计方案附文档同步条件通过，当前尚不授权编码"**，五项确认登记 B04-D32～D36 并完成文档同步；六维 Review 与 Coding Readiness 重跑通过。**Design Ready=是、Coding Ready=是（设计与门禁就绪）；实施授权=无**，设计审批不等同实施授权。C8/C9/R1～R6 运行结果须实施阶段取得，不得预标通过。本轮仅文档，未修改业务实现、Migration、Client或前端，未运行新增业务测试。

## 0. 负责人决策记录（2026-10-09）

负责人已完成两项业务决策确认，均**批准推荐方案**：

### B04-D30（23.b-D21，幂等历史结果重放）

原请求已经成功提交，且原 Key 仍处于 24 小时有效期内时，即使业主随后停用或房屋绑定已终止，也允许重放首次成功结果。但必须先验证当前员工的角色权限、可信 Tenant/Community 以及原 Conversation 的当前可见性；不可见时禁止返回历史响应中的敏感信息。仅允许重放原始响应快照，不重新创建 Conversation、Message、ControlEvent 或 AuditEvent。新 Key 或过期 Key 必须重新校验 ACTIVE 业主及有效绑定。请求指纹不同仍按幂等冲突处理。

- 影响文档：PRD BR-037/AC-050、OpenAPI createStaffConversation、Quality TEST-CS-003/TEST-REL-004/TEST-SEC-013、Traceability FR-CS-014、Child Spec。
- 采纳 v0.1.0 §10 待确认项 1 的推荐方案（重放不复核首次创建资格，但复核当前角色/双域/会话可见性）；否决"重放也复核当前资格并返回 404"备选。

### B04-D31（23.b-D22，人工接管初始化事实）

新建员工会话时，除初始化为 WAITING_STAFF/HUMAN_TAKEOVER 外，必须在同一事务内追加 HUMAN_TAKEOVER→HUMAN_TAKEOVER 初始化控制事件，operatorId 使用真实创建员工，reason 使用固定且可识别的初始化标识。该事件代表初始化事实，不代表真实的状态机转换。不得伪造 AGENT_ACTIVE 前态。必须全面核对 takeover/release、控制事件查询、统计及界面展示等消费者，保证创建者再次接管、其他员工接管、归还 Agent 均符合既有权限语义。

- 影响文档：Domain Model INV-020/STATE-CS-001、Quality（初始化事件消费者回归）、Child Spec；OpenAPI HTTP 行为无变化。
- 采纳 v0.1.0 §6/§10 的推荐方案（初始化控制事件），否决"保持转换事件模型并修改 takeover 识别可信创建事实"备选；两者不可混用，本报告及 Spec 此后只沿初始化事件路线。

### B04-D32～D36（23.b 二轮 Review 五项确认，2026-10-09）

负责人二轮独立 Review"设计方案附文档同步条件通过"，确认：

1. **B04-D32 四字段初态**：批准 WAITING_STAFF / HUMAN_TAKEOVER / WAITING_HUMAN / hasUnreadForOwner=false，创建事务显式写入；首条补录不产生业主未读、不表示 Agent 已运行。仅约束 23.b 初建。
2. **B04-D33 小程序文案**：批准将小程序 WAITING_HUMAN 误导性文案"Agent 已转人工"改为"等待物业人员处理"，纳入 23.b 实施范围并补 miniapp 定向测试；本轮只修改 Spec，不修改小程序代码。
3. **B04-D34 清理方案原则批准**：customerservice JSONB envelope、60 秒调度、1000 行批次、FOR UPDATE SKIP LOCKED、限定负载（正常运行、代表性积压≤5000）下过期后 5 分钟删除目标；R1～R6 为验收项。
4. **B04-D35 5 分钟边界**：5 分钟是在线数据库记录清理目标，不代表 PostgreSQL WAL 或备份数据同步彻底擦除；清理后台任务使用可信双域上下文（V1 为 app.seed），配置缺失必须安全失败，不得绕过 RLS。
5. **B04-D36 91 字符/隔离/C9 方向**：确认 91 字符物理 Key（27+64）、writer 隔离方案（7 模块/11 组 Key 派生/12 条写路径）与 C9 同 Key 24 小时边界设计方向；**C8/C9/R1～R6 运行结果须在实施阶段取得，不得标为已通过**。

- 影响文档：Child Spec v0.4.0、Domain v1.1.18、Product Design v1.1.33、Quality v1.4.46、Traceability v1.1.47、System Design v1.1.28、PRD v1.1.34、Batch Spec、ExecPlan v0.3.0、本报告 v0.4.0。

### v0.4.1 编号勘误与正式实施授权记录（2026-10-09）

Child Spec、Review 与 ExecPlan 中少数交叉引用已按上方决策表校正：B04-D33 仅指小程序 WAITING_HUMAN 文案；B04-D34 指 customerservice 响应快照清理方案；B04-D35 指在线数据库清理目标边界及可信双域上下文。此次为文档编号勘误，不改变 v0.4.0 的业务语义、六维 Review 结论或 Coding Readiness 结论。

负责人已明确确认：**Child Spec v0.4.0、Design Review v0.4.0、独立 ExecPlan v0.3.0、B04-D07/D08/D20/D30～D36 均获批准；Design Ready=Yes、Coding Ready=Yes、负责人独立 Review=Pass，并正式授权 Phase 4 23.b 进入编码实施。**授权范围仅限 23.b；本轮 M1 完成并开始 M2。此记录不授权 21.b、23.c、Commit、Push、Pull Request、Merge 或归档。

### 编号交叉说明

B04 主 Batch 决策表已用至 B04-D29（07.b 的 D21/D22 与 11.b 的 D27～D29 已占用，07.b-D21=statDate cohort、07.b-D22=Intent 暂缓）。本轮两项在决策表登记为 **B04-D30/D31**，交叉对应口头编号"23.b D21/D22"与 v0.1.0 §10"待确认 1/2"，避免与 07.b 决策混淆。

## 1. main、工作区与阶段前置证据

- 2026-10-09 执行 `git fetch origin main` 成功；本地 main/HEAD 与 origin/main 均为 `7681b1e3855e36d87b68d9c0f406c792b890296a`，PR #55 的合并提交。工作分支 `codex/p016-b04-23b-staff-create-conversation` 自该点创建，本轮全程停留该分支，未切 main。
- `docs/plans/completed/P016-B04-11b-knowledge-search.md` 为 Archived v1.0.0；Roadmap B04 Phase 3 记录 2026-10-09 收口、负责人视觉/功能验收通过。Phase 4 前置已满足。
- Phase 3 的 Java 948/948、真实 HTTP 23/23、性能证据来自归档材料，本轮未重新执行。热门 operation/命中率/遥测/回填仍 Deferred，不计交付。
- P015 是静态 Gap Review 快照；23.b 的原分类 C/Not Ready 不替代本轮源码核查。

## 2. Active 权威事实核对

| 来源 | 本轮核对的相关事实 |
|---|---|
| PRD FR-CS-014、BR-037、AC-050 | ROLE-001/002；可信 Tenant/Community；ACTIVE OwnerAccount；unitId 可选且必须有效绑定；首条 STAFF 消息；原子成功审计；四种员工渠道；幂等重放/冲突 |
| Product Design PAGE-CS-001 B04 入口 | ACTIVE 业主选择、绑定房屋选择、提交禁用、失败保留输入、成功跳详情；无可信上下文字段 |
| Domain Model INV-020、STATE-CS-001 | WAITING_STAFF/HUMAN_TAKEOVER 初态；Agent 暂停是独立叠加事实；现有控制事件用于接管/归还 |
| System Design §5.2、§6/7、§9.1 | 跨模块通过公开 API；可信上下文/RLS；Tenant、actor、operationId、客户端 Key 组合；统一 24 小时；物理键映射须 Review |
| OpenAPI /conversations POST、StaffConversationCreateRequest | createStaffConversation；响应 ConversationDetailResponse；201/400/401/403/404/409/503；additionalProperties=false；content 1～4000；unit 可选 |
| AI Agent Spec 员工新建触发边界 | 初建不触发 Agent Run、消息派发或自动处理（本轮无变化） |
| Quality TEST-CS-003、TEST-SEC-013、TEST-REL-004 | 角色/双域/绑定、原子性、并发唯一、跨 actor/operation 隔离、失败回滚及重试 |
| Traceability FR-CS-014 | 已覆盖 AC-050 与上述测试，当前标记 Not Ready |

以上稳定文档均有 Active 状态。D07/D08/D20 已确认；D30/D31 本轮新增确认。

## 3. 真实源码与物理机制（v0.1.0 保留 + 本轮补充）

以下源码路径统一相对 `apps/server/src/main/java/com/propertyagent/server/`。

| 精确文件/方法 | 现状与影响 |
|---|---|
| customerservice/controller/ConversationController.java | 有列表、统计、详情、messages、takeover、release；没有根 POST 创建会话 |
| customerservice/application/ConversationApplicationService.java#createStaffMessage | 读取可信内部 actor，调用 MessageSendService，把会话置 WAITING_OWNER；不适合作为 23.b 初始化入口 |
| customerservice/application/OwnerConversationApplicationService.java#createOwnerConversation | OWNER/OWNER_WEB、OPEN/AGENT_ACTIVE；调用 Agent 事件登记方法；不能复用为员工冒用入口 |
| customerservice/repository/ConversationRepositoryImpl.java、MessageRepositoryImpl.java | 可复用本模块 insert；普通 findById 仅显式 tenant，community 由 RLS 兜底；新授权查询要显式双域 |
| config/SecurityConfig.java:157～160 | conversations 根路径和子路径已有 ROLE-001/002 matcher；新端点不需要凭空扩大角色权限 |
| identity/api/CurrentActorService.java、identity/application/CurrentActorServiceImpl.java | actor ID/名称/角色来自 SecurityContext 的内部 Principal；应核对 actor ID 与 TenantContext.operatorId 一致，禁止请求体提供 senderId |
| config/TenantSqlInterceptor.java | 活跃事务内在数据库连接上注入可信 Tenant/Community 的事务局部 RLS 参数；锁查询必须走该链路，不能假定裸 JdbcTemplate 自动注入 |
| identity/repository/OwnerAccountRepository.java、OwnerAccountMapper.java | findById 可读账号状态；现有公开 OwnerAccountQueryService.findBriefs 也返回 status，但没有用于本命令的显式 community、持锁资格端口 |
| identity/application/OwnerAccountApplicationService.java#disableOwnerAccount（:298～318） | @Transactional 内普通 findById + update + revokeAll；**无显式行锁**，不阻止 23.b 并发缝隙，须以 FOR SHARE 资格端口封堵 |
| identity/api/OwnerUnitQueryService.java、property/application/OwnerUnitQueryServiceImpl.java、property/repository/PropertyBindingMapper.java | 当前有效绑定按 effective_to IS NULL；现有接口/SQL 显式 tenant，没有 community 参数或持锁约束 |
| property/application/PropertyLedgerApplicationService.java#createBinding（:400～424）、#updateBinding（:427～464）、#terminateBinding（:466～495） | 三条绑定变更路径均为普通读 + 条件 update（版本控制）/insert + DuplicateKeyException；`endPrimaryPayer` 更新主缴费人行；**均无资格锁**，与 23.b 的 FOR SHARE 配对后形成"创建先持锁则等待、变更先提交则创建重检拒绝"语义 |
| property/repository/PropertyLedgerRepositoryImpl.java#endPrimaryPayer | 终止当前主缴费人绑定；补偿/删房/重绑路径需逐项锁序复核 |
| customerservice/repository/IdempotencyRepositoryImpl.java#tryInsertRunning | 普通 INSERT 后捕获 DuplicateKeyException；不能据此证明 PostgreSQL 同一事务可以继续查询；23.b 应使用无异常的 ON CONFLICT 原子 claim |
| customerservice/application/MessageSendService.java#send/#hash | 请求 hash 为 conversationId/senderType/content，未含 channel；每次先 deleteExpired；23.b 不得照搬该指纹或广域清理 |
| agentbridge/repository/AgentIdempotencyMapper.java、operations/repository/OperationsIdempotencyMapper.java | 已有 ON CONFLICT 过期原子 reclaim 可参考；不得跨模块直接注入其 Mapper，也不能照搬不含 actor 的命名空间 |
| operations/api/AuditEventService.java、operations/application/AuditEventServiceImpl.java#append | append 加入业务事务；appendIsolated 为独立事务，不适合成功创建审计 |
| customerservice/application/ConversationApplicationService.java#takeoverConversation（:272～310） | HUMAN_TAKEOVER 分支强制读取 latest control event；**缺事件抛 INTERNAL_ERROR "接管事件缺失，数据异常"**；有事件才判操作人是否一致（本人幂等成功、他人 STATE_CONFLICT）。D31 初始化事件正是为消除该分支的缺事件矛盾 |
| customerservice/application/ConversationApplicationService.java#releaseConversation（:311～339） | 只 insert HUMAN_TAKEOVER→AGENT_ACTIVE 真实转换事件，不读 latest；对初始化事件无影响 |
| customerservice/repository/ConversationControlEventRepository.java | 仅 insert + findLatestByConversationId 两方法；**findLatestByConversationId 全仓唯一调用方是 takeoverConversation** |
| customerservice/repository/ConversationStatsMapper.java:43 | `count(*) FILTER (WHERE c.control_state='HUMAN_TAKEOVER')`：**按 conversation.control_state 计算 humanTakeoverCount，不数 control_event 行**；初始化事件不影响统计 |
| customerservice/api/ConversationControlQueryService.java#isAgentWriteAllowed | 读 conversation.control_state（HUMAN_TAKEOVER 拒绝 Agent 写），不读控制事件 |
| customerservice/application/MessageSendService.java#publishMessageSentAndSetProcessing | STAFF 非 OWNER_WEB 在满足治理条件时也可触发 Agent；HUMAN_TAKEOVER 会拦截，但 23.b 初建应直接不调用事件发布链路 |

物理证据：`apps/server/src/main/resources/db/migration/V7__import_batch.sql:84～92`：key VARCHAR(128)、request_hash VARCHAR(64)、response JSONB、PRIMARY KEY(tenant_id,key)、expires_at；幂等表 RLS 只按 Tenant。`V10__customerservice_conversations.sql:81～94`：owner_account_id 必填、unit_id 可空、conversation/message/control_event 双域 FORCE RLS，control_event.state_from/state_to VARCHAR(20) 非空、reason VARCHAR(500) 可空、operator_id 可空。本轮未修改历史 Migration，也不预设新增 Migration。

前端消费者（apps/web/src）：`admin/customerservice/ConversationDetailPage.vue`（takeover/release 操作 + 控制状态显示，无控制事件历史面板）、`conversationStats.ts`（humanTakeoverCount 卡片）、`ConversationListPage.vue`（controlState 列）、`admin/agent/AgentControlPage.vue`（AgentControl scope，独立于 conversation 控制事件）。OpenAPI 无 control-events 查询端点。

## 4. 组合授权及竞态方案（D30/D31 确认后冻结为 Spec 规则）

锁序固定：**幂等记录 → OwnerAccount → PropertyUnit（有 unit 时）→ 当前有效绑定**，同一 DataSource 显式 READ_COMMITTED 写事务，锁到提交/回滚结束。

1. Controller 协议校验；服务层经 CurrentActorService 校验内部身份/ROLE-001/002 和可信上下文一致性。跨模块只用公开端口，customerservice 不引用 identity/property 的 Repository/domain。
2. identity.api 新增用途明确的资格持锁端口，内部 Mapper 对 owner_account 使用 FOR SHARE（FOR KEY SHARE 不够：非键 status 更新可能不被挡住），按 tenant/community/id 找行并检查 ACTIVE。返回资格摘要而非跨模块实体。
3. unitId 不为空时，property 通过公开端口对房屋与绑定行 FOR SHARE，显式校验 tenant/community/unit/owner 与 effective_to IS NULL。unitId 为空时仍必须检查并锁定 ACTIVE 账号，不要求它一定拥有房屋。
4. 查询与锁都加入创建事务，不用 REQUIRES_NEW，不在端口返回时释放锁。资格查询走 TenantSqlInterceptor 的可信双域 RLS 参数链路；RLS 验证用 application_role（superuser 会假阳性）。不存在、停用、跨域、无绑定统一安全 404 NOT_FOUND，不泄露差异。
5. 创建先锁住：并发停用/解绑更新等待创建提交，随后允许停用/解绑，已有会话作为历史事实保留。停用/解绑先提交：创建查询在 READ_COMMITTED 竞争后条件重检见最新状态并拒绝，业务零新增。REPEATABLE_READ 快照本身不是资格互斥锁。
6. 当前有效绑定沿用 effective_to IS NULL，不擅自新增 effective_from<=今日、主缴费人限制或房屋状态要求。补偿/删房/重绑等改变匹配关系的写路径（createBinding/endPrimaryPayer/terminateBinding/updateBinding）需要逐项锁序复核；锁超时/死锁整体回滚，同 Key 可重试，不静默重试业务写入。

官方语义依据：[PostgreSQL 18 行锁](https://www.postgresql.org/docs/18/explicit-locking.html)与[READ_COMMITTED 竞争后的条件重检](https://www.postgresql.org/docs/18/transaction-iso.html)。锁序方案已写入 Child Spec 与并发矩阵 C1～C4/C12；真实 PostgreSQL 并发实测仍待授权实施后的自动化（本轮未执行）。

## 5. writer重算、物理Key与快照清理（v0.3.0）

### 共享 `idempotency_record` 全部 writer 清单与兼容性

2026-10-09 重新按物理 Key 派生路径计数：**11 组 Key 派生路径，7 个业务模块**（agentbridge、operations、billing、approval、workorder、customerservice、importjob）；另列 1 条仅完成既有 Key 的 BatchWorkOrderAssignmentItemExecutor，表共 12 行，不将其重复计为 claim 入口。Mapper/Repository 是下层存储适配，不重复计数；billing 四个 operation 分别核算。均为真实源码静态取证，不代表并发实测通过。

| # | 模块/实际 writer 路径 | 物理 Key | 前缀长度 + 载荷长度 = 实际长度 | claim/回收 |
|---|---|---|---|---|
| 1 | agentbridge/AgentControlPauseIdempotencyService | agent-control:pause: + hex64 | 20 + 64 = **84** | AgentIdempotencyMapper，ON CONFLICT，expires_at < NOW() |
| 2 | agentbridge/ToolPipeline → IdempotentCommand | agent-tool:<toolName>:<rawKey> | **12 + t + k**，t=工具名长度，k=原始 Key 长度；ToolPipeline 仅检查非空，无统一≤64校验；存储受 VARCHAR(128) 限制，超长报错，不能写成≤64 | 同 #1 |
| 3 | operations/FailedTaskTakeoverService | failed-task:takeover: + hex64 | 21 + 64 = **85** | OperationsIdempotencyMapper，同 #1 |
| 4 | operations/FailedTaskRetryService | failed-task:retry: + hex64 | 18 + 64 = **82** | 同 #3；独立命名空间，不能合并长度 |
| 5 | billing/BillingApplicationService | operation: + SHA256(operatorId + ':' + rawKey) hex64 | generateBills: **14+64=78**；registerPayment: **16+64=80**；adjustPayment: **14+64=78**；cancelBill: **11+64=75** | BillingRepository，expires_at <= EXCLUDED.created_at |
| 6 | approval/ApprovalRequestApplicationService | 原始 Key | **1～64**，validateKey 实际限制 | ON CONFLICT DO NOTHING，不主动过期 reclaim |
| 7 | workorder/WorkOrderApplicationService（staff/owner/Agent 建单、单笔派单） | 原始 Key | **1～64**：建单服务校验；派单 Controller/批量项入口限制；共享 claimOrReplay 自身仅检查非空，须保留调用链长度断言 | SELECT/ON CONFLICT DO NOTHING，不主动过期 reclaim |
| 8 | workorder/BatchWorkOrderAssignmentService | itemIdempotencyKey | **1～64**，DTO 校验 | expires_at <= now()，逐项 claim |
| 9 | customerservice/MessageSendService（员工/业主消息） | 原始 Key | **1～64**，ConversationController/OwnerConversationController 的 @NotBlank/@Size(max=64) | INSERT 捕获 DuplicateKeyException；每请求 deleteExpired |
| 10 | agentbridge/AgentToolController → customerservice/AgentMessageService → MessageSendService（Agent 回复内层） | agent-reply:<rawKey> | **12 + k**；原始头没有统一≤64校验；VARCHAR(128) 允许 k≤116，超出报错；与 #2 是两条不同的物理 Key | 同 #9，不得漏计内层 |
| 11 | importjob/ImportConfirmService | 原始 Key | **1～64**，ImportController @NotBlank/@Size(max=64) | 同 #9 |
| 12 | workorder/BatchWorkOrderAssignmentItemExecutor（完成/失败写） | 沿用 #8 itemIdempotencyKey | **1～64**，不产生新 key | 仅 UPDATE 既有记录，不额外计 claim 入口 |

计数口径：#10 跨模块路径不增加模块数；#12 属于完整 writer 写路径核查。物理长度是 ASCII 前缀和 hex 字符数，数据库 VARCHAR 是字符宽度；不能把客户端≤64误写为所有派生物理 Key≤64。实际前缀常量与完整源码清单存入 docs/reviews 的 Review/manifest，不修改任何旧 writer。

**23.b 物理键（B04-D36 已确认设计方向）：**

```
createStaffConversation:v1:<hex64>
hex64 = SHA-256(UTF-8(canonicalJson(["v1", tenantId, communityId, "STAFF", actorId, "createStaffConversation", rawClientKey])))
```

- 前缀长 **27**，完整 Key 固定 **27+64=91**，≤VARCHAR(128)；request_hash 固定 hex64。
- 原始 Key 直存入口已确认1～64，通过长度隔离；agent-tool:、agent-reply:、agent-control:pause:、failed-task:takeover:/retry:、billing operation: 通过实际固定前缀隔离，不能依靠其错误旧长度或假定原始头≤64。
- 命名空间数组含可信双域、actor、operationId、原始 Key；SHA-256 不是绝对无碰撞证明。C8 必须覆盖12条写路径/11组Key派生、billing四operation、Agent外层/内层和原始Key边界；现有公共/内部调用链有变化时重审。
- 不改旧 writer、claim SQL、清理行为；23.b 不用 DuplicateKeyException 捕获冲突，也不用 deleteExpired 广域清理；不照搬缺 channel 的旧消息指纹。

### 响应快照物理清理方案（B04-D34 原则批准、B04-D35 边界澄清）

**责任模块 customerservice**；拟新增 `customerservice/application/StaffConversationIdempotencyRetentionService.java`（事务清理）、`StaffConversationIdempotencyRetentionScheduler.java`（调度），扩展本模块 ConversationIdempotencyMapper。不依赖后续用户请求、importjob 的惰性清理或新 Migration，不改其他模块 writer。

1. 存储 JSONB 使用内部 envelope：schemaVersion=1、operationId=createStaffConversation、communityId、actorId、conversationId、response=首次最小 ConversationDetailResponse；不向 HTTP 暴露 envelope。重放只能取 response；清理同时验证 envelope 的版本/operation/community 和物理 Key 严格形态（固定91字符、27字符前缀、64个小写hex），避免误删其他 writer。无 envelope 的记录不冒充23.b快照，报受控数据异常供处理，不能直接重放。
2. V1 仅单 Tenant/Community：启动加载受信 `app.seed.tenant-id/community-id`（同现有身份上下文来源），立即清理一次；之后 Spring 定时调度 **fixedRate=60秒**。调度器在 finally 恢复原 SecurityContext；事务服务经代理加入独立短事务并通过 TenantSqlInterceptor 注入双域上下文，不跨Tenant扫表、不用superuser/BYPASSRLS。未来多Tenant必须另审可信枚举，不能沿客户端Tenant参数遍历。
3. 每轮使用数据库 statement_timestamp 作为 cutoff，以 expires_at/key 稳定排序，**批量1000行**，FOR UPDATE SKIP LOCKED 后同一SQL/事务 DELETE；限定可信 tenant、COMPLETED、expires_at<=cutoff、严格Key形态及envelope。DELETE再次限定选中记录的created_at/request_hash/expires_at，禁止删除并发reclaim生成的未过期新记录。不删除RUNNING、不改Conversation/Message/ControlEvent/AuditEvent。
4. **可读/重放期限严格24小时**，区间为 [claimedAt, expiresAt)；物理目标为 **expiresAt后5分钟内删除**。正常数据库/调度可用、代表性积压≤5000时，启动及每60秒批次必须达到目标；M4测满5000和并发锁负载，未达到不通过，不以逻辑过期冒充物理删除。超负载必须报告超期并调整批次设计后Review，不隐藏失败。
5. 调度/数据库不可用时不承诺假删除；下轮重试，恢复后立即执行清理并在5分钟内消化代表性积压。记录最后成功时间、删除行数、最老过期年龄；超过5分钟目标或执行失败产生不含Key/正文/快照的错误日志与运维告警；长期关闭后台调度不得验收通过。不写含正文的WorkflowTask/FailedTask/AuditEvent，不以新错误副本增加原文留存。
6. 验收 **R1～R6**：①24h前不删且可重放；②等于expiresAt已不能重放，即使未物理删；③无任何新请求、无reclaim仍在期限内查不到记录/response；④双Tenant/其他writer/RUNNING/未过期记录均保留；⑤清理与reclaim并发不误删新结果；⑥故障恢复与5000条积压清理满足5分钟目标且失败告警可观测。证据保存SQL前后计数、数据库时间、运行周期、影响行数和退出码，全部合成消息，不复制快照正文；当前未实施/未验证。
request_hash仍固定 [v1,ownerAccountId,unitId|null,channel,content]，hex64；同Key未过期异指纹409，新Key或同Key已过期都重新校验资格。claim/业务/初始化事件/审计/envelope同事务。完整授权顺序与SQL约束见下附canonical Child审阅快照；不改D30/D31。

## 6. 初始化控制事实与消费者（D31 核对结论）

- 初始化事件：state_from=state_to='HUMAN_TAKEOVER'、operator=创建员工、reason='STAFF_CONVERSATION_INIT'（固定标识，reason VARCHAR(500) 足够）、同事务、同一数据库时间口径。state_from=state_to 仅限初始化场景，不伪造 AGENT_ACTIVE 前态；既有真实转换语义不变。
- 消费者全量核对（8 项，见 §3 表）：唯一实质受益者是 takeoverConversation 的缺事件 INTERNAL_ERROR 分支（消解矛盾：创建者再次接管幂等成功、他人员工 STATE_CONFLICT）；release 只写真实转换不受影响；humanTakeoverCount 按 conversation.control_state 计算不受事件行数影响；isAgentWriteAllowed 读 control_state 不受影响；前端四消费者无控制事件历史展示；无控制事件查询 API，不新增。控制事件本身无额外代码改动，但processingState消费出现小程序文案冲突，见下；不再宣称全体消费者无影响。
- 既有 OWNER_WEB 会话（无初始化事件）takeover/release 行为不变。

### processingState / hasUnreadForOwner 初始化（B04-D32 已批准；B04-D33 仅批准小程序文案）

23.b创建事务必须显式写 `processingState=WAITING_HUMAN`、`hasUnreadForOwner=false`，不沿数据库默认RESULT或员工发送路径置true。含义：线下诉求等待人工处理，初始STAFF消息是补录，不是给业主的新回复；不表示Agent已经运行或转交。该规则仅针对23.b初建，不修改后续正常STAFF/AGENT回复置未读、业主查看清未读的规则，也不追改历史会话。

- Domain：STATE-CS-001/INV-020待审核段记录四字段初态；V12 default RESULT及V24_4 default false不需要Migration，新服务显式赋值。
- 管理详情和业主详情：ConversationResponseAssembler.detail/owner读取实际processingState，null才回退RESULT；必须断言列表→详情及D30快照重放均是首次WAITING_HUMAN，不采用null/default。hasUnreadForOwner不出现在详情协议中，测试数据库及业主首页countUnreadByOwner不增加；业主查看后仍false。
- Web业主和管理详情已有“等待人工”标签，仅PROCESSING持续轮询，WAITING_HUMAN不会误启动处理轮询。后续真回复后未读正常增加，须回归。
- **小程序文案变更（B04-D33 已批准，纳入 23.b 实施范围）**：`apps/miniapp/src/shared/conversationDomain.ts:26` 现将 WAITING_HUMAN 写为"Agent 已转人工，物业人员将继续处理"，员工直建会话实际未运行 Agent，属误导。实施时改为中性"**等待物业人员处理**"并补 miniapp `conversationDomain` 定向测试；本轮只修改 Spec，不修改小程序代码。文案落地前不得声称全体消费者无影响。
- ConversationStatsMapper统计先按最早OWNER入站消息归cohort；只有STAFF首消息的新会话不进入日期统计，不因WAITING_HUMAN/false产生首响样本或来源计数。humanTakeoverCount在合格cohort里仍按control_state计。列表/详情仍可见，不改07.b统计口径；后续首次OWNER入站后按既有规则进入cohort。

验收补项I1～I5：四字段数据库/管理详情/业主详情一致；首页未读增量0且后续真实回复增量1；不产生AgentRun/派发；Web不PROCESSING轮询、小程序不虚构Agent转交（后续文案批准后）；无OWNER入站统计增量0，首条OWNER后按cohort规则计算。新增用例含`StaffConversationInitializationIntegrationTest.java`及未来获批的小程序`conversationDomain`定向测试，本轮不编写测试代码。

## 7. Child Spec 六维 Review（v0.3.0 定向重跑）

| 维度 | v0.3.0 评级 | **v0.4.0 重跑** | 说明 |
|---|---|---|---|
| 假设合理性 | ⚠️ | **✅** | 长度 86→91 与 7 模块实算已由负责人确认（D36）；WAITING_HUMAN/false 获批（D32）；小程序冲突已有获批处置（D33） |
| 逻辑缝隙 | ❌ | **✅** | C9 同 Key 前/等于/后精确行为已冻结；清理调度/删除/恢复方案获原则批准（D34/D35）；重放授权顺序无缺口 |
| 文件清单完整性 | ✅ | **✅** | 清理 Service/Scheduler/Mapper、Retention/Initialization 测试、miniapp conversationDomain 定向测试均已列入实施范围 |
| 执行顺序 | ✅ | **✅** | 文档同步→二轮 Review 通过→Coding Ready→单独授权→M1～M5；实施期取得 C8/C9/R1～R6 运行结果 |
| 验收可测试性 | ⚠️ | **✅** | 91/全部前缀向量、同 Key C9、R1～R6、I1～I5、miniapp 文案断言均有可观察预期；运行结果按 D36 留实施期，不预标通过 |
| 风险识别 | ⚠️ | **✅** | 原文副本留存、5 分钟≠WAL/备份（D35）、配置缺失安全失败、SKIP LOCKED/reclaim 互斥、writer 误删防护、小程序误导文案均已识别并有处置 |

**六维全部 ✅（v0.4.0）。** 二轮负责人 Review"设计方案附文档同步条件通过"，文档同步已完成，无新的实质性 Blocking。剩余 C8/C9/R1～R6 运行结果属实施期验收（D36），不是设计缺口。

## 8. 文档传播清单（v0.4.0 二轮同步）

| 文档 | 修改内容 |
|---|---|
| `tasks/P016-B04-23b-staff-create-conversation.md` | v0.4.0：D32～D36 全部"待复审"转已批准；四字段初态、miniapp 文案范围、清理方案与 5 分钟边界、C8/C9/R1～R6 运行结果声明；状态转 Design Ready/Coding Ready=是 |
| `tasks/P016-B04-customer-service-knowledge.md` | 决策表登记 B04-D32～D36；23.b 行/Phase 4 行/头部/变更记录更新 |
| `docs/04-domain-model.md` | v1.1.18：23.b 四字段初态（D32）转已批准，小程序文案（D33）落档 |
| `docs/03-product-design.md` | v1.1.33：PAGE-CS-001 新建成功四字段展示；FLOW-MP-001 小程序"等待物业人员处理"文案（D33） |
| `docs/08-quality-spec.md` | v1.4.46：验收补项转已批准（四字段、miniapp 定向测试、R1～R6 含 5 分钟边界）；C8/C9/R1～R6 运行结果声明 |
| `docs/traceability-matrix.md` | v1.1.47：FR-CS-014 转 Ready；BLK-TM-B04-004 关闭（设计门槛闭合） |
| `docs/05-system-design.md` | v1.1.28：清理方案转原则批准 + 5 分钟边界 + 配置缺失安全失败（D34～D36） |
| `docs/02-v1-prd.md` | v1.1.34：AC-050 四字段初态细化（D32）——清单外一致性同步 |
| `docs/plans/completed/P016-B04-23b-staff-create-conversation.md` | v0.3.0：状态、范围、清理设计、进度与决策记录更新 |
| 本报告 | v0.4.0：二轮 Review 决策记录 D32～D36、六维重跑全 ✅、Coding Readiness、证据快照与 manifest |
| `docs/plans/completed/P016-admin-api-implementation-roadmap.md`、`docs/CURRENT.md` | 23.b 门槛/状态更新（随本轮收尾同步） |

AI Agent Spec 无变化（初建禁止触发已明确）；OpenAPI 本轮不改（enum 已含 WAITING_HUMAN、无事实错误）；生成 Client 本轮不生成，维持既有禁止边界。

## 9. 必要自动化与人工验收

见 Child Spec「验证与放行」：功能正反例、D30 重放边界、D31 初始化事件消费者回归、真实 PostgreSQL 并发矩阵 C1～C12、六类测试文件清单。授权实施后按计划先定向、再模块，执行 `npm run verify`、`npm run verify:security` 及适用契约/功能 E2E；真实 HTTP 用一次性隔离 PostgreSQL 与真实 Session；负责人页面验收提供地址/账号与检查清单（新建、重试、失效选择、详情渠道、创建者/他人接管、归还 Agent）。本轮未执行这些测试，不记录 PASS。

## 10. Coding Readiness 重跑（v0.4.0，二轮 Review 后）

| 检查项 | 结果 |
|---|---|
| Active PRD、流程、范围、角色、可信双域、Agent 禁止触发 | 满足（D07/D08/D20/D30/D31 既有批准 + D32～D36 本轮批准） |
| 领域初始化完整性 | **满足**：四字段初态获批准（D32）；小程序文案冲突已有获批处置并纳入实施范围（D33） |
| API/响应 | 既有 enum 支持 WAITING_HUMAN；不新增 hasUnreadForOwner 响应字段；201/Replayed 与 D30 不变；本轮不生成 Client |
| 幂等/审计/保留 | **满足**：91 字符/7 模块/11 组 Key 派生/12 条写路径经负责人确认（D36）；清理 envelope/60 秒/1000 行/5 分钟目标原则批准（D34），边界与运行配置按 D35 |
| 可观察验收/测试 | C1～C12（C9 同 Key 边界）、R1～R6、I1～I5、miniapp 文案断言已规划；运行结果按 D36 于实施期取得，不预标通过 |
| Traceability/独立 ExecPlan/可追溯材料 | FR-CS-014 转 Ready、BLK-TM-B04-004 关闭；ExecPlan v0.3.0；docs/reviews 快照/diff/manifest 可复核 |
| 独立 Review | **通过**（负责人二轮独立 Review："设计方案附文档同步条件通过"，文档同步已完成） |
| 无 Blocking | **满足**：无新的实质性 Blocking；剩余均为实施期验收事项 |

**正式结论：Design Ready=是；Coding Readiness 通过、Coding Ready=是（设计与门禁就绪）；实施授权=无。** 设计审批不等同实施授权；C8/C9/R1～R6 运行结果须实施阶段取得（B04-D36）。

二轮审核范围已全部处置：①writer 实算/前缀隔离（D36 确认，C8 运行结果归实施期）；②四字段初态（D32）与小程序文案（D33 纳入范围）；③清理 envelope/60 秒/1000 行/5 分钟目标（D34 原则批准、D35 边界澄清、R1～R6 归实施期）；④同 Key C9（D36 确认方向，运行结果归实施期）；⑤canonical 快照/diff/manifest（本轮补齐，见 §12）。

## 11. 本轮验证与限制

保持分支 `codex/p016-b04-23b-staff-create-conversation`；保护启动前已有的8份稳定文档修改及新增Review/ExecPlan。只改受影响文档，不改.gitignore、不force add、不提交/合并。执行数值/路径/规范/状态/范围检查、git diff --check及check:openapi；实际命令结果见manifest。未运行Java/Web/小程序/真实PostgreSQL新增测试，不宣称初始化、清理或并发功能已通过。

## 12. ignored tasks 的证据追溯（沿用既有约定）

canonical Child/Batch继续在ignored tasks，不改变目录制度。docs/reviews中保留：v0.2.0 Child与本轮前Batch只读snapshot；v0.3.0 Child与本轮后Batch逐字snapshot；两份定向before/after diff；tracked文档工作区diff；SHA-256 manifest记录分支、HEAD、canonical路径、snapshot对应、检查退出码和Ready状态。snapshot仅审阅证据，不是新建可编辑Spec；负责人Review/未来PR通过快照与diff复核，无需本地tasks可见。未Commit材料须列入未来PR受跟踪文件；本轮不自行创建PR。manifest不对自身写自引用hash，避免循环。

本轮实际 check（2026-10-09 二轮同步后）：`npm run check:openapi` 退出 0（0 errors/68 warnings，未超基线）；`git diff --check` 退出 0；版本一致性核对 PRD v1.1.34 / Product Design v1.1.33 / Domain v1.1.18 / System Design v1.1.28 / OpenAPI v1.1.42 / Quality v1.4.46 / Traceability v1.1.47 全部与各文档 frontmatter 一致；"待复审/待审核"残留扫描仅剩修订记录历史描述。数值/路径/快照 hash 记录于 manifest。此处 PASS 指文档静态检查通过，与 §10 的 Design Ready=是、Coding Ready=是、实施授权=无结论一致。
