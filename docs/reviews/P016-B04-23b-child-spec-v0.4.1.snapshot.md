# 任务级 Child Spec：P016-B04-23.b 员工新建客服会话
> 状态：负责人基于 v0.4.0 独立 Review=Pass，Design Ready=是、Coding Ready=是；本轮校正 M2 实施事实与进度，不改变已批准业务语义。正式实施授权仅限 23.b，M1/M2 已完成，M3 未开始 | v0.4.1 | 2026-10-09

## 目标、范围与关联

- 父 Batch Spec / Phase / Candidate：P016-B04 客服会话与知识库 / Phase 4 / P014-API-23.b。
- 目标：让有权客服从管理端为物业人员收到的线下或其他渠道诉求建立真实 Conversation 和首条 Message。
- 范围：发起角色、目标业主与房屋选择、来源渠道、首条消息、初始状态（含初始化控制事实）、Agent 触发、审计、幂等（含历史结果重放）和页面状态。
- Out of Scope：业主端代登录/冒充、绕过 OwnerAccount 直接创建未知客户实体、短信/微信外部发送、23.c 工单关联。
- 依赖证据：P015 v1.2.3 标记 23.b Not Ready；Active FR-CS-002/009/014、PAGE-CS-001/002、STATE-CS-001、INV-020；管理端已有 list/get/message/takeover/release，OpenAPI `createStaffConversation` 已进入 v1.1.42，M2 Java 创建事务链已完成，管理端页面仍待 M3。现有 conversation.owner_account_id 为非空外键、unit_id 可空；OwnerConversationCreateRequest 的 OWNER_WEB 来源与业主登录上下文专用，不能拿来给员工冒用。
- 修订说明：v0.1.0 的两个待决问题已由负责人于 2026-10-09 批准（D30/D31），v0.2.0 送审结论 Changes Required；v0.3.0 定向修订长度/初始化字段/清理/C9/证据追溯后再次送审。**v0.4.0：负责人二轮独立 Review 结论为"设计方案附文档同步条件通过"，五项确认登记为 B04-D32～D36**（四字段初态、小程序文案、清理方案原则批准、5 分钟边界、91 字符/隔离/C9 方向确认），本版将全部"待复审"转为已批准并同步文档；C8/C9/R1～R6 运行结果仍须实施阶段取得。**v0.4.1 仅校正 D33/D34/D35 的交叉引用，不改变 v0.4.0 已批准规则。**

## 业务与安全语义

| 项目 | 已确认事实或不适用 | 本 Spec 已确认规则与剩余解阻条件 |
|---|---|---|
| Actor、角色、Tenant 与数据权限 | 会话管理现有 ROLE-001/002；目标对象必须处于服务端可信 Tenant/Community；Staff 身份来自认证上下文 | ROLE-001/002 按各自现有客服数据域操作；只允许当前 Tenant/Community 下 ACTIVE OwnerAccount；客户端不得指定 Tenant、Community 或 senderId |
| 前置状态、状态转换、终态 | STATE-CS-001 已有 OPEN/WAITING_OWNER/WAITING_STAFF/RESOLVED 与独立 Agent 控制状态 | 新会话四字段初态（B04-D32 已批准）：WAITING_STAFF + HUMAN_TAKEOVER + processingState=WAITING_HUMAN + hasUnreadForOwner=false，创建事务显式写入；同一事务追加初始化控制事实（见「初始化控制事实」）；等待客服显式处理，默认不触发 Agent |
| 单笔/批量语义与上限 | 单次建立一条 Conversation 和一条首 Message | 不支持批量导入联系人或会话；与 B03 10.b 无关 |
| 逐项结果、部分失败与补偿 | Conversation 与首 Message 应原子创建 | Conversation、首 Message、初始化控制事件和成功审计在同一事务内提交；失败不留下空对话、半成品消息、孤儿控制事件或完成态幂等记录 |
| 幂等键、重复请求与重试 | 现有 createStaffMessage 以 Idempotency-Key 处理重试；OwnerConversationCreate 当前无幂等键；`idempotency_record` 以 `(tenant_id,key)` 唯一、`expires_at` 24 小时 | 新写接口必需 Idempotency-Key；物理键/指纹/claim/重放见「幂等作用域与物理设计」；保留期 D20 统一 24 小时 |
| 并发、版本与事务边界 | Conversation 使用 version；新会话无既有版本竞争 | 首次建 Conversation、Message、初始化控制事件、审计、幂等完成同事务；不创建 AgentRun/Outbox/MessageSentEvent，无派发遗漏问题 |
| 错误状态与错误码 | 既有对象不存在/越权按不泄露约定返回；Message 内容长度上限 4000；Message Channel 已定义 | 无效/停用业主、房屋不属于该业主或越 Tenant 统一 404 NOT_FOUND 不泄露差异；重复幂等载荷冲突使用稳定 409 IDEMPOTENCY_CONFLICT；处理中 409 TASK_IN_PROGRESS |
| 审计、敏感字段与保留 | Message 内容不可变，senderType/senderId/senderName/channel/时间为事实；AuditEvent 是审计权威 | 写脱敏会话创建审计；context 仅 ownerAccountId、可选 unitId、channel、messageId 白名单字段，不复写消息正文、手机号或原始幂等 Key |
| Agent/审批/跨服务边界 | OwnerConversation 路径会创建 owner 消息并通知 Agent；Agent Spec 触发路径聚焦业主消息；人工接管下 Agent 写拒绝 | 员工发起的新会话初始处于人工接管，默认不产生 Agent 触发事件；如未来新增 Agent 处理入口，须单独传播和 Review Agent 触发语义 |
| 来源渠道与首条消息 | Message Channel 枚举为 OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER；STAFF 消息由认证账号标识 | 表单要求选择 PHONE/WECHAT/OFFLINE/OTHER；首条消息 senderType=STAFF，发送者/时间/原文不可变；不得用 OWNER_WEB 伪装员工来源 |

### 负责人已确认规则

负责人于 2026-10-04 确认 B04-D07/D08：

- 仅 ROLE-001/002 在各自现有客服数据域操作；目标为当前 Tenant/Community 下 ACTIVE OwnerAccount。unitId 可选，提供时校验该账号当前有效绑定；不支持无账号外部联系人，不新建或冒充业主账号。
- Conversation 与首条 STAFF Message 同事务创建，初态 WAITING_STAFF/HUMAN_TAKEOVER，默认不触发 Agent。
- 来源限 PHONE/WECHAT/OFFLINE/OTHER，不允许员工作为 OWNER_WEB 来源；写入脱敏审计。
- 必需 Idempotency-Key；同键同载荷重放原结果，同键异载荷 409。

负责人于 2026-10-04 确认 B04-D20：幂等记录保留期沿用项目统一口径 **24 小时**（`idempotency_record.expires_at`，与审批过期对齐，V7 迁移「假设 5」）；该保留期写入 API Contract 与 Quality Spec，各接口引用统一策略，不各自定义。

**负责人于 2026-10-09 确认 B04-D30（23.b-D21，幂等历史结果重放）——批准推荐方案：**

1. 原请求已经成功提交，且原 Key 仍处于 24 小时有效期内时，即使业主随后停用或房屋绑定已终止，也允许重放首次成功结果。
2. 重放前必须验证当前员工的角色权限（ROLE-001/002）、可信 Tenant/Community 以及原 Conversation 的当前可见性；不可见时禁止返回历史响应中的敏感信息。
3. 仅允许重放原始响应快照：不重新创建 Conversation、Message、ControlEvent 或 AuditEvent。
4. 新 Key 或过期 Key 必须重新校验 ACTIVE 业主及有效绑定。
5. 请求指纹不同仍按幂等冲突处理（409 IDEMPOTENCY_CONFLICT），与业主当前状态无关。

**负责人于 2026-10-09 确认 B04-D31（23.b-D22，人工接管初始化事实）——批准推荐方案：**

1. 新建员工会话时，除初始化为 WAITING_STAFF/HUMAN_TAKEOVER 外，必须在同一事务内追加一条 `HUMAN_TAKEOVER → HUMAN_TAKEOVER` 初始化控制事件；`operatorId` 使用真实创建员工，`reason` 使用固定且可识别的初始化标识。
2. 该事件代表初始化事实，不代表真实的状态机转换；不得伪造 `AGENT_ACTIVE` 前态。
3. 必须全面核对 takeover/release、控制事件查询、统计及界面展示等消费者，保证创建者再次接管、其他员工接管、归还 Agent 均符合既有权限语义。

编号说明：B04 主 Batch 决策表已用至 B04-D29（07.b 的 D21/D22 与 11.b 的 D27～D29 均已占用）；上述两项在主 Spec 决策表登记为 **B04-D30/D31**，与 23.b Review 报告 §10 的"待确认 1/2"及本轮口头编号"23.b D21/D22"交叉对应，不复用 07.b 的 D21/D22 编号。

幂等作用域还须遵循 System Design §9.1 的可信 Tenant、actor、operationId 和客户端 Key 组合；当前物理主键只有 `(tenant_id,key)`，因此实现 Review 必须确认下述存储键映射无跨主体/跨操作碰撞。不因此预设新增表或 Migration。

## 幂等作用域与物理设计（本轮取证结论，待实现 Review 确认）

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
- 命名空间数组含可信双域、actor、operationId、原始 Key；SHA-256 不是绝对无碰撞证明。C8 必须覆盖12条写路径/11组Key派生、billing四operation、Agent外层/内层和原始Key边界；现有公共/内部调用链有变化时重审。**C8/C9/R1～R6 的运行结果须在实施阶段取得，不得标为已通过（B04-D36）。**
- 不改旧 writer、claim SQL、清理行为；23.b 不用 DuplicateKeyException 捕获冲突，也不用 deleteExpired 广域清理；不照搬缺 channel 的旧消息指纹。

### 响应快照物理清理方案（B04-D34 原则批准、B04-D35 边界澄清）

**责任模块 customerservice**；拟新增 `customerservice/application/StaffConversationIdempotencyRetentionService.java`（事务清理）、`StaffConversationIdempotencyRetentionScheduler.java`（调度），扩展本模块 ConversationIdempotencyMapper。不依赖后续用户请求、importjob 的惰性清理或新 Migration，不改其他模块 writer。

1. 存储 JSONB 使用内部 envelope：schemaVersion=1、operationId=createStaffConversation、communityId、actorId、conversationId、response=首次最小 ConversationDetailResponse；不向 HTTP 暴露 envelope。重放只能取 response；清理同时验证 envelope 的版本/operation/community 和物理 Key 严格形态（固定91字符、27字符前缀、64个小写hex），避免误删其他 writer。无 envelope 的记录不冒充23.b快照，报受控数据异常供处理，不能直接重放。
2. V1 仅单 Tenant/Community：启动加载受信 `app.seed.tenant-id/community-id`（同现有身份上下文来源），立即清理一次；之后 Spring 定时调度 **fixedRate=60秒**。调度器在 finally 恢复原 SecurityContext；事务服务经代理加入独立短事务并通过 TenantSqlInterceptor 注入双域上下文，不跨Tenant扫表、不用superuser/BYPASSRLS。**配置缺失时必须安全失败**（跳过本轮清理并告警，绝不无上下文裸跑、不绕过 RLS，B04-D35）。未来多Tenant必须另审可信枚举，不能沿客户端Tenant参数遍历。
3. 每轮使用数据库 statement_timestamp 作为 cutoff，以 expires_at/key 稳定排序，**批量1000行**，FOR UPDATE SKIP LOCKED 后同一SQL/事务 DELETE；限定可信 tenant、COMPLETED、expires_at<=cutoff、严格Key形态及envelope。DELETE再次限定选中记录的created_at/request_hash/expires_at，禁止删除并发reclaim生成的未过期新记录。不删除RUNNING、不改Conversation/Message/ControlEvent/AuditEvent。
4. **可读/重放期限严格24小时**，区间为 [claimedAt, expiresAt)；物理目标为 **expiresAt后5分钟内删除**。正常数据库/调度可用、代表性积压≤5000时，启动及每60秒批次必须达到目标；M4测满5000和并发锁负载，未达到不通过，不以逻辑过期冒充物理删除。超负载必须报告超期并调整批次设计后Review，不隐藏失败。**5 分钟是在线数据库记录清理目标，不代表 PostgreSQL WAL 或备份数据的同步彻底擦除（B04-D35）**；对外说明与验收材料不得暗示安全级擦除。
5. 调度/数据库不可用时不承诺假删除；下轮重试，恢复后立即执行清理并在5分钟内消化代表性积压。记录最后成功时间、删除行数、最老过期年龄；超过5分钟目标或执行失败产生不含Key/正文/快照的错误日志与运维告警；长期关闭后台调度不得验收通过。不写含正文的WorkflowTask/FailedTask/AuditEvent，不以新错误副本增加原文留存。
6. 验收 **R1～R6**：①24h前不删且可重放；②等于expiresAt已不能重放，即使未物理删；③无任何新请求、无reclaim仍在期限内查不到记录/response；④双Tenant/其他writer/RUNNING/未过期记录均保留；⑤清理与reclaim并发不误删新结果；⑥故障恢复与5000条积压清理满足5分钟目标且失败告警可观测。证据保存SQL前后计数、数据库时间、运行周期、影响行数和退出码，全部合成消息，不复制快照正文；当前未实施/未验证。
### request_hash 指纹

固定版本、固定字段顺序的规范化 JSON：`["v1", ownerAccountId, unitId|null, channel, content]`。

- UUID 规范化为小写连字符形式；`unitId` 省略与 null 统一为 null；`content` 精确保留原文，仅拒绝全空白/超过 4000，不做大小写、换行或首尾空白折叠。
- `channel` 参与指纹：同 Key 改渠道必须冲突。
- 其他语义字段新增时须升级指纹版本并同步本 Spec。
- content 原文不写日志/审计；指纹比较只在同一物理键（同一语义域）内进行。

### 原子 claim、重放授权顺序与过期边界

claim 与建会话、消息、初始化控制事件、审计、COMPLETED 响应快照**全部在同一事务**：

1. `INSERT … ON CONFLICT (tenant_id,key) DO UPDATE … WHERE expires_at <= <数据库本次判定时间>` 抢占或回收过期记录；数据库时间统一使用（claim、expires_at 写入、过期判定三处同一时钟口径，不混用应用时钟与事务开始 `NOW()` 而不说明）。
2. claim 成功（影响 1 行）→ 执行资格校验（见「组合授权与锁序」）→ 写业务 → 审计 → `UPDATE … SET status='COMPLETED', response=<快照> WHERE tenant_id=? AND key=? AND request_hash=? AND status='RUNNING'`，断言影响 1 行；序列化或审计失败整体回滚（含 claim），旧过期结果随事务恢复。claim/回读使用数据库statement_timestamp判定；唯一锁等待后回读若已到expiresAt须有限重新claim，不用事务开始NOW()返回已过期快照。
3. claim 返回 0：`READ_COMMITTED` 下另起一条 SELECT 读取胜者已提交的记录（唯一键等待败者在胜者提交后可见）：
   - `request_hash` 不同 → **409 IDEMPOTENCY_CONFLICT**（指纹不同仍按幂等冲突处理，与业主状态无关，D30-5）。
   - 同指纹 + `status=COMPLETED` → **重放路径**（D30）：
     a. 校验当前员工 ROLE-001/002 与可信 Tenant/Community 一致性（失败按既有 401/403）；
     b. 校验原 Conversation 当前可见性（同一授权边界下 `findById`）；**不可见 → 安全 404，不返回历史响应中的任何敏感信息**；
     c. 可见 → 返回原始响应快照 + `Idempotency-Replayed: true`；不重新创建 Conversation/Message/ControlEvent/AuditEvent，不重置任何业务状态。
   - 同指纹 + `status=RUNNING`（既有未过期）→ **409 TASK_IN_PROGRESS**，禁止抢占。
4. **新 Key 或过期 Key 走首次路径**：重新校验 ACTIVE 业主及有效绑定（D30-4）；过期后可重新创建，旧会话不删除、不合并，UI 说明超期不保证去重。
5. 保留期从首次 claim 的数据库时间起 24 小时，不因重放续期。
6. HTTP 语义：首次/重放均 **201**（沿用现有契约），重放带 `Idempotency-Replayed: true` 并返回同一首次快照；要改为 200 必须先补契约，不照抄 messages 的 200。

**重放授权顺序（D30 的关键语义）**：指纹比较先于一切资格检查（异载荷总是 409）→ 角色/双域 → 会话可见性 → 快照重放。业主停用/绑定终止**不阻断**同键同指纹的历史结果重放，但**新 Key/过期 Key 必须重新过 ACTIVE/绑定校验**；重放路径绝不可省略可见性检查而直接吐快照。

## 组合授权与锁序（identity/property 资格端口）

同一 DataSource 的显式 `READ_COMMITTED` 写事务，**锁序固定：幂等记录 → OwnerAccount → PropertyUnit（有 unit 时）→ 当前有效绑定**，锁到提交/回滚结束。

1. Controller 完成协议校验（未知字段拒绝、content/channel/Key 边界）；服务层通过 `CurrentActorService` 再校验内部身份/ROLE-001/002 与可信上下文一致性（actor ID 与 TenantContext.operatorId 一致，禁止请求体 senderId）。跨模块只用公开端口：customerservice 不引用 identity/property 的 Repository/domain。
2. **identity.api 新增用途明确的资格持锁端口**（`StaffConversationOwnerEligibilityPort`），内部 Mapper 对 `owner_account` 使用 **FOR SHARE**（`FOR KEY SHARE` 不够：非键 `status` 更新可能不被挡住），按可信 tenant/community/id 找行并检查 ACTIVE；返回资格摘要，不返回跨模块实体。
3. `unitId` 不为空时，**property.api 新增 `StaffConversationPropertyEligibilityPort`**，对房屋与绑定行 FOR SHARE，显式校验 tenant/community/unit/owner 与 `effective_to IS NULL`。`unitId` 为空时仍必须检查并锁定 ACTIVE 账号，不要求它一定拥有房屋。
4. 查询与锁都加入创建事务（同一 DataSource、同一连接），**不用 REQUIRES_NEW**，不在端口返回时释放锁。资格端口必须走 `TenantSqlInterceptor` 注入的可信 Tenant/Community 事务局部 RLS 参数链路（不得假定裸 JdbcTemplate 自动注入）；RLS 验证用 `application_role`，不用 superuser（否则假阳性）。
5. **竞态语义**（本轮源码核查结论，见 Review 报告证据）：
   - 现有 `OwnerAccountApplicationService.disableOwnerAccount`（@Transactional，普通读 + update）、`PropertyLedgerApplicationService.terminateBinding`/`updateBinding`/`createBinding`+`endPrimaryPayer` 均为普通读 + 条件 update（版本控制），无显式资格锁。
   - 创建先持锁：并发停用/解绑的 UPDATE 等待创建提交，随后允许停用/解绑，已有会话作为历史事实保留。
   - 停用/解绑先提交：创建的 FOR SHARE 查询在 READ_COMMITTED 竞争后条件重检见最新状态并拒绝，业务零新增。
   - `REPEATABLE_READ` 快照本身不是资格互斥锁，不能替代行锁。
   - 补偿/删房/重绑等改变匹配关系的写路径需逐项锁序复核（`createBinding` 插入新行与主缴费人唯一约束、`endPrimaryPayer` 更新旧行、`terminateBinding` 设 `effective_to`）；锁超时/死锁整体回滚，同 Key 可安全重试，不静默重试业务写入。
6. 统一安全错误：不存在、停用、跨域、无有效绑定 → **404 NOT_FOUND**，不泄露差异（契约已按此描述）。

## 初始化控制事实（D31/B04-D31）

- 创建事务内除 Conversation、首条 STAFF Message 外，追加一条 `conversation_control_event`：`state_from='HUMAN_TAKEOVER'`、`state_to='HUMAN_TAKEOVER'`、`operator_id=<真实创建员工>`、`reason='STAFF_CONVERSATION_INIT'`（固定且可识别的初始化标识，≤500 字符列宽）、`occurred_at=<同一数据库时间口径>`。
- 该事件**代表初始化事实，不是真实状态机转换**；`state_from` 允许等于 `state_to` 仅限此初始化场景，**不得伪造 AGENT_ACTIVE 前态**。既有真实转换事件语义不变（AGENT_ACTIVE↔HUMAN_TAKEOVER 成对出现）。
- 不修改 V10 Migration；`state_from/state_to VARCHAR(20) NOT NULL` 足够容纳。


### processingState / hasUnreadForOwner 初始化（B04-D32 已批准；B04-D33 仅批准小程序文案）

23.b创建事务必须显式写 `processingState=WAITING_HUMAN`、`hasUnreadForOwner=false`，不沿数据库默认RESULT或员工发送路径置true。含义：线下诉求等待人工处理，初始STAFF消息是补录，不是给业主的新回复；不表示Agent已经运行或转交。该规则仅针对23.b初建，不修改后续正常STAFF/AGENT回复置未读、业主查看清未读的规则，也不追改历史会话。

- Domain：STATE-CS-001/INV-020 记录四字段初态（B04-D32 已批准）；V12 default RESULT 及 V24_4 default false 不需要 Migration，新服务显式赋值。
- 管理详情和业主详情：ConversationResponseAssembler.detail/owner读取实际processingState，null才回退RESULT；必须断言列表→详情及D30快照重放均是首次WAITING_HUMAN，不采用null/default。hasUnreadForOwner不出现在详情协议中，测试数据库及业主首页countUnreadByOwner不增加；业主查看后仍false。
- Web业主和管理详情已有“等待人工”标签，仅PROCESSING持续轮询，WAITING_HUMAN不会误启动处理轮询。后续真回复后未读正常增加，须回归。
- **小程序文案变更（B04-D33 已批准，纳入 23.b 实施范围）**：`apps/miniapp/src/shared/conversationDomain.ts:26` 现将 WAITING_HUMAN 写为"Agent 已转人工，物业人员将继续处理"，员工直建会话实际未运行 Agent，属误导。实施时改为中性"**等待物业人员处理**"，并补 miniapp `conversationDomain` 定向测试（文案映射与详情展示回归）；**本轮只修改 Spec，不修改小程序代码**。文案落地前不得声称全体消费者无影响。
- ConversationStatsMapper统计先按最早OWNER入站消息归cohort；只有STAFF首消息的新会话不进入日期统计，不因WAITING_HUMAN/false产生首响样本或来源计数。humanTakeoverCount在合格cohort里仍按control_state计。列表/详情仍可见，不改07.b统计口径；后续首次OWNER入站后按既有规则进入cohort。

验收补项I1～I5：四字段数据库/管理详情/业主详情一致；首页未读增量0且后续真实回复增量1；不产生AgentRun/派发；Web不PROCESSING轮询、小程序不虚构Agent转交（文案按 B04-D33 改"等待物业人员处理"后断言）；无OWNER入站统计增量0，首条OWNER后按cohort规则计算。新增用例含`StaffConversationInitializationIntegrationTest.java`及小程序`conversationDomain`定向测试（B04-D33 已批准纳入范围），本轮不编写测试代码。
### 消费者全面核对（2026-10-09 源码取证）

| 消费者 | 现状 | 初始化事件影响 | 处置 |
|---|---|---|---|
| `ConversationApplicationService#takeoverConversation`（唯一 `findLatestByConversationId` 调用方） | HUMAN_TAKEOVER 分支强制读最新事件：**缺事件抛 INTERNAL_ERROR**；有事件判 operatorId 是否本人 | **核心受益者**：创建者再次接管走"事件 operatorId=本人"分支幂等成功；他人员工接管得 STATE_CONFLICT（既有语义） | 回归必测（见验证节） |
| `ConversationApplicationService#releaseConversation` | 只 insert 真实转换事件（HUMAN_TAKEOVER→AGENT_ACTIVE），不读 latest | 无影响；release 后再 takeover 正常写 AGENT_ACTIVE→HUMAN_TAKEOVER | 回归必测 |
| `humanTakeoverCount` 统计（`ConversationStatsMapper`：`count(*) FILTER (WHERE c.control_state='HUMAN_TAKEOVER')`） | 按 **conversation.control_state** 计算，不数 control_event 行 | **无影响**：初始化事件不改变计数口径 | 断言事件行数≠计数 |
| `ConversationControlQueryService.isAgentWriteAllowed`（agentbridge 门禁） | 读 conversation.control_state | 无影响 | 回归 |
| 前端 `ConversationDetailPage` | takeover/release 操作 + 控制状态显示；不展示控制事件历史列表 | 无展示影响；创建者再次接管按钮行为正确 | 回归 + 手工验收 |
| 前端 `conversationStats.ts`、`ConversationListPage` | 读统计/列表 API 的 controlState | 无影响 | 回归 |
| `AgentControlPage`（AgentControl scope，agent_control 表） | 与 conversation control_event 无关 | 无影响 | 不改 |
| 控制事件查询 API | **不存在**（OpenAPI 无 control-events 端点） | 不新增；未来若新增查询 API，须可识别初始化事件 | 记录边界 |

- 全部消费者核对结论：控制事件本身无需改既有消费者；processingState的小程序既有文案存在上述冲突，不能宣称全体消费者无需改动；初始化事件让 takeover 缺事件 INTERNAL_ERROR 矛盾消解（D31 的目的）。
- 既有 OWNER_WEB 创建会话（无初始化事件）的 takeover/release 行为不变：老会话仍走 AGENT_ACTIVE 分支或既有事件判断。

## 契约与实现影响

- 产品文档传播：已写入 PRD FR-CS-014/BR-037/AC-050、PAGE-CS-001、Domain Model（INV-020/STATE-CS-001）和 Agent Spec；本轮按 D30/D31 更新 PRD 重放规则、Domain Model 初始化控制事实、System Design §9.1 物理键规则、OpenAPI 重放语义、Quality 测试口径与 Traceability 阻塞描述。
- OpenAPI、生成 Client 与错误模型：`POST /conversations` (`createStaffConversation`) 已存在；本轮补 description 的重放授权顺序（D30）、404 隐藏语义、`Idempotency-Replayed` 头说明；不改路径/方法/请求响应结构。M2 已按仓库命令生成 Client 并重复生成核验 SHA-256 稳定；`check:client` 与 HEAD 比较因批准中的 OpenAPI/生成代码工作区差异退出 1，详细状态见受跟踪实现 manifest。
- Backend / Frontend：见「文件清单与实施顺序」；表单不暴露可信 Tenant/Community/senderId。
- Database / Migration / 存量数据：复用既有 `idempotency_record` 与 `conversation_control_event`，**不新增 Migration**；不修改 V7/V10。
- 权限及审计实现：SecurityConfig 现有 conversations 路径 ROLE-001/002 matcher 已覆盖，原则上只补测试；审计 `CUSTOMER_SERVICE/STAFF/SUCCESS/STAFF_CONVERSATION_CREATED`、objectType=conversation、objectId/correlationId=conversationId、context 白名单（ownerAccountId、可选 unitId、channel、messageId），`AuditEventService.append` 同事务，不用 appendIsolated。

## 文件清单与实施顺序（正式授权仅限 23.b；M2 路径按实际实现校准）

**顺序 M2（契约与后端，编码授权后）：**

1. `docs/06-api-contract.yaml`（已在本轮文档阶段修订）→ 生成 Client `packages/api-client`。
2. `customerservice/dto/StaffConversationCreateRequest.java`、`customerservice/application/StaffConversationCreateApplicationService.java`（JsonNode 精确字段校验；创建 Conversation + STAFF Message + 初始化控制事件 + 审计 + 幂等完成，同事务）。
3. 新增 `customerservice/application/StaffConversationIdempotencyRetentionService.java`、`StaffConversationIdempotencyRetentionScheduler.java`；`customerservice/repository/ConversationIdempotencyMapper.java`（专属原子 claim/reclaim/complete/delete 语义）；`customerservice/application/StaffConversationIdempotencyCodec.java`（物理键/指纹规范化）。不修改通用 `IdempotencyRepository` 或其他 writer。
4. `identity/api/StaffConversationOwnerEligibilityPort.java`、`identity/application/OwnerAccountApplicationService.java`、`identity/repository/OwnerAccountMapper.java`、`OwnerAccountRepository.java`/`OwnerAccountRepositoryImpl.java`（现有应用服务实现 MANDATORY 资格持锁端口，FOR SHARE + ACTIVE + 显式双域）。
5. `property/api/StaffConversationPropertyEligibilityPort.java`、`property/application/StaffConversationPropertyEligibilityService.java`、`property/repository/PropertyBindingMapper.java`、`PropertyUnitMapper.java`（FOR SHARE + 显式双域 + effective_to IS NULL）。
6. `customerservice/controller/ConversationController.java`（根 POST 接线、初次/重放均 201、Idempotency-Replayed 头）。
7. Conversation/Message/ControlEvent 既有仓库复用；若新查询/行数断言需要，再明确列入并重新 Review。
8. `config/SecurityConfig.java` 原则上不改（现有 matcher 覆盖），只补测试。

**顺序 M3（前端与验证）：**

9. `apps/web/src/admin/customerservice/ConversationListPage.vue`、新增 `StaffConversationCreateDialog.vue`；复用已批准的账号列表/详情 API 的 bindings，不新建选择 API。
10. `apps/miniapp/src/shared/conversationDomain.ts`（B04-D33）：WAITING_HUMAN 文案改为"等待物业人员处理"，仅此一处文案变更，不虚构 Agent 转交。
11. 测试文件（见验证节，含 miniapp conversationDomain 定向测试）。

**不改**：V7/V10 等 Migration、Agent Spec（已明确禁止触发）、ADR-021 边界（不得扩大只读例外到本写入口）、既有 11 组 Key 派生路径（7模块）、owner 端 OwnerConversationApplicationService。

## 验证与放行

### 功能正反例

- 正例：ROLE-002 选择其范围内 ACTIVE 业主及有效绑定房屋、PHONE 来源和有效内容，提交后只建立一个 STAFF 首消息 Conversation + 一条初始化控制事件 + 一条审计。
- 反例：匿名/ROLE-003/004/005 拒绝；另一 Tenant/Community 的 owner/unit 被拒（404 隐藏）；失效绑定/停用账号/超长空白消息/未知字段被拒且无部分记录。
- 重复与并发：同一 Idempotency-Key+载荷重放返回同一结果 + `Idempotency-Replayed: true`；相同键不同载荷 409；并发重复点击不产生重复 Conversation。

### D30 重放边界（可观察断言）

- 首次成功后停用业主 → 同 Key 同指纹重放仍返回首次快照（201 + Replayed），无新 Conversation/Message/ControlEvent/AuditEvent（各表行数不变）。
- 首次成功后终止房屋绑定 → 同上。
- 重放时当前员工已无 ROLE-001/002 或跨双域 → 401/403，不返回快照。
- 重放时原会话对该员工不可见 → 404，响应不含历史敏感信息（断言响应体无 ownerAccountId/正文）。
- 同 Key 异指纹（含仅改 channel、仅改 content、仅改 unitId）→ 409 IDEMPOTENCY_CONFLICT，即使业主已停用。
- 新 Key 同载荷 + 业主已停用 → 走首次路径被拒（404），不重放旧结果。
- 过期 Key（>24h）同载荷 → 走首次路径；业主仍 ACTIVE 时成功创建**新**会话，旧会话保留；UI 说明超期不保证去重。
- RUNNING 并发 → 409 TASK_IN_PROGRESS。

### D31 初始化事件与消费者回归（可观察断言）

- 创建后：conversation.control_state=HUMAN_TAKEOVER、control_event 恰好 1 行且 state_from=state_to=HUMAN_TAKEOVER、operator=创建者、reason=固定初始化标识。
- 创建者再次 takeover → 幂等成功（不 INTERNAL_ERROR、不新增事件）。
- 其他员工 takeover → 409 STATE_CONFLICT"该对话已被其他客服接管"。
- release → AGENT_ACTIVE + 真实转换事件（HUMAN_TAKEOVER→AGENT_ACTIVE）；release 后再 takeover 正常。
- `humanTakeoverCount` 只按 conversation.control_state 计数，初始化事件行数不影响（构造多事件场景断言）。
- 暂停叠加（agentPaused）与既有 takeover/release 对 OWNER_WEB 会话行为回归不变。
- 人工接管/暂停下 Agent 写工具被拒（AC-008 既有门禁回归）。

### 真实 PostgreSQL 并发验收矩阵（Testcontainers 真实库 + 非 BYPASSRLS 角色 + 独立事务连接 + 显式同步屏障；不得用 H2/串行 HTTP/只验异常类型代替）

| # | 场景 | 期望 |
|---|---|---|
| C1 | 创建先持锁 / 停用后至 | 创建提交后停用成功；会话保留为历史事实 |
| C2 | 停用先提交 / 创建后至 | 创建 404；零新增 |
| C3 | 创建先持锁 / 解绑后至 | 同 C1 |
| C4 | 解绑先提交 / 创建后至 | 同 C2 |
| C5 | 同键同载荷并发 ×2 | 恰好 1 条会话；败者重放同一快照 |
| C6 | 同键异载荷并发 | 一方 409 |
| C7 | 赢家回滚（审计/序列化失败注入） | claim 随事务回滚；同 Key 可重试成功 |
| C8 | 同 actor 异 operation / 同 operation 异 actor / 异 community 同客户端 Key | 互不碰撞、互不重放（writer 交叉测试，含与 11 组 Key 派生路径/12条写路径的 key 形态对照断言） |
| C9 | **同一原始 Key、同 actor/operation/双域**在 t<expiresAt、t=expiresAt、t>expiresAt；资格有效/已失效；清理未执行/已删与reclaim并发 | 前：同载荷201重放（含停用/解绑后），异载荷409；等于及后：同Key走首次路径，资格有效创建新会话/消息/初始化事件/审计，资格失效404且零新增；过期后改变载荷也作为新请求，不冲突旧指纹；未续期，旧会话保留；清理不误删未过期新快照 |
| C10 | 并发 takeover（创建者 vs 他人） | 与 D31 语义一致 |
| C11 | 重放路径并发（停用竞态下同 Key 重放 ×2） | 均返回首次快照，无副作用写入 |
| C12 | 锁超时/死锁 | 整体回滚，无部分记录；可安全重试 |

### 测试文件清单

- 新增 `apps/server/src/test/java/com/propertyagent/server/customerservice/StaffConversationCreateIntegrationTest.java`：角色 401/403、成功两业务行+初始化事件+审计、双域隐藏、账号停用/绑定失效、unit 省略、空白/4000 边界/非法渠道/未知字段；对 AgentRun/WorkflowTask/事件发布做零增量断言。
- 新增 `StaffConversationCreatePostgreSQLConcurrencyTest.java`：上表 C1～C12。
- 新增 `StaffConversationIdempotencyRetentionIntegrationTest.java`、`StaffConversationInitializationIntegrationTest.java`：R1～R6/I1～I5；无后续请求物理清理、截止等值、5000积压/恢复、隔离与reclaim并发、详情/未读/统计消费；小程序 `conversationDomain` 定向测试（B04-D33）断言 WAITING_HUMAN 文案为"等待物业人员处理"且不虚构 Agent 转交。
- 新增 `StaffConversationIdempotencyCodecTest.java`：物理键长度 91（前缀 27 + hex64）、各命名空间不碰撞、Key 原始值、固定规范化向量、可选 null、content 原文、channel 改变必冲突。
- 扩展 `ConversationControlIntegrationTest.java`：D31 全部断言；初始化不改变既有 takeover/release。
- 新增 identity/property 资格端口定向 PostgreSQL 测试：显式 community、RLS（application_role）生效、锁持有至外事务结束。
- 失败注入：审计失败、消息插入失败、快照序列化失败 → 零部分记录/零完成幂等记录，同 Key 恢复后可成功。
- 新增 `apps/web/src/__tests__/staff-conversation-create.spec.ts`：角色入口、加载/空/失败、业主切换清 unit、防选择请求乱序、提交禁用、网络错误保留同 Key/载荷重试、改载荷生成新 Key、409 保留输入、成功跳详情，不持久化敏感表单。
- 既有 `ConversationIntegrationTest`/`ConversationControlIntegrationTest`/`ConversationStatistics` 回归：STAFF 首消息无 OWNER 入站时不伪造首响样本，来源字段保持真实；自动验证通过不代替负责人视觉/功能验收。

授权实施后按计划先定向、再模块，按 Quality 的里程碑/合并要求运行 `npm run verify`、`npm run verify:security` 及适用契约/功能 E2E。真实 HTTP 使用一次性隔离 PostgreSQL 与真实 Session，验证响应/重放/角色/跨域/无 Agent/零部分提交；不得停共享库。负责人页面验收提供地址/账号与新建、重试、失效选择、详情渠道、控制权检查清单。

## 状态与 Blocker

- Gap Ready：是。
- **Design Ready：是（2026-10-09 负责人二轮独立 Review "设计方案附文档同步条件通过"，文档同步已完成）**——D07/D08/D20/D30～D36 全部批准并传播；业务规则、权限、状态、异常、幂等、清理与验收口径已确定。
- **Coding Ready：是（设计与门禁就绪）**——六维 Review 通过、Coding Readiness 全项满足、无未关闭的产品语义 Blocking。负责人已于 2026-10-09 对批准依据 Child v0.4.0、Design Review v0.4.0、ExecPlan v0.3.0 及 B04-D07/D08/D20/D30～D36 完成独立 Review=Pass，并正式授权 Phase 4 **仅 23.b** 实施；该授权不含 21.b、23.c、Migration、Commit、Push、PR、Merge 或归档。
- 已解除 Blocker：
  - ~~初始化与已有控制操作衔接~~ → D31 批准初始化控制事件方案，消费者已全量核对。
  - ~~完成后重放的授权顺序~~ → D30 批准：指纹→角色/双域→会话可见性→快照重放；新 Key/过期 Key 重新校验 ACTIVE。
  - ~~processingState/hasUnreadForOwner 及小程序消费冲突~~ → D32 批准四字段初态；D33 批准小程序文案变更纳入实施范围。
  - ~~响应快照物理清理方案待审~~ → D34 原则批准（envelope/60 秒/1000 行/SKIP LOCKED/5 分钟目标）、D35 边界澄清（在线 DB 目标≠WAL/备份擦除；可信双域上下文、配置缺失安全失败）。
  - ~~物理 Key 长度与 writer 隔离~~ → D36 确认 91 字符、隔离方案与 C9 设计方向。
- 实施期验收事项（非设计 Blocking，运行结果须实施阶段取得，不得预标通过，D36）：C1～C12（含 C8 writer 交叉、C9 同 Key 24h 边界）、R1～R6 清理验收、I1～I5 初始化验收、真实 PostgreSQL 并发实测与 5000 积压/恢复负载验证。
- Phase 3 前置已满足（11.b 于 2026-10-09 收口）。当前正式授权仅覆盖 23.b；M1/M2 已完成，M3 尚未开始。C8/C9/R1～R6/I1～I5 运行结果仍须后续实施阶段取得，不能因 Coding Ready 或授权提前标记通过。

## v0.4.0 二轮 Review 同步记录

2026-10-09：负责人二轮独立 Review"设计方案附文档同步条件通过，尚不授权编码"，五项确认登记 B04-D32～D36 并传播：四字段初态、小程序"等待物业人员处理"文案变更纳入范围（本轮只改 Spec）、清理方案原则批准、5 分钟边界澄清（在线 DB≠WAL/备份）、91 字符/writer 隔离/C9 方向确认且 C8/C9/R1～R6 运行结果须实施期取得。全部"待复审"转已批准；六维 Review 与 Coding Readiness 重跑，未运行新增测试。

## v0.4.1 编号勘误与实施状态

2026-10-09：仅校正决策引用：B04-D33=小程序 WAITING_HUMAN 中性文案；B04-D34=customerservice 响应快照清理方案；B04-D35=在线数据库清理目标边界及可信双域上下文。该勘误不改变负责人基于 v0.4.0 的独立 Review 结论或任何业务语义。负责人已正式授权 Phase 4 23.b 实施，范围限本 Child；M1/M2 完成、M3 未开始。21.b、23.c 不在授权范围。

## v0.3.0 定向修订记录

2026-10-09：负责人独立 Review=Changes Required；91字符及全部writer重算、7模块/11组Key路径/12条写路径、WAITING_HUMAN/false和小程序消费冲突、物理清理R1～R6、同Key24h矩阵C9及Review证据快照补齐。新增清理/初始化测试规划，不运行或声称其通过；编码未授权。
