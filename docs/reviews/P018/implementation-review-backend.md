---
title: P018 Phase 1 后端/Runtime 独立实现审查（Level C）
status: Active
task_id: P018
review_type: independent-implementation-review
date: 2026-11-27
reviewer: 独立只读 Review 子 Agent（fresh context）
targets:
  - docs/plans/completed/P018-llm-wiki-knowledge-spec.md
  - docs/decisions/ADR-024-llm-native-wiki-two-step-retrieval.md
  - docs/decisions/ADR-025-llm-wiki-curation-draft-only-and-immutable-revisions.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
---

# P018 Phase 1 后端/Runtime 实现审查

## Scope and method

- Diff 基线：`git diff main...HEAD`（`d307147..6c63041`，8 个提交）+ 未跟踪文件（`tests/agent_eval/wiki_retrieval/`、`agent-runtime/tests/test_wiki_retrieval_eval.py`、`docs/reviews/P018/retrieval-eval.md`）。
- 覆盖：T01–T05 全部后端/Runtime 变更，T06/T07 的后端部分（`GET working-revision`、`revisionStatus` 筛选、评测 harness）。Web UI、OpenAPI 全文与文档传播只做交叉核对。
- 已实读并逐条核对：`V49/V50/V51`、`KnowledgeArticleApplicationService`、`KnowledgeRevisionRepositoryImpl`、`KnowledgeCurationWorker/JobRepository/RuntimeClient/DraftParser`、`KnowledgeWikiRepository/ServiceImpl`、`KnowledgeReadAccessService`、`KnowledgeGapRecorder/ServiceImpl/Repository`、`KnowledgeEvidenceGate`、`ToolPipeline`、`ConversationResponseAssembler`、`customerservice/{graph,wiki}.py`、`model_gateway/{client,quota,curation_templates}.py`、评测 harness 与相关集成/单测。
- 实跑：`python -m agent_eval.wiki_retrieval --gateway mock` 复现报告全部数值（107 例，Recall@3 0.772 / Precision@1 0.652 / 无答案 0.867 / 忠实度 1.000 / 异常 0）。
- 未运行：Testcontainers 集成套件（需 Docker）、Java/Python 全量门禁与 `verify:security`；本报告不采信未复跑结果，只核对代码与已记录证据。未修改任何代码、测试、契约或配置。

## Findings

| # | 严重度 | 位置 | 证据与影响 | 必需修复 | 关联测试缺口 |
|---|---|---|---|---|---|
| 1 | **Major** | `apps/server/.../agentbridge/controller/AgentToolController.java:386-394`、`KnowledgeGapRecorder.java:63-88`、`KnowledgeGapServiceImpl.java:40-50` | `create-work-item` 在 ToolPipeline 单一事务内先建 WorkItem、`markWaitingStaff`，随后 `recordIfRequested`。该方法在 `sourceMessageId` 缺 `payload.messageId` 时抛 `409 STATE_CONFLICT`（`AgentRunHandoffService` 直接 throw），`recordOccurrence` 参数不合法时抛 `400`；异常从 executor 冒泡 → ToolPipeline 回滚整个事务并 REJECTED。结果：辅助性的「知识缺口观测」可以阻断 L3 转人工，与 `KnowledgeGapRecorder` 自身文档“保留人工升级主流程，不让辅助观测阻断 L3 转人工”直接矛盾。当前只对“源消息正文为空”做了降级，未覆盖异常路径。 | 把 `recordIfRequested` 包在独立 try/catch + ops_alert（或改为 REQUIRES_NEW 的失败隔离），确保缺口写入失败不影响 WorkItem 与 `WAITING_STAFF`。 | `KnowledgeGapIntegrationTest` 仅覆盖 gapReason 正常/幂等/上限/其他 Agent 拒绝；缺“Run 载荷缺 messageId 或缺口写入失败时 WorkItem 仍成功”的负向用例。 |
| 2 | **Major** | `tests/agent_eval/wiki_retrieval/harness.py:370-383`、`agent-runtime/src/agents/customerservice/wiki.py:580-599`、`agent-runtime/tests/test_wiki_retrieval_eval.py:117` | `_faithful` 校验 `snippet` 是 `deliveredSections[sectionId]` 的子串，但生产 `build_sources` 的 snippet 正是 `section.content.strip()[:300]` 截取，故只要存在引用必为真：`faithfulness == answered/answered == 1.0` 恒成立。该指标无法发现“回答正文编造/超出证据”，却被列为 Quality Spec `TEST-AGENT-002`“回答忠实度 100%”的度量，mock 测试还断言其等于 1.0（自证）。`retrieval-eval.md §3` 以此 1.000 表述“指标管线与证据落地校验有效”，属不可失败指标的过度解读（live 未运行已如实声明，未谎报 PASS）。 | 将指标改名为 citation-grounding 并从“回答忠实度”门槛证据中移除，或新增对回答正文与证据的可判定检查；不得以恒真指标作为验收证据。 | 指标单测（`test_metrics_computation_...`）只构造人造反例，跑真实管线时不可失败。 |
| 3 | Minor | `KnowledgeArticleApplicationService.java:555-571`、`:669-687`、`:494-508` | 列表与详情对 ROLE-002/003 仍下发 `workingVersionId` / `workingVersionStatus`：`listRevisionSummaries` 不区分调用方，`toResponse` 无条件填充。业主向不可见页的 ROLE-002/003 因此能观察到“存在内部草稿/待审修订”及其 UUID，与 §5.1「仅可见 PUBLISHED」的读隔离意图不一致（正文未泄漏，contract 允许该字段）。 | 非经理投影清空 `workingVersionId/workingVersionStatus`（或仅在 `access.manager()` 时填充）。 | `KnowledgeReadIsolationIntegrationTest` 的可见页均无工作草稿，未覆盖“已发布页 + 活跃草稿”对 002/003 的响应。 |
| 4 | Minor | `KnowledgeArticleApplicationService.java:131-161`、`:235-258`；`KnowledgeBasePage.vue:187-233` | I9 的“向 OWNER 开放需二次确认”在 `updateKnowledgeArticleAudiences`（`:470-482`）与 approve（`:427-450`）有服务端 409 强制，但 `createKnowledgeArticle` 接受 `audiences:[OWNER]` 直接落库（仅写审计），`publishKnowledgeArticle` 也无首次 OWNER 暴露校验。前端有确认弹窗，但直连 API 可绕过服务端控制。写入审计含 before/after，未越权（仅 ROLE-001）。 | 为 create 增加 `confirmOwnerExposure` 并在服务端强制（或禁止 create 传入 OWNER，统一走受众接口）。 | 无“create 携带 OWNER 未确认 → 409/拒绝”用例；`KnowledgeArticleApplicationServiceTest` 无相关分支。 |
| 5 | Minor | `wiki.py:92-98, 224-242`；`harness.py:405-408` | Step 1 工具失败/超时统一走 `_no_match` → `knowledgeGapReason=NO_MATCH`（符合 Spec §5.2 对 Step 1 错误的要求），但评测把任何 `NO_MATCH` 计为“无答案识别”正确，故网关/工具故障也会提高该指标（15 条无答案子集可被系统性故障刷满）。Recall 门槛仍会失败，不构成整体误判。 | 指标区分“模型判定无答案”与“基础设施失败”（利用 `last_error_code`/outcome 单独统计）。 | 无“工具失败不被计入无答案识别”的断言。 |
| 6 | Minor | `KnowledgeArticleApplicationService.java:359-380` | `discardKnowledgeWorkingRevision` 只写应用日志，不写 `AuditEvent` 也不写 `knowledge_article_event`；publish/disable/approve/受众变更均有审计。经理退回/丢弃原因（`reject_reason`）只有数据库行与易失日志可追溯。 | 补 `AuditEvent`（含 articleId/revisionId/rejectReason/from→to）。 | 状态机测试断言 REJECTED 与槽位释放，但未断言审计存在。 |
| 7 | Minor | `agent-runtime/src/model_gateway/client.py:209`；`runtime/knowledge_curation.py:106-113`；`KnowledgeCurationJobRepository.java:144-155` | 策展调用 `chat_curation` 固定 `agent_run_id=""`，`curate-chunk` 未把 `jobId` 传入观测；`markSucceeded` 只写 `model_id/prompt_version`，`model_config_revision` 列恒 NULL。Spec §6.3 要求“全量记录 model_run_id / model_id / prompt_version / token 审计”，当前无法把模型观测与策展作业/令牌消耗关联。 | 将 jobId 作为观测关联键（或独立 curation run id）并写入 `model_config_revision`。 | `test_knowledge_curation.py` 只验证 60s/策略隔离/严格解析，未验证观测关联字段。 |
| 8 | Minor | `tests/agent_eval/wiki_retrieval/fixtures/wiki_pages.json`、`questions.jsonl`（生成脚本 `temp/p018-t07/build_dataset.py`） | 107 题/30 页由实施期一次性脚本自行编写，非 Quality Spec 与 Spec §10 所述的“真实小区标注问题集”。报告未声称其来自真实业主，但也未标注该口径差异；未来 live 结果能否作为 ADR-024/§10 门槛证据需负责人确认。 | 在评测记录中显式标注数据集来源与“非真实业主标注”的验收限制，或补充真实标注集。 | 无 provenance 校验（不可能由测试覆盖），需文档/负责人确认。 |

## Explicit non-blocking observations

- `KnowledgeRevisionRepositoryImpl.updateStatus`（`:163-184`）无来源状态谓词，正确性依赖调用方与 I7 触发器；未来新增调用点存在把 `REJECTED` 直接置 `PUBLISHED` 的被误用风险。
- DB 仅对 `knowledge_article_version` 内容列做不可变保护；`knowledge_section`/`knowledge_citation`（PUBLISHED 修订版的行）无 I7 等价约束。当前应用路径只改工作修订版，未发现可达破坏路径。
- `agent-runtime/src/orchestrator/routing.py:67` 仍 `return "knowledge_search"`，已无对应节点/工具，属死代码。
- `KnowledgeGapRepository.upsertGap` 对 `ARCHIVED/RESOLVED` 指纹只累加 `occurrence_count/last_seen_at`，不重开为 `OPEN`；已归档问题复发后不会再进入待处理列表。
- `KnowledgeCurationScheduler` 与 `KnowledgeGapMaintenanceScheduler` 固定用 `app.seed.tenant-id/community-id` 单小区运行；V1 单小区可接受，多小区部署会静默跳过其他小区。
- `expireLeases` 把过期 RUNNING 直接标 `FAILED`、不重投（`KnowledgeCurationJobRepository.java:157-167`）；与 Worker 注释一致，但和 Quality Spec §13.3 泛化的“租约过期任务可重新领取”口径不同，建议确认意图。
- `reply-message` 证据复核与消息写入同处 READ COMMITTED 事务，未加行锁；门禁 SELECT 与 INSERT 之间并发停用仍有毫秒级窗口（Spec 只要求幂等前复核，未要求加锁）。
- 复核确认无 Blocking 类隔离/状态机缺口：新表均 `ENABLE+FORCE RLS` 且唯一索引/跨表外键带 `(tenant_id, community_id)` 前缀；I1/I2 部分唯一索引、I3 CHECK、I4 复合外键、I5/I6 固定顺序、I7 触发器、`SKIP LOCKED` claim、90s 续约、整作业单事务、`CONFLICT_SKIPPED`、`knowledge_gap_occurrence` 幂等、200 上限与 90 天归档、外发开关双点校验、旧 `knowledge-search` 下线、业主端裁剪均有实现与对应测试。
- `revisionStatus` 筛选（`KnowledgeArticleMapper.java:124-142`）与前端标签（`knowledgeWikiMeta.ts:141-146`）在可达状态下同语义；`ROLE-002/003` 对 `DRAFT/IN_REVIEW` 返回 200 空列表。
- Mock 基线数值可复现且未被当作模型质量；live 未执行（缺网关配置）在报告中如实说明，未发现“PASS”谎报。

## Final conclusion（首轮，已被下节差量复审取代）

**FAIL**

- Blocking: **0**
- Major: **2**（#1 L3 转人工可被缺口写入失败阻断；#2 忠实度指标恒真、不可作为验收证据）
- Minor: **6**（#3–#8）

在上述 Major 关闭前，Phase 1 后端/Runtime 不应判定通过独立 Level C Review。

---

# 差量复审（2026-11-27，修订结论以此节为准）

## 复核范围与方法

- 只读复核工作区未提交差量：`AgentRunHandoffService`、`KnowledgeGapRecorder`、`KnowledgeArticleApplicationService`、`KnowledgeArticleCreateRequest`、`KnowledgeRevisionRepositoryImpl`、`KnowledgeGapIntegrationTest`、`KnowledgeArticleIntegrationTest`、`KnowledgeReadIsolationIntegrationTest`、`docs/06-api-contract.yaml`、`docs/08-quality-spec.md`、生成 Client、评测 harness/测试/记录；顺带核对了关联的 Web 提交路径与 `.gitleaks.toml`。未重跑 Docker/Testcontainers 套件与全量门禁。
- 复跑：`python -m agent_eval.wiki_retrieval --gateway mock`（107 例，Recall@3 0.772 / Precision@1 0.652 / 无答案 0.867 / 忠实度 1.000 / 异常 0，与记录一致）；`pytest tests/test_wiki_retrieval_eval.py -q` → 4/4；`npm run check:openapi` → valid（61 warnings，均为既有 no-unused-components）。

## 首轮发现处置核验

| 首轮 ID | 处置 | 复核结论 |
|---|---|---|
| #1 L3 被缺口写入阻断 | `AgentRunHandoffService.findSourceMessageId` 返回 `Optional`；`KnowledgeGapRecorder.recordIfRequested:63-112` 对 agentType/reason/源消息缺失降级为日志返回并 catch `RuntimeException`；新增 `KnowledgeGapIntegrationTest#missingSourceMessageIdDoesNotBlockHandoffOrRecordGap`（200 + WAITING_STAFF + 0 缺口） | **CLOSED**。确定性 409/400 路径已不可达；新增测试与 `KnowledgeWikiFixtures` 的 agent_run 写入形状一致（未运行，需 Docker）。残余：`findOwnerMessageContent`/`recordOccurrence` 仍在同一事务内，数据库异常仍会回滚建单（见非阻塞观察）。 |
| #2 忠实度恒真 | `harness.py:370-395` 增加“回答正文数字 token 必须出现在被引用章节原文”；`test_wiki_retrieval_eval.py:54-110` 增加“凭空 9.9 元判失败”合成用例；`retrieval-eval.md §2` 明确 ①引用落地 ②数字可回溯、不覆盖语义改写 | **CLOSED**。指标已可失败（b snippet 不落地、d 编造数字均判 false），mock 1.000 只是启发式回答原文照抄的结果，报告不再将恒真指标当作语义忠实度。残余：纯格式化差异会造成误报（如 “2.80” vs “2.8 元” 通过，但 “70%” vs “百分之七十” 失败），属保守口径，见非阻塞观察。 |
| #3 非经理看到工作修订版元数据 | `KnowledgeArticleApplicationService:517`、`:583-589`、`:665-709` 按 `access.manager()` 置空；新增 `KnowledgeReadIsolationIntegrationTest#nonManagerNeverSeesWorkingRevisionMetadata`（002 列表/详情 null、经理非 null） | **CLOSED**。 |
| #4 create 绕过 I9 二次确认 | `KnowledgeArticleCreateRequest` 新增 `confirmOwnerExposure`；`KnowledgeArticleApplicationService:134-139` 含 OWNER 且未确认 → 409；契约 1.1.97 + 生成 Client 同步；新增 `createWithOwnerAudienceRequiresExplicitConfirmation`（409 且 0 行落库、确认后 201） | **CLOSED（服务端）**，但关联 Web 改造引入新 Major（见下）。 |
| #5 无答案识别混入基础设施失败 | `harness.py:405-410` 排除 `error_code` 非空 | **CLOSED（代码）**；记录文档未同步，见 Δm2。 |
| #6 丢弃/退回无审计 | `KnowledgeArticleApplicationService:384-388` 写 `DISCARDED` 事件 + `KNOWLEDGE_REVISION_DISCARDED` 审计（含 reason/versionId/revisionNo）；V9 事件表无 action 枚举约束，写入合法 | **CLOSED**。 |
| #7 策展模型观测不可关联 | 未改（`model_config_revision` 仍 NULL） | **接受为 Minor**：`model_id`/`prompt_version` 已落作业行，Python 仍发观测（仅缺作业关联键与 revision），不影响 DSL/发布正确性。**不必本轮修复**，但须在 CURRENT/ExecPlan 形成可追踪的已接受 Minor 与后续项（例如 Phase 2 或运维观测项），否则不接受静默留存。 |
| #8 数据集非真实业主标注 | `retrieval-eval.md §1` 新增“标注口径”段，明确人工编写、非真实日志、需负责人确认 | **CLOSED**。 |

## 新发现

| # | 严重度 | 位置 | 证据与影响 | 必需修复 | 测试缺口 |
|---|---|---|---|---|---|
| Δ1 | **Major** | `apps/web/src/admin/knowledge/knowledgeEditor.ts:57-68`、`KnowledgeBasePage.vue:215, 242, 267, 295` | `prepareAudienceSubmission` 把 `requiresConfirmation = isBroadening && !same(confirmed, rules)` 同时当作 `broadening` 使用。用户勾选确认后 `confirmedBroadening=rules`（`:295`），`broadening` 变 false，受众更新/创建后的受众接口 body 不再携带 `confirmOwnerExposure`（`:242`、`:267`），而服务端 `KnowledgeArticleApplicationService:480-486` 对扩大受众强制要求该标志 → **首次保存必 409**；内容先落库、受众更新失败，重试仍不带标志，经理无法从 UI 向 OWNER 开放或放宽 STAFF 角色。该回归由本轮“create 走独立受众接口”改造引入（HEAD 版本的 `broadening` 独立于确认状态，会正确带标志）；新增行为测试 `knowledge-wiki-admin.spec.ts:509-517` 反而断言确认后 `requiresConfirmation=false`，却无任何用例把该标志与请求体关联，`pageSource` 断言仍全绿。属 Web 审查轴，但直接阻断本轮 I9 修复的闭环，且现有 `implementation-review-web-eval.md` 的行号指向重构前代码，需刷新。 | `prepareAudienceSubmission` 同时返回 `isBroadening` 与 `requiresConfirmation`；请求 body 用 `isBroadening` 决定是否带 `confirmOwnerExposure`，弹窗门禁继续用 `requiresConfirmation`。 | 行为级用例（同 `implementation-review-web-eval.md` Major 2 建议）：确认后请求必须含 `confirmOwnerExposure: true`，未确认不得发请求。 |
| Δm1 | Minor | `KnowledgeArticleApplicationService:695`、`KnowledgeRevisionRepositoryImpl:407-416` | `latest` 取“最大 version_no（不限状态）”。`DISABLED` 页若停用前存在活跃草稿，I6 会把它置 `REJECTED(ARTICLE_DISABLED)`，此时详情/列表用 `title/content`（发布投影）配 `summary/aliases`（被拒草稿），字段来源不一致；`openEdit` 对 DISABLED 页不走工作修订版回填，保存会把被拒草稿的 summary/aliases 静默带入下一版。 | 计算 `latest` 时排除 `REJECTED`（或仅取 `SUPERSEDED/PUBLISHED/DRAFT/IN_REVIEW`）。 | 新增的 `disabledPageKeepsLastRevisionSummaryAndAliases` 只覆盖“停用且无草稿”；缺“停用时有活跃草稿”的用例。 |
| Δm2 | Minor | `docs/reviews/P018/retrieval-eval.md:31` | 无答案识别率定义仍写“gap_reason 为 NO_MATCH/INSUFFICIENT 且无引用回复”，未写代码新增的 `error_code` 排除，指标口径与实现漂移（mock 数值恰好不受影响：13/15）。 | 定义补“排除工具/模型基础设施失败（`last_error_code` 非空）”。 | 无（文档口径）。 |

## Explicit non-blocking observations（差量）

- 缺口写入仍与建单同事务：`recordOccurrence`/消息读取的数据库异常仍会让 L3 建单回滚；确定性失败已消除，建议后续以 REQUIRES_NEW/事件化进一步隔离，记录为改进项即可。
- 忠实度数字校验采用子串匹配，千分位/百分比/中文数字等格式化差异会保守误报；作为确定性底线可接受，但真实 live 结果需人工抽查，不得据单个 FAIL 推断模型编造。
- `.gitleaks.toml` 新增全局正则 `PRIVATE-OWNED-FIXTURE-2639`，该字符串仅存在于 `agent-runtime/tests/test_repair_leak_risk.py`（`454b16e`）；建议改为路径限定 allowlist，避免未来同名 token 被全局放行。
- `docs/06-api-contract.yaml` create 的 `confirmOwnerExposure` 描述写“否则 409 … 并写差量审计”，但 409 路径在建页前返回、不写审计（审计仅在成功路径），措辞易误读，建议澄清。
- `implementation-review-web-eval.md` 引用的行号（如 `KnowledgeBasePage.vue:189-193`、`:229`）与重构后代码不对应（当前 `submitForm` 起始于 `:209`，create 受众分支在 `:267`），其结论需在本次重构后重跑差量复审。
- 未运行：`KnowledgeGapIntegrationTest`、`KnowledgeReadIsolationIntegrationTest`、`KnowledgeArticleIntegrationTest` 的新增用例均需 Docker/Testcontainers；本轮仅做代码与夹具形状核对。

## 修订结论（第 1 轮，已被下节第 2 轮取代）

**FAIL**

- Blocking: **0**
- Major: **1**（Δ1 Web 确认后不带 `confirmOwnerExposure`，I9 受众扩大从 UI 不可完成；首轮 #1/#2 已关闭）
- Minor: **2**（Δm1 DISABLED + REJECTED 摘要混用；Δm2 无答案识别口径文档漂移）
- 已接受 Minor：首轮 #7（策展模型观测关联），需落盘追踪

后端/Runtime 首轮 2 个 Major 均已闭环；当前 FAIL 仅由 Δ1 造成，需 Web 侧修复并补行为测试后重跑差量复审。若治理上将 Web 轴与后端轴分开结论，则本报告的后端轴为 **PASS（Blocking 0 / Major 0）**，但 P018 Phase 1 整体仍为 **FAIL**。

---

# 差量复审第 2 轮（2026-11-27，最终结论以此节为准）

## 复核范围与方法

只读复核 Δ1/Δm1/Δm2 及契约与 gitleaks 措辞修正；未重跑全量。定向执行：
- `npx vitest run --root apps/web src/__tests__/knowledge-wiki-admin.spec.ts` → **34/34 通过**。
- `mvn -o -Dtest=KnowledgeArticleIntegrationTest#disabledPageKeepsLastRevisionSummaryAndAliases+createWithOwnerAudienceRequiresExplicitConfirmation test` → **2/2 通过，0 failures**（真实 PostgreSQL + 迁移 V49–V51）。
- `mvn -o -Dtest=KnowledgeGapIntegrationTest#missingSourceMessageIdDoesNotBlockHandoffOrRecordGap test` → **1/1 通过**。
- `mvn -o -Dtest=KnowledgeReadIsolationIntegrationTest#nonManagerNeverSeesWorkingRevisionMetadata test` → **1/1 通过**。
- `mvn -o -Dtest=KnowledgeStateMachineIntegrationTest test` → **16/16 通过**（覆盖共享 `listRevisionSummaries` 变更的状态机回归）。
- `npm run check:openapi` → valid（61 既有 warnings）；`.gitleaks.toml` TOML 解析通过（本机无 gitleaks 可执行文件，未实际执行扫描）。

## 逐项核验

| ID | 处置 | 结论 |
|---|---|---|
| Δ1 确认后不带 `confirmOwnerExposure` | `knowledgeEditor.ts:48-70` 现返回 `broadened` 与 `requiresConfirmation` 两个字段；`KnowledgeBasePage.vue:216-217` 用 `audience.broadened` 生成请求标志、用 `requiresConfirmation` 控制弹窗；`knowledge-wiki-admin.spec.ts` 断言确认后 `broadened` 仍为 true 且页面使用 `audience.broadened`（行为 + 绑定双断言），并实跑 34/34 | **CLOSED**。确认后 `broadened=true` → 两处受众请求均带 `confirmOwnerExposure: true`；未确认仍被弹窗阻断；受众改动后重新要求确认。 |
| Δm1 DISABLED 摘要混用 | `KnowledgeRevisionRepositoryImpl:410-415` 的 latest 子查询新增 `v2.status IN ('PUBLISHED','SUPERSEDED')`；`KnowledgeArticleApplicationService:677-682` 再过滤 DRAFT/IN_REVIEW/REJECTED 作为纵深防御；`KnowledgeArticleIntegrationTest` 用例先 disable 再插入 `version_no=2 REJECTED` 草稿，断言仍取停用前摘要/别名，实跑通过 | **CLOSED**。被拒/活跃草稿不再成为 DISABLED 页摘要来源，`summary/aliases` 与发布投影 `title/content` 同源；用例已真实执行。 |
| Δm2 无答案识别口径 | `retrieval-eval.md:31` 已补“`last_error_code` 为空”的排除条件，并说明工具失败/超时不得计为正确识别 | **CLOSED**。 |
| create 409 契约措辞 | `docs/06-api-contract.yaml:9323` 改为“必须为 true，否则 409；确认创建后写入受众差量审计”，与实现一致（409 零副作用、成功才写审计） | **CLOSED**。 |
| gitleaks 假密钥范围 | `.gitleaks.toml` 拆为两条 `[[allowlists]]`；`PRIVATE-OWNED-FIXTURE-2639` 仅限 `agent-runtime/tests/test_repair_leak_risk.py`（`regexTarget="match"` + `paths`），TOML 解析通过 | **CLOSED**。全局放行面已消除；建议 CI 的 `verify:security` 在合入前实际执行一次以确认 gitleaks v8.30.1 对 `[[allowlists]]` 的解析（本机无法执行）。 |

## 残余非阻塞观察

- 缺口写入仍与建单同事务，数据库异常理论上仍可回滚 L3 建单；确定性失败路径已消除，作为后续改进项即可。
- 忠实度数字子串校验对格式化差异保守误报（如“百分之七十”），live 结果需人工抽查。
- `implementation-review-web-eval.md` 的行号仍与重构后代码不对应，应在其自身差量复审中刷新（与本报告结论不冲突）。
- `model_config_revision`/token 级策展审计仍按已接受 Minor 处理；`docs/CURRENT.md` T05 条目已记录该已知边界与由 Runtime Gateway 观测承载的事实，满足可追踪要求。

## 最终结论

**PASS**

- Blocking: **0**
- Major: **0**
- Minor（开放）: **0**
- 已接受 Minor: 1（首轮 #7 策展模型观测关联，已在 CURRENT 记录并有后续口径）

首轮 2 个 Major、差量轮 1 个 Major 与全部 Minor 均已关闭，且关键修复已用真实 PostgreSQL 定向集成测试与 Web 行为测试复跑验证；P018 Phase 1 后端/Runtime 通过独立 Level C 差量复审。整体合入仍需按 Quality Spec 执行适用完整门禁、真实模型评测（live，当前缺网关配置）与负责人手工闭环验收，本 PASS 不替代这些门禁。
