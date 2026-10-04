# 任务级 Child Spec：P016-B02-C09 业主批量通知
> 状态：已完成 | 2026-10-03

> 2026-10-02 负责人在收到下方完整建议规则包后回复“继续”，本任务据此按该规则包推进。下文“已批准规则与当前执行 Spec”为现行设计；此前的待决表、建议与 Not Ready Review 仅为解阻历史。2026-10-03 负责人明确回复“review通过，直接执行”，完整 Child Spec Review 已通过并授权实施；实施进度见 `docs/plans/completed/P016-B02-C09-owner-notification-implementation.md`。

> 2026-10-03 负责人确认：受众只读端口由 `operations.api` 声明、identity/property 分别实现，以消除模块环；视觉验收由负责人执行。System Design 已同步为 v1.1.14，修订已实现且 Modulith 结构测试通过。

## 目标、范围与关联

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](P016-B02-identity-and-operations-audit.md) / Phase 5（W4）/ P014-API-20、FR-OPS-005。
- **目标：** 只有通知用途、合法受众和送达/失败规则获批后，设计可审计、可控的业主批量通知任务。
- **当前事实：** 未发现管理端批量通知 operation/页面/发送服务；现有业主账号列表不代表收件许可。FR-OPS-005 仅要求业主端查看发给自己的消息/提醒和业务状态变化。Active PRD §14.2 与 System Design §19.2 已确认 V1 通知限于管理端待办和业主 Web 站内消息，不含短信、微信、邮件或操作系统级推送。Agent/Collection 既有发送路径均有各自的产品边界。
- **Out of Scope：** 直接复用 Agent 工具或催缴模板发送任意内容；默认短信/微信/站内信渠道；未同意受众触达；把批次完成等同送达。

## 业务与安全语义（全部待确认）

| 项目 | 已确认事实 / 不适用 | 待决问题与解阻条件 |
|---|---|---|
| Actor / 受众 | 尚无管理端通知授权边界 | 发起角色、筛选条件、社区/房屋/账号状态范围及预览/二次确认流程 |
| 渠道 / 同意 | V1 渠道限业主 Web 站内消息；账号存在不代表同意批量触达 | 明确用途/内容边界、是否需要独立通知偏好/同意记录、退订是否适用，以及和事务消息/营销/催缴现有边界的关系 |
| 批量 / 部分失败 | Candidate 是批量发送 | 数量上限、快照受众、逐项状态、继续/暂停、结果查询和部分失败语义 |
| 幂等 / 重试 / 并发 | 无既有通知批次契约 | 请求键/收件人唯一键、并发去重、人工重试边界、限频/速率、跨批防重 |
| 状态 / 错误 | 无发送生命周期定义 | 各状态、送达回执、永久/暂时失败、渠道不可用及失败反馈 |
| 数据 / 审计 | 尚无通知批次/收件状态的 B02 设计 | DB/RLS/保留/隐私删除策略、全文存储、recipient snapshot；发起/成功/失败审计字段与原子边界 |
| Agent 边界 | 管理端授权必须由 Java 服务验证 | 是否完全排除 Agent（默认不授权）；若共享渠道服务需架构评审，不让 Runtime 代替授权 |

## 契约、文件、测试与放行

- **传播：** Active PRD/Product Design/Domain Model/System Design/OpenAPI/Agent（如有调用）/Quality/Traceability 全链确认后才能设计实现。
- **候选模块：** 通知服务/Worker 模块尚未确定；不能预设 `operations` 或 Runtime 是发送所有者。页面可能涉及 OwnerAccounts/新增批次 UI，按决策确定。
- **验证：** 受众预览与授权、同意/退订、上限、逐项成功/失败、限频、重复/并发/超时重放、部分提交后恢复、跨 Tenant、审计、渠道失败与数据清理边界均需自动化；真实外部渠道另需人工/沙箱验收。
- **Gap Ready：是。Design Ready：否。Coding Ready：否。** 解阻：负责人先批准通知产品用途、渠道/同意、Actor/受众、限频、批量/重试/失败/保留及审计边界。
- **作者 Review：Not Ready。** 涉及业主个人信息、通知依据和批量写入；虽 V1 渠道已确定为 Web 站内消息，其余业务规则仍不能仅靠技术实现补全。

## 下一步规则建议（供负责人决策，尚未批准）

Active PRD 与 System Design 已把渠道边界收窄为业主 Web 站内消息；本任务不再将短信、微信、邮件或 OS 推送列为可选 V1 实施范围。其他业务事实仍缺失。为使下一轮 Spec Review 可执行，建议负责人先确认以下默认方案：

| 决策点 | 建议默认值 | 仍需负责人明确 |
|---|---|---|
| 用途与内容 | 仅物业公共服务、维修安排、停水/停电/电梯维护等运营通知；排除营销、催缴函、个案客服回复与 Agent 自由生成内容 | 是否接受该用途范围；内容采用固定模板还是受限人工文本 |
| 发起权限与收件范围 | 首期 ROLE-001 发起；只选当前可信 Tenant/Community 下 ACTIVE OwnerAccount；预览并确认收件人数 | 是否需要 ROLE-002；支持整社区、按楼栋筛选还是逐账号选择；停用账号是否始终排除 |
| 通知偏好/同意 | 不把账号存在解释为同意。若要面向所有 ACTIVE 账号发送服务通知，须由负责人明确其作为站内服务通知的授权依据；若要求业主主动同意，则应另行设计记录与设置入口 | 选择“服务通知授权依据”或“显式 opt-in”；退订后是否仍允许强制服务通知 |
| 批次与失败 | 采用异步批次、提交时固定收件人快照、逐收件人结果；只对可恢复的暂时失败重试，明确幂等和并发去重 | 单批上限、部分失败是否继续、自动/人工重试次数及结束状态 |
| 审计与留存 | 记录操作者、目标范围、批次结果和逐项状态；审计不复制消息全文或额外暴露收件人名单 | 是否需要逐账号 AuditEvent；通知正文、收件快照、发送结果和审计各自保留期限/删除规则 |

确认这些产品事实前，本 Spec 继续保持 Design Ready/Coding Ready 否，不修改 Active 文档、API 或业务代码。

## 本轮 Spec Review（2026-10-02）

**结论：需要补齐负责人规则并修改 Spec 后才能 Review Approved；Coding Readiness：Not Ready。** 本节是任务级 Spec Review，不代表负责人批准，也不改变任何 Active 文档。

### 六维审查

1. **假设合理性 — ⚠️**：站内渠道与 FR-OPS-005、PRD §14.2、System Design §19.2 一致；“账号存在不等于授权”也没有被当成既定规则。用途、Actor、同意依据、受众范围仍是产品事实，不能转为假设。
2. **逻辑缝隙 — ❌**：缺少预览后收件快照与执行时成员/账号变化的处理；部分成功是否继续、终态、重放、失败分类、人工/自动重试、并发和限频没有闭环。`SENT` 也必须定义为“消息已写入业主站内收件箱”，不能暗示已读或已送达外部设备。
3. **文件清单完整性 — ❌**：目前只有传播方向，没有获批后具体变更清单。按规则落点至少要评估 PRD、Product Design、Domain Model、System Design、OpenAPI、Quality、Traceability；若引入独立公告/收件模型还要列 Migration、Java 模块 API/Worker、Owner 页面、生成 Client 与对应集成/前端测试。是否需要新增审计动作/字段也要明确。
4. **执行顺序 — ⚠️**：总体“规则确认 → Active 文档 → Review/Readiness → 编码”正确；但新增模型应先确认 Conversation/催缴边界和事务/异步方案，再定 OpenAPI 与 Migration，之后生成 Client、Backend、Frontend、Test。
5. **验收标准 — ❌**：现有标准是测试主题列表，没有“输入/操作/可观察结果”，不能验收权限拒绝、去重、状态/重试、并发、成员变化、审计失败回滚和清理边界。
6. **风险识别 — ❌**：不能把管理公告当作既有客服对话消息或催缴提醒复用。代码证据：`apps/server/src/main/java/com/propertyagent/server/customerservice/application/MessageSendService.java` 的 `publishMessageSentAndSetProcessing` 会发布 `MessageSentEvent`；`apps/server/src/main/java/com/propertyagent/server/agentbridge/application/AgentRunRegistrationListener.java` 在事务提交前监听并登记 Agent Run。公告若进入会话消息路径，会混淆客服流程和 Agent 自动化；Collection 提醒则受 FR-COL-003/AC-030 自身规则约束。建议独立定义站内公告/收件记录，不创建 Conversation、不触发 Agent、不复用催缴模板；该建议需负责人批准并在 System Design/Domain Model 落位。

### Coding Readiness

- **Not Ready。** PRD、页面/流程、领域模型、通知状态、角色与受众授权、同意/退订、批次限额/限频、幂等与重试、AuditEvent、留存/删除、验收及 Traceability 尚未形成 Active 闭环。
- P016 B02 Phase 5 C09 保持 Gap Ready；Design Ready、Coding Ready 均为否。此 Review 不授权修改业务代码、OpenAPI、生成 Client、Migration 或 Active 文档。

### 建议供负责人一次确认的规则包（待批准）

1. **用途与内容：** 仅物业公共服务与设施维修安排等非个案通知；排除营销、催缴、个案客服回复和 Agent 自由生成内容；内容由有权员工人工编写并在预览中完整展示。
2. **Actor 与受众：** 仅 ROLE-001 发起；仅可信 Tenant/Community 内 ACTIVE 且仍有有效房屋绑定的 OwnerAccount；支持整社区、楼栋筛选或显式账号选择；同账号多房屋去重；提交前展示名单/数量预览并确认。执行时若账号或绑定已失效则跳过并返回可见结果。
3. **站内服务通知依据：** 明确批准平台将上述内容作为账号服务通知，不以账号存在推定营销同意；V1 不增加退订开关，且不能绕过已有业务/Agent/催缴权限边界。若不接受该依据，则改为显式 opt-in 并把偏好设置/撤回记录纳入本任务。
4. **批次与恢复：** 复用 PostgreSQL WorkflowTask 异步受理；建议每批最多 1000 个不同账号、同一 Tenant/Community 同时最多一个 RUNNING 批次；提交时固定候选快照，逐项记录 PENDING/SENT/FAILED/SKIPPED。部分失败继续处理；`SENT` 只表示站内记录已原子写入，不代表已读。建议自动最多 3 次，仅重试可恢复故障；永久失败终止并可查询。请求幂等和并发语义、手工重试范围及速率限制仍需在负责人批准后具体化。
5. **数据与审计：** 独立公告/收件记录，不复用 Conversation/Collection；批次与逐项状态、站内正文按 Web 收件箱需要保存。追加批次创建及最终汇总审计，记录操作者、范围摘要、人数、结果和关联 ID；AuditEvent 不复制正文或完整业主名单。V1 无自动删除，真实试点前另批确定保留/导出/删除策略；若负责人要求 V1 保留期限，则本任务必须写明期限与删除行为。

以上是建议而非事实；如负责人批准，仍需按其选择补齐每条规则的 API、错误/状态、事务原子性和可测试验收，再传播到 Active 文档并重新 Review。不能仅凭批准“默认规则包”就直接进入 Coding Ready。

## 已批准规则与当前执行 Spec（以本节为准）

### 目标与范围

- P016 B02 Phase 5 / Candidate 20 / W4；实现 ROLE-001 手工发起的物业公共服务站内公告批次及 ROLE-005 本人 Web 收件箱，满足 FR-OPS-008、BR-030/031、AC-042。仅物业服务、设施维护安排等非个案运营信息；禁止营销、催缴、个案客服回复、Agent 自由生成内容。标题 1–100、正文 1–1000 字符，纯文本，无附件/模板变量/外部渠道。
- 业主服务公告由负责人批准为本产品的站内服务通知范围，V1 无退订设置；账号存在不推定营销授权。真实试点前仍按 PRD §14 做隐私告知、保留/导出/删除和合规 Review。V1 不自动删除公告、批次及收件记录。
- Agent Runtime、Conversation/Message、CollectionReminder 均不承载本批公告；不新增 Agent 工具/等级。`SENT` 为数据库中本人的站内记录可见，不表示已读或设备送达。

### Actor、受众与预览

| 项 | 冻结规则 |
|---|---|
| 发起/进度 | 仅当前社区 ROLE-001 可预览、提交、查询本社区任何公告批次；ROLE-002/003/004 为 403。跨 Tenant/Community 批次按 404 隐藏。 |
| 本人读取 | ROLE-005 仅按认证上下文读自己的 SENT 项，不接受客户端 ownerAccountId；其他账号即使猜中 itemId 也不可见。 |
| 受众 | COMMUNITY（全社区）、BUILDINGS（当前社区 1–100 个楼栋 ID）、ACCOUNTS（1–1000 个账号 ID）三选一；多余/重复 ID 为 400，未知或跨社区 ID 统一 404。显式选中的停用/无有效绑定账号为 400 `INELIGIBLE_RECIPIENT`，不能静默丢弃。当前可信 Tenant/Community 内 OwnerAccount 必须 ACTIVE 且有 `effective_to IS NULL`、`effective_from <= Asia/Shanghai 当日` 的房屋绑定；按账号 ID 去重并升序。 |
| 预览 | POST preview 接受标题/正文/筛选，仅返回不带手机号的完整姓名/账号 ID 名单、人数、SHA-256 规范草稿与账号 ID 集合指纹；无公告、任务或审计写入。修改草稿须重新预览。提交时重算并比对；成员变化或正文变化为 409 PREVIEW_STALE，零人或超过 1000 人为 400 且无副作用。 |
| 执行重验 | 已固定的名单不新增后来获得资格者；逐项执行时账号/绑定失效记 SKIPPED。已 SENT 项不因后续停用撤销数据库事实，停用账号不能登录读取。 |

### 状态、并发、幂等与恢复

1. `STATE-NOT-001`：批次 RUNNING→COMPLETED（全部项终态）或 INTERRUPTED（Worker 三次暂时故障尝试耗尽且仍有 PENDING）；项目 PENDING→SENT/SKIPPED/FAILED，终态不可逆。永久单项异常分类为 FAILED，其余继续；短暂基础设施故障保持 PENDING，通过同一任务退避重试。无批次取消/同批人工 Retry。INTERRUPTED 后旧任务不再写收件记录；管理员从结果页选择未完成/失败账号重新预览，新批次/新键受同一限频约束。
2. 同社区同时最多一批 RUNNING；上次成功受理后的 10 分钟内新批次 429 `NOTIFICATION_RATE_LIMITED`（`Retry-After` 秒数向上取整），恰好 10 分钟可受理。已有 RUNNING 为 409 `BATCH_IN_PROGRESS`。唯一/行锁在数据库串行检查，不能只在前端判断。幂等查询优先于限频检查：同 Tenant/Community 的相同 Idempotency-Key/规范载荷返回原 batchId/202 并标记重放；同键异载荷 409 `IDEMPOTENCY_CONFLICT`。不同键的同内容再发视为新批次，仍需预览/确认和限频。
3. 受理事务原子写批次头、每个收件项、仅含 `schemaVersion,batchId` 的 WorkflowTask 与一条 `OPERATIONS/OWNER_NOTIFICATION_BATCH_CREATED` AuditEvent；任一步失败整体回滚，不返回 202。Worker 按任务可信 Tenant/Community 重新建立 RLS；每项在独立事务按 `(batchId,ownerAccountId)` 唯一，已终态跳过，SENT 的同一项行即本人可见公告。租约超时重领、同键重放和进程中断不重复入箱。
4. `WorkflowTask.maxAttempts=3`，只重试暂时性基础设施故障，业务 SKIPPED/FAILED 不消耗重试。扩展 Worker final failure 钩子：第三次异常时，在任务 FAILED/FailedTask 登记的同一可靠事务内把批次转 INTERRUPTED 并追加汇总审计；若该事务因数据库/审计不可写而回滚，租约到期后先查批次：已 COMPLETED 则只补记任务成功，否则只重试 finalization，不重新执行逐项 handler。只有批次状态与终态审计均落库才可向管理端报告 INTERRUPTED。所有项目终态时 COMPLETED 与汇总审计同事务；审计失败保持 RUNNING，由任务恢复处理。不继承 ADR-019 仅批量派单的人工 Retry 例外。
5. 逐项永久失败只返回安全 errorCode；失败原文/正文不写 WorkflowTask、FailedTask、AuditEvent、日志或错误响应。批次结果计数满足 `recipientCount=sentCount+skippedCount+failedCount+pendingCount`；COMPLETED 时 pendingCount=0，INTERRUPTED 可有 PENDING。

### 数据、权限与审计

- 新增 `owner_notification_batch` 与 `owner_notification_batch_item`，均有 tenant_id/community_id、复合外键/FORCE RLS；batch 存规范请求摘要、幂等键、标题/正文、受理者、范围、指纹、状态和时间；item 存 ownerAccountId、状态、错误码、处理时间，`UNIQUE(batch_id,owner_account_id)`。正文仅 batch 存一份，item 与 batch JOIN 组成业主本人公告列表；不引入已读状态或另一个 message 表。为同社区 RUNNING 唯一和 10 分钟窗口增加合适锁/索引。V1 不设到期删除；存量表不改写，Migration 只增量建表/索引/Policy。
- **V28 结构设计：** batch：`id UUID PK`、`tenant_id/community_id UUID NOT NULL`、`created_by UUID NOT NULL`、`idempotency_key VARCHAR(64) NOT NULL`、`request_hash CHAR(64) NOT NULL`、`scope_type VARCHAR(16) NOT NULL`、`scope_ids JSONB NOT NULL`（COMMUNITY 为 `[]`，其他仅筛选 ID）、`title VARCHAR(100) NOT NULL`、`content VARCHAR(1000) NOT NULL`、`preview_fingerprint CHAR(64) NOT NULL`、`status VARCHAR(16) NOT NULL`、`recipient_count INT NOT NULL`、`accepted_at TIMESTAMPTZ NOT NULL`、`completed_at TIMESTAMPTZ NULL`；唯一约束 `(tenant_id,community_id,idempotency_key)` 与 `(tenant_id,community_id,id)`，部分唯一索引 `(tenant_id,community_id) WHERE status='RUNNING'`，以及同社区 accepted_at 倒序索引。item：`id UUID PK`、`tenant_id/community_id/batch_id/owner_account_id UUID NOT NULL`、`status VARCHAR(16) NOT NULL`、`error_code VARCHAR(64) NULL`、`processed_at TIMESTAMPTZ NULL`；复合 FK 指向 batch `(tenant_id,community_id,id)` 与 owner_account 现有 `(tenant_id,community_id,id)` 唯一键，`UNIQUE(tenant_id,community_id,batch_id,owner_account_id)`；本人列表索引 `(tenant_id,community_id,owner_account_id,status,processed_at DESC,id DESC)`。两表均 CHECK 枚举/计数、ENABLE+FORCE RLS；应用查询仍显式带 Tenant/Community。Migration 不重写存量数据。
- 创建/完成/受阻对应 `OWNER_NOTIFICATION_BATCH_CREATED/COMPLETED/INTERRUPTED`，`OPERATIONS` 域、objectType=`owner_notification_batch`、objectId/correlationId=batchId、actor=发起内部账号。context 白名单只有 scopeType、recipient/sent/skipped/failed/pending 数；无标题、正文、手机号、名单。创建与批次受理原子，汇总与终态原子；不逐账号写 AuditEvent。
- 操作入口在 `operations`；账号/楼栋/绑定只读端口由 `operations.api` 声明，identity/property 分别实现，operations 不依赖 identity/property，避免模块环。`operations.api` 另声明入队/执行端口，workflow 提供入队实现和 TaskHandler，Handler 经 `operations.api` 回执执行。Server SecurityConfig 对四个新 operation 写精确 matcher，避免现有宽泛 GET 规则放大角色。前端只使用 OpenAPI 生成 Client。

### HTTP 契约与页面

| operationId | 方法/路径 | 角色与关键响应 |
|---|---|---|
| previewOwnerNotificationBatch | POST `/owner-notification-batches/preview` | ROLE-001；200 完整去重名单/人数/指纹，空/超量 400，403 越权；只读。 |
| createOwnerNotificationBatch | POST `/owner-notification-batches` | ROLE-001 + Idempotency-Key + previewFingerprint；202 batchId/RUNNING，400 结构，409 PREVIEW_STALE/BATCH_IN_PROGRESS/IDEMPOTENCY_CONFLICT，429 限频。 |
| getOwnerNotificationBatch | GET `/owner-notification-batches/{batchId}` | ROLE-001；200 状态/计数/逐项状态，跨域 404。 |
| listOwnerNotices | GET `/owner/notices` | ROLE-005 本人；200 稳定分页，仅 SENT 项的标题、正文、sentAt；不接受任意账号 ID。 |

`PAGE-ADM-006` 负责内容输入、预览确认、受理、轮询、部分失败和受阻重新发起；`PAGE-OWN-003` 增加只读“物业公告”分区，不改变原客服对话/未读状态。具体字段以 Active OpenAPI v1.1.23 为准；UI 必须呈现 loading/empty/error/403/409/429/202/COMPLETED/INTERRUPTED，不把 202 说成已送达。

### 实施文件与顺序

**预期文件清单（编码前以实际模块路径复核）：** `apps/server/src/main/resources/db/migration/V28__owner_notifications.sql`；`apps/server/src/main/java/com/propertyagent/server/operations/{domain,repository,application,controller,api}/` 下的 OwnerNotificationBatch/Item、Repository/Mapper、ApplicationService、Controller、TaskPort/ExecutionPort；`identity/api` 的 ACTIVE 账号查询端口、`property/api` 的有效绑定/楼栋受众查询端口及各自实现；`workflow/application/OwnerNotificationTaskHandler.java`、`workflow/api/TaskHandler.java`、`workflow/WorkerDispatcher.java`、`config/SecurityConfig.java`；`apps/web/src/admin/owner/OwnerAccountsPage.vue`、新增管理公告页与路由/导航、`apps/web/src/owner/conversations/OwnerConversationsPage.vue`、`packages/api-client` 生成产物。测试对应新增/扩展 `MigrationTest`、`ModulithStructureTest`、公告集成/Worker 恢复/角色隔离测试及管理端/业主端组件测试。V28 当前空闲（仓库最新整数 Migration 为 V27）；并行分支若先占用，按 docs/PLANS.md 重新分配，不覆盖已共享脚本。

1. **文档和契约：** `docs/02-v1-prd.md` → `docs/03-product-design.md`/`docs/04-domain-model.md` → `docs/05-system-design.md` → `docs/06-api-contract.yaml` → `docs/08-quality-spec.md` → `docs/traceability-matrix.md`，再更新 P016/CURRENT；Agent Spec 因不增工具而不改。新增需求 FR-OPS-008、BR-030/031、INV-017、STATE-NOT-001、AC-042、TEST-OPS-004。
2. **Migration 与端口：** 新增下一个未占用 Flyway Migration（编码前检查实际最新版本），创建 batch/item、约束、索引和 RLS；新增/调整 `operations` domain/repository/application/controller/api、`identity.api` 与 `property.api` 查询端口，`workflow` TaskHandler/入队适配、`workflow.api.TaskHandler` finalization 钩子及 `WorkerDispatcher`、`SecurityConfig` 精确授权。Migration、RLS/约束测试先于应用实现；Module test 验证无环。不得预写历史 Migration。
3. **Client/页面/测试：** 运行 `npm run generate:client` 与 `npm run check:client`；管理端新增 `PAGE-ADM-006` 路由/导航/页面并在账号页给 ROLE-001 入口，业主 `OwnerConversationsPage.vue` 增加公告分区；后端集成测试、前端状态测试、OpenAPI/Client 检查及完整适用门禁。按“契约→Client→Backend→Frontend→Test”执行，不新增生产依赖。

### 可观察验收与回归

- 以 `AC-042`/`TEST-OPS-004` 为统一编号。用同社区两个楼栋、三名有效账号（一人双房）、停用账号、无绑定账号及外社区账号验证三种预览筛选、去重、边界 0/1000/1001、角色与数据库 RLS。预览后停用/解绑导致提交 409，无 batch/item/task/audit；提交后停用导致该项 SKIPPED，其余 SENT 且仅本人可读。
- 并发两个不同键请求只能受理一个；同键重放无重复，异载荷冲突；9 分 59 秒为 429，10 分钟可受理。租约过期重领与部分提交后进程中断只补 PENDING，逐项唯一。单项永久失败使其他项继续且完成汇总；三次基础设施失败使批次 INTERRUPTED/PENDING，旧任务不再发送，另批重新预览只发所选账号。
- 注入创建/汇总 AuditEvent 故障，分别断言受理整体回滚、终态不伪报；审计、任务载荷、FailedTask、技术日志和错误文本均不包含正文/手机号/名单。ROLE-002/003/004 访问管理 API 403，ROLE-005 不能读他人收件项；公告不产生 Conversation、Agent Run、CollectionReminder。浏览器人工走“预览→确认→处理中→业主本人可见→管理员查看结果”，记录截图/响应与负责人功能/视觉验收，自动门禁不能代替人工验收。

### Review 与 Coding Readiness

- 2026-10-02 作者按 `spec-review` 六维复核：假设合理性、逻辑闭环、文件清单、执行顺序、可测验收、风险控制均已在本节和 Active 文档建立对应规则；本轮文档/契约校验结果另记下方。早前 Not Ready 审查仅为历史。
- **Gap Ready：是；Design Ready：是；Coding Ready：是（2026-10-03）。** 负责人已通过本份完整 Child Spec Review 并授权执行。Active 文档、契约、追踪和独立实施 ExecPlan 已核对，无剩余编码 Blocking；实施与验收状态以执行计划为准。

| Coding Readiness 检查项 | 当前证据 |
|---|---|
| Active 需求、角色、目标、In/Out Scope | PRD FR-OPS-008、BR-030/031、AC-042；本 Spec 目标与排除范围 |
| 正常/异常/取消/恢复、页面状态 | Product Design PAGE-ADM-006、PAGE-OWN-003、FLOW-009；本期无取消入口，INTERRUPTED 后另批恢复 |
| 实体/枚举/状态机与不变量 | Domain Model ENTITY-OPS-004/005、STATE-NOT-001、INV-017；本 Spec V28 结构设计 |
| 权限、审计、幂等与并发 | PRD BR-030/031、Domain Model §7 与 INV-017、System Design §10.6；ROLE-001/005、RLS、限频与事务边界 |
| API 契约与 Agent 边界 | OpenAPI v1.1.23 四个 operation；Agent 不适用，C09 不调用 Agent/Conversation/Collection |
| 可观察验收、测试、追踪 | AC-042、Quality TEST-OPS-004、Traceability FR-OPS-008 行；本 Spec 正反例与人工链路 |
| 活跃计划与 Phase 门槛 | P016 Active Phase 5；B02 Phase 1–4 已获负责人验收，C08 Deferred |
| Blocking | 无；完成版 Child Spec 已经负责人 Review 通过，V28 已在独立实施计划预留 |

本轮仅修改文档与 OpenAPI；`npm run check:openapi` 返回 0（70 条仓库既有 warning），`git diff --check` 通过。Java/Web/Python 构建和产品操作验收应在编码阶段执行，本轮不把历史测试计数当作 C09 验证。

## 负责人批准与 Coding Readiness 更新（2026-10-03）

负责人明确回复“review通过，直接执行”，完成版 Child Spec Review 通过并授权编码；随后负责人确认由 `operations.api` 声明受众/账号只读端口、identity/property 分别实现以消除既有依赖环。System Design 已更新至 v1.1.14；视觉验收由负责人执行。

**Coding Readiness：Ready。** PRD、页面流程、领域状态、权限与审计、OpenAPI、Agent 不适用边界、AC-042/TEST-OPS-004、追踪矩阵与独立 C09 ExecPlan 齐备，无未决产品或架构 Blocking。实施已开始。

| 检查范围 | 证据/状态 |
|---|---|
| Active 需求/角色/范围 | FR-OPS-008、BR-030/031、AC-042 |
| 状态、恢复、页面状态 | STATE-NOT-001、INV-017、FLOW-009；取消不适用，中断后另批恢复 |
| 实体/权限/幂等/并发/审计 | ENTITY-OPS-004/005、ROLE-001/005、RLS 与事务规则 |
| 契约/Agent/测试/追踪 | OpenAPI v1.1.23 四个 operation；Agent 不适用；TEST-OPS-004 与 Traceability |
| 架构/计划 | operations.api 声明只读端口，identity/property 实现；独立 ExecPlan 已建立 |

## 编码实施结果（2026-10-03）

**Coding Ready：Ready；编码与自动验证：完成；负责人功能/视觉验收：待执行。** 自动化没有替代负责人验收，B02 仍打开。

- 负责人确认的单向依赖方案已落地：`operations.api` 声明账号/受众只读端口，identity/property 实现；`ModulithStructureTest` 通过。
- 新增 V28 公告批次/收件项、复合约束、索引和 FORCE RLS；`MigrationTest` 覆盖空库与增量迁移。
- 预览、受理、状态查询、本人公告收件箱已实现；精确 ROLE matcher、preview fingerprint、幂等、限频、异步逐项处理和终态审计接线完成。
- 补齐批次到达尝试上限时的终态回执，防止重放已有逐项副作用；永久完整性失败安全标为 FAILED，其他收件项继续处理。
- 后端 C09 API/Worker 定向验证通过；Migration、Modulith、OwnerPortal 与 Worker 回归共 40/40。OwnerPortal 覆盖去重无写预览、ROLE-002 拒绝、幂等重放只写一组 batch/task/audit、业主本人收件范围。
- Web typecheck、lint、build 通过；C09 页面测试 4/4。全量 Web 为 200/201，唯一失败为既有 `visual-design-system.spec.ts` 对 OwnerImportResultPage 旧 Token 的断言；该文件未改。
- OpenAPI 校验通过，保留 70 条仓库 warning；Client 连续重生成产物 SHA-256 一致。`git diff --check` 通过。
- 管理页面按负责人要求不呈现完整手机号。视觉和端到端浏览器功能链路待负责人验收；验收通过后才关闭 Child Spec/推进 B02 Phase 门槛。

## 负责人验收与关闭（2026-10-03）

负责人于 2026-10-03 明确确认“验收通过”。据此关闭 C09 Child Spec 与 B02 Phase 5，归档至 `tasks/completed/`。验收结论来自负责人确认；本记录不补写未提供的截图或逐项操作细节。C09 专项 Web 测试 4/4 通过；全量 Web 200/201 的既有 OwnerImportResultPage Token 断言失败仍保留在验证证据中，不声称全仓 Web 全绿。下一项按 P016 顺序为 Phase 6 C10 审计导出 Spec 解阻。
