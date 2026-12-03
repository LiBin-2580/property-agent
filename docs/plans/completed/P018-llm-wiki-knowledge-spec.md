---
title: P018 LLM Wiki 知识库与多 Agent 检索改造
status: Archived
version: 1.0.0
owner: 项目负责人
reviewers:
  - 独立只读 Spec Review（docs/reviews/P018/design-review.md，差量复审 PASS）
created_at: 2026-11-25
last_updated: 2026-11-27
plan_id: P018
governing_document: docs/PLANS.md
related_documents:
  - docs/decisions/ADR-024-llm-native-wiki-two-step-retrieval.md
  - docs/decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md
  - docs/reviews/P018/design-review.md
  - docs/plans/completed/P017-T10-ops-dashboard-knowledge-spec.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P018 LLM Wiki 知识库与多 Agent 检索改造

> **状态：Active（v1.0.0，2026-11-26 Phase 0 定稿）。** 独立 Level C Spec Review 与差量复审已 PASS（[design-review.md](../../reviews/P018/design-review.md)），Active 文档与 OpenAPI 传播已完成，达成 **Coding Ready**；代码、Migration 与测试实施须待负责人明确授予 Phase 1 实施授权后启动。

## 0. 结论摘要

1. **LLM 原生 Wiki 范式（替代 SQL 全文/LIKE 检索）**：以 **LLM 为底座维护结构化 Wiki 知识体系**（紧凑 Wiki 目录 Index + 结构化 Markdown 知识页 + 章节 + 页面链接 + 来源引用），运行时由 **LLM 按 Wiki 目录主动检索并调用知识**，优先打通 **客服 Agent（`AGENT-001`）** 回答业主咨询；同时完整保留手工新增/编辑/导入/发布等基础文档管理能力。
2. **PostgreSQL + FORCE RLS 唯一存储底座，零数据库扩展依赖**：所有知识页、内容修订版、章节、链接与目录摘要均托管在 PostgreSQL 双域隔离表中（不落盘本地 `.md` 文件库），**Phase 1 不引入 `pg_trgm`、不引入向量库/embedding**；仅在真实评测集证明两步目录导航仍无法达标（`Recall@3 < 90%` 或 `Precision@1 < 85%`）时另行立项评估向量层（见 `ADR-024`）。
3. **受控两步式 LLM Wiki 导航（客服核心检索链路）**：Step 1 由 SQL + FORCE RLS 严格筛出本小区 `PUBLISHED + OWNER` 知识页构成紧凑 Wiki Index，交 `deepseek-flash`（`thinking: disabled`、`attempt_timeout=8.0s`、`max_retries=0`）一次性选出 0～3 个候选页或 `NO_MATCH`；Step 2 由 Java 拉取候选页 `PUBLISHED` 章节（总量硬上限 ≤12,000 字，及最多 1 跳 `ACTIVE` 且同域同受众的 `SUPERSEDES`/`PREREQUISITE` 摘要提示），交回答模型生成带引用回复。单小区 `OWNER` 页面超出预算（>150 页或 >6000 token）时切换两级目录（`CATEGORIES` → `CATEGORY_PAGES`），不回退 SQL LIKE。
4. **3 层防幻觉、TOCTOU 闭环与端侧裁剪**：Step 1 `NO_MATCH` 直接转人工；Step 2 回答模型显式判定 `evidenceSufficiency: SUFFICIENT | INSUFFICIENT` 并返回 `usedSectionIds`；Python 校验 `usedSectionIds` 非空且属本次下发章节、由系统从真实章节原样构造 `sources[].snippet`；Java `reply-message` 在 `IdempotentCommand` 前强制校验 `CUSTOMER_SERVICE + ANSWER` 必含非空 `sources` 且每条 `sectionId` 仍归属当前双域、`PUBLISHED` 与 `OWNER`，不通过返回 `409 KNOWLEDGE_EVIDENCE_INVALID` 并由 `customerservice/graph.py` 条件边路由至 `create_work_item` 转人工；业主端响应经 `ConversationResponseAssembler.ownerMessage()` 裁剪内部 `versionId/sectionId`。
5. **LLM 编译维护只产待审修订版，手工草稿允许经理直发**：`KNOWLEDGE_CURATOR` 通过 Java 后台 Worker（90 秒可续约租约）分块调用独立 serviceAuth 接口 `POST /internal/runtime/knowledge/curate-chunk`（60 秒超时、独立限流/熔断与独立 `curation_templates.py`），结合新来源与当前 Wiki Index 生成 `IN_REVIEW` 提案并整作业原子落库；支持逐页独立审核发布、遇已有活跃工作修订版标 `CONFLICT_SKIPPED` 不覆盖；经理（`ROLE-001`）手工草稿允许直接 `DRAFT → PUBLISHED`（见 `ADR-025`）。
6. **V30 单一归口 1:N 切换与外发门禁落地**：Phase 1 保留 `POST /api/v1/knowledge/documents/import` 兼容 `AC-049`，新增 `POST /api/v1/knowledge/curation-sources` 复用 V30 解析；`knowledge_source_document` 作为唯一原件清理权威（90 天同步删 MinIO 原件并将 `extracted_text` 置 `NULL`），回填存量 `knowledge_article_source` 并冻结旧表；新增 `knowledge_outbound_setting` 表与 `ROLE-001` 配置接口落实小区级外发开关（默认关闭，双点 fail-closed `403 EXTERNAL_SEND_DISABLED`）。
7. **清晰领域术语、安全收口与 3 期交付**：统一使用 **知识页 / 内容修订版（Revision）/ 章节（Section）/ 乐观锁版本（Lock Version）**；Phase 1 下线旧 `/internal/agent-tools/knowledge-search` 消除跨受众旁路，同步收紧管理端 `ROLE-002/003` 人工读接口与制度对照，并复用既有 `P017-T10` 的 `kb.article.search`（`staff-query-tools-v6`）；按 Phase 1（核心闭环 MVP）→ Phase 2（完整工作台）→ Phase 3（多 Agent 与批量维护）交付。

## 1. 领域术语约定（Canonical Vocabulary）

本节在 Phase 0 同步传播至 `docs/04-domain-model.md`，作为文档、API 说明与代码评审的统一语言：

| 规范术语 | 英文 / 底层载体 | 精确定义 | 避免混用 |
|---|---|---|---|
| **知识页** | Knowledge Page（底层兼容表 `knowledge_article`） | 一条独立主题知识的长期身份、路由标识（`slug`）、受众与运营元数据 | 扁平文章、普通文档 |
| **内容修订版** | Revision（表 `knowledge_article_version`，序号 `version_no` / 语义 `revisionNo`） | 知识页在某一时刻的不可变内容快照（标题、摘要、别名、分类、Markdown 正文与章节集合） | 简称“版本”（易与乐观锁混淆） |
| **章节** | Section（表 `knowledge_section`） | 按确定性规则从修订版 Markdown 切分出的最小检索、引用与核验单元 | 片段、chunk |
| **乐观锁版本** | Lock Version（字段 `knowledge_article.version`） | 仅用于页面级并发控制与制度对照（`compare`）来源一致性校验的递增整数 | 内容版本、version（不加限定） |
| **Wiki 目录** | Wiki Index | 按当前调用方 `WikiScope` 由 SQL + FORCE RLS 装配的紧凑页面目录（`pageId/title/pageType/summary/aliases/headings`），供 LLM 导航选页与编译查重 | 全文索引、向量索引 |
| **编译提案** | Curation Proposal（`knowledge_curation_job` 产出） | `KNOWLEDGE_CURATOR` 结合新来源与当前 Wiki Index 生成的结构化草稿集合（新建页、已有页修订、提案链接与来源引用），供 `ROLE-001` 逐页审核 | 自动发布结果 |

## 2. 背景与已核实代码事实（2026-11-26 基线）

| 事实 | 代码/文档证据 |
|---|---|
| 现有知识为扁平文章：标题 + 纯文本正文 + 分类 + `DRAFT/PUBLISHED/DISABLED`，双域 FORCE RLS；`V30` 已补充 `uq_kb_article_tenant_community_id UNIQUE (tenant_id, community_id, id)` | `V9__knowledge_articles.sql`、`V30__knowledge_document_import.sql` |
| 现有 `POST /api/v1/knowledge/documents/import` 原子创建 1 篇 `DRAFT` 文章 + 1 行 `knowledge_article_source`（`UNIQUE(article_id)`）；`DocumentImportCredentialRepository.successSourceVisible()` 与 `DocumentImportMaintenanceService` 90 天 MinIO 清理当前均绑定 `knowledge_article_source` | `KnowledgeDocumentImportApplicationService.java`、`DocumentImportCredentialRepository.java`、`DocumentImportMaintenanceService.java`、`docs/05-system-design.md §11.3` |
| 旧假设 2 现状：编辑 `PUBLISHED` 文章直接退回 `DRAFT` 并清空 `publishedAt/publishedBy`；`KnowledgeArticle.version` 标有 MyBatis-Plus `@Version`；`KnowledgeComparisonService` 依赖 `article.version` 校验 `409 KNOWLEDGE_SOURCE_CHANGED` | `KnowledgeArticle.java:37-38`、`KnowledgeArticleApplicationService.java:82-87`、`KnowledgeComparisonService.java:45-62` |
| 管理端人工读接口目前允许 `ROLE-001/002/003` 读取本小区全部条目（含草稿）；`KnowledgeArticleApplicationService` 尚未按活角色查询过滤（`KnowledgeComparisonService` 已使用 `InternalAccountQueryService.findActiveRolesInScope`） | `SecurityConfig.java:141-146`、`KnowledgeArticleController.java:57-141`、`KnowledgeComparisonService.java:64-74` |
| `ToolWhitelist` 中 `knowledge-search` 当前 `allowedAgentTypes = Set.of()`；`customerservice/graph.py` 存在无条件边 `reply_message → finalize`；`AgentReplyRequest.sources` 当前为 `List<Map<String, String>>`；`MessageSendService` 与 `ConversationResponseAssembler` 各有一份 `parseSources()` 且业主端与管理端共用 `message()` | `ToolWhitelist.java:40`、`AgentToolController.java:184-253, 701`、`MessageSendService.java:431-450`、`ConversationResponseAssembler.java:24-82`、`customerservice/graph.py:154-155` |
| **P017-T10 已合入本分支并 Active**：目录已为 **`staff-query-tools-v6`**（13 工具，Python `max_length=16`）；`kb.article.search` 已上线（仅 `ROLE-001`），T10 D6 约定 P018 复用扩展 `kb.article.search` | `config/staff_tool_catalog.json`、`StaffToolCatalog.java`、`StaffFinanceToolController.java:839-867`、`P017-T10-ops-dashboard-knowledge-spec.md` |
| `ModelGatewayClient._post()` 硬编码 `timeout=self._timeout`（`15.0s`）；`new_assistant_model_policy()` 共享 `_assistant_bucket`；`staff_templates.py` 参与 P017 `deployment_proof` AST 哈希；`RunQuotaTracker` 尚未在 `RuntimeService` 实例化；Java ↔ Runtime 无 Run 结束回调（仅轮询 `GET /internal/runtime/runs/{runId}`） | `model_gateway/client.py:139-141, 282`、`model_gateway/policy.py:131`、`model_gateway/deployment.py:71-108`、`runtime/service.py:72`、`AgentRunDispatcher.java` |
| 数据库镜像为 `postgres:18.4`，无 `pg_trgm` / `pgvector`；最新已跟踪 Migration 为 `V48__assistant_query_loop_roles.sql`，下一可用编号从 **`V49`** 起按合入顺序登记 | `infra/compose/docker-compose.yml`、`V48__assistant_query_loop_roles.sql` |

## 3. 目标与非目标

### 3.1 目标

1. **LLM 维护的 Wiki 知识体系**：经理通过导入 PDF/DOCX、粘贴制度文本或手工编辑，由 `KNOWLEDGE_CURATOR` 结合当前小区 Wiki Index 编译生成结构化知识页、修订版、摘要/别名、提案链接与来源引用，经 `ROLE-001` 逐页审核发布；手工增删改发同步完整可用。
2. **客服 LLM 主动检索与严格引用（第一优先）**：客服 Agent（`AGENT-001`）通过受控两步 LLM Wiki 导航调用已发布 `OWNER` 知识页章节并给出可追溯引用；无依据、依据不足或 TOCTOU 复核失败时转人工并幂等记录脱敏缺口。
3. **严格租户/小区/受众隔离**：所有 Wiki Index 装配、章节读取、管理端人工读接口与引用复核均在 SQL 层与 FORCE RLS 下强制执行，不依赖模型或前端。
4. **演进至多 Agent 共享底座**：Phase 2 完善管理端 Wiki 工作台体验；Phase 3 将同一 Wiki 底座扩展到员工助手（升级 `kb.article.search`）、维修 Agent（`REPAIR`）与追缴 Agent（`COLLECTION`），不破坏既定 L2/L3 硬边界。

### 3.2 非目标（V1 明确不做）

- 不让 LLM 直接发布、停用或覆盖任何已发布修订版与人工未发布草稿。
- 不把实时账单、欠费金额、工单状态、审批/审计记录等动态业务事实复制进 Wiki；继续走业务工具。
- 不引入外部 Wiki 服务（Outline/BookStack/Wiki.js 等），也不采用本地磁盘 `.md` 文件库作为事实来源。
- Phase 1 不安装 `pg_trgm`、不引入 `pgvector`/embedding，也不采用开放式无界 ReAct 检索循环。
- 不在 V1 做运行时多跳图谱检索（仅支持 1 跳 `ACTIVE` 的 `SUPERSEDES`/`PREREQUISITE` 摘要提示）。
- 不改变维修 L3 硬规则、追缴 L2 审批边界、客服接管/暂停门禁；继续单 Tenant 单小区。

## 4. 数据模型与状态机

不另起 `wiki_*` 平行模块，在现有 `knowledge` 模块内扩展。按 `ADR-009 #8`：所有新表强制包含 `(tenant_id, community_id)` 双域列、`ENABLE + FORCE ROW LEVEL SECURITY`，**全部唯一索引与跨表外键均包含 `(tenant_id, community_id)` 前缀**。

### 4.1 表清单（Phase 1 一次性落齐核心表与 V30 1:N 切换）

| 表 | 职责 | 关键字段与双域约束 |
|---|---|---|
| `knowledge_article`（扩展） | **知识页**身份与运营元数据 | `slug VARCHAR(128) NOT NULL`（`UNIQUE (tenant_id, community_id, slug)`）、`page_type`（`FAQ/POLICY/SOP/TROUBLESHOOTING/GLOSSARY`）、`owner_id`、`review_due_at`、`status`（`CHECK IN ('DRAFT','PUBLISHED','DISABLED')`）、`version`（**乐观锁版本**）、`published_version_id`；`CHECK ((status = 'PUBLISHED') = (published_version_id IS NOT NULL))`；保留 `title/content/category` 作为旧 API 当前可见投影 |
| `knowledge_article_version` | 不可变**内容修订版** | `id UUID PK`、`tenant_id`、`community_id`、`article_id`、`version_no INT NOT NULL`、`title`、`summary VARCHAR(300)`、`aliases TEXT[]`、`category`、`content_md TEXT NOT NULL`、`headings_json JSONB NOT NULL DEFAULT '[]'`、`content_hash`、`status`（`CHECK IN ('DRAFT','IN_REVIEW','PUBLISHED','SUPERSEDED','REJECTED')`）、`source_kind`（`CHECK IN ('MANUAL','IMPORT','LLM_DRAFT','ROLLBACK')`）、`parent_version_id`、`curation_job_id`、`reviewed_by/at`、`published_by/at`、`reject_reason`；复合外键 `(tenant_id, community_id, article_id) → knowledge_article(tenant_id, community_id, id)`；`UNIQUE (tenant_id, community_id, article_id, version_no)`、`UNIQUE (tenant_id, community_id, article_id, id)`、`UNIQUE (tenant_id, community_id, id)` |
| `knowledge_section` | 最小检索与引用**章节** | `id UUID PK`、`tenant_id`、`community_id`、`version_id`、`ordinal`、`heading`、`heading_path TEXT[]`、`anchor`、`content`、`char_count`、`content_hash`；复合外键 `(tenant_id, community_id, version_id) → knowledge_article_version(tenant_id, community_id, id)`；`UNIQUE (tenant_id, community_id, version_id, anchor)`、`UNIQUE (tenant_id, community_id, version_id, id)` |
| `knowledge_article_audience` | 页面受众与角色限制 | 复合主键 `(tenant_id, community_id, article_id, audience)`；`audience CHECK IN ('OWNER','STAFF','REPAIR','COLLECTION')`；`allowed_roles TEXT[]`；**`CHECK (audience = 'STAFF' OR allowed_roles IS NULL)`**（当 `audience='STAFF'` 且 `allowed_roles IS NULL` 或 `'{}'` 时，**默认拒绝 `ROLE-002/003`，仅 `ROLE-001` 可见**）；复合外键至 `knowledge_article` |
| `knowledge_link` | 页面关系（含提案生命周期） | `id UUID PK`、`tenant_id`、`community_id`、`from_article_id`、`to_article_id`、`relation`（`RELATED/PREREQUISITE/SUPERSEDES/SEE_ALSO`）、`status`（`CHECK IN ('PROPOSED','ACTIVE','REJECTED')`，默认 `ACTIVE`）、`curation_job_id`、`label`；双端复合外键至 `knowledge_article`；`CHECK (from_article_id <> to_article_id)`；`UNIQUE (tenant_id, community_id, from_article_id, to_article_id, relation)`。**方向锁定**：`SUPERSEDES` 为“新页 `from` → 被替代旧页 `to`”；`PREREQUISITE` 为“当前页 `from` → 前置背景页 `to`” |
| `knowledge_citation` | 来源引用与核验 | `id UUID PK`、`tenant_id`、`community_id`、`version_id`、`section_id`（可空）、`source_type`（`IMPORT_DOCUMENT/ARTICLE/POLICY_REF/CONVERSATION_REDACTED`）、`source_ref_id`、`source_ref_text`、`locator`、`quote`、`verified BOOLEAN NOT NULL DEFAULT FALSE`；复合外键 `(tenant_id, community_id, version_id) → knowledge_article_version`；当 `section_id IS NOT NULL` 时经复合外键 `(tenant_id, community_id, version_id, section_id) → knowledge_section(tenant_id, community_id, version_id, id)` 约束同修订版同域；`source_archived` 状态在读取时由 `LEFT JOIN knowledge_source_document` 的 `cleanup_status = 'DELETED'` 派生（单一事实源，不冗余维护） |
| `knowledge_source_document` | 1 份导入/原始文本（V30 1:N 单一清理权威） | `id UUID PK`、`tenant_id`、`community_id`、`import_claim_token UUID`（`text` 可空）、`source_format`（`pdf/docx/text`）、`file_sha256`、`file_size_bytes`、`object_key`（`text` 可空）、**`extracted_text TEXT`**（仅存 V30 安全解析校验后的纯文本，≤100,000 字符；**90 天原件清理删除 MinIO 二进制时同事务置 `NULL`**）、`imported_by/at`、`original_expires_at`（`text` 可空）、`cleanup_status`（`PENDING/DELETED/NOT_APPLICABLE`）、`cleanup_attempts`、`cleanup_next_attempt_at`；`CHECK (source_format = 'text' OR (import_claim_token IS NOT NULL AND object_key IS NOT NULL AND original_expires_at IS NOT NULL))`；`UNIQUE (tenant_id, community_id, id)`；部分索引 `idx_kb_src_doc_cleanup` 供 `DocumentImportMaintenanceService` 单一归口清理 |
| `knowledge_article_source_link` | 来源文档 ↔ 知识页（1:N） | 复合主键 `(tenant_id, community_id, source_document_id, article_id)`、`locator_hint`；复合外键分别引用 `knowledge_source_document(tenant_id, community_id, id)` 与 `knowledge_article(tenant_id, community_id, id)`；替代 `knowledge_article_source` 的 1:1 `UNIQUE(article_id)` 语义 |
| `knowledge_outbound_setting` | 小区级外发安全开关 | 复合主键 `(tenant_id, community_id)`、`curation_outbound_enabled BOOLEAN NOT NULL DEFAULT FALSE`、`internal_wiki_outbound_enabled BOOLEAN NOT NULL DEFAULT FALSE`、`version BIGINT NOT NULL DEFAULT 0`、`updated_by`、`updated_at`；FORCE RLS |
| `knowledge_curation_job` | LLM 编译/策展作业 | `id UUID PK`、`tenant_id`、`community_id`、`idem_key`（`UNIQUE (tenant_id, community_id, idem_key)`）、`job_type`（`COMPILE_IMPORT/COMPILE_TEXT/ENRICH_LEGACY/GAP_TO_FAQ/REORGANIZE/REFRESH_DIFF`）、`status`（`QUEUED/RUNNING/SUCCEEDED/FAILED`）、`claim_token`、`claim_expires_at`（90 秒可续约租约）、`source_type/id`、`model_id`、`model_config_revision`、`prompt_version`、`proposal_summary_json`（含逐页结果与 `CONFLICT_SKIPPED` 记录）、`error_code`、`created_by` |
| `knowledge_gap` + `knowledge_gap_occurrence` | 未命中问题闭环与严格每 Run 幂等 | `knowledge_gap`：`UNIQUE (tenant_id, community_id, audience, fingerprint)`、`sample_question_redacted`、`agent_type`、`audience`、`occurrence_count`、`last_seen_at`、`status`（`OPEN/RESOLVED/IGNORED/ARCHIVED`）、`resolved_article_id`、`archived_at`；**`knowledge_gap_occurrence`**：`UNIQUE (tenant_id, community_id, agent_run_id)` + 复合外键至 `knowledge_gap`，确保并发交错重试下绝不重复累加 `occurrence_count` |

> **兼容 `slug` 生成规则**：通过旧 `createKnowledgeArticle` / `importKnowledgeDocument` 未显式传 `slug` 时，由服务端确定性生成 `page-<uuid 前 12 位>`（或标题规范化转写 + 冲突序号后缀），并在 `(tenant_id, community_id, slug)` 下保证唯一。

### 4.2 状态机、完整转移表与不变量（I1～I9）

- **知识页级**：`DRAFT → PUBLISHED → DISABLED`，`DISABLED → PUBLISHED` 必须通过产生并发布新修订版完成。
- **内容修订版级**：
  - `ROLE-001` 手工草稿（`source_kind IN ('MANUAL','IMPORT','ROLLBACK')`）：允许 **`DRAFT → PUBLISHED`** 直接发布，也可按需走 `DRAFT → IN_REVIEW → PUBLISHED`。
  - LLM 生成草稿（`source_kind = 'LLM_DRAFT'`，及未来非经理投稿）：**强制 `IN_REVIEW → PUBLISHED`**（禁止跳过审核直发），须通过服务端引用核验；退回置 `REJECTED`，`REJECTED` 不可直接发布。

#### 核心写操作状态转移表

| 操作 | 页面当前状态 | 活跃工作修订版现状 | 明确行为与错误码 |
|---|---|---|---|
| `updateKnowledgeArticle`（兼容编辑） | `DRAFT` | `DRAFT` | 更新该 `DRAFT` 修订版与章节，同步旧投影列 |
| `updateKnowledgeArticle`（兼容编辑） | `PUBLISHED` | 无 或 `DRAFT` | 创建或更新唯一 `DRAFT` 修订版；**旧 `PUBLISHED` 修订版、页面 `status`、投影列与 `Lock Version` 均不变**（显式替代旧假设 2） |
| `updateKnowledgeArticle`（兼容编辑） | `DRAFT` / `PUBLISHED` / `DISABLED` | `IN_REVIEW` | 拒绝 **`409 WORKING_REVISION_IN_REVIEW`**，引导使用待审修订版编辑或退回接口 |
| `updateKnowledgeArticle`（兼容编辑） | `DISABLED` | 无 或 `DRAFT` | 创建或更新唯一 `DRAFT` 修订版，页面保持 `DISABLED` 直到发布 |
| `editReviewRevision`（审核页微调） | 任意 | `IN_REVIEW` | 仅 `ROLE-001` 原地修订 `IN_REVIEW` 内容；**保留 `IN_REVIEW` 与 `source_kind='LLM_DRAFT'`**，重跑确定性切分、引用落地核验与 PII/动态事实扫描 |
| `discardWorkingRevision`（丢弃草稿/退回） | `PUBLISHED` / `DISABLED` | `DRAFT` / `IN_REVIEW` | 将工作修订版置 `REJECTED`（`reject_reason = 'DISCARDED_BY_MANAGER'` 或经理退回原因），释放 I2 槽位；不改 `Lock Version` |
| `discardWorkingRevision` | `DRAFT`（从未发布） | `DRAFT` / `IN_REVIEW` | 若该页无历史发布版本且仅此唯一草稿，拒绝 **`409 CANNOT_DISCARD_ONLY_DRAFT`**（防止 0 修订版孤儿页） |
| `publishKnowledgeArticle` | `DRAFT` / `PUBLISHED` / `DISABLED` | 存在 `DRAFT`（`MANUAL/IMPORT/ROLLBACK`） | 按 I5 原子发布该修订版并同步投影列 |
| `publishKnowledgeArticle` / `approveRevision` | `DRAFT` / `PUBLISHED` / `DISABLED` | 存在 `IN_REVIEW`（`LLM_DRAFT`） | 仅允许显式审核批准入口触发；若存在 `verified=false` 引用且未提供带原因的显式人工覆写，Java 服务端拒绝 **`409 UNVERIFIED_CITATION`**；通过后按 I5 发布并将该页关联 `PROPOSED` 链接（对端已 `PUBLISHED`）转 `ACTIVE` |
| `publishKnowledgeArticle` | `DISABLED` | **无**活跃工作修订版 | 为兼容 `STATE-KB-001`/`TEST-SM-002`，在锁页事务内原子克隆最新 `SUPERSEDED` 修订版为 `version_no + 1`（`source_kind='MANUAL'`）并按 I5 发布 |
| `publishKnowledgeArticle` | `PUBLISHED` | **无**活跃工作修订版 | 返回 **`409 STATE_CONFLICT`** |
| `disableKnowledgeArticle`（I6） | `PUBLISHED` | 无 或 存在 `DRAFT`/`IN_REVIEW` | 锁页 → 当前 `PUBLISHED` 修订版置 `SUPERSEDED` → **若同时存在活跃工作修订版，将其置 `REJECTED`（`reject_reason='ARTICLE_DISABLED'`）防止后续误发未完成草稿** → `published_version_id = NULL` → `status='DISABLED'` → 递增 `Lock Version` → 写事件与审计 |

#### 数据库约束与事务不变量（I1～I9）

1. **I1 每页至多 1 个 `PUBLISHED` 修订版**：部分唯一索引 `UNIQUE (tenant_id, community_id, article_id) WHERE status = 'PUBLISHED'`。
2. **I2 每页至多 1 个活跃工作修订版**：部分唯一索引 `UNIQUE (tenant_id, community_id, article_id) WHERE status IN ('DRAFT','IN_REVIEW')`。LLM 编译提案遇已有活跃工作修订版时标 `CONFLICT_SKIPPED`，绝不覆盖。
3. **I3 页面发布态一致**：`knowledge_article` 表级 `CHECK ((status = 'PUBLISHED') = (published_version_id IS NOT NULL))`，配合 I5/I6 固定事务顺序保证 `published_version_id` 必指向 `PUBLISHED` 修订版。
4. **I4 修订版归属一致**：`knowledge_article` 复合外键 `(tenant_id, community_id, id, published_version_id) REFERENCES knowledge_article_version(tenant_id, community_id, article_id, id)`。
5. **I5 发布事务顺序**：`SELECT ... FOR UPDATE` 锁知识页 → 旧 `PUBLISHED` 修订版置 `SUPERSEDED` → 新修订版置 `PUBLISHED` → 更新 `published_version_id`、投影列与 `status='PUBLISHED'` → 递增 `Lock Version` → 写事件与 `AuditEvent`。
6. **I6 停用事务顺序**：按上表 `disableKnowledgeArticle` 顺序在同一事务原子提交。
7. **I7 已发布/已替代修订版不可变**：数据库层在 `knowledge_article_version` 上挂 **`BEFORE UPDATE` 触发器**，禁止修改 `OLD.status IN ('PUBLISHED','SUPERSEDED')` 行的内容列（`title/summary/aliases/category/content_md/headings_json/content_hash`），仅允许合法状态跃迁 `PUBLISHED → SUPERSEDED`。
8. **I8 工作草稿不扰动 `Lock Version`**：新增/编辑/提审/退回工作修订版仅写 `knowledge_article_version`（**严禁调用 `articleMapper.updateById()`**，因 MyBatis-Plus `@Version` 会自动递增 `knowledge_article.version`），仅页面元数据变更、发布切换与停用递增，保护 `KnowledgeComparisonService` 不误报 409。
9. **I9 受众扩大受控**：修改 `knowledge_article_audience`（尤其是向 `OWNER` 开放或放宽 `STAFF.allowed_roles`）仅限 `ROLE-001`、前端二次确认并强制写含 `before/after` 差量的 `AuditEvent`；移除 `OWNER` 后立即从客服 Wiki Index 消失并被 `reply-message` TOCTOU 复核拦下。

### 4.3 确定性章节切分、存量回填与默认受众

- **`SectionSplitter`（纯确定性，不调 LLM）**：按 Markdown `H1/H2/H3` 切分，维护 `heading_path` 与同修订版唯一 `anchor`，同步提取 H2 标题写入 `headings_json`；无标题存量纯文本超 800 字按空行/自然段聚合切分为 300～800 字子块。
- **存量平滑回填（Phase 1 Migration，100% 确定性，零 LLM 调用）**：
  - 原 `PUBLISHED` → `version_no = 1`（`PUBLISHED`），受众默认 **`OWNER`**，自动截取正文前 ~120 字符作为初始 `summary`、`aliases = []`（上线首日目录即用）；
  - 原 `DRAFT` → `version_no = 1`（`DRAFT`），`published_version_id = NULL`，受众默认 **`STAFF`（`allowed_roles = NULL`，仅 `ROLE-001` 可见，绝不默认暴露 `OWNER`）**；
  - 原 `DISABLED` → `version_no = 1`（`SUPERSEDED`），`published_version_id = NULL`，受众默认 **`STAFF`（`allowed_roles = NULL`）**；
  - 存量 `knowledge_article_source` 全部回填至 `knowledge_source_document` + `knowledge_article_source_link`，`DocumentImportCredentialRepository.successSourceVisible()` 与 `DocumentImportMaintenanceService` 90 天清理单一归口至 `knowledge_source_document`（冻结旧 `knowledge_article_source` 不再写入）。
- **新建页默认受众规则**：
  - 兼容 `POST /api/v1/knowledge/articles` 与 `POST /api/v1/knowledge/documents/import` 未指定受众时默认 **`STAFF`（`allowed_roles = NULL`，仅经理可见）**；向 `OWNER` 开放或配置 `STAFF.allowed_roles` 须由 `ROLE-001` 显式勾选（向 `OWNER` 开放触发 I9 二次确认）。
  - `KNOWLEDGE_CURATOR` 新建提案页默认建议受众标记在提案中，落库默认 `STAFF（allowed_roles = NULL）`，若提案建议 `OWNER`，必须在 `ROLE-001` 批准时经 I9 显式确认方写入 `OWNER`。

## 5. LLM Wiki 检索与防幻觉契约

### 5.1 受众可见性与管理端读隔离矩阵（服务端推导，禁止请求体传入）

禁止任何检索或内部工具请求体携带 `tenantId/communityId/audience/status/role/agentType`。所有路径均通过服务端 `WikiScope(tenantId, communityId, allowedAudiences, activeStaffRoles, callerType)` 强制过滤：

| 消费方 | 入口与白名单 | 可见已发布受众与活角色规则 | 边界与错误码 |
|---|---|---|---|
| **客服 `AGENT-001`**（Phase 1） | `/internal/agent-tools/wiki-index` + `/internal/agent-tools/wiki-read-pages`（`ToolWhitelist` 显式 **`Set.of("CUSTOMER_SERVICE")`**；Phase 1 下线旧 `knowledge-search`） | 仅 `{OWNER}` | 3 层硬门禁；TOCTOU 失败返 `409 KNOWLEDGE_EVIDENCE_INVALID` 并路由转人工 |
| **管理端人工读与制度对照**（Phase 1 收紧） | `GET /api/v1/knowledge/articles*`、`/compare*` | 先经 `InternalAccountQueryService.findActiveRolesInScope` 查库活角色取并集：含 **`ROLE-001`** → 可见本小区全部页与草稿；仅 **`ROLE-002/003`** → 仅可见 `PUBLISHED` 且受众为 `OWNER` 或 `STAFF` 且 `allowed_roles` 包含自身任一活角色的页 | `ROLE-002/003` 查询 `?status=DRAFT\|DISABLED` 返回 `200` 空列表；访问无权或草稿详情/`compare` 返回 **`404`**（隐藏目标存在性，与既有 `KnowledgeComparisonService` 一致） |
| **员工助手**（Phase 1 兼容，Phase 3 升级） | `/internal/agent-tools/staff-query/kb.article.search`（复用 T10 工具 ID） | `KnowledgeSearchService.searchPublished` 改为强制接收 `WikiScope`：`ROLE-001` 传入 `{OWNER, STAFF, REPAIR, COLLECTION}`；Phase 3 评估向 `ROLE-002/003` 开放时按 `{OWNER}` + 活角色匹配 `STAFF.allowed_roles` | 必须标注“内部知识/修订版/非实时业务数据”，不得替代财务/审计/审批查询 |
| **维修 `AGENT-002`**（Phase 3） | `wiki-index` + `wiki-read-pages`（Phase 3 白名单扩展 `WORK_ORDER`） | 仅 `{REPAIR}` | 2～3 秒软超时静默降级；永不覆盖 L3 安全硬规则 |
| **追缴 `AGENT-003`**（Phase 3） | `wiki-index` + `wiki-read-pages`（Phase 3 白名单扩展 `COLLECTION`） | 仅 `{COLLECTION}` | 2～3 秒软超时静默降级；不承诺减免/分期、不改账单、L2 不变 |

### 5.2 客服受控两步式 LLM Wiki 导航与工具契约（Phase 1 核心）

1. **内部工具契约（均受 `X-Agent-Run-Id` + HMAC serviceAuth + FORCE RLS 保护）**：
   - **`POST /internal/agent-tools/wiki-index`**（L1 只读）：
     - 请求：`{ "mode": "FLAT | CATEGORIES | CATEGORY_PAGES", "category": "可选（CATEGORY_PAGES 必填）" }`（`additionalProperties: false`）。
     - 响应：
       - 若本小区当前 `WikiScope` 下 `PUBLISHED` 页数 ≤150 且序列化目录 ≤6000 token（约 12,000 字符），`FLAT` 返回 `{ "mode": "FLAT", "totalPages": N, "pages": [{ "pageId", "title", "pageType", "category", "summary", "aliases", "headings", "supersededByPageId" }] }`；
       - 超出预算时 `FLAT` 自动返回 `{ "mode": "CATEGORIES_REQUIRED", "categories": [{ "category", "pageCount", "sampleTitles" }] }`，由 Runtime 按分类选 1～2 个分类后调用 `CATEGORY_PAGES` 拉取该分类下的页目录（不回退 SQL LIKE）。
     - **目录排序与替代**：不做通用时间新鲜度降权；`supersededByPageId` 仅查询**入向** `knowledge_link(relation='SUPERSEDES', status='ACTIVE')` 且 `from_article_id` 为 `PUBLISHED` 且同 `WikiScope` 的替代页。
   - **`POST /internal/agent-tools/wiki-read-pages`**（L1 只读）：
     - 请求：`{ "pageIds": ["uuid", ...] }`（必填，长度 1～3，去重）。
     - 响应：只返回归属当前双域、`PUBLISHED` 且符合 `WikiScope` 的页面章节，总返回字符硬上限 **12,000 字符**（防止 3 篇超长页撑爆 `input=16000` 与 5 秒工具超时）；对每页存在 `status='ACTIVE'` 且对端 `PUBLISHED` 且同 `WikiScope` 的 `SUPERSEDES`（入向）或 `PREREQUISITE`（出向）链接，最多附带 **1 跳**目标页摘要提示（每条 ≤300 字符）。
2. **Step 1 — 目录导航（`wiki_navigate`）**：
   - `StructuredGateway.chat_structured()` 新增显式 `attempt_timeout` 参数；`wiki_navigate` 固定使用 `deepseek-flash`、`thinking: disabled`、**`attempt_timeout=8.0s`、`max_retries=0`**（避免超时重试翻倍到 16 秒）。
   - 输出 JSON：`{ "matchStatus": "MATCHED | NO_MATCH", "selectedPageIds": ["..."], "reason": "..." }`（最多 3 页）。
   - 若 `NO_MATCH`、超时、报错或返回非法 `pageId` → 直接转人工并带 `knowledgeGapReason: NO_MATCH` 调 `create-work-item`。
3. **Step 2 — 章节作答与 3 层防幻觉硬门禁**：
   - 回答模型（`cs-answer-v2`，`max_retries=0`）输出 JSON：`{ "evidenceSufficiency": "SUFFICIENT | INSUFFICIENT", "content": "...", "usedSectionIds": ["..."] }`。`INSUFFICIENT` → 直接转人工并带 `knowledgeGapReason: INSUFFICIENT`。
   - **Python 侧硬校验**：`usedSectionIds` 必须非空、去重、数量 ≤5、且全部属于 Step 2 实际拉取章节；**`sources[].snippet` 由系统直接从真实章节原文截取（≤300 字，不让 LLM 手写摘录）**；引用格式 `knowledge:{articleId}#{anchor}`。
   - **Java `reply-message` 前置硬复核（在 `IdempotentCommand` 之前执行）**：
     - 当 `ctx.agentType() == "CUSTOMER_SERVICE"` 且 `kind == "ANSWER"` 时，**强制要求 `sources` 非空且每条均含合法 `sectionId`**（`CLARIFY` 追问保持允许空 `sources`）；
     - 复核每个 `sectionId` 归属当前 `(tenant_id, community_id)`、对应修订版等于页面 `published_version_id` 且页面 `status='PUBLISHED'` 且具备 `OWNER` 受众（防 TOCTOU 竞态）；
     - 任一不满足 → **抛出 `409 KNOWLEDGE_EVIDENCE_INVALID`**（不写 `idempotency_record`、不写 `Message`、记 `REJECTED` 审计）。
   - **Python `customerservice/graph.py` 闭环条件边**：将原无条件边 `reply_message → finalize` 改为条件边——`EXECUTED` → `finalize`；`KNOWLEDGE_EVIDENCE_INVALID`（或 `ANSWER` 的其他非暂停/非接管拒绝）→ **`create_work_item` 转人工**；`SKIPPED` / `AGENT_PAUSED` / `HUMAN_TAKEOVER` → `finalize`（绝不重复建人工任务）。
   - **DTO 统一与业主端裁剪**：将 `AgentReplyRequest.sources` 由 `List<Map<String, String>>` 升级为强类型 `AgentReplySource`（含 `reference/title/snippet` 与可选 `versionId/sectionId/anchor/headingPath: List<String>`）；统一 `MessageSendService` 与 `ConversationResponseAssembler` 的 `parseSources()` 实现，拆分 `staffMessage()` 与 `ownerMessage()`，**所有业主端响应强制裁剪内部 `versionId / sectionId`**。
4. **知识缺口（`knowledge_gap`）写入、幂等与上限**：
   - 扩展 `/internal/agent-tools/create-work-item`（仅 `CUSTOMER_SERVICE`）接收可选字段 `knowledgeGapReason: NO_MATCH | INSUFFICIENT`（不依赖不存在的 Run 结束回调，不在只读检索工具内写库）；
   - 在 `create-work-item` 的 `ToolPipeline` 幂等事务内，由 Java 经已验证的 `AgentRun` 源对话绑定读取业主原消息，执行服务端确定性 PII 脱敏（手机号/身份证/房号等强标识符）与归一化 `fingerprint` 计算，写入 **`knowledge_gap_occurrence(tenant_id, community_id, agent_run_id UNIQUE)`** 并原子 upsert `knowledge_gap`（杜绝并发交错重试双计数）；
   - 单小区 `OPEN` 缺口上限 **200 条**（满额时既有指纹继续累加 `occurrence_count`，新指纹不新增并记录运营告警日志直到处理或归档）；每日定时维护任务自动将超 90 天未再触发的 `OPEN` 缺口置 `ARCHIVED`。

### 5.3 多 Agent 扩展（Phase 3）

- **员工助手**：沿用并升级 `kb.article.search`（不新建 `kb.wiki.search`）；同步更新 `StaffToolCatalog`、`config/staff_tool_catalog.json`、`StaffFinanceToolController`、`LoopToolAuthority`、`catalog.py` 与历史 digest 兼容；内部页外发受 `knowledge_outbound_setting.internal_wiki_outbound_enabled` 控制。
- **维修 / 追缴 Agent**：在 `repair/graph.py`（`query_work_order_context` 后）与 `collection/graph.py`（`query_context` 后）插入固定只读 Wiki 检索节点，受众 `{REPAIR}` / `{COLLECTION}`，受 `internal_wiki_outbound_enabled` 控制；**2～3 秒软超时、目录为空或异常均静默跳过知识注入并继续原派单/催缴主流程**，永不覆盖 L3 安全规则或 L2 审批边界。

## 6. LLM 维护 Wiki 知识体系（`KNOWLEDGE_CURATOR`）

### 6.1 编译与维护作业类型与来源入口

| 作业 | 阶段 | 来源入口与输入 | 输出（均落为 `IN_REVIEW` 提案） |
|---|---|---|---|
| `COMPILE_IMPORT` | **Phase 1** | 传入 `sourceDocumentId`（可来自既有 `POST /api/v1/knowledge/documents/import`，或新专用 `POST /api/v1/knowledge/curation-sources` 复用 V30 解析与凭据但不强建空草稿文章）读取 `extracted_text` + **当前小区 Wiki Index** | 新建页草稿 + 已有页更新修订版（含段落 Diff）+ `PROPOSED` 链接 + `citation` 摘录 |
| `COMPILE_TEXT` | **Phase 1** | 经理粘贴的原始政策/通知文本（写入 `knowledge_source_document(source_format='text')`）+ **当前小区 Wiki Index** | 同上 |
| `ENRICH_LEGACY` | **Phase 1** | 存量回填页正文 + 当前 Wiki Index | 摘要、别名、Markdown 章节化与链接提案修订版 |
| `GAP_TO_FAQ` | **Phase 2** | 勾选的脱敏 `knowledge_gap` + 经理要点 + Wiki Index | FAQ 新建页或已有 FAQ 补充修订版 |
| `REORGANIZE` / `REFRESH_DIFF` | **Phase 3** | 多篇存量页 / 到期提醒页 + 新制度文本 + Wiki Index | 拆分/合并重组提案或制度变更段落级 Diff 修订版 |

### 6.2 编排拓扑、逐页审核与 90 天清理

1. **Java Worker + 分块 serviceAuth 编排**：
   - `POST /api/v1/knowledge/curation-jobs` 校验 `ROLE-001`、`knowledge_outbound_setting.curation_outbound_enabled == true`（否则 **`403 EXTERNAL_SEND_DISABLED`**）、`idem_key` 与小区日额度后创建 `QUEUED` 作业并返回 **`202 Accepted`**（符合 System Design §12）；
   - Java 后台 Worker 抢占作业时写入 `claim_token` 与 **90 秒可续约租约**（`claim_expires_at = now() + 90s`，并在每个分块请求前续约，避免 4～6 分钟长文档作业被对账任务误杀）；派发前再次校验 `curation_outbound_enabled`；
   - Worker 将来源纯文本确定性分块（8,000～12,000 字/块，总输入 ≤60,000 字，总输出 ≤20 页/200 章节），逐块调用新增 serviceAuth 端点 **`POST /internal/runtime/knowledge/curate-chunk`**（单次 HTTP 超时 60 秒），携带当前 Wiki Index 与本次作业已生成 `slug` 摘要；
   - **整作业原子落库与去重**：全部块成功后，Java 完成作业内 `slug` 冲突去重、确定性 `SectionSplitter`、`citation.quote` 核验与 PII/动态事实扫描，并在单一数据库事务内写入全部 `IN_REVIEW` 修订版与 `PROPOSED` 链接；**任一分块失败则整作业标 `FAILED`，零孤儿草稿**。
2. **逐页独立审核与冲突保护**：作业落库后的各页 `IN_REVIEW` 修订版相互独立，可逐页批准发布、微调后发布或退回；若目标已有页已存在活跃工作修订版（I2），该页提案记录在 `proposal_summary_json` 中标为 `CONFLICT_SKIPPED`，不覆盖人工草稿也不阻塞其他页面。
3. **V30 90 天清理单一所有权**：`DocumentImportMaintenanceService` 90 天到期时，针对 `knowledge_source_document` 单一执行 MinIO `objects.delete(objectKey)`，并在 `markOriginalDeleted()` 同事务将 `cleanup_status = 'DELETED'` 且 **`extracted_text = NULL`**；`knowledge_citation` 永久保留 `source_ref_text + locator + quote`，读取时通过 `knowledge_source_document.cleanup_status = 'DELETED'` 派生“原件已归档清理”标记。

### 6.3 Model Gateway 隔离与确定性内容护栏

1. **客服在线配额接线**：Phase 1 在 `RuntimeService` 中正式实例化并接线 `RunQuotaTracker`（客服放宽为 `calls=4, input=16000`），覆盖意图 + `wiki_navigate` + `compose_answer`。
2. **策展独立故障域与模板注册**：
   - `ModelGatewayClient._post()` 新增受策略白名单上限约束的 `http_timeout` 参数（允许 `KNOWLEDGE_CURATION` 放宽至 60s，不放开在线业务 15s 上限）；
   - 新建完全独立的 `(curation_bucket, curation_circuit)` 策略（**绝不共享 `_business_policy` 或 `_assistant_bucket`**）；
   - `KNOWLEDGE_CURATION` 注册在独立封闭模板模块 `model_gateway/curation_templates.py`（**不修改 P017 `staff_templates.py`，避免影响 P017 `deployment_proof` AST 哈希**）；
   - 策展 `model_id` / `model_config_revision` 由统一网关策展模型配置解析（默认 `deepseek-flash`，大文档可按网关配置切 Pro），并全量记录 `model_run_id / model_id / prompt_version / token` 审计。
3. **确定性内容护栏（Java 服务端强制执行）**：
   - **零自动发布**：Runtime 只返回固定 JSON Schema `knowledge-wiki-draft-v1`，Java 只写 `IN_REVIEW`；
   - **引用落地核验与解阻路径**：对 `citation.quote` 与来源 `extracted_text` 执行确定性归一化（Unicode NFKC、去除换行与控制字符、折叠连续空白）后做子串匹配，未命中标 `verified = false`；**Java 审核发布服务强拦截（`409 UNVERIFIED_CITATION`）**；解阻路径仅限：① 经理编辑引用使其落地、② 删除无效引用、或 ③ 经理提交带必填原因的显式 `overrideUnverifiedCitations: true` 并写高风险 `AuditEvent`；
   - **PII 与动态业务事实**：手机号/身份证/银行卡/房号/账号确定性扫描拦截（中文姓名交审核人确认）；疑似账单号/欠费明细触发告警；文档内容严格作为 user data 隔离 Prompt 注入。

## 7. 管理端界面边界（Phase 1 最小闭环 vs Phase 2 完整工作台）

- **Phase 1（在现有 `apps/web/src/admin/knowledge/KnowledgeBasePage.vue` 增量交付最小闭环）**：
  1. 页面列表增加受众、页面类型、修订版状态筛选与标识；`ROLE-002/003` 仅见有权限的已发布页；
  2. 编辑器支持 Markdown 正文、摘要、别名、受众/角色设置（向 `OWNER` 开放或放宽角色触发 I9 二次确认弹窗）及 `ROLE-001` 手工草稿直发；
  3. 外发设置入口（`ROLE-001` 控制 `knowledge_outbound_setting`，明确风险提示与审计说明）；
  4. 极简 **“AI 编译入库与待审列表”**：触发导入文档或粘贴文本编译 → 展示作业进度、逐页提案、`CONFLICT_SKIPPED` 提示、引用核验状态（含未落地解阻操作）与 PII/动态事实告警 → 逐页批准发布、原地微调后发布或退回。
  审核详情的只读事实（正文、引用核验/来源归档、PII/动态事实告警）经 `GET /api/v1/knowledge/articles/{articleId}/working-revision`（仅 `ROLE-001`）读取；作业列表只提供计数与冲突原因，不重复下发正文。
- **Phase 2（完整 Wiki 工作台）**：分类/页面树与双向链接视图、实时章节预览、段落级可视化 Diff 与一键历史回滚中心、脱敏知识缺口一键转 FAQ、ROLE-001 检索调试沙盒（限当前双域并写审计）。

## 8. 兼容性与 Migration 策略

### 8.1 旧 API 与既有门面兼容

- `createKnowledgeArticle` / `updateKnowledgeArticle` / `publishKnowledgeArticle` / `disableKnowledgeArticle`：遵循 §4.2 状态转移表；旧投影列对已发布页始终保持当前 `PUBLISHED` 修订版内容，纯草稿页同步草稿，发布时同事务刷新。
- `POST /api/v1/knowledge/documents/import`：保持 `AC-049`/`TEST-KB-003` 全部输入输出与 24h 幂等重放契约不变，底层写入 `knowledge_source_document` + `knowledge_article_source_link`。
- `get/listKnowledgeArticle` 与 `compare-options` / `compare`：保留既有响应字段不破坏旧 Client，新增可选修订版/受众字段与 `revisionStatus`（`DRAFT/IN_REVIEW/PUBLISHED`）筛选（与列表修订版标签同语义；`ROLE-002/003` 对 `DRAFT/IN_REVIEW` 返回空列表）；Phase 1 按 §5.1 活角色规则收紧 `ROLE-002/003` 可见范围。
- `KnowledgeSearchService.searchPublished`：改为显式接收 `WikiScope`，Phase 1 继续作为 `P017-T10` `kb.article.search`（`ROLE-001` 内部受众）的兼容门面；**下线旧 `/internal/agent-tools/knowledge-search`** 消除跨受众旁路。

### 8.2 Migration 编号

- 当前已跟踪最新 Migration 为 `V48__assistant_query_loop_roles.sql`，实施时按合入顺序从 `V49` 起登记到 `docs/00-index.md`；Phase 1 一次性包含核心表、`knowledge_source_document` / `knowledge_article_source_link`、`knowledge_outbound_setting`、`knowledge_gap_occurrence`、I7 触发器与确定性存量回填；全部 forward-only，不改 V9/V30。

## 9. 分期交付计划

| 阶段 | 交付范围 | 退出门禁 |
|---|---|---|
| **Phase 0** | 本 Spec v0.4.0 定稿；`ADR-024`、`ADR-025`；独立 Spec Review & 差量复审 PASS；Level C Coding Readiness；Active 文档传播与 `V49+` 登记 | 独立 Spec Review PASS + Coding Readiness + 负责人明确实施授权 |
| **Phase 1（核心闭环 MVP）** | 核心表/1:N 来源/外发开关/缺口幂等/I7 触发器 Migration 与确定性回填；`SectionSplitter`；管理端 `ROLE-002/003` 读隔离、旧假设 2 迁移与旧 `knowledge-search` 下线；`KNOWLEDGE_CURATOR`（Java Worker + 90s 续约 + `curate-chunk` + 独立网关故障域/模板 + 逐页审核与 `CONFLICT_SKIPPED`）；**客服两步式 LLM Wiki 导航（接线 `RunQuotaTracker`、`8s/max_retries=0`）、3 层防幻觉、`reply-message` TOCTOU `409` → `create_work_item`、强类型 `AgentReplySource` 业主端裁剪、`knowledge_gap` 脱敏幂等落库**；Phase 1 最小管理端 UI | Java RLS/I1～I9/TOCTOU/V30 90 天清理与 `extracted_text` 置空/外发开关/管理端读隔离与制度对照全绿；Python 客服两步导航与 `KNOWLEDGE_CURATOR` 契约/护栏测试通过；≥100 条评测基线完成；Web 单测 + 负责人手工闭环验收 |
| **Phase 2（管理端完整工作台）** | 分类/页面树、反链导航、实时章节预览、段落级 Diff 与历史回滚中心、`knowledge_gap` 一键转 FAQ、ROLE-001 检索调试沙盒 | Web Vitest + Playwright E2E；负责人视觉与工作台验收 |
| **Phase 3（多 Agent 扩展与高级维护）** | 员工助手 `kb.article.search` 升级（共享 Wiki 检索、按需放开 `ROLE-002/003` 与目录升级）；维修 `REPAIR` 与追缴 `COLLECTION` 接入（2～3 秒软超时静默降级）；批量 `REORGANIZE` 与 `REFRESH_DIFF`；按评测数据决定是否立项可选向量层 | 多 Agent 越权与 L2/L3 边界回归；软超时降级回归；固定 Eval；全量 `verify` + `verify:security` + 负责人端到端验收 |

## 10. 验收与质量门槛

| 维度 | 验收标准 |
|---|---|
| 客服 LLM 检索与依据 | 自动回答 100% 引用 ≥1 个 `PUBLISHED + OWNER` 章节；Python `usedSectionIds` 校验 + 系统原样 `snippet` + Java `reply-message` 前置 TOCTOU 复核（空 `sources`/缺 `sectionId`/停用/移除 `OWNER` 均返 `409 KNOWLEDGE_EVIDENCE_INVALID` 并路由 `create_work_item`）；`NO_MATCH`/`INSUFFICIENT` 100% 转人工 |
| 不编造与端侧隔离 | 无依据编造率 0；非法 `pageId`/`sectionId`、内部页泄漏均拒答；所有业主端消息响应不含内部 `versionId/sectionId` |
| 租户与角色隔离 | 跨 Tenant/Community/受众泄漏 0；旧 `knowledge-search` 下线；`ROLE-002/003` 按库内活角色过滤且对无权/草稿详情返 `404`、列表 `?status=DRAFT\|DISABLED` 返空 |
| 状态机与不变量 | I1～I9 全部由 DB 约束/触发器与集成测试覆盖；`DISABLED` 无草稿重发兼容 `STATE-KB-001/TEST-SM-002`；停用时自动拒绝并发草稿；`CONFLICT_SKIPPED` 保护人工草稿；草稿不扰动 `Lock Version` |
| V30 90 天清理与外发门禁 | `AC-049`/`TEST-KB-003` 全部回归通过；90 天清理单一归口 `knowledge_source_document` 并同步将 `extracted_text` 置 `NULL`；外发开关关闭时创建与派发均返 `403 EXTERNAL_SEND_DISABLED` |
| 检索质量（向量立项门槛） | ≥100 条真实小区标注问题集：**`Recall@3 ≥ 90%`、`Precision@1 ≥ 85%`**、无答案识别与回答忠实度 100%；持续不达标再评估向量层 |
| 策展与缺口 | `KNOWLEDGE_CURATION` 独立限流/熔断/模板不波及在线通道与 P017 `deployment_proof`；未核验引用服务端 `409 UNVERIFIED_CITATION` 拦截；`knowledge_gap_occurrence` 保证交错重试幂等、PII 脱敏、200 上限与 90 天归档 |
| 多 Agent 边界（Phase 3） | 维修 L3 与追缴 L2 永不被 Wiki 覆盖；2～3 秒软超时或空结果静默降级不阻断派单/催缴 |
| 人工闭环验收 | `ROLE-001` 完成“开启外发 → 导入文档/粘贴文本 → LLM 编译提案 → 逐页核验发布 → 业主向客服提问命中并带安全引用回复 → 缺口脱敏记录”完整闭环 |

## 11. 风险与缓解

1. **Wiki 目录体积膨胀**：单小区超过 150 页或 6000 token 时自动切换两级目录（`CATEGORIES` → `CATEGORY_PAGES`），不回退 SQL LIKE。
2. **客服响应延迟与配额**：`wiki_navigate` 固定 `deepseek-flash`、`attempt_timeout=8.0s`、`max_retries=0`，`RuntimeService` 接线 `RunQuotaTracker`（`calls=4, input=16000`），`wiki-read-pages` 硬上限 12,000 字，超时直接转人工。
3. **双状态机与投影列漂移**：靠 I1～I9 数据库约束、I7 `BEFORE UPDATE` 触发器、I5/I6 固定事务顺序与状态转移回归测试锁死。
4. **旧入口与管理端旁路泄漏**：Phase 1 下线旧 `/internal/agent-tools/knowledge-search` 并同步收紧管理端读接口与制度对照，全路径统一经 `WikiScope` 与活角色校验。
5. **长文档策展超时/孤儿草稿/故障外溢**：`ModelGatewayClient._post()` 支持受控 `http_timeout=60s`、独立 `(curation_bucket, curation_circuit)` 与 `curation_templates.py`、Java Worker 90s 续约与整作业原子落库。
6. **V30 双轨清理竞态与 PII 渗漏**：单一归口 `knowledge_source_document` 并在 90 天同步清 `extracted_text`；缺口与策展强标识符确定性拦截。

## 12. 已确认决策总览（2026-11-26 `/grill-with-docs` 锁定）

| 编号 | 决策主题 | 已确认结论 | 对应 ADR / 章节 |
|---|---|---|---|
| C1 | 核心形态与 Wiki 边界 | **LLM 原生 Wiki**：LLM 维护结构化 Wiki 知识体系 + 运行时 LLM 主动导航调用知识（替代 SQL 全文/LIKE），客服 Agent 为第一优先，保留基础手工文档管理 | `ADR-024`、§0/§5/§6 |
| C2 | 客服运行时检索形态 | 受控两步式 LLM Wiki 导航（`PUBLISHED+OWNER` 目录选 0～3 页 → 拉章节作答，1 跳 `ACTIVE` `SUPERSEDES/PREREQUISITE` 摘要提示；超限切两级目录） | `ADR-024`、§5.2 |
| C3 | 检索存储与零扩展策略 | PostgreSQL + FORCE RLS 为唯一存储底座（不落盘 `.md`）；**Phase 1 零扩展（不装 `pg_trgm`、不上向量库）**；≥100 条评测 `Recall@3 < 90%` 或 `Precision@1 < 85%` 再评估向量 | `ADR-024`、§4/§10 |
| C4 | 检索排序与新鲜度 | 去掉通用时间新鲜度加权，不误伤常青制度；`review_due_at` 仅作复审提醒，替代靠 `SUPERSEDES` 与新修订版治理 | §5.2 |
| C5 | 3 层防幻觉与双端校验 | Step 1 `NO_MATCH` 截断 + Step 2 `evidenceSufficiency` 自检 + 系统原样截 `snippet` + Java `reply-message` TOCTOU `409` → `create_work_item` + 业主端裁剪 `versionId/sectionId` | `ADR-024`、§5.2 |
| C6 | LLM 维护与 V30 1:N 前置 | `KNOWLEDGE_CURATOR` 必读新来源 + 当前 Wiki Index 产出提案，仅落 `IN_REVIEW`（零自动发布）；逐页独立审核，遇已有工作草稿标 `CONFLICT_SKIPPED`；V30 1:N 单一清理权威前置至 Phase 1 | `ADR-025`、§4.1/§6 |
| C7 | 单工作草稿与经理手工直发 | 每页至多 1 个活跃工作修订版（I2）；`ROLE-001` 手工 `DRAFT` 允许直发，`LLM_DRAFT` 强制 `IN_REVIEW` + 服务端引用核验 | `ADR-025`、§4.2 |
| C8 | 领域术语消歧 | 统一为 **知识页 / 内容修订版（Revision）/ 章节（Section）/ 乐观锁版本（Lock Version）**，落本仓库 `docs/decisions/` 与 `04-domain-model.md` | §1 |
| C9 | 受众可见性与管理端读收紧 | `ROLE-001` 可见全部已发布内部受众；`ROLE-002/003` 按库内活角色仅见 `OWNER` + 授权 `STAFF.allowed_roles`；Phase 1 下线旧 `knowledge-search` 并收紧管理端读接口与制度对照 | §5.1/§8.1 |
| C10 | P017-T10 工具归属与分期重排 | 遵守 T10 D6 复用扩展 `kb.article.search`（不新建 `kb.wiki.search`）；重排为 Phase 1（核心闭环 MVP）、Phase 2（完整工作台）、Phase 3（多 Agent 与批量维护） | §7/§8/§9 |
| C11 | 存量回填与 90 天原件清理 | Migration 纯确定性回填（初始 `summary` 截取前 ~120 字，非已发布页默认 `STAFF/NULL`）；90 天清理单一归口 `knowledge_source_document` 并置空 `extracted_text`，引用永久保留且派生已归档标识 | §4.3/§6.2 |
| C12 | 模型网关、外发与软降级 | 接线 `RunQuotaTracker`（`calls=4/input=16000`）、`wiki_navigate` 8s/`max_retries=0`；`KNOWLEDGE_CURATION` 独立 `http_timeout=60s`/限流/熔断/`curation_templates.py` + 90s 续约；`knowledge_outbound_setting` 双点 `403`；维修/追缴 2～3s 软超时降级；`knowledge_gap_occurrence` 幂等落库（上限 200 + 90 天归档） | §5.2/§5.3/§6.3 |

## 13. 文档传播清单（Phase 0，实施授权前同步）

- `docs/decisions/ADR-024-llm-native-wiki-two-step-retrieval.md`、`docs/decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md`（评审通过后转 Active；`ADR-024` 明确标注对 `ADR-014` 客服 `knowledge-search` 工具边界的局部修订）。
- `docs/02-v1-prd.md`：FR-CS-001/005 增补与 AC；显式声明替代旧假设 2；**显式更新 `AC-048` 中 `ROLE-002/003` 读取草稿/停用文章的旧条款**（改为仅见有权限 `PUBLISHED`）；声明 `AC-049` 保持向后兼容并扩展至 1:N 来源文档与 `extracted_text` 90 天置空。
- `docs/03-product-design.md`：`PAGE-KB-001` 更新为 Phase 1 最小 AI 编译待审/外发设置/受众扩大二次确认交互与 Phase 2 完整工作台规划；同步更新 `ROLE-002/003` 读范围说明。
- `docs/04-domain-model.md`：§1 规范术语、ENTITY-KB-001 扩展、新实体（含 `knowledge_outbound_setting`、`knowledge_source_document`、`knowledge_gap_occurrence`）、`STATE-KB-001` 双状态机完整转移表（含 `DISABLED` 无草稿重发兼容）与不变量 I1～I9。
- `docs/05-system-design.md`：`knowledge` 模块、Wiki Index 装配、§11.3 V30 单一归口 1:N 清理升级、Java Worker 90s 续约编排与 Model Gateway 独立故障域/模板、双域复合外键与 I7 触发器。
- `docs/06-api-contract.yaml`：管理端修订版/编译来源/编译作业/逐页审核/外发开关/缺口 API；内部 `wiki-index`、`wiki-read-pages`、`curate-chunk`、`create-work-item(knowledgeGapReason)`、`reply-message(AgentReplySource + 409 KNOWLEDGE_EVIDENCE_INVALID)` 与业主端裁剪说明；标注旧 `knowledge-search` 下线。
- `docs/07-ai-agent-spec.md`：**显式替代 §6.4 中旧词法检索条款**（SQL LIKE/3-gram 100 候选 4000 字/200 UTF-16/缴费同义词并列截断/2 次调用限制），替换为两步式 LLM Wiki 导航、3 层防幻觉、`RunQuotaTracker` 接线与 `KNOWLEDGE_CURATOR` 契约；同步 Phase 3 员工助手/维修/追缴边界与 Eval。
- `docs/08-quality-spec.md`：**显式更新 `TEST-AGENT-002`（以两步 LLM 导航、3 层门禁、`409 KNOWLEDGE_EVIDENCE_INVALID` → `create_work_item` 及 `Recall@3 ≥ 90%` 替代旧 3-gram 词法条款）与 `TEST-KB-002`（以 `ROLE-002/003` 仅见有权限 `PUBLISHED` 且草稿/无权返回空列表/`404` 替代原读草稿条款）**；补充 `TEST-KB` 新用例（I1～I9、V30 90 天清理 `extracted_text` 置空、外发开关、策展故障域隔离）。
- `docs/traceability-matrix.md`、`docs/00-index.md`、`docs/CURRENT.md`：需求覆盖、ADR-024/025 索引与 Migration 编号（`V49+`）登记。
- `CHANGELOG.md`：仅在用户可见变化交付后更新。

## 14. 修订记录

- 2026-11-26（v0.4.0）：按首轮独立 Level C Spec Review（[design-review.md](../../reviews/P018/design-review.md)）闭环全部 7 Blocking + 6 Major + 3 Minor 修订——补齐 V30 单一清理归口与 `extracted_text` 90 天置空（`B-01`）、Phase 1 下线旧 `knowledge-search` 消除旁路（`B-02`）、`reply-message` 前置 `409 KNOWLEDGE_EVIDENCE_INVALID` 与 `customerservice/graph.py` 转人工条件边及强类型 `AgentReplySource`（`B-03`）、完整状态转移表含 `DISABLED` 重发与停用拒绝并发草稿（`B-04`）、`knowledge_outbound_setting` 表与 API（`B-05`）、Java Worker 90s 续约 + `curate-chunk` + `ModelGatewayClient._post()` `http_timeout` + 独立故障域/模板（`B-06`）、`create-work-item(knowledgeGapReason)` + `knowledge_gap_occurrence` 真幂等（`B-07`），以及 `M-01`～`M-06`、`m-01`～`m-03`。
- 2026-11-26（v0.3.0）：经 3 轮 `/grill-with-docs` 深度收敛并对照分支代码核实，升级为 LLM 原生 Wiki 范式并起草 `ADR-024`、`ADR-025`。
- 2026-11-25（v0.2.0）：对照现行代码补充 8 项设计与安全边界与 D9～D11。
- 2026-11-25（v0.1.0）：创建 P018 Draft Spec v0.1.0。
