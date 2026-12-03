---
title: P018 Phase 2 管理端完整 Wiki 工作台规格与实施计划
status: Archived
version: 1.0.2
owner: 项目负责人
reviewers:
  - 待安排（独立只读 Spec Review 按需执行，不替代实施期独立代码 Review）
created_at: 2026-11-27
last_updated: 2026-11-27
plan_id: P018-P2
governing_document: docs/PLANS.md
related_documents:
  - docs/plans/completed/P018-llm-wiki-knowledge-spec.md
  - docs/decisions/ADR-024-llm-native-wiki-two-step-retrieval.md
  - docs/decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md
  - docs/decisions/ADR-005-no-redis-v1.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/00-index.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P018 Phase 2 管理端完整 Wiki 工作台规格与实施计划

> **状态：Active（v1.0.2，2026-11-27 已完成 T01～T05 全栈实施、自动化验证、Playwright E2E、Level C 双轴独立代码评审 PASS 及负责人手工视觉验收 PASS；待提交/PR 授权与远端 CI `verify:security`）。**
> - **负责人设计确认**：已完成（2026-11-27，Q1～Q14 全部确认）。
> - **Level C Coding Readiness 自查**：已完成（见 §9，Blocking = 0）。
> - **实施授权**：已于 2026-11-27 经负责人明确授予（`授权开始`），T01～T05 均已完成实现与自动化验证。
> - **Level C 双轴独立代码 Review**：已完成（Standards 轴 + Spec 轴 + 差量复审均 **PASS**，Blocking 0 / Major 0），见 [implementation-review.md](../../reviews/P018-P2/implementation-review.md)。
> - **负责人手工与视觉验收**：**PASS（2026-11-27 负责人确认通过）**，记录见 [page-acceptance-checklist.md](../../reviews/P018-P2/page-acceptance-checklist.md)。

## 1. 背景、目标与非目标

Phase 1（Ticket 01～07）已交付 LLM Wiki 数据底座（`V49`～`V51`）、客服两步式导航与 3 层防幻觉、策展 Worker、最小管理端闭环 UI 与 107 题真实模型检索评测（`Recall@3 1.000`、`Precision@1 0.957`、无答案识别 `1.000`、忠实度 `1.000`）。

**Phase 2 目标**：将管理端 `/admin/knowledge` 从单表最小闭环升级为完整 **LLM Wiki 工作台**，补齐以下五大能力闭环：

1. **分类/受众页面树与实时章节切分预览**：轻量目录树快速导航 + 零新增依赖纯 TS 确定性实时章节切分预览与安全 Markdown 渲染。
2. **双向链接视图与关系治理**：出链与入向反链双向展示、`ROLE-002/003` 对端可见性隔离、`ROLE-001` 手动增删与 `PROPOSED` 链接审批、有向防环。
3. **可视化段落级 Diff 与一键历史回滚中心**：修订版历史浏览、任意两修订版与 AI 待审提案段落级 Diff、一键「回滚并发布」与「回滚为草稿」安全闭环。
4. **脱敏知识缺口中心与一键转 FAQ**：缺口检索与人工处置、修复复发自动重开语义、`GAP_TO_FAQ`（必填经理要点 + 1 作业 1 FAQ + 发布同事务自动解决）及外发关闭时的手工转草稿兜底。
5. **`ROLE-001` 检索调试沙盒**：无状态同步 Java↔Python 完整两步 Dry-Run 诊断视图（Phase 2 锁定 `OWNER` 视角、物理零写副作用、独立模型故障域、无 Redis 限流与审计）。

**Phase 2 非目标**：
- 不触碰 Phase 3 多 Agent 扩展（员工助手 `kb.article.search` 升级、维修 `REPAIR` / 追缴 `COLLECTION` 接入、批量 `REORGANIZE`/`REFRESH_DIFF`）。
- 不新增生产 npm 依赖（零第三方 Markdown/Diff 库）与 Redis 依赖（遵守 `ADR-005`）。
- 不修改 P017 `deployment_proof` 的 `_PROFILE_SOURCES`（保证既有部署指纹零变化）。
- 不修改 `/admin/knowledge/compare`（跨不同已发布制度对照页）的既有路由、接口与语义。

## 2. 新增与精细化领域术语（已同步 `docs/04-domain-model.md`）

沿用 P018 主 Spec §1 规范术语（知识页 / 内容修订版 / 章节 / 乐观锁版本 / Wiki 目录 / 编译提案），Phase 2 明确以下 4 项精细化术语：

| 规范术语 | 英文 / 载体 | 精确定义 | 避免混用 |
|---|---|---|---|
| **修订版回滚** | Revision Rollback（新 `knowledge_article_version`，`source_kind='ROLLBACK'`） | 以某条不可变历史 `SUPERSEDED` 修订版为模板，克隆生成新 `version_no + 1`（保留 `parent_version_id`、原样复制章节与历史引用），按 I5 发布或落为 `DRAFT` 草稿；不改写历史行，不回滚页面当前 `audiences/slug/page_type` | 覆盖历史版本、恢复页面受众 |
| **出链 / 反链** | Outgoing Link / Backlink（`knowledge_link`） | 以当前知识页为 `from_article_id` 的关系为出链，为 `to_article_id` 的关系为入向反链；`SUPERSEDES` 固定为「新页 `from` → 旧页 `to`」，`PREREQUISITE` 固定为「当前页 `from` → 前置页 `to`」 | 无向关联、双向对等关系 |
| **知识缺口闭环** | Knowledge Gap Resolution（`knowledge_gap` + `knowledge_curation_job_gap`） | `OPEN` 缺口经「AI `GAP_TO_FAQ` 发布」「手工转草稿发布」或「人工关联已有已发布知识页」进入 `RESOLVED` 并记录 `resolved_article_id`；`RESOLVED`/`ARCHIVED` 若在后续客服问答复发则自动重开为 `OPEN`，`IGNORED` 保持静默 | 提交作业即关闭缺口 |
| **检索调试沙盒** | Retrieval Dry-Run Sandbox | 仅 `ROLE-001` 发起的无状态两步式 LLM Wiki 导航诊断演练，复用生产目录/章节/Prompt/只读证据复核逻辑，物理禁止创建会话、消息、工单或知识缺口 | 模拟对话、在线测试 Run |

## 3. 核心设计决策总览（2026-11-27 `/grill-with-docs` Q1～Q14）

| 编号 | 主题 | 已确认决策 |
|---|---|---|
| Q1 | 工作台信息架构与角色边界 | `/admin/knowledge` 升级为左右分栏 Wiki 工作台（左：分类/受众页面树 + 搜索筛选；右：正文与实时章节预览 / 双向链接 / 修订版历史与回滚）+ `ROLE-001` 顶栏分段入口（AI 编译与待审 / 知识缺口 / 检索调试沙盒 / 外发设置）；`ROLE-002/003` 严格只读已发布树与详情；保留 `/admin/knowledge/compare` 独立运行 |
| Q2 | 一键历史回滚语义 | 主路径「回滚并立即发布」（原子克隆目标修订版为 `version_no + 1`，`source_kind='ROLLBACK'` 走 I5）；提供次级「回滚为草稿」；存在活跃工作修订版（`DRAFT`/`IN_REVIEW`）时统一 `409 WORKING_REVISION_EXISTS` 不静默覆盖 |
| Q3 | 段落级 Diff 与实时章节预览 | 零新增生产 npm 依赖；前端纯 TS 实现确定性段落/章节级 LCS Diff、安全受限结构化预览（零 `v-html`），及与 Java `SectionSplitterService` 同规则的 `sectionSplitter.ts`（共享 Golden 用例双端校验一致） |
| Q4 | 双向链接视图与维护 | 展示出链 + 入向反链并标明方向语义；`ROLE-002/003` 仅见 `ACTIVE` 且对端自身有权的已发布页；`ROLE-001` 支持手动增删与 `PROPOSED` 链接批准/拒绝，写 `AuditEvent` |
| Q5 | 缺口中心与双轨转 FAQ | `ROLE-001` 缺口列表/忽略/关联已解决；AI `GAP_TO_FAQ`（1～10 条同受众 `OPEN` 缺口 + 必填经理答复要点防编造），**批准发布时**才自动将关联缺口置 `RESOLVED`；外发关闭提供单条缺口「手工转草稿」兜底 |
| Q6 | 检索调试沙盒深度与视角 | 完整两步 Dry-Run（Step 1 选页 + Step 2 试答与引用核验预览）；Phase 2 锁定 `OWNER` 视角；物理零会话/工单/缺口副作用，写 `AuditEvent` 并限流 |
| Q7 | 回滚细粒度不变量 | 仅允许回滚 `SUPERSEDED` 目标（含 `DISABLED` 页重发）；保留当前 `audiences/slug/page_type` 不回滚受众；原样复制历史引用及其 `verified` 标记，不因 90 天归档阻断回滚；记录含源/目标 `versionNo` 与可选 `reason`（≤300 字）的 `AuditEvent` |
| Q8 | 链接生命周期与防环 | `PROPOSED` 拒绝置 `REJECTED`（防未来策展重复建议）；`ACTIVE` 移除物理删除；手动重建命中旧 `REJECTED` 行时自动翻回 `ACTIVE`；`SUPERSEDES`/`PREREQUISITE` 创建与转正强制防环 `409 LINK_CYCLE_CONFLICT`；允许 `ROLE-001` 对 `DRAFT`/`DISABLED` 页预连 |
| Q9 | 缺口复发状态纠偏 | 修正 `KnowledgeGapRepository.upsertGap`：`RESOLVED`/`ARCHIVED` 复发自动重开为 `OPEN`（清空 `resolved_article_id`/`archived_at`，保留累计计数，受 200 `OPEN` 上限保护）；`IGNORED` 保持静默并支持手动恢复 `OPEN` |
| Q10 | `GAP_TO_FAQ` 映射与 `V52` | `GAP_TO_FAQ` 锁定「1 作业 → 1 目标 FAQ 页」；新增 `V52` 建 `knowledge_curation_job_gap` 双域关联表，批准发布同事务将关联 `OPEN` 缺口批量置 `RESOLVED` 并回填 `resolved_article_id` |
| Q11 | 沙盒无状态架构与故障域 | 无状态同步 Java↔Python 双端点（`sandbox-navigate` + `sandbox-compose`）；复用 `KnowledgeWikiServiceImpl` 与生产 Prompt/Schema；Python 放在独立模块复用 `chat_curation` 故障域（零改 P017 `_PROFILE_SOURCES`）；Java 侧 PostgreSQL 计数 + 锁限流（5 次/分钟、50 次/日）；`OWNER` 视角不受 `curation_outbound_enabled` 阻断 |
| Q12 | 轻量树接口与待审内嵌 Diff | 新增 `GET /api/v1/knowledge/tree`（不含正文、上限 500 节点含 `truncated`、严格活角色隔离，前端支持按分类/受众分组）；段落级 Diff 复用于修订版历史中心与 AI 待审更新提案弹窗 |
| Q13 | 手工缺口转草稿持久关联 | `V52` 同步为 `knowledge_article_version` 增可空列 `source_gap_id UUID`（双域复合外键至 `knowledge_gap`）；`createKnowledgeArticle` 接受可选 `sourceGapId`，发布该手工草稿时同事务自动将仍为 `OPEN` 的源缺口置 `RESOLVED` |
| Q14 | 5 票拆分与文档先行 | 先完成 Phase 2 规格与权威文档同步及就绪核查，再按 `P018-P2-T01`～`T05` 分票在负责人授权下实施与收口 |

> **ADR 评估结论**：Phase 2 全部设计均在 `ADR-024`（两步 LLM 检索）、`ADR-025`（LLM 只产草稿与不可变修订版）与 `ADR-005`（V1 无 Redis）框架内演进，不涉及不可逆的新架构锁定，按最小必要原则不新建 `ADR-026`。

## 4. 数据库变更规格（`V52__knowledge_curation_job_gap.sql`，forward-only）

沿用 `ADR-009 #8`：所有新表与新外键强制双域 `(tenant_id, community_id)` 前缀并启用 `ENABLE + FORCE ROW LEVEL SECURITY`。

1. **新表 `knowledge_curation_job_gap`**：
   - 列：`tenant_id UUID NOT NULL`、`community_id UUID NOT NULL`、`curation_job_id UUID NOT NULL`、`gap_id UUID NOT NULL`、`created_at TIMESTAMPTZ NOT NULL DEFAULT now()`。
   - 约束：
     - `PRIMARY KEY (tenant_id, community_id, curation_job_id, gap_id)`；
     - 复合外键 `(tenant_id, community_id, curation_job_id) REFERENCES knowledge_curation_job(tenant_id, community_id, id)`；
     - 复合外键 `(tenant_id, community_id, gap_id) REFERENCES knowledge_gap(tenant_id, community_id, id)`；
     - 索引 `idx_kb_curation_job_gap_gap (tenant_id, community_id, gap_id)`（反查某缺口是否已有策展作业/待审提案）。
   - RLS：`ENABLE ROW LEVEL SECURITY` + `FORCE ROW LEVEL SECURITY`，策略按 `current_setting('app.current_tenant_id')` 与 `current_setting('app.current_community_id')` 隔离；授予 `application_role` 读写权限。
2. **扩展列 `knowledge_article_version.source_gap_id UUID`（可空）**：
   - 复合外键 `(tenant_id, community_id, source_gap_id) REFERENCES knowledge_gap(tenant_id, community_id, id)`（`MATCH SIMPLE`，非空时强制同域有效缺口）；
   - 部分索引 `idx_kb_version_source_gap (tenant_id, community_id, source_gap_id) WHERE source_gap_id IS NOT NULL`；
   - 不触发回填，零存量数据改写；I7 `BEFORE UPDATE` 触发器保持不变（`source_gap_id` 在创建草稿时写入，发布后不可改）。

## 5. HTTP API 契约增量（实施期写入 `docs/06-api-contract.yaml` 并再生成 Client）

所有 `/api/v1/knowledge/*` 端点严格遵守既有会话认证、双域隔离、RFC 9457 `ProblemDetails`（含 503 `SERVICE_UNAVAILABLE`，遵守 `ADR-022`）及 `x-roles` 约束；严禁请求体传入 `tenantId/communityId/role/audienceScope`。

### 5.1 轻量页面树（T01）
- **`GET /api/v1/knowledge/tree`**（`ROLE-001/002/003`）：
  - 查询参数：`keyword?`、`category?`、`audience?`、`pageType?`、`status?`、`revisionStatus?`（与 `listKnowledgeArticles` 校验口径一致；`ROLE-002/003` 查 `DRAFT/DISABLED` 或 `DRAFT/IN_REVIEW` 返回空列表）。
  - 响应：`{ total, truncated, items: [{ id, slug, title, category, pageType, status, workingVersionStatus, audiences, reviewDueAt, updatedAt }] }`；单小区上限 **500** 节点，按分类、标题、ID 确定性排序，不含正文；`ROLE-002/003` 隐藏 `workingVersionStatus`（置 `null`）且严格按库内活角色过滤。

### 5.2 修订版历史与回滚中心（T01）
- **`GET /api/v1/knowledge/articles/{articleId}/revisions`**（仅 `ROLE-001`）：按 `version_no DESC` 返回该页全部历史与当前修订版摘要（`id, versionNo, status, sourceKind, parentVersionId, curationJobId, sourceGapId, title, summary, reviewedBy/At, publishedBy/At, rejectReason, createdBy/At`）。
- **`GET /api/v1/knowledge/articles/{articleId}/revisions/{revisionId}`**（仅 `ROLE-001`）：返回指定修订版完整内容（含 `contentMd, headings, aliases, category, summary, sections[], citations[]` 及派生的 `sourceArchived` 与 PII/动态事实告警）。
- **`POST /api/v1/knowledge/articles/{articleId}/revisions/{revisionId}/rollback`**（仅 `ROLE-001`）：
  - 请求体：`{ mode: "PUBLISH" | "DRAFT", reason?: string(<=300) }`（`mode` 默认 `PUBLISH`）。
  - 行为：锁页检查目标修订版必须归属当前页且 `status == 'SUPERSEDED'`（否则 `409 INVALID_ROLLBACK_TARGET`）；若存在活跃工作修订版（`DRAFT`/`IN_REVIEW`）返回 **`409 WORKING_REVISION_EXISTS`**；克隆生成 `version_no + 1`（`source_kind='ROLLBACK'`、`parent_version_id=revisionId`），原样复制章节与历史引用（不触发 90 天归档 `409 UNVERIFIED_CITATION`）；`mode=PUBLISH` 走 I5 原子发布（同步投影列、递增 `Lock Version`、将 `DISABLED` 恢复为 `PUBLISHED`），`mode=DRAFT` 仅写 `DRAFT` 修订版不改 `Lock Version`（I8）；保持页面当前 `audiences/slug/page_type` 不变；写 `AuditEvent`（`KNOWLEDGE_REVISION_ROLLBACK`，记录 `mode/sourceVersionNo/targetVersionNo/reason`）。

### 5.3 双向链接与关系治理（T01）
- **`GET /api/v1/knowledge/articles/{articleId}/links`**（`ROLE-001/002/003`）：
  - 先按活角色校验当前页读权限（无权返 `404`）；返回 `{ outgoing: LinkItem[], incoming: LinkItem[] }`，每项含 `id, relation, status, label, curationJobId, createdAt, peer: { id, slug, title, category, pageType, status }`。
  - `ROLE-002/003` 仅返回 `status == 'ACTIVE'` 且 `peer` 为 `PUBLISHED` 并在调用方活角色可见集合内的链接（零存在性泄漏）。
- **`POST /api/v1/knowledge/articles/{articleId}/links`**（仅 `ROLE-001`）：
  - 请求体：`{ toArticleId, relation: RELATED|PREREQUISITE|SUPERSEDES|SEE_ALSO, label?: string(<=200) }`。
  - 校验双端均属当前双域且 `articleId != toArticleId`（自环 `400`）；对 `SUPERSEDES`/`PREREQUISITE` 执行有向环检测（成环 **`409 LINK_CYCLE_CONFLICT`**）；若同键已有 `REJECTED` 或 `PROPOSED` 行则原子更新为 `ACTIVE`（更新 `label`），若已为 `ACTIVE` 返回 `409 LINK_ALREADY_EXISTS`；写 `AuditEvent`。
- **`POST /api/v1/knowledge/articles/{articleId}/links/{linkId}/approve`**（仅 `ROLE-001`）：仅 `PROPOSED` 可转正为 `ACTIVE`；对 `SUPERSEDES`/`PREREQUISITE` 执行有向环检测（成环 `409 LINK_CYCLE_CONFLICT`）；写 `AuditEvent`。
- **`POST /api/v1/knowledge/articles/{articleId}/links/{linkId}/reject`**（仅 `ROLE-001`）：仅 `PROPOSED` 可置 `REJECTED`（留痕防重复建议）；写 `AuditEvent`。
- **`DELETE /api/v1/knowledge/articles/{articleId}/links/{linkId}`**（仅 `ROLE-001`）：物理删除指定链接并写 `AuditEvent`（含删除前关系快照）。

### 5.4 脱敏知识缺口中心与 `GAP_TO_FAQ`（T01）
- **`GET /api/v1/knowledge/gaps`**（仅 `ROLE-001`）：筛选 `status?`（默认 `OPEN`）、`audience?`、`keyword?`、`offset`、`limit`；默认按 `occurrence_count DESC, last_seen_at DESC` 排序；附带 `resolvedArticleTitle` 与 `pendingProposalArticleIds`（供 UI 展示「已有待审 FAQ 提案」标识）。
- **`POST /api/v1/knowledge/gaps/{gapId}/ignore`**（仅 `ROLE-001`）：`OPEN → IGNORED`，写 `AuditEvent`。
- **`POST /api/v1/knowledge/gaps/{gapId}/reopen`**（仅 `ROLE-001`）：`IGNORED/RESOLVED/ARCHIVED → OPEN`（受 200 条 `OPEN` 上限保护，超限 `409 GAP_OPEN_LIMIT_EXCEEDED`），清空 `resolved_article_id`/`archived_at`，写 `AuditEvent`。
- **`POST /api/v1/knowledge/gaps/{gapId}/resolve`**（仅 `ROLE-001`）：请求体 `{ articleId }`，校验目标页属当前双域且 `status == 'PUBLISHED'`（否则 `409`），将缺口置 `RESOLVED` 并写 `resolved_article_id` 与 `AuditEvent`。
- **扩展 `POST /api/v1/knowledge/curation-jobs` 支持 `jobType = 'GAP_TO_FAQ'`**（仅 `ROLE-001`）：
  - 新增可选入参：`gapIds: UUID[]`（`GAP_TO_FAQ` 必填，1～10 条去重，全部必须属当前双域、状态 `OPEN` 且同受众）、`managerGuidance: string`（`GAP_TO_FAQ` 必填，1～5,000 字）、`targetArticleId?: UUID`（可选补充既有 FAQ 页，须属当前双域且无活跃工作修订版，否则 `409 WORKING_REVISION_EXISTS`）。
  - 服务端将选中的脱敏问题与 `managerGuidance` 组装为结构化纯文本落入 `knowledge_source_document(source_format='text')`，同事务写入 `knowledge_curation_job_gap`；沿用外发开关双点 `403 EXTERNAL_SEND_DISABLED`、日额度 `429` 与 `Idempotency-Key`。
  - Worker 约束 `GAP_TO_FAQ` **最多落库 1 篇目标 FAQ 提案**（若指定 `targetArticleId` 强制 `UPDATE_PAGE` 该页，否则新建或匹配 1 篇 FAQ 页），沿用 `IN_REVIEW`、引用核验与 PII/动态事实护栏。
  - 当该 `IN_REVIEW` 修订版经 `approveKnowledgeWorkingRevision` 发布成功时，在同一发布事务内查询 `knowledge_curation_job_gap` 并将关联仍为 `OPEN` 的缺口批量更新为 `RESOLVED`、`resolved_article_id = articleId` 并写 `AuditEvent`。
- **扩展 `POST /api/v1/knowledge/articles` 支持可选 `sourceGapId?: UUID`**（仅 `ROLE-001`）：
  - 若提供，校验该缺口属当前双域并写入初始 `DRAFT` 修订版的 `source_gap_id`；后续 `publishKnowledgeArticle` 成功发布该修订版时，同事务将仍为 `OPEN` 的 `source_gap_id` 置 `RESOLVED` 并回填 `resolved_article_id`。

### 5.5 `ROLE-001` 检索调试沙盒（T02）
- **管理端 `POST /api/v1/knowledge/retrieval-sandbox`**（仅 `ROLE-001`）：
  - 请求体：`{ question: string(1..500) }`（`additionalProperties: false`，Phase 2 固定 `OWNER` 视角）。
  - 限流：PostgreSQL 双域 + `pg_advisory_xact_lock`（基于 `audit_event` 或专用计数查询，无 Redis），默认每小区 **5 次/分钟**、**50 次/日**（均可通过配置项覆盖），超限返回 `429 SANDBOX_RATE_LIMIT_EXCEEDED`。
  - 编排（总超时 ≤25s，零写副作用）：
    1. Java 调 `KnowledgeWikiServiceImpl.index(OWNER, FLAT)`；若返回 `CATEGORIES_REQUIRED`，先调 Python `sandbox-navigate(stage=SELECT_CATEGORIES)`（`cs-wiki-category-v1`，8s/`max_retries=0`）选 1～2 分类，再由 Java 聚合 `CATEGORY_PAGES` 后调 `sandbox-navigate(stage=SELECT_PAGES)`（`cs-wiki-nav-v1`，8s/`max_retries=0`）；
    2. 若命中 1～3 页，Java 调 `KnowledgeWikiServiceImpl.readPages(OWNER, selectedPageIds)` 拉取章节（≤12,000 字）与 1 跳关联提示，再调 Python `sandbox-compose`（`cs-answer-v2`，`max_retries=0`，系统原样截 `snippet` ≤300 字）；
    3. Java 对试答 `sources` 执行只读 `KnowledgeEvidenceGate` 同口径复核，写 `AuditEvent`（`KNOWLEDGE_RETRIEVAL_SANDBOX_RUN`，记录截断脱敏问题摘要、目录模式、候选页 ID、最终结论码与耗时）；
    4. 返回完整诊断结构：`{ audience: "OWNER", outcome: "ANSWERED|NO_MATCH|INSUFFICIENT|DEGRADED", catalogMode, totalPublishedPages, selectedCategories[], candidatePages[], navigationReason, linkedHints[], truncated, evidenceSufficiency, answerPreview, sources[], evidenceGatePassed, failureCode?, failureMessage?, timingsMs: { indexMs, navigateMs, readPagesMs, composeMs, totalMs } }`。
- **内部 serviceAuth 端点（Python `runtime/knowledge_sandbox.py`，仅 `java-api`）**：
  - `POST /internal/runtime/knowledge/sandbox-navigate`
  - `POST /internal/runtime/knowledge/sandbox-compose`
  - 均复用生产 `agents/customerservice/prompts/` 下同一套 Prompt 与解析逻辑、通过 `client.chat_curation(..., http_timeout=...)` 走独立故障域（不碰 `_business_policy`/`_assistant_bucket`，不改 `model_gateway/client.py` 或任何 P017 `_PROFILE_SOURCES` 文件）。

## 6. 前端架构与安全渲染约定（T03 / T04）

1. **模块化拆分 `KnowledgeBasePage.vue`**：
   - 将现有 1,406 行单文件拆为清晰子组件与纯 TS 逻辑模块（不改变 `/admin/knowledge` 路由）：
     - `KnowledgeWorkbenchTree.vue`（左侧分类/受众切换树、搜索筛选、状态/待审角标）
     - `KnowledgePageReader.vue`（右侧正文安全预览、章节目录锚点跳转、受众/状态元信息、操作条）
     - `KnowledgePageEditorDialog.vue`（Markdown 编辑 + 实时章节切分预览分栏 + 受众二次确认）
     - `KnowledgeLinksPanel.vue`（出链/反链方向视图 + `ROLE-001` 增删与 `PROPOSED` 审批）
     - `KnowledgeRevisionHistoryPanel.vue`（修订版时间线 + 任意两版段落 Diff + 一键回滚弹窗）
     - `KnowledgeDiffViewer.vue`（复用在历史中心与 AI 待审弹窗）
     - `KnowledgeGapsPanel.vue`（缺口列表/处置、`GAP_TO_FAQ` 弹窗、手工转草稿入口）
     - `KnowledgeSandboxPanel.vue`（`ROLE-001` 检索调试沙盒表单与全链路诊断卡片）
   - 保持 `ROLE-002/003` 在 UI 与路由层彻底不可见写入口、工作草稿、历史回滚、缺口、沙盒、编译与外发区（同时服务端强制鉴权）。
2. **零新增依赖与防 XSS**：
   - `sectionSplitter.ts` 严格镜像 Java `SectionSplitterService.java` 规则（`H1/H2/H3` 栈、`sec-N` 锚点、无标题 ≤800 code points 段落聚合、`MAX_HEADING_CHARS=300`），通过仓库内共享 Golden Fixture JSON 在 Java JUnit 与 Web Vitest 双端断言 100% 一致；
   - `paragraphDiff.ts` 纯 TS 实现确定性段落级 LCS Diff（输出 `equal/added/removed/modified` 块）；
   - Markdown 预览使用结构化 Vue 模板节点渲染（标题/段落/列表/行内代码/加粗），**严禁 `v-html` 渲染未转义原始 HTML**。

## 7. 5 票拆分与依赖顺序

| 票号 | 前置依赖 | 范围 | 定向验证 |
|---|---|---|---|
| **P018-P2-T01** | 负责人实施授权 | `V52` 迁移；`/tree`、`/revisions*`、`/rollback`、`/links*`、`/gaps*`、缺口复发重开、`GAP_TO_FAQ`（1-job-1-FAQ + 发布自动解决）、手工 `sourceGapId` 闭环；OpenAPI & Client | Java 真实 PostgreSQL（RLS/防环/回滚 I1～I9/缺口复发与上限/`GAP_TO_FAQ` 事务/活角色隔离）+ MigrationTest + Modulith + `check:openapi` + `check:client` |
| **P018-P2-T02** | T01（共享 OpenAPI/安全模式） | Python `runtime/knowledge_sandbox.py`（`sandbox-navigate` + `sandbox-compose`）；Java `POST /knowledge/retrieval-sandbox`（编排、只读证据复核、无 Redis 限流、审计）；OpenAPI & Client | Python `pytest`（含 P017 `deployment_proof` 未变化回归、`ruff`/`mypy`）+ Java 真实库沙盒集成（零副作用/限流 429/审计/角色 403/双级目录） |
| **P018-P2-T03** | T01 | 纯 TS `sectionSplitter.ts`（Java+TS 共享 Golden 校验）+ `paragraphDiff.ts` + 安全渲染；左右分栏 Wiki 工作台 + 树导航 + 实时章节预览 + 双向链接面板 + `ROLE-002/003` 只读隔离 | Web Vitest + Java Golden Parity Test + `typecheck:web` + `lint:web` + `build:web` |
| **P018-P2-T04** | T01 + T02 + T03 | 修订版历史与回滚中心 + 待审弹窗内嵌段落 Diff + 知识缺口中心（`GAP_TO_FAQ` + 手工兜底）+ 检索调试沙盒诊断视图 | Web Vitest 全量 + `typecheck:web` + `lint:web` + `build:web` |
| **P018-P2-T05** | T01～T04 | Playwright 工作台 E2E（树/预览/链接/Diff 回滚/缺口转 FAQ/沙盒/角色隔离）；全量 `verify` + `verify:security`；双轴 Level C 独立 Review；负责人视觉与功能验收清单 | Playwright E2E + `npm run verify` + `npm run verify:security` + 独立 Review PASS + 负责人验收 |

## 8. 退出门禁与验收标准（对应 `TEST-KB-006`～`009`）

1. **隔离与权限**：跨 Tenant/Community 泄漏为 0；`ROLE-002/003` 调 `/revisions*`、`/rollback`、`/gaps*`、`/retrieval-sandbox` 与写链接接口全部 `403`；调 `/tree` 与 `/links` 仅见授权已发布页，隐藏草稿/停用/无权对端存在性。
2. **状态机与并发**：回滚仅接受 `SUPERSEDED`、保持当前受众、不因 90 天归档阻断、活跃草稿存在 `409 WORKING_REVISION_EXISTS`；链接 `SUPERSEDES`/`PREREQUISITE` 成环 `409`；缺口 `RESOLVED`/`ARCHIVED` 复发重开、`IGNORED` 静默；`GAP_TO_FAQ` 与手工草稿发布同事务原子置 `RESOLVED`。
3. **沙盒零副作用与隔离**：沙盒执行前后数据库 `conversation`/`message`/`work_item`/`knowledge_gap`/`knowledge_gap_occurrence`/`agent_run` 行数零变化，仅新增 1 条 `AuditEvent`；限流 `429` 生效；P017 `deployment_proof` 回归通过。
4. **前端一致性与 E2E**：Java 与 TS `SectionSplitter` 共享 Golden 100% 一致；零新增 npm 依赖；无 `v-html`；Playwright 工作台 E2E 全绿 + 负责人视觉与工作台验收 PASS。

## 9. Level C Coding Readiness 自查记录（2026-11-27）

| 核查维度 | 核查结论 | 依据 |
|---|---|---|
| 业务不变量、角色与 RLS 隔离 | 已闭环 | Q1/Q4/Q7/Q8/Q12；`V52` 全部新表/外键双域前缀 + FORCE RLS；`ROLE-002/003` 沿用库内活角色裁剪 |
| 状态转换、人工确认与失败副作用 | 已闭环 | Q2/Q5/Q7/Q8/Q9/Q10/Q13；回滚 I1～I8、链接防环、缺口复发重开与发布同事务解决 |
| 数据库约束、Migration 与兼容 | 已闭环 | 仅 1 个 forward-only `V52`，零历史数据改写；不改既有 `/compare` 与旧文章接口兼容 |
| 事务、锁、并发、幂等与审计 | 已闭环 | 回滚 `FOR UPDATE` 行锁；`GAP_TO_FAQ` 复用 `idem_key`/90s 续约；沙盒 PostgreSQL 事务锁限流；全写操作及沙盒写 `AuditEvent` |
| 外部副作用与跨服务边界 | 已闭环 | `GAP_TO_FAQ` 走 `curation_outbound_enabled` 双点门禁；沙盒物理无写工具、仅 `OWNER` 页、独立模型故障域、不改 P017 `_PROFILE_SOURCES` |
| 可观察验收、E2E 与 Review 安排 | 已闭环 | §7/§8 明确 `TEST-KB-006`～`009`、Java/TS Golden 一致性、Playwright E2E、T05 双轴独立 Review 与负责人验收 |

- **自查结论**：**Coding Ready（Blocking = 0）**。
- **提醒**：本结论仅代表设计与门禁就绪，不替代独立 Spec Review，也不授予代码/Migration 实施、Commit、Push 或 PR 权限。
