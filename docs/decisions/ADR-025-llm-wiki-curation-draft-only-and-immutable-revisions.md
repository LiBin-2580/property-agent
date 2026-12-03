---
title: LLM 策展零自动发布与不可变修订版双态模型
decision_id: ADR-025
status: Active
date: 2026-11-26
owners:
  - 项目负责人
reviewers:
  - 独立只读 Spec Review（docs/reviews/P018/design-review.md）
  - 项目负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/plans/completed/P018-llm-wiki-knowledge-spec.md
  - docs/reviews/P018/design-review.md
  - docs/decisions/ADR-002-agent-risk-levels.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-024-llm-native-wiki-two-step-retrieval.md
  - docs/02-v1-prd.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
---

# ADR-025 LLM 策展零自动发布与不可变修订版双态模型

## 问题

在 P018 引入 LLM 作为底座维护 Wiki 知识体系（导入 PDF/DOCX 编译拆页、合并更新已有知识页、补全摘要与链接）的同时，必须解决五个会直接影响业务正确性、可用性与数据安全的结构性问题：
1. LLM 生成/更新的 Wiki 内容如何受人工审核与外发开关约束，避免幻觉、Prompt 注入或未经授权的内部文本外发直接生效？
2. 既有实现中“编辑已发布文章会退回 `DRAFT` 并清空 `publishedAt`（旧假设 2）”会导致修改文档期间客服瞬间失去依据，且草稿编辑递增 `knowledge_article.version` 会触发制度对照 409 冲突；同时需明确定义 `DISABLED` 重发、停用清理并发草稿及草稿丢弃的状态转移；
3. 3～8 人小团队中经理（`ROLE-001`）既是作者又是发布人，如何兼顾安全门禁与手工改文案的效率？
4. V30 的 `knowledge_article_source` 对 `article_id` 存在 `UNIQUE` 1:1 约束且绑定 90 天 MinIO 清理，如何在不破坏 `AC-049`/`TEST-KB-003` 且不产生 MinIO 孤儿对象的前提下升级为 1:N？
5. 长文档分块编译需 45～60 秒单次超时，而现有 `ModelGatewayClient._post()` 硬编码 15 秒超时且 P017 `staff_templates.py` 参与 `deployment_proof` 哈希，如何做到零回归隔离？

## 背景与约束

- Agent 写操作遵循 L1/L2/L3 风险分级（`ADR-002`），影响业主对外答复依据的知识发布不可放权 LLM 自动发布。
- 现有 `KnowledgeArticle.version` 标有 MyBatis-Plus `@Version`，且 `KnowledgeComparisonService` 依赖其校验 `409 KNOWLEDGE_SOURCE_CHANGED`。
- 现有 `DocumentImportCredentialRepository.successSourceVisible()` 与 `DocumentImportMaintenanceService` 90 天清理均依赖 `knowledge_article_source`，必须在单一权威表上完成清理避免双轨竞态或孤儿对象。
- 现有 `ModelGatewayClient._post()` 固定 `timeout=15.0s`，`new_assistant_model_policy()` 共享 `_assistant_bucket`，且 `staff_templates.py` 计入 P017 `deployment_proof`。

## 可选方案

### 方案 A：不可变修订版 + 单活跃工作草稿 + 策展独立故障域与 V30 单一归口 1:N（已选）

- 优点：
  - 将**知识页（Knowledge Page）**身份与不可变**内容修订版（Revision）**分离（数据库 `BEFORE UPDATE` 触发器锁死 `PUBLISHED`/`SUPERSEDED` 不可变），显式替代旧假设 2；草稿操作不触碰 `knowledge_article` 行（禁用 `articleMapper.updateById()`），保护 `Lock Version` 与制度对照；
  - 部分唯一索引同时约束每页至多 1 个 `PUBLISHED` 修订版（I1）和至多 1 个活跃工作修订版（I2）；`ROLE-001` 手工 `DRAFT` 允许直发，`LLM_DRAFT` 强制 `IN_REVIEW` 并由 Java 服务端强制校验引用落地（`409 UNVERIFIED_CITATION`），遇已有活跃草稿标 `CONFLICT_SKIPPED` 不覆盖；停用（I6）自动将并发活跃草稿置 `REJECTED(ARTICLE_DISABLED)`，`DISABLED` 无草稿重发时原子克隆最新 `SUPERSEDED` 保持 `STATE-KB-001/TEST-SM-002` 兼容；
  - 将 `knowledge_source_document` + `knowledge_article_source_link`（1:N）前置至 Phase 1，回填存量 `knowledge_article_source` 并冻结旧表，由 `knowledge_source_document` 作为唯一 90 天清理权威（同步删 MinIO 原件并将 `extracted_text` 置 `NULL`），同时保持 `POST /knowledge/documents/import` 兼容 `AC-049`；
  - 独立 `knowledge_outbound_setting` 表落实小区级外发开关（默认关闭，双点 `403 EXTERNAL_SEND_DISABLED`）；Java Worker（90 秒可续约租约）分块调用 serviceAuth `POST /internal/runtime/knowledge/curate-chunk` 并整作业原子落库；Model Gateway 扩展受策略白名单约束的 `http_timeout`、完全独立的 `(curation_bucket, curation_circuit)` 与独立 `curation_templates.py`（零影响 P017 `deployment_proof`）。
- 缺点：
  - Phase 1 需同步迁移受旧假设 2 与 `AC-048/TEST-KB-002`（`ROLE-002/003` 读草稿）影响的存量测试；
  - 同一页面不支持多条草稿分支并行编辑。
- 风险：
  - 页面态、修订版态与兼容投影列若未在单一事务按固定顺序更新可能漂移；通过 I1～I9 数据库约束/触发器与 I5/I6 固定事务顺序强制兜底。

### 方案 B：保留旧假设 2 或允许 LLM 自动发布

- 优点：表结构改动较小。
- 缺点：编辑已发布制度期间客服立即无依据转人工；允许 LLM 自动发布违背 `ADR-002` 与 BR-008。
- 风险：生产可用性与安全红线不可接受。

### 方案 C：允许单页无限多并行草稿分支，且将策展耦合进 P017 `staff_templates.py` / `AgentRun`

- 优点：理论上支持多人并发改同页。
- 缺点：对 3～8 人物业团队过度复杂，且会破坏 P017 `deployment_proof` 哈希、撞击 `AgentRun` 60 秒总超时与 15 秒 `httpx` 硬限制、并与在线员工对话共享限流桶。
- 风险：高耦合与必然超时故障。

## 最终决定

采用 **方案 A**：

1. **规范术语与不可变修订版**：确立 **知识页 / 内容修订版（Revision）/ 章节（Section）/ 乐观锁版本（Lock Version）**；所有新表与索引按 `ADR-009 #8` 使用 `(tenant_id, community_id, ...)` 前缀；以 `CHECK ((status = 'PUBLISHED') = (published_version_id IS NOT NULL))` 与 `BEFORE UPDATE` 触发器在数据库层强制 I3/I7；草稿操作不调用 `articleMapper.updateById()` 保护 `Lock Version`（I8）。
2. **完整双状态机与分层审核**：数据库部分唯一索引强制 I1/I2；`ROLE-001` 手工 `DRAFT` 允许直发，`LLM_DRAFT` 强制 `IN_REVIEW` 并由 Java 服务端校验引用落地（`409 UNVERIFIED_CITATION`，提供修正/删除/带原因审计覆写三条解阻路径）；`DISABLED` 无草稿重发自动克隆最新 `SUPERSEDED` 为新修订版兼容 `STATE-KB-001`；I6 停用时拒绝并发活跃草稿；禁丢弃未发布页唯一草稿；遇已有活跃草稿的策展更新标 `CONFLICT_SKIPPED`；提案链接落为 `knowledge_link(status='PROPOSED')`，批准后转 `ACTIVE`。
3. **V30 单一归口 1:N 与外发开关**：保留 `POST /knowledge/documents/import` 兼容 `AC-049`，新增 `POST /knowledge/curation-sources` 复用 V30 解析；回填并冻结 `knowledge_article_source`，由 `knowledge_source_document` 单一承担 90 天 MinIO 清理并同事务将 `extracted_text` 置 `NULL`；`knowledge_citation` 的已归档状态由 `knowledge_source_document.cleanup_status='DELETED'` 派生。新增 `knowledge_outbound_setting`（默认关闭，`ROLE-001` 配置与差量审计），作业创建与 Worker 派发双点 fail-closed `403 EXTERNAL_SEND_DISABLED`。
4. **策展编排与网关隔离**：`POST /knowledge/curation-jobs` 返回 `202 Accepted`，Java Worker 持 90 秒可续约租约分块调用 serviceAuth `POST /internal/runtime/knowledge/curate-chunk`，全分块成功去重校验后整作业原子落库（失败则整作业 `FAILED` 零孤儿草稿）；`ModelGatewayClient._post()` 新增受控 `http_timeout`（策展最高 60s），隔离独立 `(curation_bucket, curation_circuit)` 与独立 `curation_templates.py`。

## 选择理由

该方案同时守住了“LLM 零自动发布”“已发布服务不中断”“V30 90 天清理单一权威零孤儿对象”“不破坏 P017 `deployment_proof` 与在线限流域”四条底线，并以“经理手工直发 + 单活跃草稿 + 逐页独立审核”保持 3～8 人物业团队的低摩擦体验。

## 代价与后果

- Phase 0/1 须同步更新 `docs/02-v1-prd.md`、`docs/04-domain-model.md`、`docs/08-quality-spec.md` 与受旧假设 2、`AC-048/TEST-KB-002` 影响的存量测试。
- Phase 1 同步收紧管理端人工读接口（`GET /knowledge/articles*`、`/compare*`），按库内活角色过滤且对无权/草稿详情返回 `404`。

## 影响范围

- 数据库 Migration（`V49+`）：`knowledge_article` 扩展、`knowledge_article_version`（含 I7 触发器）、`knowledge_section`、`knowledge_article_audience`、`knowledge_link`、`knowledge_citation`、`knowledge_source_document`、`knowledge_article_source_link`、`knowledge_outbound_setting`、`knowledge_curation_job`、`knowledge_gap`、`knowledge_gap_occurrence`。
- Java `knowledge` 模块应用服务、V30 清理任务、后台策展 Worker 与安全控制。
- Python `agent-runtime`：`/internal/runtime/knowledge/curate-chunk`、`model_gateway/curation_templates.py` 与 `ModelGatewayClient._post(http_timeout)`。

## 验证与复审条件

- **验证**：覆盖 I1～I9 数据库约束/触发器与并发事务集成测试、`DISABLED` 重发与停用拒草稿测试、`CONFLICT_SKIPPED` 测试、`409 UNVERIFIED_CITATION` 与解阻审计测试、V30 90 天清理与 `extracted_text` 置空测试、`403 EXTERNAL_SEND_DISABLED` 双点测试、整作业失败零孤儿草稿测试及策展熔断不波及在线通道/P017 `deployment_proof` 回归测试。
- **复审触发条件**：未来若扩展到大型物业集团多角色协同编审（多人并发改同页多草稿分支）或允许非 `ROLE-001` 直接编辑草稿，需重新评估 I2 单工作草稿约束与多级审批流。
