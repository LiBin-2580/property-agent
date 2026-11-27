---
title: P018 LLM Wiki 独立 Spec Review 记录
status: Active
task_id: P018
review_type: independent-spec-review
date: 2026-11-26
reviewer: 独立只读 Spec Review 子 Agent（fresh context）
targets:
  - docs/plans/completed/P018-llm-wiki-knowledge-spec.md
  - docs/decisions/ADR-024-llm-native-wiki-two-step-retrieval.md
  - docs/decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md
---

# P018 LLM Wiki 独立 Spec Review 记录

## 首轮独立审查（2026-11-26，目标版本：`P018 v0.3.0` + `ADR-024/025 Draft`）

- **结论**：`CHANGES REQUESTED`
- **计数**：`Blocking: 7 / Major: 6 / Minor: 3`
- **对照基线**：Active 文档（`02-v1-prd.md`、`03-product-design.md`、`04-domain-model.md`、`05-system-design.md §11.3`、`07-ai-agent-spec.md`、`08-quality-spec.md`、`ADR-002/009/014`、`P017-T10`）与当前分支 `codex/p018-llm-wiki` 源码（`V9/V30/V48`、`Knowledge*`、`AgentToolController`、`ConversationResponseAssembler`、`ToolWhitelist`、`customerservice/*`、`model_gateway/*`）。

### 首轮发现与处置追踪

| ID | 级别 | 主题 | 处置落点（`v0.4.0` + `ADR-024/025`） |
|---|---|---|---|
| `B-01` | Blocking | V30 切换边界、解析纯文本存储/90 天清理单一所有权与 `source_archived` 派生缺失 | `P018 §4.1/§6.2/§8.2`、`ADR-025`：保持 `POST /knowledge/documents/import` 兼容 `AC-049`，新增 `POST /knowledge/curation-sources` 复用 V30 解析；`knowledge_source_document` 存有界 `extracted_text`（≤100k）并在 90 天清理时同步置 `NULL`；Migration 回填存量 `knowledge_article_source` 并将 `successSourceVisible()` 与 `DocumentImportMaintenanceService` 90 天清理单一归口到 `knowledge_source_document`；`source_archived` 由 `knowledge_source_document.cleanup_status = 'DELETED'` 派生 |
| `B-02` | Blocking | 旧 `/internal/agent-tools/knowledge-search` 存在跨受众旁路泄漏风险 | `P018 §5.1/§8.1`、`ADR-024`：Phase 1 客服切换后下线 `/internal/agent-tools/knowledge-search`（过渡期若保留仅限 `CUSTOMER_SERVICE` 且强制 `OWNER`）；`wiki-index`/`wiki-read-pages` 在 `ToolWhitelist` 显式限定 `Set.of("CUSTOMER_SERVICE")`（Phase 3 扩至 `WORK_ORDER`/`COLLECTION`，永不用 `Set.of()`）；`KnowledgeSearchService` 强制显式传入 `WikiScope` |
| `B-03` | Blocking | `reply-message` TOCTOU 拒答无转人工边、`ANSWER` 空 `sources` 绕过、DTO 与双份 `parseSources` 问题 | `P018 §5.2`、`ADR-024`：`reply-message` 在 `IdempotentCommand` 前校验 `CUSTOMER_SERVICE + ANSWER` 必含非空 `sources` 且每条具备有效 `sectionId`（同域/`PUBLISHED`/`OWNER`），失败返 `409 KNOWLEDGE_EVIDENCE_INVALID`；`customerservice/graph.py` 新增条件边路由至 `create_work_item`（区别于 `AGENT_PAUSED`/`HUMAN_TAKEOVER`）；改用强类型 `AgentReplySource` DTO、统一 `parseSources()` 并拆分 `staffMessage()`/`ownerMessage()` 裁剪 `versionId`/`sectionId` |
| `B-04` | Blocking | `DISABLED` 重发/编辑、`PUBLISHED + 活跃草稿` 停用/发布、`IN_REVIEW` 编辑与丢弃草稿状态转移缺口 | `P018 §4.2/§8.1`、`ADR-025`：补全状态转移矩阵——`updateKnowledgeArticle` 覆盖 `DRAFT`/`PUBLISHED`/`DISABLED`（遇 `IN_REVIEW` 返 `409 WORKING_REVISION_IN_REVIEW`）；`publishKnowledgeArticle` 允许 `DISABLED` 无草稿时原子克隆最新 `SUPERSEDED` 为 `revision_no + 1` 发布以兼容 `STATE-KB-001/TEST-SM-002`；I6 停用时同时将并发活跃草稿置 `REJECTED(ARTICLE_DISABLED)`；定义 `discardWorkingRevision`（禁丢弃未发布页唯一草稿）与 `IN_REVIEW` 原地修订重跑校验 |
| `B-05` | Blocking | 小区级外发开关无持久表、API 与失败契约 | `P018 §4.1/§6.3/§13`、`ADR-025`：新增 `knowledge_outbound_setting` 表（PK `(tenant_id, community_id)`、FORCE RLS、两项默认 `FALSE`、乐观锁、`AuditEvent`），新增 `ROLE-001` `GET/PUT /api/v1/knowledge/outbound-settings`，作业创建与 Worker 派发双点 fail-closed 返 `403 EXTERNAL_SEND_DISABLED` |
| `B-06` | Blocking | `KNOWLEDGE_CURATOR` 15s `httpx` 硬限制、与 P017 `staff_templates`/`_assistant_bucket` 冲突及编排/租约/分块原子性未定义 | `P018 §6.2/§6.3`、`ADR-025`：明确 `202 Accepted` + Java Worker 90s 可续约租约 + serviceAuth `POST /internal/runtime/knowledge/curate-chunk`（60s）；全分块成功且去重校验通过后整作业原子落库（任一分块失败整体 `FAILED` 零孤儿草稿）；`ModelGatewayClient._post()` 新增受策略白名单约束的 `http_timeout`、完全独立的 `(curation_bucket, curation_circuit)` 与独立 `curation_templates.py`（不碰 P017 `staff_templates.py`），明确 `model_id` 来源 |
| `B-07` | Blocking | `knowledge_gap` 缺 Java 写入口且单列 `last_agent_run_id` 在交错重试下破坏幂等 | `P018 §4.1/§5.2`：扩展 `/internal/agent-tools/create-work-item`（仅 `CUSTOMER_SERVICE`）新增可选 `knowledgeGapReason: NO_MATCH \| INSUFFICIENT`，在 `ToolPipeline` 幂等事务内由 Java 读源消息脱敏并写入 `knowledge_gap_occurrence(tenant_id, community_id, agent_run_id UNIQUE)` + upsert `knowledge_gap` |
| `M-01` | Major | 管理端 `ROLE-002/003` 活角色校验、多角色并集、状态码、`STAFF.allowed_roles` 空语义与默认受众缺口 | `P018 §4.1/§4.3/§5.1/§8.1`：强制通过 `InternalAccountQueryService.findActiveRolesInScope` 校验活角色与多角色并集；`?status=DRAFT\|DISABLED` 返空列表、无权详情返 `404`；`CHECK (audience = 'STAFF' OR allowed_roles IS NULL)` 且空/NULL 仅 `ROLE-001` 可见；补齐回填/旧接口/策展默认受众（非既有 `PUBLISHED` 默认 `STAFF/NULL` 拒绝默认暴露 `OWNER`） |
| `M-02` | Major | `knowledge_link` 缺提案生命周期且 `SUPERSEDES`/`PREREQUISITE` 方向歧义 | `P018 §4.1/§5.2`：新增 `status IN ('PROPOSED','ACTIVE','REJECTED')`，运行时仅读 `ACTIVE` 且两端均 `PUBLISHED` 与同 `WikiScope`；锁死方向（`SUPERSEDES`: 新页 → 旧页；`PREREQUISITE`: 当前页 → 前置页） |
| `M-03` | Major | `RunQuotaTracker` 未接线、`chat_structured` 无单次超时与 `wiki-index`/`wiki-read-pages` 契约与载荷上限缺失 | `P018 §5.2/§6.3`、`ADR-024`：Phase 1 要求在 `RuntimeService` 接线 `RunQuotaTracker`（`calls=4, input=16000`）；`chat_structured()` 支持 `attempt_timeout=8.0` 且 `wiki_navigate` 显式 `max_retries=0`；补齐 `wiki-index`（`FLAT/CATEGORIES/CATEGORY_PAGES`）与 `wiki-read-pages`（≤3 页、总正文 ≤12,000 字、1 跳摘要 ≤300 字）契约 |
| `M-04` | Major | `verified=false` 引用拦截仅像前端约束且缺人工解阻路径 | `P018 §6.3`：Java 审核发布服务强制拦截未核验 `LLM_DRAFT` 引用（`409 UNVERIFIED_CITATION`）；定义确定性归一规则（NFKC/去换行/折叠空白）及解阻路径（编辑修正、删除引用或带原因的显式 `overrideUnverifiedCitations` + `AuditEvent`） |
| `M-05` | Major | §13 未显式列出需替代的 `07-ai-agent-spec §6.4`、`TEST-AGENT-002`、`AC-048/TEST-KB-002` 与 `ADR-014` 局部修订 | `P018 §13`、`ADR-024`：显式列出被替代的旧词法检索条款、管理端读草案条款及 `ADR-024` 对 `ADR-014` 的局部修订说明 |
| `M-06` | Major | I1–I7 缺 `(tenant_id, community_id, ...)` 复合唯一/外键及数据库级不可变实现机制 | `P018 §4.1/§4.2`、`ADR-025`：按 `ADR-009 #8` 补齐全部双域复合唯一索引与复合外键；明确 I3 `CHECK ((status = 'PUBLISHED') = (published_version_id IS NOT NULL))` 与 I7 PostgreSQL `BEFORE UPDATE` 触发器 |
| `m-01` | Minor | 评测指标 `Recall@5` 与 Step 1 最多选 3 页矛盾 | `P018 §10/§12`、`ADR-024`：统一修订为 `Recall@3 ≥ 90%` |
| `m-02` | Minor | I4 外键列名笔误及 MyBatis-Plus `@Version` 自动递增陷阱 | `P018 §4.2`：修正 I4 为 `(tenant_id, community_id, id, published_version_id)`；I8 注明草稿操作不得调用 `articleMapper.updateById()` |
| `m-03` | Minor | `slug` 唯一域/兼容生成规则与 `knowledge_gap` 上限/归档任务未量化 | `P018 §4.1/§5.2`：明确 `(tenant_id, community_id, slug)` 唯一与兼容确定性生成规则；`OPEN` 缺口上限 200/小区（满额仍累计既有指纹、新指纹记告警）及每日维护任务执行 90 天归档 |

---

## 差量复审（2026-11-26，目标版本：`P018 v0.4.0` + `ADR-024/025 Draft`）

- **结论**：`PASS WITH MINOR`（2 项新增 Minor 精度项 `m-04`、`m-05` 随后已直接闭环，最终残余 `Blocking: 0 / Major: 0 / Minor: 0`）
- **首轮闭环情况**：全部 16 项首轮问题（`B-01`～`B-07`、`M-01`～`M-06`、`m-01`～`m-03`）均已核验 **`CLOSED`**，无新引入 Blocking/Major 矛盾。
- **复审附带 2 项 Minor 精度修补（已落盘）**：
  - `m-04`：`P018 §4.2` 转移表第 3 行补全 `DRAFT`（覆盖 LLM 新建页首版即 `IN_REVIEW` 时调用旧 `updateKnowledgeArticle` 返回 `409 WORKING_REVISION_IN_REVIEW`）。
  - `m-05`：`P018 §4.1` `knowledge_source_document` 将 `import_claim_token` 与 `original_expires_at` 对 `source_format = 'text'` 改为可空，并补充 `CHECK (source_format = 'text' OR (import_claim_token IS NOT NULL AND object_key IS NOT NULL AND original_expires_at IS NOT NULL))`。

---

## Level C Coding Readiness 自查（执行者自查，独立于上述 Spec Review 与负责人审批）

- **检查范围**：P018 Phase 1（核心闭环 MVP）及 Phase 0 传播边界，对照 `.agents/skills/product-doc-driven-design/references/coding-readiness.md` Level C 7 项维度：
  1. **业务不变量 / 角色 / 可见性 / 双域 FORCE RLS**：已闭环（I1～I9、全双域复合外键/唯一索引、`ROLE-001` 全内部受众与 `ROLE-002/003` 活角色过滤及空列表/`404` 语义、`STAFF.allowed_roles` 默认拒绝、下线旧 `knowledge-search`）。
  2. **状态转换 / 审批等级 / 人工确认与副作用**：已闭环（§4.2 完整 12 行状态转移表、`LLM_DRAFT` 强制 `IN_REVIEW` + 服务端 `409 UNVERIFIED_CITATION` 拦截与解阻审计、I9 `OWNER` 开放二次确认与差量审计、`DISABLED` 重发兼容与停用拒并发草稿）。
  3. **数据库约束 / Migration / 存量兼容与部署顺序**：已闭环（`V49+` forward-only、确定性存量回填与初始 `summary`、I7 `BEFORE UPDATE` 触发器、V30 1:N 单一清理权威与 90 天 `extracted_text` 置空、`AC-049` 向后兼容）。
  4. **事务 / 锁 / 并发 / 版本 / 幂等 / 部分失败与审计**：已闭环（I5/I6 `FOR UPDATE` 固定事务顺序、I8 禁 `articleMapper.updateById()` 保护 `Lock Version`、Java Worker 90s 续约与整作业原子落库、`CONFLICT_SKIPPED`、`knowledge_gap_occurrence` 真幂等）。
  5. **敏感数据 / 导入导出 / 外发与跨服务安全边界**：已闭环（`knowledge_outbound_setting` 双点 `403 EXTERNAL_SEND_DISABLED`、业主端 `ownerMessage()` 裁剪内部 ID、PII 强标识符拦截、serviceAuth HMAC）。
  6. **Agent 写权限 / L1-L2-L3 / 超时 / 接管与降级**：已闭环（`wiki-index`/`wiki-read-pages` 仅 L1 只读且白名单限定 `CUSTOMER_SERVICE`、`RunQuotaTracker` 接线与 `wiki_navigate` 8s/`max_retries=0`、`reply-message` TOCTOU `409` → `create_work_item`、`KNOWLEDGE_CURATION` 独立 `http_timeout`/限流/熔断/`curation_templates.py`）。
  7. **可观察验收 / 负向测试 / 独立 Review 与人工验收安排**：已闭环（§9/§10 明确 Java/Python/Web 回归、`Recall@3 ≥ 90%` / `Precision@1 ≥ 85%` 评测集门槛、Phase 1 负责人闭环人工验收与合并前完整门禁）。
- **当前就绪状态**：**Coding Ready（2026-11-26）** — 负责人已批准 Phase 0 传播，`P018 Spec v1.0.0`、`ADR-024`、`ADR-025` 已转 `Active`，受影响的 `02`～`08`、`traceability-matrix`、`00-index`、`CURRENT` 与 OpenAPI v1.1.90 已同步并完成 YAML/`$ref` 校验（本工作树未装 `node_modules`，`check:openapi` 与 `generate:client` 列为 Phase 1 依赖安装后的首步校验）；**Phase 1 代码与 Migration 实施仍待负责人明确实施授权**。
