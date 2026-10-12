# 任务级 Child Spec：P016-B04-23.c 会话转工单并关联来源
> 状态：已完成 | 2026-10-12

## 目标、范围与关联

- 父 Batch Spec / Phase / Candidate：P016-B04 客服会话与知识库 / Phase 6 / P014-API-23.c。
- 目标：从已授权客服会话把人工确认的报修诉求创建为 WorkOrder，并在工单时间线/详情中保留可验证的来源关联。
- 范围：人工转单流程、可转换会话/消息、主体与房屋校验、WorkOrder 数据来源、关系基数、模块事务、幂等、审计、冲突和用户反馈。
- Out of Scope：调用 Agent 内部创建工单工具、自动把自然语言直接转正式工单、自动派单、批量转单、复制整个会话消息、修改工单状态机。
- 依赖证据：P015 的 Not Ready 是历史核查基线；2026-10-12 在 HEAD `b755509` 复核，B01 22.a、23.b、21.b 已有实现及合入本地 main 的 Git 证据（详见下文）。OpenAPI 与生成 Client 已包含 conversation-scoped operation，但 Backend/UI 未实现；workorder.api 仍无人工通用建单端口和持久来源关系；AgentWorkOrderService 仅供 Agent。不得因旧文档重复开发前置功能。

## 业务与安全语义

| 项目 | 已确认事实或不适用 | 本 Spec 已确认规则与剩余解阻条件 |
|---|---|---|
| Actor、角色、Tenant 与数据权限 | 现有会话读取角色为 ROLE-001/002；现有单笔建单角色/字段以 B01 22.a OpenAPI 与 Spec 为准 | 沿用有权读取该 Conversation 且有权单笔建单的 ROLE-001/002；服务端校验 Conversation、Source Message、OwnerAccount、Unit 同 Tenant/Community 且彼此匹配 |
| 前置状态、状态转换、终态 | WorkOrder 继续走 STATE-WO-001 与既有 createWorkOrder 服务；Conversation 使用 STATE-CS-001 | 仅 OPEN/WAITING_STAFF 会话允许人工转单；HUMAN_TAKEOVER/PAUSED 不阻止有权客服创建；其他会话状态拒绝 |
| 单笔/批量语义与上限 | 一次创建一个 WorkOrder | 不支持批量转单；同一消息始终最多一单；不同工单须各有不同且合格的来源 Message，不通过换 Key 绕过基数 |
| 逐项结果、部分失败与补偿 | WorkOrder 创建与来源关系不能一边成功一边失败 | WorkOrder、来源关系和成功审计同事务提交；任一失败全部回滚，不留半关联 |
| 幂等键、重复请求与重试 | 既有单笔 WorkOrder 创建契约需以 B01 22.a Spec 为准；新关联没有公开语义 | 新操作使用可信 Tenant/actor/operationId/客户端 Key 作用域的 Idempotency-Key；同一作用域内同键同载荷重放原 WorkOrder，同键异载荷优先 409 `IDEMPOTENCY_CONFLICT`。使用新 Key 转同一来源消息时按 D18/D24 比较 B01 规范化的 `unitId`、`category`、`description`、`contactPhone`：四者相同返回既有 WorkOrder，任一不同返回 409 `DUPLICATE_KEY` 并指出既有工单标识；比较基准为首次关联时固定保存的原始规范化请求指纹，不依据可变 WorkOrder 当前字段 |
| 并发、版本与事务边界 | Conversation 和 WorkOrder 各自有版本/状态规则；本操作横跨 customerservice 与 workorder 公共模块边界 | 通过 WorkOrder 公开模块 API/应用端口，不访问内部 Repository/DTO；当前没有通用建单端口，须先定义最小可信应用命令与响应；实现 Review 必须证明同一数据库事务覆盖建单、来源关系和审计 |
| 错误状态与错误码 | 既有 createWorkOrder 有业务字段校验与 Problem Details | 来源不存在/不可见、消息不属于会话、房屋失效、工单字段不完整、重复来源和版本冲突分别保持稳定且不泄露对象存在性 |
| 审计、敏感字段与保留 | WorkOrder 创建本身沿既有业务流程；Conversation/Message 不可变；审计只追加且脱敏 | 沿用 create-work-order 审计语义并记录脱敏的 sourceConversationId/sourceMessageId；不把完整对话复制到审计、工单备注或 WorkOrder 时间线 |
| Agent/审批/跨服务边界 | Agent 内部信任字段不授权浏览器；L3 工单仍须走既有风险/人工门禁 | 转单内容由人工核对并确认；是否触发后续 Agent 分类只按现有 WorkOrder 创建流程，不绕过风险评估、不自动派单 |
| 关系基数与来源粒度 | 当前公开管理 API 不接受会话来源；Message.related_object_ids 是 JSONB，不等同有外键/审计完整性的来源关系 | 一条 Conversation 可关联多个 WorkOrder；每个 WorkOrder 至多有一个来源 Conversation 和一条来源 Message；同一来源 Message 至多创建一个 WorkOrder |

### 负责人已确认规则

负责人于 2026-10-04 确认 B04-D09/D10；负责人于 2026-10-04 同意 B04-D13：

- 保留人工转工单；员工核对完整报修信息后提交，不做自然语言自动建单。
- 一条 Conversation 可关联多张 WorkOrder；每个 WorkOrder 至多关联一条 Conversation 和一条来源 Message；一条 Message 最多创建一张 WorkOrder。
- 客服在详情中选择来源 Message，只保存关系和必要来源标签，不复制完整会话或个人信息。
- 仅 OPEN/WAITING_STAFF 会话可转单；HUMAN_TAKEOVER/PAUSED 不阻止人工操作。
- 沿用可读会话且可单笔建单的 ROLE-001/002 和 B01 建单字段校验；通过 WorkOrder 公开模块 API（当前缺少通用管理端建单端口，需先定义）；WorkOrder、来源关系、审计同事务；幂等重放返回原结果。
- 采用 `POST /conversations/{conversationId}/work-orders`；请求携带 `sourceMessageId`、B01 22.a 已确认的建单字段和 `Idempotency-Key`；由服务端校验对象权限，不复用 Agent 私有请求。此路径和请求骨架已进入 OpenAPI 草案。

负责人于 2026-10-04 确认 B04-D16：来源 Message 必须属于当前 Conversation，且发送方为 OWNER 或 STAFF 人工消息；AGENT 与系统消息一律拒绝。

负责人于 2026-10-04 确认 B04-D18：同一来源 Message 再次转单时，规范化请求内容一致则返回既有 WorkOrder；内容不同返回 409（`DUPLICATE_KEY`）并在 detail 指出既有 WorkOrder 标识，不重复创建、不静默丢弃新内容。D24 将“规范化请求内容”明确为 B01 22.a 的 `unitId`、`category`、`description`、`contactPhone` 四字段规范化值；新 Key 下比较，同一幂等语义域内同 Key 异载荷优先按通用规则返回 `IDEMPOTENCY_CONFLICT`。首次关联时固定原始请求指纹，后续不从可变 WorkOrder 字段重算。物理保存方式留待设计 Review。

### 历史核查（2026-10-04；当前结论以下文 2026-10-12 核查为准）

- B01 22.a 单笔建单契约、字段及当前角色授权必须先核实并保持一致（`createWorkOrder`：`x-roles [ROLE-001, ROLE-002]`，必填 `unitId/description/contactPhone`）；P016 还要求 23.b 主体/房屋/来源事实先稳定。
- **人工公开建单端口与来源载体当前缺失（实质门槛）**：`workorder/api` 现仅有 Agent 专用端口 `AgentWorkOrderService.agentCreateWorkOrder(agentRunId, unitId, description, contactPhone, category, conversationId, messageId, idempotencyKey)`（Agent 专用端口；实际委托普通 createWorkOrder，build 未设置 createdByType，不能据旧注释断言落库为 AGENT），无人工版公开端口；`work_order` 表（`V18__workorder_foundation.sql:13-56`）无会话来源列，全仓无工单来源关联表。须新增最小公开应用端口 + 来源关系 Migration 载体，并在实现 Review 证明同一事务。
- 服务端必须按 D16 校验来源 Message 属于当前 Conversation 且发送方为 OWNER/STAFF 人工消息；AGENT/系统消息拒绝，并由客服显式选择后人工核对建单内容。
- 使用新 Key 转同一来源消息时，比较严格使用 B01 22.a 规范化的 `unitId`、`category`、`description`、`contactPhone`；任一字段变化均 409 `DUPLICATE_KEY`，完全相同返回既有工单。同一幂等语义域内同 Key 异载荷优先按通用规则返回 409 `IDEMPOTENCY_CONFLICT`。用于比较的指纹必须在首次来源关联时固定保存，不能因 WorkOrder 后续修改而变化；指纹的物理载体由 Coding Readiness 设计 Review 决定。
- 幂等语义域按可信 Tenant/actor/operationId/客户端 Key；当前共享主键 `(tenant_id,key)` 的安全命名空间映射与唯一约束须在实现 Review 中证明，不预设 Migration。
- 在定义最小公开建单模块端口后，证明同一数据库事务覆盖 WorkOrder、来源关系和审计；若不能，停止放行并提出事务方案 Review。
- 关系存储需用显式关联事实与约束，不以 Message.related_object_ids JSONB 作为唯一来源；具体表/字段和历史兼容留到设计 Review。

## 契约与实现影响

- 产品文档传播：已写入 PRD FR-CS-015/BR-038/AC-051、PAGE-CS-002、Domain Model、System Design 与 OpenAPI；来源消息仅接受 OWNER/STAFF 人工消息。
- OpenAPI、生成 Client 与错误模型：已有 `POST /conversations/{conversationId}/work-orders`，请求含 `sourceMessageId`、WorkOrderCreateRequest 字段及 `Idempotency-Key`；当前契约文件为 Active，其中 23.c 的技术事实仍列有 Blocking。生成 Client 已含 `createWorkOrderFromConversation`，不能把 SDK 存在视为实现或 Coding Ready。本次新增来源读模型和重放边界须先 Review/传播，再按实际契约差异生成，不重复开发既有 SDK operation。
- Backend / Frontend：先在 workorder.api 定义最小管理端建单应用端口，再由 customerservice 调用；前端使用 OpenAPI 生成 Client；确认工单初始字段由负责人认可，不从自由文本或 Agent 推断自动填全。
- Database / Migration / 存量数据：D4已批准显式来源表/首次指纹/复合FK/RLS/不可变模型，见§3及System Design §8.4；新增forward-only Migration，旧工单source=null不回填，编号实施前复查。本轮只记录设计占用，不创建或执行Migration。
- 权限及审计实现：服务端校验当前操作者对会话、业主账号和房屋均可见；审计只记录动作和脱敏来源 ID；事务与模块依赖须过 Modulith 和隔离测试。

## 验证与放行

- 正例：客服从可见会话选定一条报修消息并补齐 B01 22.a 要求字段，提交后创建一张符合 STATE-WO-001 的 WorkOrder，详情可回到原会话/消息。
- 反例：另一 Tenant/Community、另一角色域、越权房屋、来源消息不属于会话、来源发送方为 AGENT/系统、不可建单状态或缺必填字段，全部拒绝且无部分副作用。
- 幂等/并发：同一幂等作用域内同 key/同载荷重试返回同一 WorkOrder；同 key 异载荷返回 `IDEMPOTENCY_CONFLICT`；使用新 Key 转同一来源时字段不变返回既有工单，逐项改变 `unitId`、`category`、`description`、`contactPhone` 均按 D18/D24 返回 409 `DUPLICATE_KEY` 并指出既有工单；既有 WorkOrder 后续字段变化不改变首次关联指纹；不同来源消息按决定可创建独立工单；同一来源并发请求不重复建单；审计失败回滚按确认口径验证。
- Agent 安全：不得调用内部 Agent Tool API；不得将人工转单直接标记为 Agent 派单；后续自动分类仍遵守已有 L1/L2/L3 门禁。
- 可观察验收：详情页打开待处理会话，人工选源消息、核对并提交；返回工单号与来源入口；再次提交或刷新显示原结果；对无权对象显示不泄露存在性的错误。
- Gap Ready=是；Design Ready=是；Coding Ready=是（D1～D5已批准并完成Active传播，最后一项Major定向独立复审通过）；负责人已于2026-10-12授权本轮实施。
- Blocker：D1～D4业务/技术决策已关闭；剩余为独立定向复审/负责人Spec Review与Coding Readiness门禁。真实并发/回滚/RLS/清理证明留获授权实施验收，不在设计阶段虚构PASS。
- Phase 5 与 B01 前置已满足；本轮负责人已授权 Phase 6 实施。按以下 M1～M5 顺序执行；Git 提交、推送、合并仍需另行授权。

## 2026-10-12 源码核查与定向修订（负责人 D1～D5 已确认，待独立复审）

负责人本轮明确批准 D1～D5 的设计与契约传播；技术路线沿用上一轮独立 Review 成立的部分，仅修复 Major 1/2、Minor 1 并落实决策。设计授权不等于业务编码授权或运行验证，不改变 Agent L1/L2/L3。

### 1. Git、前置交付与文档差异

- 起始 `git status --short --branch`：`## codex/p016-b04-23c-conversation-to-work-order`，无工作区修改。与请求的“当前 main”不符；没有切分支。`HEAD`、本地 `main`、本地 `origin/main` 均为 `b7555091df244a90679f32b5dd157992f1ba3ade`。本轮未 fetch，不能把本地远端跟踪引用说成实时远端状态。
- 21.b：`f63c260` 合并 PR #58，包含 `595d5ff`、`48dc13a`、`8c183a8`；已有 V30、导入 Controller/应用服务、解析子进程、持久凭据/来源/恢复清理、前端及测试。CURRENT 状态速览记 M0～M5/负责人验收 PASS；本轮核实源码和 Git，未重跑其测试，也未核实持久数据库是否升级。
- 23.b：`3932957` 合并 PR #56（功能 `cdc0501`），`1097445`/PR #57 登记归档；`docs/plans/completed/P016-B04-23b-staff-create-conversation.md` 与当前源码对应。复用持锁 Owner/Binding 端口、可信 Actor、幂等算法、审计方法与测试经验，不重做员工建会话。
- B01 22.a：`tasks/completed/P016-B01-work-orders.md` §Phase 4/Review 记 Ready，B01 在 `fc87082` 关闭。源码 `WorkOrderController#createWorkOrder`、`WorkOrderApplicationService#createWorkOrder` 与 Web 创建入口均存在；角色为 ROLE-001/002，必填 unitId/description/contactPhone，category 可选。B01 既有浏览器写路径验收遗留保留，不冒充本轮验证。
- 23.c：OpenAPI `createWorkOrderFromConversation`、生成 SDK/types 已有；`ConversationController`、客服详情 UI 未发现转单实现，`workorder.api` 无人工建单端口，V18/V10 与后续 Migration 无显式工单来源模型。Message.related_object_ids 不可替代关系表，且 V10 禁止 Message UPDATE/DELETE。
- 差异：Roadmap B04 Phase 5/Batch 仍写“Push/PR/Merge 未执行”，与 PR #58 合并事实不符；CURRENT 状态速览已更新，但阻塞/接手历史部分仍有 M5 待验、旧 HEAD/未提交口径；21.b ExecPlan 仍在 active/。Roadmap §依赖摘要还有“23.c 依赖 B02 单笔建单”的批次笔误，实际是 B01 22.a。此处记录差异，本轮不修改这些文件、不扩大到归档。

### 2. 人工公开建单应用端口（D4已确认）

证据：`WorkOrderApplicationService.java:100-113` 已实现人工建单，但参数/结果属于内部 HTTP DTO，内部 `claimOrReplay` 使用原始 Key；`workorder/api/AgentWorkOrderService.java` 只能以 AGENT 创建。System Design §5/§8.4 要求走公开应用边界。

- 在 `workorder.api` 新建 `ManualWorkOrderCreationPort`，公开 `create(command)` 与 `findBySource(sourceMessageId)`、`listSources(conversationId)`。后两者只查询 workorder 自有表，按可信双域过滤并返回最小类型安全投影；不反向调用 customerservice，不建立模块环。
- 同目录 `ManualWorkOrderCommands` 定义嵌套不可变 record：四字段命令、已验证来源（conversationId/messageId/senderType/fingerprintVersion/initialRequestHash）、结果、来源投影。结果覆盖现有 WorkOrderResponse 的授权字段，由 customerservice 本地 DTO 映射；禁止返回内部 DTO、领域实体、Repository、Object。
- Tenant/Community/actorType/actorId 来自 TenantContext 与 CurrentActorService，不接受浏览器伪造。应用端口重新验证当前 STAFF 与 ROLE-001/002、可信上下文、四字段约束；来源资格由 customerservice 在持锁事务内证明，双域/消息所属与发送方由关系 FK/CHECK 再兜底。
- `ManualWorkOrderCreationService` 通过 Spring 代理、`Propagation.MANDATORY` 加入外层写事务；调用者无事务时失败。复用/抽取现有人工 build、insert、STAFF CREATED 时间线与 WorkOrderCreatedEvent 的共同核心。普通 `/work-orders` 保留原契约/幂等入口；23.c 不调用它的 Controller，不调用 Agent 建单，不嵌套第二次幂等 claim。
- 23.c 幂等由 customerservice 编排、工单写入由公开端口完成，端口契约注明只能在“已取得本操作幂等资格和会话资格锁”的人工流程内使用。其他新调用者须独立 Review，不等于开放任意浏览器可信源字段。
- 现有普通人工工单初始为 PENDING_ASSIGNMENT/NORMAL，后续由现有 WorkOrderCreatedEvent 路径登记分类 Run；不凭消息内容更改风险等级，不调用 classify/auto-assign 工具。

### 3. 来源表、首次指纹与约束（D4已确认）

- 新建由 workorder 持有的 `conversation_work_order_source`，每行表示一次成功来源事实；字段：`tenant_id UUID NOT NULL`、`community_id UUID NOT NULL`、`work_order_id UUID NOT NULL`、`conversation_id UUID NOT NULL`、`source_message_id UUID NOT NULL`、`source_sender_type VARCHAR(20) NOT NULL`、`fingerprint_version SMALLINT NOT NULL DEFAULT 1`、`initial_request_hash VARCHAR(64) NOT NULL`、`created_by UUID NOT NULL`、`created_at TIMESTAMPTZ NOT NULL`。不保存手机号、消息/工单正文或原始幂等 Key。
- 主键 `(tenant_id, community_id, work_order_id)`；唯一 `(tenant_id, community_id, source_message_id)`；普通索引 `(tenant_id, community_id, conversation_id, created_at, work_order_id)`，允许同一 Conversation 的不同 Message 分别建单。
- 复用 V18 已有 `work_order`/`internal_account` 的 `(tenant_id,community_id,id)` 候选键；为 `conversation` 增加同形候选键，Message 增加 `(tenant_id,community_id,conversation_id,id,sender_type)` 候选键。新表复合 FK 分别引用工单、会话、消息及创建员工；Message FK 同时保证同域、属于指定 Conversation、发送方与已校验值一致。`CHECK source_sender_type IN ('OWNER','STAFF')`；fingerprint_version=1、hash 为 64 位小写十六进制。来源与工单房屋/Owner 的当前资格通过持锁公开端口校验，不把可变字段复制进来源表作伪约束。
- 全部 FK `ON DELETE RESTRICT`，不级联删历史；来源事实禁止普通 UPDATE/DELETE（专用触发器，不误用 message 的错误文案）；建表同时 ENABLE/FORCE RLS，USING 与 WITH CHECK 显式要求可信 Tenant/Community。未设上下文零可见、写入拒绝；应用身份没有 BYPASSRLS。继承 V1/V3 的 grants 模式，不增加跨域权限。
- 新增forward-only来源Migration；本轮核查文件最大V30，活跃计划/00-index未发现V31占用，按PLANS在00-index登记23.c设计占用V31。预计文件V31__conversation_work_order_source.sql须在实施前再次核对最新版本/并行占用，不假定永远可用。V10/V18/V30不改；旧工单source=null，不从Agent/JSONB/正文推断回填；升级验证存量保全与跨域拒绝。
- 请求四字段指纹仅首次插入，永久随来源事实保留；24 小时幂等快照过期不删除它。后续工单字段/状态变化不得重算或更新 initial_request_hash。

### 4. 可信作用域、规范化与并发（D1/D2/D4）

#### 4.1 指纹口径（D1已确认）

实际 B01：HTTP DTO 限制 description 非空/≤2000、phone 手机号、category≤64；Web `WorkOrderListPage.vue:84-85` trim description/phone；后端不 trim，hash 为四字段字符串用 `|` 拼接，category null 被转成字符串 `null`。因此不存在可直接复用的统一无歧义“B01 规范化器”，不能把前端 trim 当成后端权威。

D1 已批准：unitId 用标准 UUID 文本；category 允许省略（OpenAPI WorkOrderCreateRequest.required=[unitId,description,contactPhone]），省略后内部用 JSON null 参与指纹；显式 category:null 按非 nullable string 契约返回400 VALIDATION_FAILED，不得由 DTO 的 Java null 容忍行为放行。空串与省略不同，字面量字符串 null 也独立。description/contactPhone 按 B01 校验后的原始入参计算指纹并持久化，Backend 不新增 trim/大小写折叠；UI 沿用 B01 trim，hash 与落库取同一结果。实施时必须使用能区分字段缺省与显式 JSON null 的输入校验，不只依赖可空 Java String。

- 四字段指纹：`SHA-256(UTF-8(JSON array ["v1", unitId, category|null, description, contactPhone]))`，固定顺序、无不必要空白，保存版本和摘要。不同位置的 `|`、字面量 `null` 与 JSON null 不冲突，不用旧拼接 hash，不新增生产依赖。
- 完整请求指纹：再包含 operationId、conversationId、sourceMessageId 与四字段（固定 JSON 数组）；同 Key 换会话/消息，即使四字段相同仍 IDEMPOTENCY_CONFLICT。来源比较只比较四字段摘要，不包含 actor 或 Key。

#### 4.2 物理幂等键

- 复用 V7 `(tenant_id,key)` 表，不扩列/改共享 RLS。`key = 'createWorkOrderFromConversation:v1:' + SHA256(JSON array ["v1", trustedTenant, trustedCommunity, "STAFF", trustedActor, operationId, rawKey])`，ASCII 前缀 35 + 摘要 64 = **99 字符**，小于 VARCHAR(128)。rawKey 按现有契约 1～64 字符，不 trim；tenant/actor/operation 从可信服务端得出。
- 路径 conversationId 不加入作用域，只加入载荷指纹，落实同作用域同 Key 异载荷优先冲突。不同 actor/community/operation 相同 rawKey 独立；同来源的唯一关系仍阻止不同员工重复建单。
- 23.b 前缀为 `createStaffConversation:v1:`（91 字符），23.c 99 字符前缀不碰撞；普通建单 raw Key 上限64，无法直接冒充99字符物理键。其他命名空间仍按实际 writer 核查及回归；不凭摘要映射声称共享表已有 Community RLS。
- envelope 保存 schemaVersion、operationId、tenant/community/actor、conversationId/sourceMessageId/workOrderId、首次成功 WorkOrderResponse/HTTP 201。读取须验证类型、范围、schema、对象 ID，不用 regex 从任意 JSON 抓 UUID。格式损坏安全失败，不回落重新建单、不输出原文。
- 复用 23.b 算法结构，新增23.c专属 codec/Mapper 方法：`INSERT ... ON CONFLICT ... DO UPDATE WHERE expires_at<=statement_timestamp()` 原子 claim/reclaim；冲突行 `FOR UPDATE`，锁后取数据库时间重判过期，未过期异 hash 409 IDEMPOTENCY_CONFLICT；已完成同 hash 取快照，RUNNING 409 TASK_IN_PROGRESS。有限重查容许清理竞态，禁止 DuplicateKeyException 后在已失败事务内重试或无限递归。完成条件更新必须恰好1行，否则整体回滚。
- 24小时与23.b一致；使用同一 DB 时钟定义创建/到期点。23.c 专属保留清理按精确99字符前缀、合格 envelope/双域及条件删除；D4已确认默认60秒调度/5分钟在线清理目标（真实SLA未验证）。来源表不参与清理。23.b 清理只认91字符前缀，不能自动清理23.c；扩展必须有不误删其他 writer/重领行的实测。

#### 4.3 唯一分支决策表（D2）

此表是23.c业务分支与错误优先级的唯一任务级定义；§5、§8及Active文档引用此表，不再另写相反流程。对于可解析请求，先完成B0当前访问门禁，再执行字段校验（包括D1显式null400）并按表自上而下判定；不可解析的HTTP/UUID请求按基础协议400拒绝，不能借解析失败进入历史响应。身份与当前对象可见性不因幂等结果豁免。当前对象含本域会话、请求源Message及已存在的来源工单；源Message资格（属于会话且OWNER/STAFF）为新请求来源步骤，不借旧响应暴露无权对象。

| 顺序/分支 | 条件与操作 | 结果/下一步 |
|---|---|---|
| B0 当前访问门禁 | 当前身份/CSRF、ROLE-001/002、可信Tenant/Community及对象当前可见性 | 未认证401；角色/CSRF拒绝403；无权/不存在对象统一404 NOT_FOUND；不返回快照或既有工单标识 |
| B0-F 输入边界 | B0通过后校验B01四字段/sourceMessageId及rawKey；category可省略但显式null拒绝 | 400 VALIDATION_FAILED；通过后计算规范化hash，进入B1～B8 |
| B1 未过期Key异载荷 | claim冲突行持锁并以数据库时间判断未过期；完整请求hash不同（含路径会话/来源消息/四字段） | 409 IDEMPOTENCY_CONFLICT；先于会话状态、来源重复与Owner/Binding资格 |
| B2 未过期Key同载荷且COMPLETED | envelope/schema/范围校验通过，当前对象仍可见 | 201首次成功快照，Idempotency-Replayed=true；首次成功后会话状态、Owner ACTIVE或绑定变化均不阻止；不新建工单/来源/审计/事件 |
| B3 未过期Key同载荷且RUNNING | 读取到已存在RUNNING | 409 TASK_IN_PROGRESS；损坏envelope安全失败，不回落重新创建 |
| B4 新Key或过期Key | 原子claim/reclaim后锁Conversation FOR UPDATE，重判当前可见性与状态 | 非OPEN/WAITING_STAFF返回409 STATE_CONFLICT；HUMAN_TAKEOVER/PAUSED不阻止人工；允许时进入B5 |
| B5 新请求来源 | 双域+conversationId+messageId精确查源，校验OWNER/STAFF；公开端口查同源工单并校验当前可见性 | 不属于会话/无权404；AGENT/SYSTEM源400 VALIDATION_FAILED；合格后比较永久四字段指纹 |
| B6 已有来源且四字段不同 | 比较首次不可变指纹，不能从可变WorkOrder行重算 | 409 DUPLICATE_KEY，detail仅指出已授权既有workOrderId；先于Owner ACTIVE/Binding/Unit匹配，绑定同时失效也保持此结果 |
| B7 已有来源同字段或无来源 | 锁ACTIVE Owner FOR SHARE，依次锁Unit/当前有效Binding；会话unit非空则请求unit必须相等，否则只能选该Owner当前有效绑定unit | Owner停用/绑定失效/房屋不匹配安全404 NOT_FOUND；通过后B8 |
| B8 成功分支 | 有来源返回当前授权WorkOrderResponse，并保存本Key首次成功envelope；无来源调用人工端口创建工单和来源 | 201；已有来源不追加CREATED/成功Audit/Run/Task，首次创建才写一次；只有B2标Idempotency-Replayed=true，B8新Key返回已有工单不冒充同Key快照重放 |

锁顺序：幂等行 → Conversation → ACTIVE Owner → Unit/Binding → 工单/来源写入。B2历史重放独立于B4～B8，不要求新建资格；当前权限/双域/可见性不可跳过。D2是本次负责人对23.c的明确决定，不是沿用23.b D30。同会话不同消息串行且各可建一单；同源不同Key/员工串行查重，唯一约束兜底，异常/死锁整笔回滚后保留原Key与载荷安全重试，不在已失败事务内继续写。

### 5. 跨模块单事务及副作用（D4）

- customerservice 新建 `ConversationWorkOrderApplicationService#create`，外层 `@Transactional(isolation=READ_COMMITTED)`，同一 property_app DataSource/事务管理器及连接上下文；workorder人工端口、Owner/Property资格锁与 `AuditEventService.append` 加入它，禁止 REQUIRES_NEW/异步建单、跨库HTTP或外部对象I/O。
- 事务执行严格引用§4.3 B0～B8：B0访问门禁→幂等B1～B3；仅新/过期Key进入B4状态→B5来源→B6异指纹冲突→B7资格→B8成功。B8无来源时工单/STAFF CREATED时间线、来源、直接append CONVERSATION_WORK_ORDER_CREATED AuditEvent、幂等envelope及同步事件链同事务提交；任何失败整体回滚。AuditEvent为CUSTOMER_SERVICE/STAFF，objectType=work_order，objectId=工单ID，白名单context仅conversationId/sourceMessageId/unitId，不记录正文、phone、rawKey或hash，correlationId用workOrderId。
- 普通 B01 `recordEvent` 写的是 WorkOrderEvent，不能代替 AuditEvent；23.c显式append，不给普通B01偷偷新增审计语义。只在首次真正建单追加一次，已有来源及同Key重放不重复审计。
- `WorkOrderCreatedEvent` 仅首次发布。现有 `WorkOrderAgentRunListener` 在 BEFORE_COMMIT 登记 Run；`TimeoutScanEventListener` 同步监听、通过 TaskEnqueueService 登记超时任务。两者必须参加同一事务；任意监听/审计/来源/完成记录失败，WorkOrder、来源、时间线、AuditEvent、幂等行、Agent Run及本次新增任务全部回滚。已存在的共享超时任务不要求被删除，断言本次增量为零。
- 运行期Worker仍走既有已提交任务读取/租约与风险门禁；提交前不直接调用模型/自动派单。保留普通创建后分类行为与原L1/L2/L3，不因人工确认将风险降低或绕过审批。
- 本轮只读核查说明设计可采用单库事务；是否真实共用事务连接、拒绝/并发/故障下无部分副作用必须由实施期真实PostgreSQL/独立HTTP和独立代码Review证明。

### 6. 已批准的最小Active传播与Client影响

D1～D4已传播至PRD BR-038/AC-051、Domain INV-021/ENTITY-CS-004、PAGE-CS-002、System Design §8.4、OpenAPI v1.1.46及Quality TEST-CS-004/SEC-013/REL-004；Traceability/父Batch/Roadmap/CURRENT同步设计已就绪、编码待复审，不宣布交付。

OpenAPI源请求仍allOf复用B01 WorkOrderCreateRequest，category非required/nonnullable；语义描述澄清省略与显式null，不扩大B01输入Schema。管理WorkOrderDetailResponse新增可选source，类型object|null，对象必含conversationId/sourceMessageId；ConversationDetailResponse新增可选workOrderSources数组，条目必含workOrderId/no/sourceMessageId。当前升级GET详情总返回source对象/null及workOrderSources数组，无关联为null/[]；可选性兼容旧服务端及23.b历史快照（不得改写旧快照）。客户端缺字段安全处理，必要时重新GET；Owner/Repair响应不扩展。

relatedObjects.workOrderIds与workOrderSources从同一当前授权来源查询投影生成，ID集合一致，按来源createdAt/workOrderId稳定排序；Message.related_object_ids不回写。公开读端口仅本模块表查询且仍校验角色/可信双域，不应用ADR-021跨模块SQL例外。

正式生成Client产物不在本轮写入范围；契约已可供实施时generate:client/check:client使用。本轮允许隔离临时生成/Schema静态检查并记录差异，不能对旧正式Client宣称同步PASS。必要执行计划置于现有Roadmap B04 Phase6附节；V31本轮基于最大V30与活跃占用检查登记设计占用，实施前再次确认，绝不编写/执行Migration。

### 7. 实施文件清单（按实际落点更新）

路径基准：下列 Java 主文件均位于 `apps/server/src/main/java/com/propertyagent/server/`，测试位于 `apps/server/src/test/java/com/propertyagent/server/`；文件名为本Spec推荐的确定落点，实施Review若调整须更新本表。

| 类型 | 精确路径 | 工作内容 |
|---|---|---|
| 新增主代码 | workorder/api/ManualWorkOrderCreationPort.java、workorder/api/ManualWorkOrderCommands.java | 人工公开命令、投影及创建/来源查询端口 |
| 新增主代码 | workorder/application/ManualWorkOrderCreationService.java | MANDATORY端口实现；复用WorkOrderApplicationService既有人工建单核心和响应映射，避免复制规则 |
| 修改主代码 | workorder/application/WorkOrderApplicationService.java | 普通创建委托共用人工核心；原HTTP幂等入口及其他Agent/派单行为保持回归 |
| 新增主代码 | workorder/domain/ConversationWorkOrderSource.java、workorder/repository/ConversationWorkOrderSourceRepository.java | 本模块来源插入/查询，参数化显式双域SQL；不访问customerservice Repository |
| 修改主代码 | workorder/dto/WorkOrderDtos.java | 管理端详情source投影，不扩Owner/Repair DTO |
| 新增主代码 | customerservice/application/ConversationWorkOrderApplicationService.java、customerservice/application/ConversationWorkOrderIdempotencyCodec.java | 转单编排、可信scope/两类hash/envelope |
| 新增主代码 | customerservice/dto/ConversationWorkOrderCreateRequest.java | 按已批准OpenAPI请求/B01约束校验，不引用workorder内部DTO |
| 修改主代码 | customerservice/controller/ConversationController.java | 接已有POST operation、201/重放头/Problem Details |
| 修改主代码 | customerservice/repository/ConversationRepository.java、customerservice/repository/ConversationRepositoryImpl.java | 本域Conversation FOR UPDATE能力 |
| 修改主代码 | customerservice/repository/MessageRepository.java、customerservice/repository/MessageRepositoryImpl.java | 双域+conversationId+messageId单条查源；不加载无界整个会话作资格查询 |
| 修改主代码 | customerservice/repository/ConversationIdempotencyMapper.java | 23.c专属claim/reclaim/complete/清理SQL，避免误调用23.b方法 |
| 修改主代码 | customerservice/application/StaffConversationIdempotencyRetentionService.java、customerservice/application/StaffConversationIdempotencyRetentionScheduler.java | 复用现有执行入口，独立调用23.c清理；保留23.b行为与域校验，不复制另一个调度器 |
| 修改主代码 | customerservice/application/ConversationApplicationService.java、customerservice/dto/ConversationDetailResponse.java、customerservice/dto/ConversationResponseAssembler.java | 管理端详情来源最小列表，响应构造器受影响调用者同步 |
| 新增Migration | apps/server/src/main/resources/db/migration/V31__conversation_work_order_source.sql | 本轮已核查登记设计占用；实施前复查编号，再一次完成新表/候选键/FK/CHECK/不可变/RLS |
| 修改生成产物 | packages/api-client/src/generated/types.gen.ts、sdk.gen.ts（生成器实际变化的index/client/core文件随manifest记录） | 契约已批准，正式Client生成留获授权实施M1；本轮仅隔离生成影响检查，已有operation不手写 |
| 新增Web | apps/web/src/admin/customerservice/conversationWorkOrder.ts | 表单校验、消息资格、请求指纹复用与提交状态规则 |
| 修改Web | apps/web/src/admin/customerservice/ConversationDetailPage.vue、apps/web/src/admin/workorders/WorkOrderDetailPage.vue | 转单入口、人工选源/字段、原Key重试、关联列表/消息锚点和工单回源 |
| 新增Java测试 | customerservice/ConversationWorkOrderIdempotencyCodecTest.java、db/ConversationWorkOrderSourceMigrationTest.java | 99字符物理键/规范指纹与V31迁移、约束和RLS实测 |
| 修改/回归Java测试 | customerservice/ConversationIntegrationTest.java、customerservice/StaffConversationIdempotencyRetentionIntegrationTest.java、db/MigrationTest.java；复用WorkOrderIntegrationTest.java、ModulithStructureTest.java | 转单组合/并发/审计回滚、23.b清理隔离、升级计数/RLS及既有人工建单/模块边界回归 |
| 新增Web测试 | apps/web/src/__tests__/conversation-work-order.spec.ts | 字段语义、来源筛选、幂等重试与冲突后显式放弃状态门禁 |
| 修改/回归Web测试 | apps/web/src/__tests__/work-order-admin-operations.spec.ts | 复用B01创建/派单与来源详情回归 |
| 必要文档 | 上节传播表全部实际受影响文件 | 本轮按D1～D5完成必要设计/契约传播及单文件Git例外，不写业务实现 |

identity/property两个持锁端口与实现、Message不可变模型、Agent风险工具及现有B01请求Schema复用，不预期修改。来源列表不复用ADR-021跨模块SQL例外、不跨模块直接JOIN/Repository；由公开端口查询workorder自有事实。

### 8. 测试矩阵与编码顺序

| 组 | 输入/操作 | 可观察验收标准 |
|---|---|---|
| F1 正向/基数 | 001/002、OPEN/WAITING_STAFF、OWNER/STAFF源、PAUSED/HUMAN_TAKEOVER；同会话两个不同源 | 201；每源1工单/1来源/1CREATED时间线/1成功Audit/1创建事件Run；会话无额外状态变更；同会话可有2工单，工单回源准确 |
| S1 认证/隔离 | 未认证、缺CSRF、003/004、跨Tenant/同Tenant跨Community、不可见对象 | 契约401/403/404；不返回既有工单ID/快照；业务表、Audit成功行、Run/Task增量为0；应用角色直连证明RLS读写隔离/缺上下文拒绝 |
| S2 来源/房屋 | 非本会话消息、AGENT/SYSTEM、无源、WAITING_OWNER/RESOLVED、停用Owner、失效Binding、非绑定房屋、有unitId的会话换房 | 安全404对象拒绝、400字段/源类型、409 STATE_CONFLICT按批准错误模型固定；全部零部分副作用 |
| I1 同Key | 同scope同载荷、换source/conversation/四字段；会话状态变化和权限丧失组合 | 严格按§4.3 B0～B3：同载荷可历史重放、异载荷优先冲突；权限失效拒绝且无敏感快照 |
| I2 新Key同源 | 四字段相同/逐项不同；原工单字段变化；状态/资格组合 | 严格按§4.3 B4～B8：先当前会话状态，再同源指纹，最后当前资格；同字段资格通过才返原工单，永久指纹不受WorkOrder修改影响 |
| I3 编码边界 | UUID文本、category缺省（内部null）/显式JSON null（400）/空串/字面量null、中文/竖线、空白边界、64字符rawKey、损坏envelope | 按批准规范化准确区分；99字符物理键稳定、不同scope不同键、无拼接歧义；损坏快照安全失败不新建/泄密 |
| D2-C1 组合验收 | 同源异四字段且Binding失效，会话仍允许 | B6：409 DUPLICATE_KEY，不被资格404覆盖 |
| D2-C2 组合验收 | 同源同四字段且Owner停用，会话仍允许 | B7：404 NOT_FOUND，不返回已有结果 |
| D2-C3 组合验收 | 同Key同载荷且会话改为RESOLVED | B2：201首次快照/重放头，无新增业务记录 |
| D2-C4 组合验收 | 同Key不同载荷且会话改为RESOLVED | B1：409 IDEMPOTENCY_CONFLICT，不被状态冲突覆盖 |
| D2-C5 组合验收 | 新Key/过期Key且会话为WAITING_OWNER或RESOLVED | B4：409 STATE_CONFLICT，不进入来源/资格成功分支 |
| D2-C6 组合验收 | 当前员工丧失角色或对象访问后重放旧Key | B0：403或对象404，不返回快照/来源工单ID |
| C1 真实并发 | 双连接闸门强制交错：同Key同/异载荷；不同Key同源同/异四字段；不同员工/不同消息 | 验证行锁实际等待；最多1工单/来源/首次审计/Run；败方重放或对应409；不同源各1；不以串行请求/Mock/H2冒充并发 |
| C2 资格竞争 | 转单与会话状态更新、Owner停用、Binding终止/换绑交错；两种先后顺序 | 资格持锁到提交；资格变更先赢则拒绝、转单先赢则合法提交后变更；不产生“验证后失效仍越权创建” |
| T1 故障回滚 | 强制工单insert、来源insert、Audit append、幂等complete 0行/异常、Run BEFORE_COMMIT登记、Task登记失败 | 查询真实PostgreSQL证明工单/来源/时间线/Audit/claim/Run/新增Task全回滚；恢复后原Key可成功且只一次；不得吞异常或捕获唯一冲突继续写 |
| R1 重放/清理 | 24h前后、等待跨过到期点、重领与清理竞争、原会话/工单不可见、状态/绑定变化 | 按获批重放资格执行；过期重领仍用永久来源指纹防重复；默认调度/5分钟目标实测；不误删23.b/其他namespace或新重领行，来源事实永久保留 |
| M1 Migration | V30存量升级到预计V31；直插跨域/错会话/错误sender/重复message或workorder；UPDATE/DELETE | 旧工单/Message保全且source=null；复合FK/CHECK/唯一/不可变/RLS拒绝非法数据；不改历史Migration；版本计数以实施时实际版本更新 |
| B1 模块/回归 | Modulith、普通B01人工创建/Agent创建、分类/派单L1/L2/L3、23.b资格/幂等/清理 | 无模块环、无内部包访问；原权限/状态/风险与既有语义不退化；人工新端口无外层事务调用失败 |
| U1 页面/HTTP | 人工选消息补齐字段、取消、重复点击、网络结果不明、两种409、404/503、刷新/回源 | 提交禁重复；结果不明保留原Key/载荷；冲突保留输入、不自动换Key提交；成功显示工单号/来源链接，刷新从持久读模型回源；独立运行JAR真实HTTP覆盖成功/重放/冲突/拒绝/回滚 |

实施顺序与当前证据：

1. M0：D1～D5负责人确认与Active传播、最后一项Major定向独立复审、Coding Readiness均已通过；负责人已授权实施。
2. M1 PASS（2026-10-12）：OpenAPI Client正式重生成；V31 forward-only Migration、来源表约束/RLS/不可变触发器、类型安全人工建单端口与既有人工核心复用完成。PostgreSQL Testcontainers Migration/存量兼容与MigrationTest 13/13通过。
3. M2 PASS（2026-10-12）：来源Repository/端口、customerservice身份/双域/对象校验、状态决策、幂等claim/快照、资格锁、成功审计、详情回源和隔离清理完成。后端定向套件96/96通过，覆盖同Key/同来源并发、审计失败事务回滚、23.b清理隔离。
4. M3 PASS（2026-10-12）：客服详情人工选源/字段/原Key安全重试及工单详情来源回链完成；Web全量测试317/317、typecheck、lint、build通过，lint保留16条既有Audit页面warning。
5. M4：隔离独立JAR真实HTTP、模块全量与适用功能E2E、`npm.cmd run verify --registry=https://registry.npmmirror.com`、`npm.cmd run verify:security --registry=https://registry.npmmirror.com`、OpenAPI/Client一致性、独立代码Review；已有同Key同载荷/同源同字段并发与Audit失败回滚证据；C1同Key异载荷/同源异字段、C2资格竞争、S1新端点权限/隔离重放、T1来源插入/Run/Task/complete故障仍待覆盖。23.c Child Spec仅按D5单文件例外正常跟踪，不强制添加其他ignored材料。
6. M5：负责人用合成账号/隔离数据功能与视觉验收（OPEN/WAITING_STAFF选人工源→建单→工单回源→刷新/重试→同源异内容冲突→无权拒绝）；给出当时实际启动命令、地址、账号说明及清单。不代替负责人视觉验收；确认后才按授权收口，Git交付另外授权。

### 9. 决策落实、Readiness与定向复审

| 决策 | 负责人已批准及落点 | 状态 |
|---|---|---|
| D1 / 23C-DES-01 | §4.1：保留Backend入参语义，省略category内部null、显式null400、JSON数组SHA-256 | 业务决定已关闭；定向独立复审通过 |
| D2 / 23C-DES-02 | §4.3唯一B0～B8分支表；§5/§8共同引用，六项组合验收明确 | 业务决定已关闭；定向独立复审通过 |
| D3 / 23C-DES-03 | OpenAPI管理工单详情source、客服详情workOrderSources，relatedObjects同事实投影 | 契约传播完成；既有独立复审结论通过，实施期验证回源与隔离 |
| D4 / 23C-DES-04 | 端口/来源/99字符/锁/同事务与24h、60秒、5分钟清理已批准；M1～M3定向PostgreSQL/事务/并发/清理测试通过 | 技术设计已落地；完整M4门禁和独立代码Review仍待执行 |
| D5 | .gitignore仅放行本Child Spec；其他tasks仍忽略 | 负责人批准的单文件例外，不改变其他材料约定 |

Minor 1已纠正Agent createdByType取证文字，不修无关Agent代码。Non-blocking清理方案保留：23.c精确99字符namespace/合格envelope条件，测试不误删23.b 91字符或并发reclaim行。已通过的架构主体保持。

**Design Ready=是；Coding Ready=是；负责人已于2026-10-12明确授权实施。** 独立定向复审不代替后续独立代码Review。M1～M3及定向PostgreSQL事务/并发/回滚/清理验证通过；完整M4与负责人M5验收仍待完成。V31编码前确认为当前最大版本之后的空号。

复审材料位于 docs/reviews/P016-B04-23c-review-preparation.md；现有P016 Roadmap的B04 Phase6最小执行计划引用本Spec的文件清单/矩阵，无重复Spec或新独立ExecPlan。

定向独立复审两项非阻断精度建议留在实施验收记录：全局扩展说明仍覆盖全部写操作，但按负责人指示不改全局定义；operation可进一步限定COMPLETED快照，B3现有唯一分支表已规定RUNNING返回TASK_IN_PROGRESS。它们不改变请求/响应或安全语义，不阻断本次编码。2026-10-12 M1 已启动，实施结果以实际测试证据为准；不Commit/Push/Merge。

### 10. 收口记录（2026-10-12）

- M1～M4：已完成；完整本地验证、隔离真实 HTTP、PostgreSQL 权限/并发/回滚及独立代码 Review 证据见 docs/reviews/P016-B04-23c-review-preparation.md。
- M5：负责人于 2026-10-12 确认交付页面无问题，功能/视觉验收通过。关联来源、刷新回源、转单安全重试与人工派单候选选择均在本次交付范围内。
- 人工派单补充闭环：详情页可从受限候选接口搜索并选取当前双域有效 ROLE-004；无 Agent 推荐时仍可选人。服务端复核候选资格，NORMAL/L2/L3 延用原派单门禁；结果未知时锁定人员、原因、预计完成时间、版本与幂等 Key。相关 PostgreSQL 工单集成测试 42/42、Web 定向 33/33、typecheck/lint/build、OpenAPI 与 Client 确定性检查通过。
- 本 Child Spec 已归档；P016 B04 Batch 仍包含其他 Candidate，不据此关闭整个 Batch。Git 交付通过 Pull Request 完成。
