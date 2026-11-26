---
title: P018 LLM Wiki 知识库与多 Agent 检索改造
status: Draft
version: 0.1.0
owner: 李彬
reviewers:
  - 待指定
created_at: 2026-11-25
last_updated: 2026-11-25
plan_id: P018
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/active/P017-T10-ops-dashboard-knowledge-spec.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
---

# P018 LLM Wiki 知识库与多 Agent 检索改造

> **状态：Draft。** 本文件只作为设计讨论稿，不驱动编码。Phase 0 完成独立 Spec Review、Coding Readiness 和负责人明确实施授权后，才可修改 Migration、Java/Python 代码、OpenAPI、Agent 工具权限或 Active 文档。

## 0. 结论摘要

1. **把“文章库”升级为 Wiki 数据层**：页面身份（`knowledge_article`）与内容版本（`knowledge_article_version`）分离，章节（`knowledge_section`）成为检索和引用的最小单元，并增加受众、链接、引用、缺口与策展作业。
2. **只有当前发布版本可检索**：已发布版本不可变；编辑已发布页面生成新的 `DRAFT` 版本，旧发布版本继续服务，发布新版本后原子切换。
3. **章节切分使用确定性规则**，不依赖 LLM；标题/段落切分、锚点和 `heading_path` 可复现，保证“编辑所见即 Agent 所检”。
4. **第一阶段不引入向量库**：以章节级词法召回、别名/FAQ 变体、主题锚点和证据分级为主；向量检索作为可选 Phase 4，且必须通过评测证明必要。
5. **受众由服务端推导**：客服只查 `OWNER`；员工助手查 `OWNER + STAFF` 并按角色收窄；维修/追缴分别查 `REPAIR/COLLECTION`。请求体不得传 `audience`、`status` 或租户信息。
6. **客服只使用 `STRONG` 证据并强制引用校验**：回答模型返回 `usedSectionIds`，必须是非空的、本次检索返回的 `STRONG` section 子集；`sources` 只从这些 section 生成，未知引用直接转人工。
7. **员工助手、维修、追缴共用同一检索门面**，但工具入口、角色/受众和业务边界分别配置；维修不得用 Wiki 覆盖 L3 硬规则，追缴不得据此承诺减免或改变账单。
8. **LLM 策展只产草稿**：`KNOWLEDGE_CURATOR` 生成页面/章节/FAQ/链接/引用草稿，经确定性校验与 ROLE-001 审核后发布；LLM 永不直接发布。
9. **V30 导入来源的 1:1 约束必须处理**：一篇导入文档对应多个 Wiki 页面的目标模型使用“来源文档 + 页面关联表”，不能在现有 `UNIQUE(article_id)` 上直接拆页。
10. **Phase 1 拆成 1a/1b**：1a 完成数据层、回填和检索门面（行为不变），1b 才切换客服章节引用，降低一次上线风险。

## 1. 背景与已核实事实

| 事实 | 证据 |
|---|---|
| 现有知识是扁平文章：标题 + 纯文本正文 + 分类 + `DRAFT/PUBLISHED/DISABLED` | `apps/server/src/main/resources/db/migration/V9__knowledge_articles.sql` |
| 文档导入完成后只生成一篇 DRAFT Article；`knowledge_article_source` 对 `article_id` 唯一，即 1 篇 Article 至多 1 个导入来源 | `V30__knowledge_document_import.sql`（`uk_kb_source_article UNIQUE (article_id)`） |
| 检索为精确 LIKE + 最新 100 条 PUBLISHED 的三元组回退，正文候选截断 4000 字符，回退最多返回 1 条；无章节、受众、版本概念 | `apps/server/src/main/java/com/propertyagent/server/knowledge/application/KnowledgeSearchServiceImpl.java` |
| 当前 `knowledge-search` 在 Java 白名单中允许所有 Agent 类型；`ToolContext` 已能提供 `agentType` | `ToolWhitelist.java`、`ToolPipeline.java`、`ToolContext.java` |
| 客服只在 `compose_answer` 把检索条目整体写入 `sources`，没有校验模型实际使用了哪些条目 | `agent-runtime/src/agents/customerservice/nodes.py`、`prompts/cs-answer-v1.txt` |
| 员工助手工具目录当前为 `staff-query-tools-v4`，最多 8 个工具且已满；工具执行走 `StaffToolCatalog` / `StaffFinanceToolController` / `LoopToolAuthority`，不经过 `ToolWhitelist` | `config/staff_tool_catalog.json`、`StaffToolCatalog.java`、`StaffFinanceToolController.java`、`catalog.py`（`max_length=8`） |
| P017-T10 目前是 Draft，计划给 ROLE-001 增加 `kb.article.search`，返回 `articleId/title/snippet/category/total` | `docs/plans/active/P017-T10-ops-dashboard-knowledge-spec.md` |
| 当前无 pgvector、无全文检索扩展；DeepSeek 默认模型无 embedding 接口 | `infra/compose/docker-compose.yml`、Model Gateway |
| V48 尚未合并（当前为未跟踪文件）；Migration 编号必须按合入时下一个可用版本确定 | `apps/server/src/main/resources/db/migration/V48__assistant_query_loop_roles.sql`、`docs/00-index.md` |

## 2. 目标与非目标

### 2.1 目标

1. 经理可以把现有文章、PDF/DOCX 导入内容和知识缺口组织成可审核、可版本化、可引用的 Wiki 页面。
2. 客服 Agent 能基于已发布 Wiki 章节回答业主问题，并给出可追溯的 `articleId/versionId/sectionId/anchor` 引用；无强证据时继续转人工。
3. 员工 AI 助手能查询制度、SOP、FAQ 等内部知识，并按员工角色限制可见范围；与财务/审计/审批查询工具并存。
4. 维修 Agent 能读取维修 SOP/安全排查清单作为辅助；追缴 Agent 能读取催缴政策/话术边界作为辅助；两者不得越过既有 L3/L2 规则。
5. LLM 能参与文档拆页、存量重组、缺口转 FAQ、制度变更 Diff，但只能在人工审核后发布。
6. 所有租户/小区/受众隔离在 SQL 层和 FORCE RLS 下强制，不依赖模型或前端。

### 2.2 非目标（V1 明确不做）

- 不让 LLM 直接发布或修改已发布内容。
- 不把实时账单、欠费金额、工单状态等动态业务事实复制进 Wiki；这些继续走业务工具。
- 不引入外部 Wiki 服务（Outline/BookStack/Wiki.js 等），避免多租户、RLS、审计和 Agent 权限失控。
- 不在 Phase 1 引入 embedding/pgvector；只有评测证明必要后另行授权。
- 不改变维修 L3 硬规则、追缴 L2 审批边界、客服接管/暂停门禁。
- 不做多 Tenant/多小区切换；继续单 Tenant 单小区。

## 3. 数据模型

不另起 `wiki_*` 平行模块，在现有 `knowledge` 模块内扩展。所有新表使用 `(tenant_id, community_id)` 双域列、FORCE RLS，并对 `knowledge_article` 使用三列复合外键。

### 3.1 表清单

| 表 | 职责 | 关键字段与约束 |
|---|---|---|
| `knowledge_article`（扩展） | 页面身份与运营元数据 | `slug`（同小区唯一）、`page_type`（`FAQ/POLICY/SOP/TROUBLESHOOTING/GLOSSARY`）、`owner_id`、`review_due_at`、`status`、`version`（页面乐观锁）、`published_version_id`；保留 `title/content/category` 作为旧 API 的当前可见投影 |
| `knowledge_article_version` | 不可变内容版本 | `version_no`、`title`、`summary`、`aliases TEXT[]`、`category`、`content_md`、`content_hash`、`status`（`DRAFT/IN_REVIEW/PUBLISHED/SUPERSEDED/REJECTED`）、`source_kind`（`MANUAL/IMPORT/LLM_DRAFT/ROLLBACK`）、`parent_version_id`、`curation_job_id`、`reviewed_by/at`、`published_by/at`、`reject_reason`；`UNIQUE(article_id, version_no)` |
| `knowledge_section` | 检索与引用最小单元 | `version_id`、`ordinal`、`heading`、`heading_path TEXT[]`、`anchor`、`content`、`char_count`、`content_hash`；`UNIQUE(version_id, anchor)` |
| `knowledge_article_audience` | 页面受众与角色限制 | 复合主键 `(tenant_id, community_id, article_id, audience)`；`audience IN ('OWNER','STAFF','REPAIR','COLLECTION')`；`allowed_roles TEXT[]` 仅约束 `STAFF` 页面 |
| `knowledge_link` | 页面关系 | `from_article_id`、`to_article_id`、`relation`（`RELATED/PREREQUISITE/SUPERSEDES/SEE_ALSO`）、`label`；复合外键保证同域，`CHECK (from_article_id <> to_article_id)` |
| `knowledge_citation` | 内容来源 | `version_id`、`section_id`（可空）、`source_type`（`IMPORT_DOCUMENT/ARTICLE/POLICY_REF/CONVERSATION_REDACTED`）、`source_ref_id`、`source_ref_text`、`locator`、`quote`、`verified` |
| `knowledge_gap` | 未命中问题闭环 | `fingerprint`（同小区+受众+归一化问法）、`sample_question_redacted`、`agent_type`、`audience`、`occurrence_count`、`last_seen_at`、`status`、`resolved_article_id` |
| `knowledge_curation_job` | LLM 策展作业 | `idem_key`（同小区唯一）、`job_type`（`SPLIT_IMPORT/REORGANIZE/GAP_TO_FAQ/REFRESH_DIFF`）、`status`、`source_type/id`、`model_id`、`prompt_version`、`output_json`、`error_code`、`created_by` |
| `knowledge_source_document`（Phase 4） | 一次导入/一份原件 | 复用 V30 凭据与对象元数据，保存解析文本或稳定引用；与页面通过 `knowledge_article_source_link` 多对多关联 |
| `knowledge_article_source_link`（Phase 4） | 文档 ↔ 页面 | `source_document_id`、`article_id`、`locator_hint`；替代现有 1:1 语义 |

### 3.2 状态机与不变量

**页面级**：`DRAFT → PUBLISHED → DISABLED`，`DISABLED → PUBLISHED` 必须产生新版本。
**版本级**：`DRAFT → IN_REVIEW → PUBLISHED → SUPERSEDED`，审核可 `REJECTED`；`REJECTED` 版本不可直接发布，需新建版本。

必须由数据库约束和事务共同保证：

1. **I1 每页至多一个 PUBLISHED 版本**：部分唯一索引 `(article_id) WHERE status = 'PUBLISHED'`。
2. **I2 页面发布态一致**：`article.status = 'PUBLISHED'` 当且仅当 `published_version_id` 非空且该版本为 `PUBLISHED`；`article.status = 'DISABLED'` 时 `published_version_id` 必须为空且不存在 `PUBLISHED` 版本。
3. **I3 版本归属一致**：`published_version_id` 使用复合外键 `(tenant_id, community_id, article_id, published_version_id)` 引用版本的 `(tenant_id, community_id, article_id, id)`，版本表需有对应唯一键。
4. **I4 发布事务顺序**：锁页面 → 旧 PUBLISHED 版本置 `SUPERSEDED` → 新版本置 `PUBLISHED` → 更新 `published_version_id` → 更新页面 `status` → 写事件/审计。顺序不可颠倒，否则会撞 I1。
5. **I5 停用事务**：锁页面 → 当前 PUBLISHED 版本置 `SUPERSEDED` → `published_version_id = NULL` → `status = 'DISABLED'` → 写事件/审计。
6. **I6 已发布内容不可变**：`PUBLISHED/SUPERSEDED` 版本的 `title/summary/aliases/category/content_md` 禁止更新；任何修改都创建新版本。

### 3.3 章节切分

`SectionSplitter` 在保存/发布版本时运行，纯确定性：

1. 按 Markdown `H1/H2/H3` 切分，维护完整 `heading_path`。
2. 无标题的存量纯文本：整篇作为主章节；超过约 800 字符时按空行/自然段聚合切分为 300～800 字符子块，保留父标题路径。
3. `anchor` 由规范化标题 + 重名序号生成，同版本唯一；历史版本保留自己的 section/anchor。
4. 不对切分结果调用 LLM；LLM 只能生成 Markdown 草稿，切分仍由确定性代码完成。

### 3.4 存量迁移与回填

- 为现有 Article 生成 `slug`，回填 `version_no = 1` 版本和 sections。
- 原 `PUBLISHED`：版本 `PUBLISHED`，回填 `published_version_id`，切分 sections，受众默认 `OWNER`。
- 原 `DRAFT`：版本 `DRAFT`，`published_version_id = NULL`。
- 原 `DISABLED`：版本置 `SUPERSEDED`（保留“曾发布”事实），页面 `DISABLED`，`published_version_id = NULL`。
- 旧 `content/title/category` 投影列按“当前可见内容”同步：已发布页面保持发布内容，草稿页面同步最新草稿；发布时再同步为新区发布内容。
- 迁移采用 forward-only、分批回填；不宣称零停机，按实际锁表/回填时间评估。

## 4. 检索与引用契约

### 4.1 统一检索门面

新增 `KnowledgeRetrievalService`（`knowledge.api`），保留现有 `KnowledgeSearchService.searchPublished` 作为兼容 facade，供 T10 等旧调用方逐步迁移。

请求：

```json
{ "query": "物业费逾期后怎么处理？", "limit": 5, "category": "缴费" }
```

禁止请求体携带 `tenantId/communityId/audience/status/role/agentType`。

服务端注入 `RetrievalScope(tenantId, communityId, allowedAudiences, staffRoles, agentType)`：

| 消费方 | `allowedAudiences` | 说明 |
|---|---|---|
| 客服 `AGENT-001` | `{OWNER}` | 只答业主可见内容 |
| 员工助手 | `{OWNER, STAFF}` | `OWNER` 对全体员工可见；`STAFF` 再按 `allowed_roles` 收窄 |
| 维修 `AGENT-002` | `{REPAIR}` | 仅内部维修知识 |
| 追缴 `AGENT-003` | `{COLLECTION}` | 仅内部催缴知识 |

### 4.2 检索管线

1. SQL 层过滤：租户/小区、页面 `PUBLISHED`、`published_version_id`、受众集合、`STAFF` 角色；候选上限按小区配置（初值 500 sections）。
2. 查询归一化：保留现有缴费方式/缴费记录/缴费状态词表，并扩展为可维护的物业领域词典；匹配 `title/summary/aliases/heading_path/section.content`。
3. 打分：标题/别名精确命中 + 标题路径覆盖 + 章节三元组重叠 + 主题锚点一致性 + 新鲜度；输出 `STRONG/WEAK/NONE`。
4. 动态 snippet：章节 ≤600 字返回全文；更长时以最高命中密度区为中心截取 ≤600 字，避免只返回正文开头。
5. 返回 `total`、`evidenceLevel` 和 items；items 至少包含 `articleId/versionId/sectionId/anchor/title/headingPath/category/pageType/snippet/score/publishedAt`。保留现有 `articleId/title/snippet/category` 兼容字段。

### 4.3 客服引用校验

1. `knowledge-search` 顶层 `evidenceLevel != 'STRONG'` → 直接 `ESCALATE`，不进入回答模型；异步记录脱敏 `knowledge_gap`。
2. 回答模型输出：

```json
{ "content": "...", "usedSectionIds": ["..."] }
```

3. 确定性校验：
   - `usedSectionIds` 非空、去重、数量有上限；
   - 每个 ID 必须属于本次返回的 `STRONG` section（非空子集，不要求严格子集）；
   - 每条 `snippet` 必须是对应 section 正文的子串；
   - 任一校验失败 → 不发送自动回复，转人工并记录失败原因。
4. `sources` 只从校验通过的 section 生成，引用格式建议 `knowledge:{articleId}#{anchor}`，并持久化 `versionId/sectionId` 供审计；不得把未使用条目写入 sources。

### 4.4 员工助手、维修、追缴

- 员工助手：`STRONG/WEAK` 都可展示，但必须标注“内部知识/页面版本/非实时业务数据”；无结果时如实说明，不得用知识回答替代财务/审计/审批查询。
- 维修：只作为分类、风险说明、排查建议的辅助；L3 安全规则继续保持确定性代码控制，Wiki 不得覆盖“电梯困人/燃气泄漏/火灾等不得自动派单”。
- 追缴：只提供政策、话术边界、合规提示；不得据此承诺减免、分期或修改账单，L2 审批边界不变。
- 所有 Agent 的动态业务事实仍走既有工具；Wiki 只放稳定政策/流程/FAQ。

## 5. 多 Agent 接入与安全门禁

### 5.1 权限矩阵

| 消费方 | 入口 | 受众/角色 | 证据策略 | 不可逾越边界 |
|---|---|---|---|---|
| 客服 `AGENT-001` | `/internal/agent-tools/knowledge-search` | `OWNER` | 仅 `STRONG` 自动答；`WEAK/NONE` 转人工 | 不读 `STAFF/REPAIR/COLLECTION`；账单/工单走业务工具 |
| 员工助手 | `/internal/agent-tools/staff-query/{toolId}` | `OWNER+STAFF`，`STAFF` 按角色 | `STRONG/WEAK` 可返回，必须标注内部知识 | 独立外发 scope；不能替代财务/审计/审批查询 |
| 维修 `AGENT-002` | `/internal/agent-tools/knowledge-search` | `REPAIR` | 辅助分类/排查建议 | 不覆盖 L3；不自动派单 |
| 追缴 `AGENT-003` | `/internal/agent-tools/knowledge-search` | `COLLECTION` | 政策/话术边界 | 不承诺减免/分期；不改账单；L2 不变 |

### 5.2 安全前置（P0，必须全部完成）

1. **收紧旧 Agent 工具白名单**：`ToolWhitelist` 中 `knowledge-search` 从 `Set.of()` 改为显式 `CUSTOMER_SERVICE/WORK_ORDER/COLLECTION`，由 `ToolContext.agentType()` 推导受众；请求体不得传受众。
2. **员工助手链路同步收紧**：`StaffToolCatalog.KNOWN`、`config/staff_tool_catalog.json`、`StaffFinanceToolController` 的 `switch/validate/projection`、`LoopToolAuthority` 的角色校验和外发 scope 必须一起改；只改 `ToolWhitelist` 不够。
3. **内部知识外发开关**：`STAFF/REPAIR/COLLECTION` 页面进入 DeepSeek 属于新的数据外发场景；按小区/部署设置独立 scope，默认关闭，开启后审计。
4. **目录版本原子升级**：当前目录为 `staff-query-tools-v4`，最多 8 个工具且已满。T10 计划 v5 并增加 2 个工具；P018 若在其后合入需升 v6。必须同步 `catalog.py` 的 `version`/`max_length`/`_TOOL_PATHS`、`contracts.py`、Java `StaffToolCatalog`、`config`、OpenAPI、前端标签和 digest 历史兼容。具体版本在 Phase 0 按合入顺序确定。
5. **T10 工具归属先定**：T10 的 `kb.article.search` 与 P018 的 `kb.wiki.search` 只能保留一个。若 T10 先落地，P018 扩展同一工具 ID；若 P018 先落地，T10 只保留 `ops.dashboard.overview`。T10 的 `total` 字段和“经理可看 OWNER+STAFF”语义必须保留。
6. **审计**：检索、发布、停用、回滚、策展、缺口写入都记录 AuditEvent；员工助手和维修/追缴的 Wiki 外发按现有模型调用审计记录。

### 5.3 禁止项

- 禁止 `knowledge-search` 接受请求体中的 `audience/status/role/tenantId/communityId`。
- 禁止客服检索 `STAFF/REPAIR/COLLECTION` 页面。
- 禁止 LLM 直接写 `PUBLISHED` 版本或调用发布接口。
- 禁止用 Wiki 内容替代实时账单、工单、审批、审计查询。

## 6. LLM 策展

### 6.1 作业类型

| 作业 | 输入 | 输出 |
|---|---|---|
| `SPLIT_IMPORT` | 导入文档解析文本 | 1～N 个页面草稿 + 章节 + FAQ/别名 + 链接 + 引用 |
| `REORGANIZE` | 存量长文/多篇文章 | 拆分/合并/章节化页面草稿 |
| `GAP_TO_FAQ` | 勾选的 `knowledge_gap` + 人工要点 | FAQ 页面草稿 |
| `REFRESH_DIFF` | 当前发布版本 + 新制度/到期提醒 | 新版本草稿与段落级 Diff |

### 6.2 Runtime 契约

新增非对话型 `KNOWLEDGE_CURATOR` 任务：

- 只通过 Model Gateway 调用模型，记录 `model_run_id/model_id/prompt_version/token`；
- 无业务写工具，只能读取指定来源；
- 输出固定 JSON Schema `knowledge-wiki-draft-v1`；
- 单次输入上限初值 60,000 字符，超长分批；单次输出上限初值 20 页/200 章节，超限 `FAILED`；
- 每个作业使用 `idem_key` 防重复；同一作业内页面/版本建议 all-or-nothing，避免留下孤儿草稿；
- 模型 purpose 使用 `KNOWLEDGE_CURATION`，默认 `deepseek-flash`，大文档可按配置切换 Pro，但必须经 P017 统一网关绑定；
- 作业异步执行，不占用对话 Run 的 10 秒状态反馈预算。

### 6.3 确定性护栏

1. **零自动发布**：Runtime 只能返回结构化 JSON；Java 只写 `DRAFT/IN_REVIEW`。
2. **引用落地核验**：`citation.quote` 必须在来源文本中做规范化子串匹配；未命中标记 `verified=false`，审核页阻断一键批准。
3. **PII 拦截**：手机号、身份证、银行卡、房号、账号等强标识符确定性扫描；中文姓名不承诺自动识别，交审核人确认。
4. **动态业务事实告警**：检测疑似账单号、欠费金额明细，提示“应走业务工具，勿写死进 Wiki”。
5. **Prompt 注入隔离**：文档/问题只作为 user data；输出强约束 Schema，解析失败直接 `FAILED`，不降级写入垃圾文本。
6. **额度与审计**：按小区限制每日策展次数、输入字符和模型调用；全过程 AuditEvent。

## 7. 管理端 Wiki 工作台

升级现有 `apps/web/src/admin/knowledge/KnowledgeBasePage.vue`，Phase 2 拆为：

1. **Wiki 工作台**：受众/分类页面树、Markdown 编辑、实时章节切分预览、页面元数据（类型/受众/角色/别名/来源/反向链接）。
2. **版本与审核中心**：待审队列、当前发布版本 vs 草稿的段落级 Diff、未核验引用/PII/动态事实告警、ROLE-001 批准发布/退回、基于历史版本创建新版本回滚。
3. **知识缺口与策展任务**：脱敏缺口列表、一键生成 FAQ 草稿、关联已有页面、忽略；策展作业状态与模型审计。
4. **检索调试沙盒**：ROLE-001 输入问题并模拟受众，查看 section、分数、证据等级、snippet；只能使用当前 Tenant/Community，操作审计，不构成权限绕过。

## 8. 兼容性与迁移

### 8.1 旧 API 映射

| 旧操作 | 新行为 |
|---|---|
| `createKnowledgeArticle` | 创建页面 + `DRAFT` 版本 1；旧投影列同步草稿 |
| `updateKnowledgeArticle` | 若页面已 `PUBLISHED`：创建/更新新 `DRAFT` 版本，旧发布版本继续服务；若页面为 `DRAFT`：更新草稿版本并同步投影列 |
| `publishKnowledgeArticle` | 发布最新 `DRAFT` 版本；允许页面本身已 `PUBLISHED` 但存在新草稿；按 I4 原子切换 |
| `disableKnowledgeArticle` | 按 I5 停用；旧版本置 `SUPERSEDED` |
| `get/listKnowledgeArticle` | 继续返回旧投影列（当前可见内容）；新增可选 `publishedVersionId/draftVersionId/contentVersion`，不破坏旧 Client |
| `KnowledgeSearchService.searchPublished` | 保留为兼容 facade；新逻辑由 `KnowledgeRetrievalService` 提供 |

### 8.2 `content/title/category` 投影列

旧列保留为兼容投影，不作为唯一事实来源：

- 已发布页面：投影列始终等于当前 `PUBLISHED` 版本；
- 纯草稿页面：投影列等于最新 `DRAFT` 版本；
- 已发布页面存在新草稿时：投影列不随草稿变化，避免旧 API 提前暴露未发布内容；
- 发布时在同一事务内同步投影列。

### 8.3 Migration 编号

- V48 当前尚未合并；P018 不预先声明 V49 永久可用，实施时按合入时下一个可用编号登记到 `docs/00-index.md`。
- 建议 Phase 1a 只做页面/版本/章节/受众/引用/缺口/作业核心表与回填；Phase 4 再做 `knowledge_source_document` + 关联表迁移。
- 所有 Migration forward-only，不改 V9/V30 历史文件。

## 9. 分期实施

| 阶段 | 交付 | 退出门禁 |
|---|---|---|
| **Phase 0** | 本 Spec 定稿；PRD/Domain/System Design/OpenAPI/Agent Spec/Quality/Traceability 变更清单；2 份 ADR（章节级词法检索优先；LLM 只产草稿）；Migration 编号登记 | 独立 Spec Review + Coding Readiness + 负责人确认 D1～D8 + 明确实施授权 |
| **Phase 1a** | 核心表 Migration、存量回填、`SectionSplitter`、`KnowledgeRetrievalService` 门面、兼容 facade、RLS/复合外键测试 | 行为不变；Java 集成测试覆盖 RLS/回填/状态机；无前端/Agent 行为变化 |
| **Phase 1b** | 客服 `knowledge-search` 章节响应、`usedSectionIds` 校验、`sources` 精确化、`cs-answer-v1` 升级 | 客服回归 + TEST-AGENT-002 扩充；无依据/未知引用/内部知识泄漏测试通过；≥100 条检索评测基线 |
| **Phase 2** | Wiki 工作台、版本/Diff/审核/发布/回滚、缺口、检索沙盒 | Web Vitest + Playwright E2E；负责人视觉验收 |
| **Phase 3** | 员工助手知识工具、维修 `REPAIR`、追缴 `COLLECTION`、角色/外发 scope、T10 收口 | 多 Agent 越权与 L2/L3 边界回归；固定 Eval；目录 digest 兼容 |
| **Phase 4** | `KNOWLEDGE_CURATOR`、文档拆页、存量重组、缺口转 FAQ、变更 Diff、来源文档 1:N 迁移；可选 `KnowledgeEmbeddingPort` | 端到端人工验收；全量 `verify` + `verify:security`；评测证明是否需要向量检索 |

## 10. 验收与测试

| 维度 | 验收标准 |
|---|---|
| 客服依据 | 自动回答 100% 至少引用一个 PUBLISHED section；引用必须来自本次检索；snippet 为 section 子串；无 `STRONG` 证据转人工 |
| 不编造 | 无依据编造率 0；未知 `sectionId`、空引用、内部页面泄漏均拒答 |
| 隔离 | 跨 Tenant/Community/受众泄漏 0；CS 不能检索内部页面；员工助手不越角色 |
| 版本 | 已发布版本不可变；每页至多一个 PUBLISHED；发布/停用/回滚/禁用状态机测试通过 |
| 检索质量 | ≥100 条标注问题集：Recall@5、Precision@1/MRR、无答案识别率；阈值在 Phase 1b 前由负责人确认 |
| 回答忠实度 | 回答只使用引用 section；不引入未引用数字/日期/承诺 |
| 员工助手 | 工具目录 v5/v6 原子升级；角色过滤、外发 scope、历史 digest 兼容 |
| 维修/追缴 | L3 安全规则不被 Wiki 覆盖；L2 审批边界不变；越权工具调用 0 |
| 性能 | 检索 P95 在既定 NFR 预算内；不因全表扫描拖慢客服 Run |
| 人工验收 | ROLE-001 完成“导入/编辑 → 生成草稿 → 审核 → 发布 → 客服带引用回答”闭环 |

## 11. 风险

1. **V30 1:1 来源模型**：不先解决就做 `SPLIT_IMPORT`，必然在完成事务或 Citation 处返工。
2. **双状态机漂移**：页面状态、版本状态、投影列三者不同步会导致发布/停用不可用；用 I1～I6 和事务测试锁死。
3. **受众语义错误**：员工助手只查 `STAFF` 会让存量 `OWNER` 文章消失；必须使用允许受众集合。
4. **T10/P018 工具重复**：两个 Spec 同时新增 `kb.article.search` 和 `kb.wiki.search` 会造成目录与契约冲突。
5. **目录容量**：当前 `staff-query-tools-v4` 已满 8 个工具，新增工具必须同步提升 Runtime/Java 上限。
6. **pg_trgm 运维依赖**：目标镜像/迁移角色权限未验证前，不要把向量或扩展作为唯一召回路径。
7. **LLM 引用幻觉**：`citation.quote` 必须做来源子串核验；否则 LLM 会生成看似合理但不可追溯的依据。
8. **PII 进入 Wiki**：缺口样本、会话来源、导入文档都可能带个人信息；强标识符自动拦截，姓名类人工确认。

## 12. 开放决策（Phase 0 需负责人确认）

| 编号 | 决策 | 建议 |
|---|---|---|
| D1 | V30 导入来源 1:N 采用哪种模型 | **A：`knowledge_source_document` + `knowledge_article_source_link`**；Phase 4 迁移，Phase 1 保留旧 1:1 |
| D2 | 哪些字段必须版本化 | `title/summary/aliases/category/content_md` 全部版本化；页面只留身份/运营/受众元数据 |
| D3 | 员工助手可见受众 | `OWNER + STAFF`；`STAFF` 按 `allowed_roles` 收窄；不能只查 `STAFF` |
| D4 | T10 与 P018 的工具归属/目录版本 | 先定一个工具 ID；T10 先落地则扩展 `kb.article.search`，否则 T10 只保留 dashboard；版本 v5/v6 按合入顺序 |
| D5 | 是否启用 pg_trgm | 先验证镜像与迁移角色权限；不可用则纯 Java 召回 + 打分，不阻塞 Phase 1 |
| D6 | 策展模型/用途 | 默认 `deepseek-flash`，purpose `KNOWLEDGE_CURATION`；大文档按配置切换 Pro，需网关绑定与外发 scope |
| D7 | 90 天清理后的 Citation | 永久保留来源元数据 + `quote` + `source_ref_text`；标注“原件已归档清理” |
| D8 | 向量检索引入阈值 | ≥100 条评测集上 Recall@5 ≥90%、Precision@1 ≥85%、回答忠实度 100% 仍不达标时才引入 |

## 13. 文档传播清单（Phase 0）

- `docs/02-v1-prd.md`：知识页面/版本/受众/引用语义，FR-CS-001/005 增补与 AC。
- `docs/03-product-design.md`：Wiki 工作台、审核/版本/缺口/沙盒页面与状态。
- `docs/04-domain-model.md`：ENTITY-KB-001 扩展、新实体、STATE-KB-001 版本状态机。
- `docs/05-system-design.md`：knowledge 模块、检索门面、策展任务、存储/RLS/索引。
- `docs/06-api-contract.yaml`：管理端版本/审核/缺口 API；内部检索响应新增字段；旧接口兼容说明。
- `docs/07-ai-agent-spec.md`：客服/员工助手/维修/追缴的知识工具、Prompt、权限、Eval。
- `docs/08-quality-spec.md`：TEST-KB/TEST-AGENT 新用例、RLS/受众隔离、检索质量、性能。
- `docs/traceability-matrix.md`：需求覆盖。
- `docs/00-index.md` / `docs/CURRENT.md`：Phase 0 立项与 Migration 编号登记。
- `CHANGELOG.md`：仅在用户可见变化交付后更新。

## 14. 修订记录

- 2026-11-25：创建 P018 Draft Spec v0.1.0，整合 LLM Wiki 方案与评审修正（V30 1:N、版本化边界、双状态机、受众集合、T10 工具归属、员工助手安全链路）。
