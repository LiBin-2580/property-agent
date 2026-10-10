# 任务级 Batch Spec：P016-B04 客服会话与知识库
> 状态：07.b/11.b 已收口归档；23.b 二轮 Review 通过（D30～D36 已批准并传播，Design Ready/Coding Ready=是，实施未授权）；21.b/23.c 待解阻 | 2026-10-09

## 目标与依据

- 目标：按 P016 既定 Phase 顺序核实客服会话与知识库现有能力，补齐已列入路线的查询、员工发起会话、知识文档导入及会话转工单能力；已确认的产品规则记录在本 Spec，剩余技术门槛和依赖事实单独列明。
- 核查依据：P015 v1.2.3、P016 Roadmap v0.9.53、PRD v1.1.30、Product Design v1.1.31、Domain Model v1.1.14、System Design v1.1.21、OpenAPI v1.1.38、AI Agent Spec v1.3.8、Quality Spec v1.4.37、Traceability Matrix v1.1.36；技术事实只读取证始于 2026-10-04，D25/D26 于 2026-10-05 确认，M2 技术方向 Review 于 2026-10-07 有条件通过。
- 范围：07.a/07.b、11.a/11.b、21.a/21.b、23.a/23.b/23.c。
- Out of Scope：B03 导入历史及映射预检；B05 的 14.f 会话与催缴关联；修改客服 Agent 自动处理策略；复做已有 D 能力；未经单独授权的业务代码、生成 Client、Migration、测试或构建产物。按负责人确认传播 Active 文档属于本轮 Spec 工作。
- 本文件与五份 Child Spec 均为任务级设计，不替代 Active 产品文档。负责人已确认 B04-D01～D36：D06 原件自 DRAFT 创建起保留 90 天；D17～D24 明确零样本、同来源冲突、导入幂等、24 小时保留、跨日首响与暂缓指标；D25/D26 明确 ROLE-002 客服域可见范围和 AgentControl PAUSED 叠加筛选；D30/D31 明确幂等历史结果重放授权顺序与人工接管初始化控制事实；D32～D36（23.b 二轮）明确四字段初态、小程序文案变更、快照清理方案与 5 分钟边界、91 字符/writer 隔离/C9 方向。相应规则已传播至 Active 文档；本轮另按负责人明确授权完成 D15 Nginx 脱敏日志配置与验证，未获核心业务编码授权。21.b/23.c 技术门槛未解，未获任何 Candidate 实施授权。

## Candidate 对应及就绪

| 子 Candidate | P015 分类 / Gap Ready | 当前契约、Client、Backend、Frontend、Test 核查 | 本次范围 | Design Ready | Coding Ready |
|---|---|---|---|---|---|
| 07.a 会话列表/详情字段 | D / 已有能力 | listConversations、getConversation 及 Java 服务、生成 Client、ConversationListPage/DetailPage 和 ConversationIntegrationTest 已存在 | Phase 1 回归基线，不扩字段 | 是，作为现状基线 | 不适用 |
| 07.b 会话统计/筛选扩展 | B / 可进入 Spec | 现有列表带 status/controlState/keyword/分页；页面部分卡片仅统计当前页，服务端全量统计尚未实现；P015 标记 Not Ready | Phase 2 Child Spec | 是；契约/Spec Review、M2 技术 Review、ADR-021 查询边界与编码前证据（查询形状/EXPLAIN/事务/RLS/asOf，evidence/P016-B04-07b-evidence.md）均已完成；Intent 主题按 D22 暂缓 | 是（2026-10-07 负责人拍板通过 B04 正式 Review、Phase 1 验收与 Coding Readiness；待 Phase 2 单独编码授权） |
| 11.a 知识文章读取/详情 | D / 已有能力 | listKnowledgeArticles、getKnowledgeArticle 已有；列表响应含现页所需详情字段；KnowledgeBasePage 已接入 | Phase 1 回归基线 | 是，作为现状基线 | 不适用 |
| 11.b 知识搜索/分类/命中分析 | B / 可进入Spec | 契约/Client已有keyword/category，Java/Vue尚未接线；热门来源不可靠 | Phase 3批准搜索/分类/状态分页/查询状态与仅001热门unavailable；分析operation等Deferred | 是（传播后正式Spec Review PASS）；B01～03已关闭、权威传播完成 | 未批准；待独立Spec/ExecPlan Review和技术自检 |
| 21.a 手工创建/发布文章 | D / 已有能力 | create/update/publish/disable 及 Java、Client、KnowledgeBasePage 已有 | Phase 1 回归基线 | 是，作为现状基线 | 不适用 |
| 21.b 知识文档文件导入 | C / 可进入 Spec | OpenAPI 已记录限制与 Blocking，但无文件导入 operation、Java 摄入流程、生成方法或 UI；现有知识文章手工 CRUD 不代表文件导入已实现 | Phase 5 Child Spec | 否，D05-D06、D12/D19 已传播；恶意扫描能力当前完全缺失（取证）须技术选型/依赖审批，处理方式与来源数据模型评审待完成 | 否 |
| 23.a 已有对话查看和客服消息 | D / 已有能力 | 管理端列表/详情/发送消息已有；createStaffMessage 有来源渠道与幂等键；ConversationIntegrationTest 和权限隔离覆盖既有链路 | Phase 1 回归基线 | 是，作为现状基线 | 不适用 |
| 23.b 员工新建会话 | C / 可进入 Spec | 契约已有，服务和页面未实现 | Phase 4 Child Spec v0.4.0 | 是：D30～D36 全部批准（含四字段初态、小程序文案、清理方案、5 分钟边界、91 字符/隔离/C9）；六维 Review 通过；C8/C9/R1～R6 运行结果归实施期 | Design Ready=是、Coding Ready=是；实施未授权 |
| 23.c 会话转工单并关联来源 | C / 可进入 Spec | OpenAPI 已有 conversation-scoped 转单草案；Agent 内部创建载荷仍不授权浏览器复用；显式关系与模块端口尚未实现 | Phase 6 Child Spec | 否，D09-D10、D13、D16/D18/D24 已传播；D18 比较 B01 规范化四字段与首次关联原始指纹；人工公开建单端口与工单来源载体缺失（取证：仅 Agent 专用端口、`work_order` 无来源列/关联表），B01 前置、关系/事务评审待完成 | 否 |

## Phase 与放行条件

| Phase（遵循 P016 原顺序） | 子项及行内顺序 | 简单项实施范围 / Child Spec | 前置依赖 | 放行条件 |
|---|---|---|---|---|
| 1 既有交互基线 | 07.a / 11.a / 21.a / 23.a | 仅回归，不新增能力；按 P016 原清单核对，不拆成新的交付子项 | 对应 Active 文档、当前实现 | 保留既有权限、状态和消息不可变约束；回归结果由实际执行者记录 |
| 2 会话查询扩展 | 07.b | [07.b Child Spec](P016-B04-07b-conversation-statistics.md) | [07.b ExecPlan](../docs/plans/active/P016-B04-07b-conversation-statistics.md)；07.b 契约/Spec Review、M2 技术 Review、ADR-021 边界、编码前证据（查询形状/EXPLAIN/事务/RLS/asOf）、B04 正式 Review、Phase 1 负责人验收与 Coding Readiness 均已于 2026-10-07 完成；待 Phase 2 单独编码授权；k6 P95≤1 秒属于获授权实施后的 M5 验收 | 指标、日期归属、筛选、来源字段和隐私边界明确 |
| 3 知识检索扩展 | 11.b | [11.b Child Spec](P016-B04-11b-knowledge-search-analytics.md) / [Draft ExecPlan](../docs/plans/active/P016-B04-11b-knowledge-search.md) | Phase2已归档；2026-10-08 B01～03批准搜索优先、精确分类与分页/安全错误/快照；热门operation/命中率/遥测/历史回填Deferred | 传播后正式Spec Review、负责人独立Review与完整Coding Readiness，再单独授权实施/验收；不扩大Agent行为 |
| 4 普通写入口 | 23.b | [23.b Child Spec](P016-B04-23b-staff-create-conversation.md) | Phase 3 已归档；D30～D36 已批准（四字段初态、miniapp 文案、清理方案 R1～R6、5 分钟边界、91 字符/writer 隔离/C9）；二轮独立 Review 通过且文档同步完成，六维 Review/Coding Readiness 通过 | Design Ready/Coding Ready=是；须单独实施授权后执行，C8/C9/R1～R6 运行结果在实施期取得 |
| 5 知识文件导入 | 21.b | [21.b Child Spec](P016-B04-21b-knowledge-document-import.md) | Phase 4 完成验收；D05-D06、D12/D19 已传播；恶意扫描能力当前完全缺失（取证）须技术选型/依赖审批，并通过文件安全与数据模型评审 | 支持格式、大小、扫描/解析、来源追踪、草稿审核与留存明确 |
| 6 跨域关联 | 23.c | [23.c Child Spec](P016-B04-23c-conversation-to-work-order.md) | Phase 5 完成验收；B01 单笔建单边界稳定；23.b 主体/房屋事实稳定；D16/D18/D24 来源与四字段原始指纹语义已确认；人工公开建单端口与工单来源载体缺失（取证）须端口/Migration 设计并通过跨模块关系/事务 Review | 关系基数、对象授权、事务、幂等、审计及失败恢复明确 |

Phase 按 P016 严格串行，不能因不同 Child Spec 已写好而越过阶段。其他批次的 B03 10.b 编码不改变本批次门槛；本 Spec 不触碰其工作树文件。

## 共同影响面

| 方面 | 既有事实 | 本次计划变化或不适用 | 待确认与权威来源 |
|---|---|---|---|
| 修改模块和文件 | Java customerservice、knowledge；页面 ConversationListPage、ConversationDetailPage、KnowledgeBasePage | 各 Phase 按 Child Spec 单独核定；不在本轮改源码 | 23.c 通过 workorder 公开模块 API；不跨模块访问 Repository/DTO |
| OpenAPI 与生成 Client | 23.b/23.c 写操作草案及 11.b category/keyword 查询参数已进入 OpenAPI；统计、知识分析和文件上传 operation 尚未定义 | 只冻结已确认语义；技术阻塞关闭后按契约 Review 补齐，11.b仅在本轮契约Review后生成Client，业务不实施 | 已定义 operation 由 OpenAPI 生成 Client；不得手改 Client |
| Backend | 对话状态、文章发布状态、Tenant/Community 数据边界已有 | 新 API/服务端聚合和导入流程由 Child Spec 定义 | 查询/数据来源、扫描能力、事务与公开模块端口仍需技术核查 |
| Frontend | 现有三页已接既有 operation；会话卡片统计使用当前页项，知识分析区提示接口不可用 | 依获批范围增加筛选/指标/表单/上传状态 | 交互、空态、错误、权限与重复提交细节见 Child Spec |
| Database / Migration | conversation、message、intent、knowledge_article 及 knowledge_article_event 已存在；消息不可变；conversation 必须有 owner_account_id，unit_id 可空 | B04 不新增 Intent 写入路径或检索执行遥测；D18 原始请求指纹及工单来源关系的物理模型仍须设计 | 热门指标先核实引用覆盖；幂等键作用域须适配 `(tenant_id,key)` 唯一约束；新增事实经文档与 Migration Review |
| 权限与 Tenant 范围 | 会话管理端 ROLE-001/002；知识读取 ROLE-001/002/003，写操作 ROLE-001；服务端可信身份及 RLS | 不从页面隐藏替代服务端授权；按已确认角色沿用现有数据范围 | 新操作角色已传播到 OpenAPI 草案；主体查询证据与负向核查仍是 Coding Readiness 门槛 |
| 状态机 | STATE-CS-001；STATE-KB-001；消息只追加；仅 PUBLISHED 可用于 Agent 自动回答 | 不为统计另造业务状态；文件解析成功只产生 DRAFT，不自动发布 | 若技术设计需要持久导入状态，先经 Domain Model Review |
| 错误状态 | Problem Details、现有 403/404/409 和页面错误提示 | 每个新 API 的错误码、冲突和重试按 Child Spec 定义 | 文件类型/解析/扫描错误；幂等冲突；跨域对象失效 |
| 并发 / 幂等 | createStaffMessage 有 Idempotency-Key；对话版本随消息/控制更新；知识发布状态已有冲突响应；保留期由 D20 统一为 24 小时 | 23.b/23.c 新写入口沿用系统约定的 Tenant/可信 actor/operationId/客户端 Key 作用域 | 证明作用域到 `(tenant_id,key)` 的物理映射、规范化载荷指纹与并发唯一约束；若不满足，先做存储设计 Review，不预设 Migration |
| 审计 | AuditEvent 为唯一追加审计事实；现有客服回复与文章发布流程以既有实现为准 | 新建对话、文件导入、工单关联的审计范围不假定已有 | 动作、字段白名单、失败审计边界需各 Child Spec 决定 |
| Agent / 审批 / 跨服务 | 只允许读取 PUBLISHED 知识；人工接管或暂停时 Agent 写操作被拒；Runtime 不直接向浏览器开放 | 23.b 新会话默认人工接管且不触发 Agent；23.c 仅调用 WorkOrder 公开业务边界并沿用既有风险门禁 | D08/D10 已传播到 Active Agent/Domain/API 文档；WorkOrder 模块/事务 Review 仍待完成 |

## 2026-10-08 11.b批准设计补充

B01→B04-D27（当前Phase3搜索优先、热门operation/命中率/遥测/历史回填Deferred）；B02→B04-D28（category精确输入+明确本页建议，无字典/全库候选）；B03→B04-D29（共谓词、updatedAt DESC/id ASC、只读REPEATABLE_READ、安全参数错误和双域RLS）。唯一详细规则见PRD BR-035/OpenAPI listKnowledgeArticles/11.b Child；本段覆盖主Spec中旧的“若保留热门统计须核查”当前放行表述，旧D03/D11仍为未来分析依据。来源缺口未修复，搜索未实施。Review证据见 `docs/reviews/P016-B04-11b-design-review.md`；不沿用07.b编码授权或ADR-021例外。

## 负责人已确认决策

以下规则于 2026-10-04 由负责人确认，供本批任务级 Spec 使用，已传播到表中对应 Active 文档；未完成各 Candidate 的数据/技术门槛与 Coding Readiness 前，不作为核心业务编码授权。

| ID | 已确认规则 | 后续传播范围 |
|---|---|---|
| B04-D01 | 服务端为单次统计生成唯一 asOf；今日窗口按 Asia/Shanghai 的 [当日 00:00, asOf)；统计完整筛选结果集，不受分页影响；统计与列表使用同一显式筛选，并显示时间范围 | PRD、Product Design、OpenAPI、Quality、Traceability |
| B04-D02 | 首响为首条业主入站消息至其后的首条人工 STAFF 回复，排除 AGENT；无人工回复不计入首响时长并单列未首响数量；来源取最早业主入站消息的 channel；主题只用已持久化 Intent；没有可信客服指派事实时不展示客服归属或个人排名 | PRD、Domain Model、OpenAPI、Quality |
| B04-D03 | 知识命中以最终 Agent 回复中持久化的文章来源引用为事实；采用 30 日滚动窗口和单一 asOf；分母只计有事实证明实际执行检索的 Agent 咨询；只提供匿名文章/主题聚合，不保存或展示原始检索词、业主身份或消息正文 | PRD、Domain Model、System Design、OpenAPI、Quality |
| B04-D04 | 分类使用现有 category 字符串精确匹配并展示已有值；不新增分类字典 | PRD、Product Design、OpenAPI、Quality |
| B04-D05 | 首期仅支持可提取文本的 PDF/DOCX，单文件上限 10 MiB，不支持 OCR；解析前必须核实并使用可用的恶意内容扫描能力；未经单独 Review 不增加生产依赖 | PRD、System Design、OpenAPI、Quality、安全评审 |
| B04-D06 | 一份文件只生成一条 DRAFT；ROLE-001 人工编辑并显式发布，绝不自动发布；保存来源标识、文件摘要哈希和脱敏导入审计；原件自 DRAFT 创建时间起保留 90 天，期满删除原件并保留非敏感元数据与审计 | Domain Model、System Design、OpenAPI、Quality、Traceability |
| B04-D07 | ROLE-001/002 按现有客服数据域权限操作；目标仅限当前 Tenant/Community 下 ACTIVE OwnerAccount；unitId 可选，填写时须验证该账号当前有效绑定；不创建或冒充业主账号 | PRD、Product Design、Domain Model、OpenAPI、Quality |
| B04-D08 | Conversation 与首条 STAFF Message 同事务创建，初态为 WAITING_STAFF/HUMAN_TAKEOVER，默认不触发 Agent；新写接口使用 Idempotency-Key，同键同载荷重放原结果、同键异载荷 409；审计仅记录脱敏白名单字段；来源限 PHONE/WECHAT/OFFLINE/OTHER，不允许用 OWNER_WEB 伪装 | Domain Model、Agent Spec、OpenAPI、Quality |
| B04-D09 | 保留人工转工单；一条 Conversation 可关联多个 WorkOrder；每个 WorkOrder 至多关联一个来源 Conversation 和一条来源 Message；同一来源 Message 至多创建一个 WorkOrder；不复制完整会话 | PRD、Domain Model、System Design、OpenAPI、Quality |
| B04-D10 | 仅沿用有权读取会话且有权单笔建单的 ROLE-001/002；Conversation 仅 OPEN/WAITING_STAFF 可转单，HUMAN_TAKEOVER/PAUSED 不阻止人工建单；通过 WorkOrder 公开模块 API/应用端口复用 B01 建单业务规则；WorkOrder、来源关系与审计同事务；幂等重放返回原 WorkOrder | PRD、System Design、OpenAPI、Quality、Traceability |
| B04-D11 | 热门命中按最终 Agent 回复与 articleId 去重：同一最终回复中的同一 articleId 只计一次；不同最终回复分别计数 | PRD、Domain Model、System Design、OpenAPI、Quality、Traceability |
| B04-D12 | 上传前由 ROLE-001 手工填写知识标题；category 可留空或选择现有值；提取文本作为 DRAFT 内容；不得使用原文件名作为标题 | Product Design、OpenAPI、Quality、Traceability |
| B04-D13 | 会话转工单采用 `POST /conversations/{conversationId}/work-orders`；请求携带 `sourceMessageId`、B01 22.a 已确认的建单字段及 `Idempotency-Key`；服务端校验对象权限，不复用 Agent 私有请求 | Product Design、OpenAPI、System Design、Quality、Traceability |
| B04-D14 | 首响时长汇总采用中位数，并返回符合当前筛选和统计窗口的首响样本数；未获得人工 STAFF 回复的会话不计入首响时长样本 | PRD、Product Design、Domain Model、OpenAPI、Quality、Traceability |
| B04-D15 | 关键词同时搜索知识文章标题和正文；查询词去首尾空白后按大小写不敏感的字面子串匹配；仅含空白的查询词视为未提供过滤条件；查询词不持久化、不写应用/访问日志、不在响应回显 | PRD、Product Design、OpenAPI、Quality、Traceability |
| B04-D16 | 转工单来源 Message 必须属于当前 Conversation，且发送方是 OWNER 或 STAFF 人工消息；拒绝 AGENT 和系统消息 | PRD、Product Design、Domain Model、OpenAPI、Quality、Traceability |
| B04-D17 | 首响样本按上海时区当日**首次收到业主入站消息的时间**归入统计窗口；当日尚无业主入站消息的会话不进入样本。无合格样本时首响中位数返回 `null`、样本数返回 `0`，页面显示"暂无样本"，与数据故障的 unavailable 区分 | PRD、Product Design、Domain Model、OpenAPI、Quality、Traceability |
| B04-D18 | 同一来源 Message 再次转单：新 Key 下规范化请求内容与既有 WorkOrder 一致时返回既有 WorkOrder；内容不同时返回 409（`DUPLICATE_KEY`）并在 detail 指出既有 WorkOrder 标识。相同幂等语义域内同 Key 异载荷优先返回通用 409（`IDEMPOTENCY_CONFLICT`） | PRD、Domain Model、System Design、OpenAPI、Quality、Traceability |
| B04-D19 | 文件导入以 Idempotency-Key 为重试去重边界：同一键重试返回同一 DRAFT，新幂等键允许建立新 DRAFT；文件内容摘要哈希仅用于来源记录与脱敏审计，**不构成"相同文件禁止重复导入"规则**；若要引入哈希去重，须另行明确哈希范围、比较对象与冲突行为 | PRD、System Design、OpenAPI、Quality、Traceability |
| B04-D20 | 幂等记录保留期沿用项目统一口径 **24 小时**（`idempotency_record.expires_at`，与审批过期对齐，V7 迁移「假设 5」；agentbridge/importjob/operations/customerservice 均以 `NOW() + INTERVAL '24 hours'` 写入）；该保留期写入 API Contract 与 Quality Spec，各接口引用统一策略，不各自定义 | System Design、OpenAPI、Quality |
| B04-D21 | 会话统计按 `statDate` 选择 cohort（上海时区日期，缺省为当日），归属依据 Conversation 最早 OWNER 入站消息的上海日期；首条人工 STAFF 回复可跨日，只要发生于本次 `asOf` 前仍回填原 `statDate`；未回复数量按 `asOf` 时刻计算，历史日期查询可随迟到回复补齐 | PRD、Product Design、OpenAPI（Phase 2 契约冻结时）、Quality、Traceability |
| B04-D22 | B04 不补建 Intent 写入路径或冻结 Intent 枚举；Intent 主题指标暂缓并独立显示 unavailable，不阻断其他可用会话统计；未来恢复该指标须另行完成数据事实与规则 Review | PRD、Product Design、Quality、Traceability |
| B04-D23 | B04 暂不提供知识检索命中率，不新增检索执行遥测或持久化事实；关键词/分类搜索保留；匿名热门文章/主题统计仅在持久引用覆盖核实后提供，否则该指标显示 unavailable | PRD、Product Design、System Design、Quality、Traceability |
| B04-D24 | 同来源 Message 在新 Key 请求下，按 B01 22.a 规范化规则比较 `unitId`、`category`、`description`、`contactPhone`；四字段一致返回既有 WorkOrder，任一不同返回 409 `DUPLICATE_KEY`。相同幂等语义域内同 Key 异载荷优先返回 `IDEMPOTENCY_CONFLICT`。比较使用首次关联时固定的原始规范化请求指纹，不从后续可变 WorkOrder 字段重算；物理保存方式待设计 Review | PRD、OpenAPI、System Design、Quality、Traceability |
| B04-D25 | ROLE-001 可见当前可信 Tenant/Community 内客服全域；ROLE-002 可见同一可信范围内客服域全部会话，不按个人指派过滤。列表与统计共用同一角色及 Tenant/Community 授权边界；不据此展示客服归属或个人排名 | PRD、Product Design、OpenAPI、Quality、Traceability |
| B04-D26 | 保留 `controlState=PAUSED` 筛选，并将 PAUSED 解释为 AgentControl 叠加事实：适用于会话的客服 Agent scope、Owner scope 或 Conversation scope 任一处于 PAUSED，即该会话有效暂停。列表与统计按同一谓词筛选；响应保留底层 `AGENT_ACTIVE`/`HUMAN_TAKEOVER` 并另返 `agentPaused`，暂停不改变底层状态或 `humanTakeoverCount` | PRD、Product Design、Domain Model、OpenAPI、Quality、Traceability |
| B04-D30（23.b-D21） | 幂等历史结果重放：原请求已成功且原 Key 在 24 小时保留期内，即使业主随后停用或绑定已终止，仍允许重放首次成功结果；但必须先验证当前员工角色权限、可信 Tenant/Community 及原 Conversation 当前可见性，不可见时禁止返回历史响应中的敏感信息。仅重放原始响应快照，不重新创建 Conversation、Message、ControlEvent 或 AuditEvent。新 Key 或过期 Key 必须重新校验 ACTIVE 业主及有效绑定；请求指纹不同仍按幂等冲突处理 | PRD、System Design、OpenAPI、Quality、Traceability |
| B04-D31（23.b-D22） | 人工接管初始化事实：新建员工会话时除初始化 WAITING_STAFF/HUMAN_TAKEOVER 外，同一事务内追加 HUMAN_TAKEOVER→HUMAN_TAKEOVER 初始化控制事件，operatorId 使用真实创建员工，reason 使用固定可识别的初始化标识；该事件代表初始化事实，不代表真实状态机转换，不得伪造 AGENT_ACTIVE 前态。全面核对 takeover/release、控制事件查询、统计及界面展示等消费者，保证创建者再次接管、其他员工接管、归还 Agent 均符合既有权限语义 | Domain Model、Quality、Traceability |
| B04-D32（23.b 二轮-1） | 批准新会话四字段初态：`WAITING_STAFF` / `HUMAN_TAKEOVER` / `processingState=WAITING_HUMAN` / `hasUnreadForOwner=false`。四字段在创建事务显式写入，不沿数据库默认 RESULT 或员工发送路径置 true；首条 STAFF 消息为线下诉求补录，不产生业主未读、不表示 Agent 已运行或转交；仅约束 23.b 初建，不改后续真实 STAFF/AGENT 回复置未读、业主查看清未读的既有规则，不追改历史会话 | Domain Model、Product Design、Quality、Traceability |
| B04-D33（23.b 二轮-2） | 批准将小程序 `WAITING_HUMAN` 的误导性文案"Agent 已转人工，物业人员将继续处理"改为"等待物业人员处理"，纳入 23.b 实施范围并补充 miniapp 定向测试；当前只修改 Spec，不修改小程序代码 | Product Design、Quality、Child Spec、ExecPlan |
| B04-D34（23.b 二轮-3） | 原则批准 customerservice 响应快照物理清理方案：JSONB 内部 envelope（schemaVersion/operationId/communityId/actorId/conversationId/response）、启动立即清理 + fixedRate 60 秒调度、每批 1000 行、FOR UPDATE SKIP LOCKED 领取后同事务 DELETE、限定可信双域/COMPLETED/过期/严格 Key 形态与 envelope 校验，以及限定负载条件下（正常运行、代表性积压≤5000）过期后 5 分钟内物理删除的目标；R1～R6 为验收项 | Child Spec、Quality、ExecPlan |
| B04-D35（23.b 二轮-4） | 明确 5 分钟是在线数据库记录清理目标，不代表 PostgreSQL WAL 或备份数据同步彻底擦除；清理后台任务使用可信双域上下文（V1 为 app.seed 单 Tenant/Community），配置缺失时必须安全失败，不得绕过 RLS，不用 superuser/BYPASSRLS，未来多 Tenant 必须另审可信枚举 | Child Spec、Quality |
| B04-D36（23.b 二轮-5） | 确认 91 字符物理 Key（27 字符前缀 `createStaffConversation:v1:` + 64 hex）、writer 隔离方案（长度 + 前缀 + 受控命名空间，覆盖 7 模块/11 组 Key 派生/12 条写路径）和 C9 同 Key 24 小时边界（前/等于/后）的设计方向；C8/C9/R1～R6 的运行结果须在实施阶段取得，不得标为已通过 | Child Spec、Quality、Traceability |

### 未决技术门槛与前置事实（2026-10-04 只读取证，结论已落到具体证据）

- **07.b Intent 事实——已有缺口，按 D22 暂缓**：`intent` 表存在（`V10__customerservice_conversations.sql:62-75`：`message_id` FK、`intent_type/status` 未冻结枚举、`created_by`），但**无 `conversation_id`**（只能经 `message.conversation_id` 间接 join）、**无任何 Java 读写代码**（`customerservice/domain/Intent.java` 仅实体，无 Mapper/Repository/Service；迁移头注明"M3 不写入业务数据"）。B04 不新增写入管线、枚举或 Migration；Intent 主题单项显示 unavailable，不作为其他统计或本 Batch 的编码前置。若未来恢复主题统计，须重新 Review 数据事实、枚举和契约。
- **11.b 引用与检索分母——命中率按 D23 暂缓**：`message.sources` JSONB（`V13_1__agent_reply_message_metadata.sql:15`）已持久化部分文章引用（`reference="knowledge:{articleId}"`，`MessageSendService.java:229` 写入）；但引用对最终 Agent 回复/articleId 的完整覆盖仍须验证。"实际执行过检索"仅存在于 agent-runtime 的 LangGraph checkpoint（`agent_runtime` 库）与结构化日志，**Java 域无持久事实、无查询 API**。B04 不新增分析分母、遥测或持久化；热门统计仅在引用覆盖核实后开放，否则显示 unavailable。搜索与分类筛选不依赖这些统计事实。
- **21.b 扫描能力——当前完全缺失（实质门槛）**：全仓（server pom、agent-runtime 依赖、infra 编排、源码）**无任何恶意内容扫描实现或依赖**（clamav/malware/yara 等零命中）；`osv-scanner.toml` 只是依赖漏洞扫描，与文件内容扫描无关。D05 的"解析前必须使用可用的恶意内容扫描"在完成技术选型、依赖评审与部署方式（同步/异步、失败清理）前不得进入编码。
- **23.b 授权事实与幂等存储——可组合证明**：账号状态用 `OwnerAccountRepository.findById(tenantId, accountId)` + `OwnerAccount.STATUS_ACTIVE` 比对；当前有效绑定用 `OwnerUnitQueryService.listBoundUnits(tenantId, ownerAccountId)`（底层 `effective_to IS NULL`，`PropertyBindingMapper.java:35-40`）；无一体化"ACTIVE 且绑定有效"接口，须在实现中组合并显式校验 community。幂等存储复用 `idempotency_record`（`(tenant_id,key)` 主键、`request_hash` SHA-256、`expires_at` 24 小时）；编码前须证明以可信 Tenant/actor/operationId/客户端 Key 构成的语义域能映射到唯一物理键，不同操作/主体不碰撞，并明确规范化载荷指纹及并发唯一约束。建议按 operationId 与可信 actor 命名空间化存储键，不新增表；若不能满足须先做存储设计 Review。
- **23.c 建单边界与来源载体——当前缺失（实质门槛）**：`workorder/api` 现仅有 Agent 专用带会话上下文的端口（`AgentWorkOrderService.agentCreateWorkOrder`，落库 `createdByType=AGENT`），**无人工版公开建单端口**；`work_order` 表（`V18__workorder_foundation.sql:13-56`）**无会话来源列、无来源关联表**。契约要求的"显式来源关系"与"公开应用端口"均需新增 Migration 载体与端口设计，属 Coding Readiness 前置；不得依赖 Controller、内部 Repository/DTO 或 Agent 私有 API。
- **D15 关键词日志面——Nginx 配置已验证**：Java 应用日志不记录 `/knowledge/articles` query（无 access log/SQL 日志/请求日志配置，`application.yml` 仅 root INFO）；锁定镜像默认 `main` access log 会包含 `$request` 和 `$http_referer`。现已按负责人授权在 `infra/nginx/nginx.conf` 声明只记录时间、方法、无 query 的规范化 `$uri`、状态、耗时和请求 ID 的 `property_safe` 格式，并在 server 级覆盖默认日志；`nginx:1.30.4-alpine` 的 `nginx -t`/`nginx -T` 与同时携带 query、Referer 探针的临时容器日志均验证通过，样例不含 query/Referer。常驻 Compose 服务尚未重启，后续须由其 bind mount 应用此配置；当前 TLS server 为注释占位，未来启用时须在对应 server 内配置相同的 `access_log`。
- 其他技术门槛：21.b 恶意扫描产品/依赖/部署和失败清理；23.c 人工公开建单端口、来源关联载体及同事务证明；23.b/23.c 幂等作用域到现有唯一键的安全映射。均须在各 Candidate Coding Readiness 前补齐并 Review。

## 测试、验收与回归

- Phase 1 仅复核已有 ConversationIntegrationTest、ConversationControlIntegrationTest、KnowledgeArticleIntegrationTest、SecurityIsolationIntegrationTest、KnowledgeSearchServiceImplTest 与相关 Web 页面现状；本轮未运行测试。
- 07.b 覆盖全量聚合而非当前页计数、`statDate` cohort、首响跨日回填、统一 `asOf`、角色与 Tenant/Community 隔离、Intent 单项 unavailable 不影响其余统计，以及零样本与查询失败区分。
- 11.b 覆盖搜索/分类分页一致性、发布/停用边界、查询词不进入应用/Nginx/Referer 日志、引用覆盖门禁、命中率不提供且不新增遥测、热门统计 unavailable 与查询失败。
- 21.b 覆盖格式/大小/恶意或损坏文件/扫描或解析失败、无自动发布、Tenant 隔离、临时文件/对象清理与恢复。
- 23.b 覆盖角色拒绝、目标账号/房屋归属、首次 STAFF 消息不可变、Agent 触发规则、重复提交和事务回滚。
- 23.c 覆盖来源会话/消息越权、房屋或账号不匹配、同来源消息四个建单字段逐项冲突 409、原始请求指纹不受后续 WorkOrder 字段变更影响、幂等作用域、并发重复创建、工单/来源关联/审计原子性和部分失败回滚。
- AC-047～051 已在 Quality Spec 中映射到 TEST-CS/KB/SEC/REL 用例编号；本轮没有运行测试，实施阶段仍需逐项落地并报告自动化结果与负责人功能/视觉验收。
- 可观察验收按各 Child Spec 的输入 → 操作 → 页面/API 结果执行；隔离数据验收，不写常驻演示库。

## Child Spec 与 Blocker

| Child Spec | Phase / Candidate | 已确认规则 | 当前解阻条件 |
|---|---|---|---|
| P016-B04-07b-conversation-statistics.md | Phase 2 / 07.b | B04-D01、D02、D14、D17、D21、D22、D25、D26 | 统计与筛选语义已冻结进 OpenAPI v1.1.39；07.b 契约/Spec Review 于 2026-10-07 通过；D15 配置及样例已验证；M2 技术方向 Review 有条件通过。负责人已确认 TEST-PERF-001 合成负载并批准 ADR-021 专用只读查询边界；编码前查询形状与 SQL/EXPLAIN、事务/RLS/asOf 证据已完成（evidence/P016-B04-07b-evidence.md）；B04 正式 Review、Phase 1 负责人验收与 Coding Readiness 已于 2026-10-07 经负责人拍板通过；待 Phase 2 单独编码授权；k6 P95≤1 秒归实施后的 M5；Intent 主题按 D22 暂缓 |
| P016-B04-11b-knowledge-search-analytics.md | Phase 3 / 11.b | B04-D03、D04、D11、D15、D23 | 搜索/分类契约；热门统计需证明引用覆盖；命中率按 D23 暂缓且不新增遥测；Coding Readiness |
| P016-B04-23b-staff-create-conversation.md | Phase 4 / 23.b | B04-D07、D08、D20、D30、D31 | v0.2.0 修订完成：幂等物理键/指纹/claim/重放授权顺序、FOR SHARE 锁序、初始化控制事实与消费者核对已冻结；六维 Review 重跑通过；待独立 Review 与实施期并发实测；Coding Readiness 待程序确认 |
| P016-B04-21b-knowledge-document-import.md | Phase 5 / 21.b | B04-D05、D06、D12、D19 | 扫描能力当前完全缺失（须技术选型/依赖评审）；文件模型/清理与处理方式 Review；Coding Readiness |
| P016-B04-23c-conversation-to-work-order.md | Phase 6 / 23.c | B04-D09、D10、D13、D16、D18、D24 | B01 前置核实；人工公开端口与来源关系载体当前缺失（须 Migration 设计）；原始请求指纹、公开端口、关系模型/事务与幂等作用域 Review；Coding Readiness |

Phase 1 既有能力基线是本批次第一项实际工作。2026-10-05 定向自动回归 Java 57/57、Web 12/12 通过；既有测试未覆盖 ROLE-002 数据域与 PAUSED overlay 列表筛选（实施阶段补断言）。负责人已于 2026-10-07 验收通过 Phase 1。07.b 统计 operation、D25/D26 筛选语义已冻结于 Active OpenAPI v1.1.39；负责人已确认 TEST-PERF-001 的 07.b 合成基准并批准 ADR-021 专用只读查询边界；M2 技术方向 Review 有条件通过。pause/keyword 查询形状及编码前 SQL/EXPLAIN、事务/RLS/唯一 asOf 证据已于 2026-10-07 取证审查通过；k6 P95≤1 秒属于获授权实施后的 M5。原有契约/实现冲突已关闭，实现后仍须补并发及其他自动化断言。B03 已归档工作与本 Spec 文件范围独立，不纳入 07.b 结论。

## Spec Review 报告

**审查对象：** 本 Batch Spec 与五份 Child Spec（`tasks/P016-B04-*.md`）  
**审查日期：** 2026-10-04  
**依据：** 当前 Active PRD、Product Design、Domain Model、System Design、OpenAPI、AI Agent Spec、Quality Spec、Traceability Matrix、P016 Roadmap，以及仓库当前 API/服务/页面/测试静态事实。

### 1. 假设合理性

**评级：⚠️** 负责人已确认 D01～D26 并传播业务口径。D21 明确 `statDate` cohort 与跨日首响回填；D22/D23 将 Intent 主题和检索命中率从 B04 实施范围暂缓；D25/D26 已关闭 07.b 角色范围和暂停筛选语义冲突。07.b 全部门槛已闭合：合成负载已确认、查询形状冻结、编码前 EXPLAIN/事务/RLS/asOf 证据通过、B04 正式 Review 与 Phase 1 验收经负责人拍板（2026-10-07）；D15 脱敏访问日志已验证。11.b/21.b/23.b/23.c 仍有各自技术门槛；23.b 授权查询可组合证明。
**建议：** 保持上述真实技术 Blocking；按 D22/D23 展示指标 unavailable，不以推测值代替事实，不为本 Batch 增加 Intent 写入或检索遥测。

### 2. 逻辑缝隙

**评级：⚠️** 07.b 已定义同一 `asOf` 下按 `statDate` 选择 cohort，并明确回复跨日仍回填来源日期；Intent 主题单项不可用。11.b 不新增检索分母，热门统计受引用覆盖证明约束。23.b/23.c 幂等作用域需与 `(tenant_id,key)` 唯一键安全适配；23.c 另需公开端口、来源关系和事务原子性证明；21.b 扫描与清理恢复尚无实现证据。
**建议：** Coding Readiness 核实幂等物理键映射、原始请求指纹保存方式、并发唯一约束、扫描失败清理和跨模块事务；不预设 Migration 结构。

### 3. 文件清单完整性

**评级：⚠️** Spec 已列出影响模块和交付层（PRD、OpenAPI、服务、页面、Migration、Client、测试），但尚未给出具体实现文件路径；23.c 的 `workorder.api` 公开端口、显式来源存储、生成 Client 和跨域测试尤其需要明确。现阶段这些路径依赖未完成的架构/数据 Review，不宜提前猜文件名。  
**建议：** 各 Candidate Coding Readiness 前生成独立 ExecPlan，列出准确新增/修改文件，包含契约后生成的 Client、Migration/回滚策略、权限配置、审计、自动化测试和追踪更新；经 Review 后再编码。

### 4. 执行顺序

**评级：✅** Phase 1～6 严格按 Roadmap 串行；产品规则先传播，OpenAPI 先于 Client，前一 Phase 验收后才进入下一 Phase；没有授权跳批或并行编码。  
**建议：** Phase 1 基线的执行结果和负责人验收需留证，作为 Phase 2 的显式放行证据。

### 5. 验收标准可测试性

**评级：⚠️** AC-047～051 已在 Traceability/Quality 建立映射。D21/D22/D23/D24 已补可测断言：跨午夜回复回填、Intent 单项 unavailable、命中率不提供且无新遥测、热门引用覆盖门槛、D18 四字段逐一冲突和不可变原始指纹。实施 Spec 仍需列出隔离数据与页面/API 可观察结果。  
**建议：** 实施时按 Quality 的明确输入/操作/预期值补自动断言，并将负责人功能/视觉验收单列，不以自动化门禁代替。

### 6. 风险识别

**评级：⚠️** 生产扫描依赖、恶意文件解析/清理、90 天删除、幂等作用域与并发、防越权、统计误导、跨模块事务和来源关系风险均已识别。D20 保留期为 24 小时；D22/D23 用范围暂缓避免制造不可靠统计事实；D15 脱敏 access log 已排除 query 与 Referer 并通过锁定镜像和样例验证，常驻 Compose 服务尚未重启。扫描能力、清理失败处置、幂等物理键映射、公开建单端口与来源载体原子性仍无实际证据。
**建议：** 不因 Spec 完成而关闭技术 Blocking；扫描故障拒绝导入，统计事实不足显示 unavailable；幂等隔离或跨模块事务不能证明时停止对应 Candidate 放行。

### 整体评价

**结论：⚠️ 主 Spec 可提交负责人正式 Review；所有新 Candidate 仍为 Design Ready：否、Coding Ready：否。** D01～D26 已传播；07.b 契约/Spec Review 已于 2026-10-07 通过，D25/D26 语义已传播至 OpenAPI v1.1.39，D15 Nginx 脱敏配置与样例已验证。M2 技术方向 Review 有条件通过；负责人已确认 07.b 测试用合成负载并批准 ADR-021 专用只读组合查询边界。该 Candidate 编码前仍须冻结 pause/keyword 查询形状并审查 SQL/EXPLAIN、事务/RLS/唯一 asOf 证据；k6 P95≤1 秒属于获授权实施后的 M5 验收。B04 正式 Review 与 Phase 1 负责人验收仍未完成。Intent 主题与检索命中率按 D22/D23 暂缓。其余 Candidate 的分析契约、热门引用覆盖、扫描能力、幂等作用域映射、23.c 端口/载体/事务仍须各自解阻。独立 Review 与文档传播不等于负责人正式 Review 通过或编码授权。

**必须修改项（❌）：** 无。  
**建议/待决项（⚠️）：** 07.b 精确 pause/keyword 查询形状与 SQL/EXPLAIN/事务/RLS/唯一 asOf 证据（编码前）；k6 P95≤1 秒在实施后 M5 验收；另有 11.b 热门引用覆盖与分析契约、21.b 恶意扫描技术选型与部署、23.b/23.c 幂等作用域物理键映射、23.c 人工公开建单端口/来源载体/同事务证明。D15 脱敏日志配置及样例验证已完成。Intent 主题和检索命中率在 B04 暂缓；ROLE-002/PAUSED 两项语义已由 D25/D26 关闭；23.b 授权事实可组合证明；幂等保留期已由 D20 关闭。上述实现门槛仍须逐项 Coding Readiness。

## 进度与 Review

- 当前结论：D01～D26 已传播到对应 Active 文档；独立 Spec Review 完成，结果为⚠️；负责人正式 Review 结论仍待确认。
- 当前状态：07.b/11.b/21.b/23.b/23.c 均保持 Design Ready：否、Coding Ready：否。07.b 的统计契约与 D25/D26 语义已传播到 OpenAPI v1.1.39；契约/Spec Review 已通过；D15 Nginx 脱敏配置及样例已验证；M2 技术方向 Review 有条件通过；负责人已确认测试用合成负载并批准 ADR-021 专用只读组合查询边界。编码前仍待精确 pause/keyword 查询形状、SQL/EXPLAIN 与事务/RLS/唯一 asOf 证据，以及 B04 正式 Review 和 Phase 1 负责人验收；k6 P95≤1 秒归实施后的 M5。其余 Phase 严格等待前置验收和各自 Coding Readiness。
- 负责人已确认补充决策：D14～D20 的历史内容见上方决策表；D21 规定上海 `statDate` 和跨日首响回填；D22 暂缓 B04 Intent 主题且单项 unavailable；D23 暂缓 B04 命中率、不新增遥测，热门统计须证明引用覆盖；D24 按 B01 规范化 `unitId/category/description/contactPhone` 比较并固定首次关联原始请求指纹；D25/D26 规定 ROLE-002 客服域全量范围以及适用 AgentControl 暂停事实的筛选/响应语义。
- 2026-10-04：静态交叉核对 P015、当前 Active 文档、P016 Roadmap、OpenAPI、管理端页面、生成 Client、Java 实现和已有测试；修正 B04 主/子 Spec 的过期传播状态并记录六维 Spec Review。当时将 23.c 来源消息类型列为待决并同步阻塞说明；该项及另外两项产品决策后由负责人于同日确认并完成传播。未修改业务代码或生成 Client，未运行测试；B03 既有工作区改动保留。
- 2026-10-04：负责人确认 D14～D16；三项规则传播至 PRD/Product Design/Domain/OpenAPI/Quality/Traceability、B04 主 Spec 与 07.b/11.b/23.c Child Spec。技术 Blocking、负责人正式 Review 和 Phase 1 基线仍待完成；未修改业务代码、Client、Migration 或测试，未运行测试。
- 2026-10-04：负责人依独立 Review 建议与实现现状确认补充决策 B04-D17～D20（首响样本归属与零样本语义、同来源消息内容冲突 409、文件导入幂等边界、幂等记录 24 小时统一保留期），并完成六项技术事实只读取证：Intent 表无 Java 写入路径与枚举冻结（07.b 主题统计待解）、检索分母无 Java 持久事实（11.b 命中率待解）、全仓无恶意扫描实现（21.b 准入门槛）、Owner/Unit 授权可组合证明且 `idempotency_record` 24 小时口径有四处实现佐证（23.b）、人工公开建单端口与工单来源载体当前缺失（23.c 须 Migration/端口设计）、Nginx 默认 `access_log` 会记录 keyword（D15 需显式配置）。决策与取证结论已写入决策表与"未决技术门槛与前置事实"节，并传播至对应 Active 文档。未修改业务代码、生成 Client、Migration 或测试，未运行测试。
- 2026-10-04：负责人按 Review 建议确认并传播 B04-D21～D24：首响按上海 `statDate` cohort 归属且跨日回复回填；Intent 主题与检索命中率在 B04 暂缓且显示 unavailable，不新增写入/遥测；D18 按 B01 规范化四字段和首次关联固定指纹判冲突。同步主/子 Spec、PRD、Product Design、System Design、OpenAPI、Quality、Traceability、Roadmap/CURRENT；修正阻塞表，不再把暂缓指标数据源列作本批硬门槛。未改代码/Client/Migration/测试，未运行测试。
- 2026-10-05：负责人确认 B04-D25/D26：ROLE-002 查看同一可信 Tenant/Community 内客服域全量会话，不按个人指派过滤；`controlState=PAUSED` 匹配客服 Agent、Owner 或 Conversation 任一适用 AgentControl scope 的有效暂停。列表/统计筛选同义，响应并列返回底层 `controlState` 与 `agentPaused`；同步 PRD/Product Design/Domain Model/OpenAPI/Quality/Traceability、07.b Child Spec 与 ExecPlan，并更新 Roadmap/CURRENT/00-index。只改文档及契约生成 Client，未修改业务实现/Migration/测试，未运行测试；D15 Nginx 只保留方案，配置未改。
- 2026-10-05：负责人随后明确授权落实 D15 Nginx 日志脱敏方案；更新 `infra/nginx/nginx.conf`，以 server 级 `property_safe` access log 覆盖默认格式。锁定镜像 `nginx -t`/`nginx -T` 通过，临时容器请求带 keyword 与 Referer 探针，样例只含无 query 的路径及必要运维字段；D15 日志配置/样例门槛关闭。常驻 Compose 服务未重启；未修改业务代码、Migration 或测试。
- 2026-10-09：负责人确认 23.b 两项业务决策（登记 B04-D30/D31，交叉对应口头编号"23.b D21/D22"）：幂等历史结果重放授权顺序（指纹→角色/双域→会话可见性→快照；新 Key/过期 Key 重新校验 ACTIVE）与人工接管初始化控制事实（HUMAN_TAKEOVER→HUMAN_TAKEOVER、operator=创建员工、固定 reason，不伪造 AGENT_ACTIVE 前态）。23.b Child Spec 修订至 v0.2.0（writer 全量清单、物理键/指纹/claim、FOR SHARE 锁序、消费者核对、并发矩阵 C1～C12、文件清单与实施顺序），六维 Review 重跑通过；传播 PRD/Domain Model/System Design/OpenAPI/Quality/Traceability，建立独立 Draft ExecPlan（docs/plans/active/P016-B04-23b-staff-create-conversation.md）。未改业务代码/Migration/生成 Client/前端，未运行测试；实施待独立 Review 与单独授权。

- 2026-10-09：负责人独立Review=Changes Required，暂不授权23.b编码。定向修订Child v0.3.0：全部Key长度重算91/7模块/11组Key派生/12写路径、初始化I1～I5及小程序事实冲突、定时物理清理R1～R6、同Key C9；docs/reviews保持只读before/after快照/diff/manifest，不改ignored目录制度。先前自评通过不作为当前门禁通过，待再次审核。
- 2026-10-09：负责人二轮独立 Review"设计方案附文档同步条件通过，尚不授权编码"，五项确认登记 B04-D32～D36：四字段初态（WAITING_STAFF/HUMAN_TAKEOVER/WAITING_HUMAN/hasUnreadForOwner=false）、小程序 WAITING_HUMAN 文案改"等待物业人员处理"并纳入 23.b 范围（本轮只改 Spec）、清理方案原则批准（envelope/60 秒/1000 行/SKIP LOCKED/限定负载 5 分钟）、5 分钟在线 DB 目标≠WAL/备份擦除且清理任务可信双域配置缺失安全失败、91 字符/隔离/C9 方向确认（C8/C9/R1～R6 运行结果实施期取得）。文档同步完成：Child v0.4.0、Domain v1.1.18、Product Design v1.1.33、Quality v1.4.46、Traceability v1.1.47、System Design v1.1.28、PRD v1.1.34、ExecPlan v0.3.0、Review v0.4.0；FR-CS-014 转 Ready、BLK-TM-B04-004 关闭。未改业务代码/Migration/Client/前端，未运行测试；实施待单独授权。
