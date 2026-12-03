# P016-B04 Phase 3（11.b）现状核查与设计 Review

> 2026-11-14 文档治理清理说明：本文引用的机械性附件（diff、Spec/M0 快照、contract-check/evidence-manifest JSON）已按治理决定从工作区移除，仅存于 Git 历史（删除提交见 docs/doc-governance 分支）；本文的审查结论与审批决策保持有效。

> 当前：负责人B01～B03设计已批准；传播后Spec Review PASS、Design Ready YES（仅搜索切片）；Coding Ready未批准，不授权编码。2026-10-08。当前结论见§9～§13；§1～§8保留首轮历史CONDITIONAL/NO证据，不作为当前状态。

## 1. 检查基线与证据边界

- 工作区 `D:\Development\summer_holiday\项目二`；分支 `codex/p016-b04-11b-knowledge-search`；开始时 Git 工作区干净。原 Child Spec `tasks/P016-B04-11b-knowledge-search-analytics.md` 被 Git 忽略，沿用该文件；本评审记录在共享 docs 中保留设计准备证据，未改忽略规则。
- 读取 AGENTS、CURRENT、00-index、PLANS、P015/P016、B04 主/11.b Child Spec；使用 product-doc-driven-design（document-map/coding-readiness）、spec-review、admin-api-batch-workflow。
- 相关 Active 基线：PRD v1.1.31（FR-CS-012/BR-035/AC-048）、Product Design v1.1.31（PAGE-KB-001）、Domain v1.1.14（INV-023/STATE-KB-001）、System v1.1.24（模块边界/隔离）、OpenAPI（listKnowledgeArticles/AgentReplySource）、Agent v1.3.8（§6/§10）、Quality v1.4.42（TEST-KB-002）、Traceability v1.1.43（FR-CS-012 Not Ready）。
- CURRENT:143、153 与 `docs/plans/completed/P016-B04-07b-conversation-statistics.md` 证实 Phase 1 已验收、Phase 2 已归档。07.b 的视觉豁免不延伸至 11.b。父 Spec/P016/CURRENT 部分旧段落仍残留待授权表述，标为文档 Warning，不用旧段落推翻已记录收口。
- 本轮为源码、Schema、契约、测试代码及已有 evidence 的只读核查。未运行 Java/Web/Runtime 测试、SQL、真实 HTTP、负载或页面视觉验收；历史 evidence 的通过记录不算本轮执行结果。未访问真实业务数据，不计算覆盖百分比。

## 2. 需求—契约—实现—测试差异矩阵

下面路径均为仓库相对路径，`:N` 为本轮关键代码行。状态表示被核查的能力，不表示未来已批准实现。

| 能力 | 状态 | 需求 / 契约 | 真实实现与测试证据 | 缺口 |
|---|---|---|---|---|
| 文章列表、详情、状态分页 | 已实现 | FR-CS-001；list/getKnowledgeArticle | `apps/server/src/main/java/com/propertyagent/server/knowledge/controller/KnowledgeArticleController.java:42`；`.../knowledge/application/KnowledgeArticleApplicationService.java:165`；`.../knowledge/repository/KnowledgeArticleRepositoryImpl.java:38`；`apps/server/src/test/java/com/propertyagent/server/knowledge/KnowledgeArticleIntegrationTest.java:220` | 无状态默认 DRAFT/PUBLISHED；显式 DISABLED 可查；不能将列表全角色读取改成仅发布文章 |
| keyword 标题/正文、trim、大小写、字面子串 | 仅有契约 | FR-CS-012/BR-035；`docs/06-api-contract.yaml:1122` | Controller:44～48 不接收 keyword；ApplicationService:165 和 Repository:38/53 无 keyword | 需新增管理列表谓词；不可复用带自然语言回退的 Agent 查询 |
| category 精确过滤 | 仅有契约 | OpenAPI:1128，maxLength=64 | 同上列表无 category；Article DTO 已含 category | 空串/空白/未知值、完整候选来源待冻结 |
| 生成 Client 参数 | 已实现 | 当前 listKnowledgeArticles | `packages/api-client/src/generated/types.gen.ts:3973` keyword、3977 category；`sdk.gen.ts:787` | 参数存在不代表服务器处理；后续仅在契约变化时重生成 |
| 搜索筛选接线 | 未实现 | PAGE-KB-001 | `apps/web/src/admin/knowledge/KnowledgeBasePage.vue:38` query 仅 status/offset/limit，`:78` 请求未传 keyword/category，`:243` 待接口提示 | 新输入/提交/清空/组合/重试/迟到请求保护 |
| 完整分类候选 | 未实现 | D04 显示已有值，不建字典 | Page:51～60 用当前 items 分组；`:226` 明确“当前页分类”；DTO 无全库候选 | 推荐精确输入+明确本页建议；完整选择器需单独契约决定 |
| 卡片口径 | 部分实现 | 不冒充全库统计 | Page:45～50 total 为筛选结果；已发布/草稿/分类明确本页 | 当前文案已区分；不得误报已有卡片伪造；不追加全库状态数量 |
| total/page/稳定排序 | 部分实现 | OffsetParam:4508 稳定分页 | Repository:38～67 同一 status 逻辑，仅 updatedAt DESC；Service:164 readOnly，两条 SQL | UUID 次排序缺失；readOnly 本身不保证 count/page 同快照；新增条件必须共用 |
| 参数错误 | 部分实现 | offset≥0、limit 1～100、status 枚举、category≤64 | Controller @Min/@Max 已有；status 为原始 String，无枚举校验；OpenAPI:1132 仅显式 200/503 | 固定安全 400 语义及契约响应需要 Review，不能静默忽略错误 |
| 文章三角色读取、经理写 | 已实现 | list/get x-roles 001/002/003；写001 | `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java:135`；KnowledgeArticleIntegrationTest:444（004 拒绝）；`apps/web/src/router/index.ts:75` 三角色路由 | 新过滤需补 002/003、004/005、匿名组合测试 |
| 统计管理权限 | 部分实现 | PAGE-KB-001 ROLE-001 管理统计；Child 只允许001 | Page:32 canManage 仅控制写按钮，`:306` 分析 aside 无角色门禁；无分析端点 | 分析 unavailable 区仅001可见；以后统计端点需先于 GET 通配规则匹配 |
| Tenant/Community 与 RLS | 已实现 | INV-001 / ADR-009 | V9:49～61、V10:97 起 FORCE RLS 双域；`.../config/TenantSqlInterceptor.java:60` 当前事务连接双域 set_config；Repository 显式 tenant | 新查询补显式 community、同 Tenant 不同 Community 负例；不能以管理员连接当应用 RLS 证明 |
| Agent 仅 PUBLISHED | 已实现 | BR-008 / AGENT-001 | `.../knowledge/application/KnowledgeSearchServiceImpl.java:76`；Repository:73～104；KnowledgeArticleIntegrationTest:295/324/353；`.../knowledge/application/KnowledgeSearchServiceImplTest.java` | 现有精确查询+有界自然语言回退，本轮不改 |
| 文章与状态事件 Schema | 已实现 | ENTITY-KB-001 / STATE-KB-001 | `apps/server/src/main/resources/db/migration/V9__knowledge_articles.sql:11` article（category nullable、version）；`:32` event（article_id、from/to/version/time） | 事件覆盖发布/停用；编辑回草稿无事件，不能完整重建历史 |
| reply sources 字段和写入 | 部分实现 | AgentReplySource；ENTITY-CS-002 | V13_1:13～15 nullable 元数据；MessageSendService:220～230 固定 AGENT、kind、sources 插入 | reference 文本无 article FK/版本/快照；历史无回填、入口可缺 sources |
| sources 生成和传输 | 部分实现 | Agent Spec §6 最终 sources 来自工具结果 | `agent-runtime/src/agents/customerservice/nodes.py:48` 提取 articleId，`:334` 检索、`:487` 构造 knowledge 引用、`:530` 提交；AgentToolController:226～246 转 DTO；Runtime grounding test:124/401 验引用来源 | 正常路径具备；测试为 mock 请求链，不证明全历史 DB 覆盖 |
| 热门匿名排行/分析 operation | 未实现 | FR-CS-012/AC-048 以可靠来源为前提 | OpenAPI 无知识分析 operation；knowledge 模块无聚合服务；Page:317 unavailable 占位 | 当前资料不具备可靠统计依据，应维持 unavailable |
| 知识命中率、检索分母事实 | 明确 Deferred | D23 / INV-023 / TEST-KB-002 | 检索运行状态在 Runtime/Checkpoint；B04 禁止新增遥测 | 不读 checkpoint/普通日志替代业务事实、不补分母 |
| 11.b 自动化/真实 HTTP | 证据不足 | TEST-KB-002 / AC-048 | 既有 KnowledgeArticleIntegrationTest 测状态分页/生命周期/Agent 检索；`apps/web/src/__tests__/visual-design-system.spec.ts:153` 仅视觉源码约束 | 未找到管理端关键词/category 行为测试、完整统计覆盖验证或11.b真实HTTP证据 |

权限历史回归见 `apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java:703`（跨 Tenant 知识对象）与`:894`（内部知识检索空集）；历史记录 `evidence/P004-M3-5-evidence.md`、`evidence/P006-M4-6-evidence.md:95`。消息元数据历史记录 `evidence/P006-M4-4b-pre-java-reply-message-evidence.md:14/70` 确认 reference 最小字段、null 不填充；不是完整覆盖或热门排行验收。

## 3. message.sources 七项可靠性结论

1. **稳定 articleId？仅部分路径。** 正常客服 Runtime 生成 `knowledge:<articleId>`，Java按 reference/title/snippet保存；没有专用 articleId UUID 字段/外键或 prefix/UUID/文章归属校验。`AgentToolController.java:696` 的 sources 是可空 `List<Map<String,String>>`。V13_1 明确历史不回填。不能认定所有最终知识回答均具备可解析引用。
2. **最终回复与中间消息？部分可辨。** graph:151～164 为 reply_message→finalize→END，正常知识 ANSWER 是已发送的回答；CLARIFY 可排除。但 Message 没有 Run/触发消息/最终节点关联，ANSWER 也用于 `CollectionNotificationAdapter.java:48` 的催缴和 AgentToolController:589 的承诺确认。只过滤 AGENT/ANSWER 不能唯一界定客服最终知识回复全集，更不能读取 checkpoint 补齐。
3. **最终回复/articleId 去重？技术可行，可信输入不足。** 对已解析引用可按 message.id 与 UUID articleId DISTINCT；同一 message 重复引用一次、不同消息分别计数。MessageSendService:194 的内层幂等 hash 只含 conversation/sender/content、不含来源；ToolPipeline 的外层防护不能据此推导所有内层调用的来源完整。缺最终集合/历史来源证明，DISTINCT 不会修复数据真实性。
4. **引用当时 PUBLISHED？不能可靠证明。** Service:80～86 编辑 PUBLISHED 回 DRAFT 并清空 publishedAt；只有 publish:119、disable:145 调 insertEvent。最小反例：t1发布→t2编辑回草稿（无事件）→t3回复→t4重新发布；事件表不足以定位 t2。正常知识搜索确保“检索时”已发布，但检索与消息持久化间可以编辑/停用，消息未保存检索时间/版本/状态快照。当前状态不能替代历史。该反例由代码可复现，本轮未运行 DB 实验。
5. **同 asOf 30日滚动热门？目前不能可靠计算。** 技术上可固定服务端时点和一致性快照，对 `[asOf-30×24小时, asOf)` 的 message.created_at 筛选；但没有可信最终集合/发布时态事实，当前也没有聚合实现。窗口计算正确不能弥补来源错误。
6. **有引用未持久化导致低估？风险可证，具体数量未知。** 历史空字段允许存在，当前Java来源可null；正常Runtime链具备保存逻辑，但无完整历史覆盖测试/数据审计。催缴/承诺的null/[]是正常非知识路径，不能把所有空来源都算遗漏。消息只追加（V10:58 immutable trigger），本轮不得回填。无法声称实际遗漏率或“覆盖100%”。
7. **足够可信热门文章/主题排行？否。** 除前述缺口，sources是全部检索返回候选，不是模型逐项实际采用证明；category/title会编辑，也无历史分类快照。主题到底取引用时还是当前category尚待冻结。D23要求完整覆盖，故热门不可用、不返回0或部分排行。

**最终证据判定：保留 D23 unavailable，不创建看似完整的统计 API；建议 Deferred 分析 operation。** 将来恢复须单独确认最终集合、引用覆盖时间起点、历史数据处理、发表状态时间点、分类时态及可测的完整性门槛；不在本次补建引用/遥测事实。

可复现诊断思路（本轮未执行）：在隔离应用角色事务中设置 app.tenant_id/community_id，再统计 AGENT/ANSWER 的 sources 为 null/[]/非数组/合法 knowledge UUID 的数量；只输出聚合，不输出消息正文、标识或原始引用。为 JSONB 类型先做 CASE，避免对非数组直接 jsonb_array_elements 报错；严格校验UUID再转换。即使查询返回零异常，也只证明存量格式，不证明引用覆盖和历史发布状态。另用生命周期测试复现“编辑回草稿无状态事件”，不需生产查询。

## 4. Child Spec 修订与传播边界

沿用原 Child Spec，补入请求/结果/错误推荐表、并发快照与排序、分类候选决策、角色/隐私、unavailable 文案、验收矩阵、Blocking/Warning和ExecPlan准备。纠正“当前页分类冒充全库”的旧描述：页面已有本页标注，真正缺的是完整候选。

未修改 Active PRD/Domain/System/OpenAPI/Quality/追踪/CURRENT/Roadmap，也未生成 Client。原因：D23 unavailable已是Active事实，范围缩减及新增搜索细则尚待负责人确认，不能先传播为已批准规则。无实际交付，不写 CHANGELOG。批准后按如下最小传播：

- B01交付取舍→B04主Spec/11.b Child/P016/CURRENT；若需拆分需求交付记录，更新Traceability中FR-CS-012搜索验收与分析Deferred，不把未实施搜索标成Delivered。
- B02分类交互→Product Design PAGE-KB-001；若要求完整候选接口，先Feature/API契约Review，再生成Client。
- B03请求/排序/错误与快照→OpenAPI listKnowledgeArticles、Quality TEST-KB-002、Child/ExecPlan；System现有单模块参数化查询足够，无需扩大ADR-021。

## 5. 六维 Spec Review（独立检查视角）

本次采用修订后重新逐项对照的独立检查视角，由同一执行者完成；没有声称第二位评审人/子 Agent 已批准。

| 维度 | 评级 | 证据与判定 | 处理 |
|---|---|---|---|
| 假设合理性 | ⚠️ | D23/INV-023允许覆盖不足unavailable；拟Deferred operation兼容，但完整Phase取舍未批准 | B01负责人确认，不把建议改成已决 |
| 逻辑缝隙 | ⚠️ | category空值/候选源、非法status、同请求count/page、最终与历史状态事实 | B02/B03冻结；热门数据缺口已揭示，完整排行暂不可实施 |
| 文件清单 | ✅ | §7包含契约、Client、Java层、Vue、行为/隔离测试与文档 | 完整候选方案若被选择必须重新核定端点/DTO文件，当前不预建 |
| 执行顺序 | ✅ | Phase2归档证据已确认，设计→契约→授权→查询→前端→回归→HTTP→验收 | 不沿用07.b放行；不进入23.b |
| 验收可测性 | ⚠️ | 原只写“分类准确/稳定分页”不足；已补输入/输出/并发/敏感负例 | 推荐预期需B02/B03批准；性能代表性规模和阈值在ExecPlan技术Review冻结 |
| 风险识别 | ✅ | 统计低估/误计、编辑状态历史缺口、role通配、日志错误泄露、候选不完整均记录 | 不发布排行；参数化、快照、双域/RLS、迟到请求保护和运行日志验证 |

**整体结论 CONDITIONAL**：可继续设计评审；不等于“条件自动满足后可编码”。若坚持本轮提供完整热门排行，则该范围 **FAIL**（关键数据事实不足）。设计就绪 **NO**。

Remaining Blocking：B01批准搜索/分类/unavailable边界与分析operation Deferred，或单独补完整分析设计；B02选择分类输入/候选接口并确认空值语义；B03批准排序/快照/非法参数/安全错误，完成契约与Spec Review。完整热门方案的数据缺口是B01的完整实施分支阻塞；负责人批准Deferred后无需修复它来交付搜索，但不能从报告删掉该风险。

Warning：旧父文档状态残留；检索候选引用与实际采用不能等同；无历史分类快照；本轮未运行功能测试；通用异常日志/SQL调试配置可能泄露参数，需实际探针验证。Suggestion：搜索优先、category精确输入+明确本页建议、updatedAt DESC/id ASC、单请求REPEATABLE_READ、不新增列表asOf或空分析API。

## 6. 建议交付范围与负责人决策

推荐本轮独立可验收结果：管理列表实现关键词和category过滤，维护现有三角色及双域边界；ROLE-001热门区明确unavailable；命中率不提供；分析operation单独Deferred，不影响后续Phase顺序。**仅建议，当前范围未擅自变更。** 搜索有Active需求/现有请求参数，不需要借热门API才能交付；完整热门实施需要额外事实设计，超出本轮允许范围。

请负责人明确批准：

1. B01：搜索/分类/unavailable作为Phase3本轮交付边界；分析operation延期到另行设计Review（推荐）。本次不批准编码。
2. B02：精确分类输入+本页已存在值建议（推荐），或全库选择器与单独候选契约；确认空串精确匹配/未知值200空结果、category不trim。
3. B03：上述排序/单请求快照、非法status400、固定安全参数错误与契约补全方案；之后授权对应文档传播和契约Review。keyword无新上限，避免擅套Agent200限制。

## 7. ExecPlan 与 Coding Readiness 准备

未创建Active实施ExecPlan：当前设计尚未完整，提供结构可供决策后展开；建议路径 `docs/plans/completed/P016-B04-11b-knowledge-search.md`，初始status Draft。

PLANS要求的16节：元数据；目标与最终结果；当前工作区；范围/排除；权威事实/约束；目录/文件；里程碑；Coding Readiness门禁；传播；自动/HTTP/负责人验收；风险/恢复；进度；发现；决策日志；结果复盘；修订记录。

| 阶段 | 交付与前置条件 |
|---|---|
| M0设计放行 | B01～03决策、最小传播、契约/Spec Review、追踪、独立ExecPlan/Coding Readiness；单独编码授权 |
| M1契约与Client | 契约错误/排序冻结→生成及确定性检查；不手改产物 |
| M2后端查询 | Controller→应用服务规范化/安全校验/事务→Repository共同谓词；单元与数据库集成/隔离并行验证行为 |
| M3前端 | 搜索/category/状态/分页、迟到请求处理；ROLE-001分析unavailable；行为组件测试 |
| M4回归 | Agent检索、文章CRUD/状态与SecurityIsolation、Client/OpenAPI、完整npm verify；必要安全门禁 |
| M5验收 | 真实Nginx/Java HTTP/日志探针、代表性知识负载与EXPLAIN；负责人功能/视觉验收，不自动继承07.b豁免 |
| M6收口 | 证据、追踪/计划/CURRENT/CHANGELOG与归档；没有负责人验收不宣告Phase完成 |

预计修改/核查文件（`...`仅用于§2证据简称，本清单给出准确目录）：

- `docs/06-api-contract.yaml`（获批准的错误/排序语义）；`packages/api-client/src/generated/{types.gen.ts,sdk.gen.ts,index.ts}`及生成器实际受影响产物。
- `apps/server/src/main/java/com/propertyagent/server/knowledge/controller/KnowledgeArticleController.java`。
- `apps/server/src/main/java/com/propertyagent/server/knowledge/application/KnowledgeArticleApplicationService.java`。
- `apps/server/src/main/java/com/propertyagent/server/knowledge/repository/{KnowledgeArticleRepository.java,KnowledgeArticleRepositoryImpl.java}`；如需显式SQL再改`KnowledgeArticleMapper.java`（仍单knowledge模块，不预设跨模块Mapper）。
- `apps/web/src/admin/knowledge/KnowledgeBasePage.vue`。
- `apps/server/src/test/java/com/propertyagent/server/knowledge/KnowledgeArticleIntegrationTest.java`；拟新增`knowledge/application/KnowledgeArticleApplicationServiceTest.java`（规范化/校验），必要`knowledge/repository/KnowledgeArticleRepositoryIntegrationTest.java`（共谓词/快照/RLS）；同目录均以实际实施设计为准。
- `apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java`；拟新增`apps/web/src/__tests__/knowledge-search.spec.ts`。
- `KnowledgeSearchServiceImpl.java`及其测试、Runtime nodes/grounding测试为回归核查，不计划修改Python/Agent策略。`SecurityConfig.java`核查而非扩权限；若未来分析端点获批才单独设计精确匹配授权。
- B04主/Child、PRD/Product Design/Quality/Traceability的实际受影响条目、P016/CURRENT及独立ExecPlan。DTO无需新增分析字段；分类全库候选若获选重新核定清单。

搜索优先方案无需Schema Migration；当前V9仅tenant/status与community索引，正文子串不能靠现有索引保证性能。先批准代表性知识量/正文长度/选择率基准，EXPLAIN与耗时不足时再独立评审索引/扩展及Migration编号。无需新ADR；不复用ADR-021例外。未来新增引用事实/跨模块统计可能需要Domain/System/ADR/Migration，必须另行批准。

验收矩阵见Child“验证矩阵”完整输入边界。门禁缺证据：设计决策、契约Review、负责人Spec批准、追踪Ready、独立ExecPlan、参数化查询/排序/事务/RLS技术Review、代表性性能方案及单独编码授权。实现后的测试/HTTP/视觉通过是交付门槛，不能要求尚未编码时伪造通过报告。

## 8. 本轮验证与可审阅变更

仅修改原Child Spec和本评审记录；未改业务代码、OpenAPI或Client，未Migration/Commit/Push/PR。校验状态行、引用路径、Git diff空白与文件范围。因tasks受忽略，另外提供原Child的before/after补丁，供负责人查看实际修订，不将其force add。本轮到此停止。

## 9. 负责人设计决策与传播矩阵（2026-10-08）

项目负责人在本聊天正式批准B01/B02/B03，授权必要设计传播、OpenAPI及Spec Review；明确禁止本轮Java/Vue/Python实施、Migration、Commit/Push/PR。批准内容已落入下列唯一事实来源，不仅保存在聊天。B04主Spec的D27/D28/D29是本轮B01/B02/B03对应引用，不替代旧D03/D11的未来分析事实要求。

| 决策 | 状态与确认值 | 权威传播落点 | 当前实施状态 |
|---|---|---|---|
| B01 / B04-D27 | Closed；搜索/category/status/分页/查询状态与仅001热门unavailable；热门operation/命中率/遥测/历史回填Deferred | PRD FR-CS-012/BR-035/AC-048，Product PAGE-KB-001，Domain INV-023，OpenAPI operation/x-resolved，Quality TEST-KB-002，Traceability FR-CS-012，Batch/Child/P016/CURRENT | 搜索未实施；原热门需求未实现，来源缺口未修复 |
| B02 / B04-D28 | Closed；精确分类输入+明确本页建议；省略无过滤、空串精确、未知200空、保留大小写/首尾字符、null不映射、超过64为400 | PRD/Product、OpenAPI category、Quality分类用例、Child/Batch | 不新增字典/全库候选operation；Vue未接线 |
| B03 / B04-D29 | Closed；共同谓词、updated_at DESC/id ASC、单请求只读REPEATABLE_READ、安全400/401/403/500/503、参数化/双域/RLS，无asOf | PRD BR-035、System §5.2、OpenAPI、Quality分页/并发/隐私、Child/Batch | 现有Java未实施新查询；不新增索引/扩展/Migration |

相关文档局部版本：PRD1.1.32、Product1.1.32、Domain1.1.15、System1.1.25、OpenAPI1.1.41、Quality1.4.43、Traceability1.1.44、P0160.9.66、CURRENT1.131.145、index1.88.95。没有整体重写，未改Agent Spec（现有只读PUBLISHED/不改策略仍适用）或交付总顺序，不写CHANGELOG。Domain只改当前分析边界；System只补knowledge单模块查询/错误日志边界，不扩ADR-021。

Traceability保留唯一FR-CS-012编号/需求计数，按当前搜索设计Ready与原分析Deferred区分，Ready不是Delivered/Coding Ready。P015是历史Gap快照，不改其旧Not Ready结论冒充当时事实。

## 10. 契约 Review（生成Client前）

结论 **PASS**，仅 `GET /knowledge/articles` / listKnowledgeArticles 的请求说明、分页类型边界和错误响应改变；现有Article/Page成功DTO、读取角色、其他operation、共享components/security未改。没有知识分析/全库分类候选operation、asOf或keyword maxLength。

- category精确/空值、status空串/非法、offset int64/limit1～100、超total空页真实total均冻结；offset类型范围反映既有Java long，不新增产品分页上限。
- 标题正文OR/其他AND、字面LIKE转义、稳定次排序/单快照、跨请求不冻结在operation说明冻结，数据库细节由System/Child承接。
- 400沿全局VALIDATION_FAILED错误码并固定detail“知识列表查询参数无效”；401/403引用当前SecurityConfig/AccessDeniedHandler的全局码和固定提示；500沿现有通用Problem Details，不强制新增code；503沿InfrastructureUnavailableResponse/SERVICE_UNAVAILABLE。
- GlobalExceptionHandler当前类型绑定400/通用堆栈日志不足以直接满足新隐私规则；实施必须限定知识列表分支，并在绑定/校验/MVC/Filter的正常及故障路径测试。该影响已列入准确文件清单，不在本轮偷偷改全局代码。
- Redocly当前契约：0 errors / 68 warnings；HEAD契约：0 errors / 69 warnings。本operation补齐4xx后消除1条既有warning，无新增warning。
- `P016-B04-11b-contract-check.json`记录7项静态断言PASS：唯一operation变更、共享安全/DTO不变、角色、参数集/keyword无上限、分页/category、完整错误集和版本/Deferred；这不是真实HTTP或业务测试。
- 完成上述Review后按现有生成器处理Client；确定性和实际文件diff结果记录§13。生成Client不代表搜索已实现。

## 11. 正式六维 Spec Review（传播后）

对象：Child v0.2.0；评审方式：同一执行者重新从六维交叉检查，不虚称独立第二人批准。负责人下一轮独立Review仍Pending。

| 维度 | 评级 | 依据/处理 | 结论 |
|---|---|---|---|
| 假设合理性 | ✅ | B01～03由负责人正式批准，PRD/BR-035/INV-023/契约/页面已一致；旧热门范围明确Deferred | 无未授权业务/权限/Agent假设 |
| 逻辑缝隙 | ✅ | Child§3/§4覆盖category空/未知/null、status空、参数错误、同快照、跨请求变化、迟到结果、错误重试；热门事实缺口保留未来设计 | 原B01～03 Closed；无新增当前设计Blocking |
| 文件清单 | ✅ | Child§5覆盖knowledge各层、Vue、Client、权限/RLS测试；补全GlobalExceptionHandler/最外层Filter及测试的知识列表隐私分支 | 不再遗漏参数绑定/Filter错误路径；不扩大其他operation |
| 执行顺序 | ✅ | Phase2已归档；设计/契约Review先于Client；负责人独立Review/Coding Readiness/另行授权先于业务实施 | Draft ExecPlan在本次PASS后创建，不越Phase |
| 验收可测性 | ✅ | AC-048/TEST-KB-002与Child§6有具体输入、输出、并发屏障、双域/三角色、隐私探针、逆序响应、真实HTTP及人工验收；性能引用既有NFR/Quality阈值 | 测试计划明确，实际通过证据待实施，不能当成已验证 |
| 风险识别 | ✅ | 不完整sources、状态/分类时态、日志敏感词、当前页候选、RLS假零行、并发分页、性能不足、旧Web基线均保留并有缓解路径 | 不新增生产依赖/Schema，实测不足单独方案Review |

**正式Spec Review：PASS（搜索切片设计审查）；Design Ready：YES。** 理由为B01～03批准值已经落入Active唯一事实来源、契约安全语义与验收闭环，且静态检查通过；不是仅凭负责人批准勾YES。**当前业务设计Blocking：无。** 未来热门数据缺口为Deferred恢复门槛，不把它们偷改为已解决。

Warnings：本轮无功能/HTTP/日志/性能/视觉运行结果；现有Java/Vue还不符合新搜索契约（计划内待实施差距）；共享异常代码实施只能限定知识列表；现有Web基线失败以本轮实施时复验为准；07.b旧段落历史状态不据此重新关闭/开放其他Candidate。Suggestions：实施前先审SQL共同谓词/转义和事务连接，再走组件行为与真实日志探针，别只做源码Token检查。

## 12. Coding Readiness 自检与独立Review门槛

依照product-doc-driven-design coding-readiness与PLANS：

| 门禁 | 自检 |
|---|---|
| Active需求、角色/场景、当前范围/Deferred、流程状态 | 满足：FR-CS-012/BR-035/PAGE-KB-001/INV-023 |
| 数据实体/状态/权限/RLS/审计/幂等/Agent边界 | 满足：沿现有实体与状态，纯只读无幂等/业务写；双域和PUBLISHED回归冻结 |
| API、可观察验收、测试/回归、Traceability映射 | 满足：契约Review PASS、AC-048/TEST-KB-002，Ready仅搜索设计 |
| 复杂任务ExecPlan | 创建独立Draft，不可当Active执行计划；结构与实施/验收矩阵完备 |
| 当前业务设计Blocking | 无；Deferred数据源缺口未修复但不在本轮交付 |
| 负责人独立Spec/ExecPlan Review | **Pending**，本轮授权Review不等于已经接受本次评审结果 |
| 技术就绪证据 | **Pending**：参数化SQL/转义/共快照/RLS形状、知识列表错误/日志分支技术Review及代表性知识负载具体基准确认；未运行或伪造 |
| 编码授权 | **未授权**，用户明确禁止本轮业务实施 |

自检 **Not Ready**（必要技术/负责人门禁未齐）；**不宣布Coding Ready**。设计Ready与Coding就绪不是同一门槛。Draft ExecPlan可以独立Review；技术计划的确认不预先批准索引/扩展/Migration。实现后功能测试、全量CI、真实HTTP/性能与页面验收属于交付门槛，不要求在未编码时虚构通过。

## 13. 证据与Git追溯

开始时只有上一轮未提交的 `docs/reviews/`；分支仍为codex/p016-b04-11b-knowledge-search。保护原首轮报告§1～8和首轮 `P016-B04-11b-child-spec.diff`（首轮原始→核查草案），另保留批准前→v0.2.0变更diff与只读审核快照，SHA-256记录于证据清单。canonical Child仍在ignored tasks；快照只是审阅证据，不是新建重复可编辑Spec，不force add、不改.gitignore，均尚未Commit。

本轮验证为文档/契约静态校验、生成产物确定性与范围检查。未改Java/Vue/Python、未执行Migration、业务功能/真实HTTP/性能或视觉验收，未Commit/Push/PR。最终验证结果与证据哈希在本节后续追加。

最终验证结果：

- `npm run check:openapi -- --format json`：0 errors / 68 warnings；同工具对HEAD基线0/69，减少1条，无新增warning。
- 契约语义断言7/7 PASS，只有listKnowledgeArticles operation改变；结果在 `P016-B04-11b-contract-check.json`。
- 契约Review PASS后 `npm run generate:client` 连续两次；全部16文件SHA-256相同，确定性PASS。实际Git差异仅 `packages/api-client/src/generated/types.gen.ts`、`sdk.gen.ts`，为本operation请求说明/安全错误类型；未手改。
- `npm run typecheck:web`、`npm run typecheck:miniapp`均exit0；只验证新契约产物的消费者类型兼容，不证明页面搜索已实现。
- `git diff --check`与批准后diff可反向应用校验、证据路径/状态/结构/变更范围检查在收尾执行；具体结果见 `P016-B04-11b-evidence-manifest.json`。Client `check:client`以HEAD为准，本轮未把未提交预期差异包装成全绿，不改脚本、不Commit。
- 原首轮diff保留；新 `P016-B04-11b-design-decisions.diff` 对比负责人批准前Child→v0.2.0，`P016-B04-11b-batch-design-decisions.diff`对比主Spec本轮变化。`P016-B04-11b-child-spec-v0.2.0.snapshot.md`是与canonical逐字一致的只读审阅快照；SHA-256及版本路径见manifest。`P016-B04-11b-tracked-design.diff`提供受Git跟踪文档/生成Client的当前差异，新文件按实际文件审阅。

待负责人明确接受的下一轮门槛：独立Spec/ExecPlan Review结果；M0查询/RLS/快照/LIKE与知识列表安全错误日志技术方案和证据；性能基准是否采用Draft建议的500/5,000篇、正文/选择率与5/20并发配置，或更有代表性的替代值。它们不是B01～B03重新待决，也不包含新增索引/扩展/Migration授权。正式Coding Readiness与单独编码授权仍独立Pending；本轮完成设计准备后停止。
