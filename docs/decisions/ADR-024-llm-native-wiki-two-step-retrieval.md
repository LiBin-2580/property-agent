---
title: LLM 原生 Wiki 底座与受控两步目录检索
decision_id: ADR-024
status: Active
date: 2026-11-26
owners:
  - 项目负责人
reviewers:
  - 独立只读 Spec Review（docs/reviews/P018/design-review.md）
  - 项目负责人
supersedes: null
amends:
  - ADR-014（局部修订：客服只读知识工具由 `knowledge-search` 升级为 `wiki-index` + `wiki-read-pages`，并增加 `reply-message` TOCTOU 复核与转人工闭环）
superseded_by: null
related_documents:
  - docs/plans/completed/P018-llm-wiki-knowledge-spec.md
  - docs/reviews/P018/design-review.md
  - docs/decisions/ADR-001-multitenant-foundation.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-014-m4-customer-service-runtime-boundaries.md
  - docs/05-system-design.md
  - docs/07-ai-agent-spec.md
---

# ADR-024 LLM 原生 Wiki 底座与受控两步目录检索

## 问题

现有知识库为扁平文章表（`V9`），检索采用 SQL `LIKE` 加最多 100 篇的字符 3-gram 与 9 个硬编码领域锚点回退。该方案在中文口语提问与物业正式制度存在表达差异时极易漏召回（如“电瓶车放楼道”难以命中《非机动车停放管理规定》），且无法精确到章节引用。我们需要为 200～500 户住宅小区场景选定长期演进的 Wiki 存储形态与客服优先的检索架构。

## 背景与约束

- 目标规模为 200～500 户单小区、3～8 人物业团队，典型已发布知识页规模为数十至百余页。
- 多租户与双域隔离（`tenant_id`, `community_id`）强制依赖 PostgreSQL + `FORCE ROW LEVEL SECURITY`（`ADR-001`、`ADR-009`）。
- 统一模型网关默认 `deepseek-flash`，当前无内置 embedding 服务，镜像 `postgres:18.4` 未预装 `pg_trgm` 或 `pgvector`，且受管生产环境中数据库扩展存在运维前提。
- 客服 Agent（`AGENT-001`）要求“无依据 0 编造、拿不准转人工”（BR-008），并受在线响应预算与 `RunQuota` 约束；当前 `RunQuotaTracker` 尚未在 `RuntimeService` 接线，`customerservice/graph.py` 存在 `reply_message → finalize` 无条件边，且旧 `knowledge-search` 在 `ToolWhitelist` 中未限制 `allowedAgentTypes`。

## 可选方案

### 方案 A：PostgreSQL 托管 Markdown Wiki + 受控两步式 LLM 目录导航（已选）

- 优点：
  - 在数据库层通过 SQL + FORCE RLS 严格过滤出 `PUBLISHED` 且匹配受众（客服仅 `OWNER`）的紧凑 **Wiki Index**（标题、类型、摘要、别名、H2 章节标题），由 `deepseek-flash` 一次性完成语义选页（0～3 页或 `NO_MATCH`），再拉取真实章节（硬上限 12,000 字符）作答并执行 Python + Java 双端引用校验；
  - 天然解决中文口语/同义词召回问题，无需引入 `pg_trgm`、向量库或外部 embedding 依赖；
  - 相比开放式 ReAct 循环，固定两步调用延迟与 token 成本有界，无死循环风险；
  - 保留 PostgreSQL ACID、FORCE RLS、审计与事务一致性，不引入磁盘 `.md` 同步与多实例一致性隐患。
- 缺点：
  - 每次客服知识查询增加 1 次轻量 `deepseek-flash` 目录选页调用（需在 `RuntimeService` 接线 `RunQuotaTracker` 并为 `wiki_navigate` 设置 `attempt_timeout=8.0s, max_retries=0`）；
  - 目录质量依赖每页摘要与别名维护（由存量确定性初值 + `KNOWLEDGE_CURATOR` 编译提案保障）。
- 风险：
  - 单个小区页面数大幅增长（>150 页或 >6000 token）时单级目录可能超出上下文预算；通过自动切换**两级目录（`CATEGORIES` → `CATEGORY_PAGES`）**缓解。

### 方案 B：SQL 全文检索 / `pg_trgm` + 词法打分

- 优点：本地查询快、不增加额外 LLM 调用。
- 缺点：中文语义与口语同义表达依赖大量手工维护词典与锚点，召回天花板低；引入 `pg_trgm` 仍受数据库扩展权限与中文三元组噪声制约。
- 风险：投入大量调参成本后仍难以满足客服高精度召回，且偏离“LLM 维护与调用 Wiki 体系”的产品定位。

### 方案 C：引入 `pgvector` + 外部 Embedding 模型做向量 RAG

- 优点：适合数千至数万文档的大规模语料召回。
- 缺点：在当前 DeepSeek 默认配置下需引入新 embedding 供应商/模型、数据库扩展、异步索引重建与外发评估，运维与合规复杂度远高于 200～500 户小区实际需求。
- 风险：过度设计、拉长交付周期，且向量相似度难以直接表达页面级结构与 `SUPERSEDES` 替代关系。

### 方案 D：本地文件系统 / Git 仓库托管 `.md` Wiki + 开放多轮 ReAct Agent

- 优点：最贴近个人/单机 LLM Wiki 形态。
- 缺点：破坏 PostgreSQL FORCE RLS 多租户隔离、多实例无状态部署与业务事务审计；开放多轮 ReAct 循环在客服场景延迟与费用不可控。
- 风险：跨租户泄漏与线上超时风险不可接受。

## 最终决定

采用 **方案 A**（并局部修订 `ADR-014` 中客服 `knowledge-search` 工具形态）：

1. **存储与零扩展**：Wiki 数据全部托管在 PostgreSQL 双域 FORCE RLS 表（全部唯一索引与外键含 `(tenant_id, community_id)` 前缀），不落盘本地 `.md` 文件库；Phase 1 保持**零数据库扩展依赖**（不安装 `pg_trgm`、不引入 `pgvector`）。
2. **受控两步式 LLM Wiki 导航**：
   - Phase 1 新增受 `ToolWhitelist(Set.of("CUSTOMER_SERVICE"))` 保护的 `/internal/agent-tools/wiki-index`（支持 `FLAT / CATEGORIES / CATEGORY_PAGES`）与 `/internal/agent-tools/wiki-read-pages`（1～3 页，总正文 ≤12,000 字，最多 1 跳 `ACTIVE` 且同域同受众的 `SUPERSEDES`/`PREREQUISITE` 摘要提示 ≤300 字），并**下线旧 `/internal/agent-tools/knowledge-search`** 消除跨受众旁路；
   - Step 1 `wiki_navigate` 固定 `deepseek-flash`、`thinking: disabled`、`attempt_timeout=8.0s`、`max_retries=0`；`NO_MATCH`/超时/异常直接转人工；超 150 页或 6000 token 自动切换两级目录，不回退 SQL LIKE；
   - 排序**不引入通用时间新鲜度降权**，`review_due_at` 仅作复审提醒，替代靠 `SUPERSEDES`（新页 `from` → 旧页 `to`）与新修订版治理。
3. **3 层防幻觉与 TOCTOU 转人工闭环**：
   - Step 1 `NO_MATCH` 截断 → Step 2 `evidenceSufficiency: SUFFICIENT | INSUFFICIENT` 自检 → Python 校验 `usedSectionIds` 并由系统原样生成 `sources[].snippet`；
   - Java `reply-message` 在 `IdempotentCommand` 前强制校验 `CUSTOMER_SERVICE + ANSWER` 必含非空 `sources` 且每条 `sectionId` 仍归属当前双域、`PUBLISHED` 与 `OWNER`，失败返 **`409 KNOWLEDGE_EVIDENCE_INVALID`**（不写幂等记录与消息）；
   - `customerservice/graph.py` 新增条件边将 `KNOWLEDGE_EVIDENCE_INVALID` 路由至 `create_work_item` 转人工（区别于 `AGENT_PAUSED`/`HUMAN_TAKEOVER`）；
   - `AgentReplySource` 改为强类型 DTO，业主端经 `ConversationResponseAssembler.ownerMessage()` 裁剪内部 `versionId/sectionId`。

## 选择理由

在 200～500 户住宅小区的知识规模下，紧凑 Wiki 目录完全落在单次轻量模型上下文甜点区；受控两步导航以极低基础设施复杂度获得远超 SQL 词法检索的中文语义理解能力，同时由 SQL + FORCE RLS、工具白名单、双端确定性校验和 TOCTOU 转人工闭环兜底安全与引用真实性。

## 代价与后果

- Phase 1 须在 `RuntimeService` 接线 `RunQuotaTracker`（客服调整为 `calls=4, input=16000`），并为 `StructuredGateway.chat_structured()` 增加单次 `attempt_timeout` 参数。
- 需在 Phase 0 同步替代 `docs/07-ai-agent-spec.md §6.4` 与 `docs/08-quality-spec.md TEST-AGENT-002` 中旧 3-gram 词法检索条款。
- 存量 `PUBLISHED` 文章迁移须确定性截取前 ~120 字生成初始 `summary` 保证首日目录可用。
- 未来 Phase 3 员工助手（复用 `kb.article.search`）、维修/追缴（2～3 秒软超时静默降级）共享同一 Wiki 底座与隔离门面。

### Phase 3 局部增补（2026-11-27，多 Agent 检索形态与门槛核验）

经 Phase 1 107 题真实 `deepseek-flash` 评测（`Recall@3 = 1.000`、`Precision@1 = 0.957`、无答案识别 `1.000`、忠实度 `1.000`），确认**不触发向量层复审**。针对 Phase 3 其余三类内部消费方（见 [P018 Phase 3 Spec](../plans/completed/P018-phase3-multi-agent-spec.md) Q1～Q12），在本 ADR 框架内补充三条受控检索形态决定（不另建 `ADR-026`）：

1. **维修（`WORK_ORDER`）与追缴（`COLLECTION`）采用单步紧预算轻量导航（而非完整两步二级递归）**：目录为空 0 LLM 调用；目录非空时单步 `deepseek-flash`（`attempt_timeout=2.5s / max_retries=0`，`FLAT` 超预算返 `BUDGET_EXCEEDED` 不走二级分类）选 0～2 页，Java 服务端强制截断 ≤4,000 字，整段受 3.0 秒硬墙钟软超时与主决策配额安全垫保护（`calls=4 / input=12000`，至少预留 2 次调用与 6,000 input tokens）；`internal_wiki_outbound_enabled=false` 时工具返回 `200 OK + skippedReason: INTERNAL_WIKI_OUTBOUND_DISABLED` 以避免默认关闭时刷出大量 403 告警风暴；未命中不写客服专属 `knowledge_gap`。
2. **员工助手沿用单工具 `kb.article.search`（`staff-query-tools-v7`，开放至 `ROLE-001/002/003`）**：升级 `KnowledgeSearchServiceImpl` 检索已发布修订版与章节（返回章节标题、锚点与修订版号，不灌入正文全文、不新增第二工具）；`internal_wiki_outbound_enabled=false` 时自动降级仅查 `OWNER` 公开页并显式标 `internalWikiExcluded: true`。
3. **检索调试沙盒多受众生产同构**：仅 `ROLE-001` 可选 `OWNER / STAFF / REPAIR / COLLECTION`（`STAFF` 支持 `simulateRole`），非 `OWNER` 视角强校验 `internal_wiki_outbound_enabled`（关闭返 `403 EXTERNAL_SEND_DISABLED`），各受众按各自生产真实检索链路演练。

## 影响范围

- `apps/server`：`knowledge` 模块表结构、Wiki Index 与章节读取端点、下线旧 `knowledge-search`、`reply-message` 前置复核、强类型 `AgentReplySource` 与 `ConversationResponseAssembler` 业主端裁剪、`create-work-item(knowledgeGapReason)` 与 `knowledge_gap_occurrence`。
- `agent-runtime`：`customerservice` 图条件边/提示词、`RunQuotaTracker` 接线、`StructuredGateway.chat_structured(attempt_timeout)`；Phase 3 扩展至员工助手、维修与追缴。
- `docs/05-system-design.md`、`docs/07-ai-agent-spec.md`、`docs/08-quality-spec.md`。

## 验证与复审条件

- **验证**：Phase 1 完成 ≥100 条真实小区标注问题集评测，要求 **`Recall@3 ≥ 90%`、`Precision@1 ≥ 85%`、无答案识别与回答忠实度 100%**，并通过空 `sources` 拦截、TOCTOU 停用竞态转人工、未知引用拒答、业主端裁剪与跨受众/跨小区隔离集成测试。
- **复审触发条件**：
  1. 评测集上两步目录导航在优化目录摘要与两级目录后，仍无法达到 `Recall@3 ≥ 90%` 或 `Precision@1 ≥ 85%`；
  2. 真实单小区已发布知识页持续突破数百页且两级目录延迟/准确率明显退化。
  触发后方可单独立项评估引入向量检索或独立全文检索引擎。
