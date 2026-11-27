# P018 Phase 2（管理端完整 Wiki 工作台）Level C 独立代码评审记录

| 字段 | 值 |
|---|---|
| 评审日期 | 2026-11-27 |
| 评审范围 | `codex/p018-llm-wiki` 工作区相对 `HEAD` 的全部 P018 Phase 2 变更（T01～T05：Migration V52、Java Workbench/Links/Gaps/Sandbox、Python `runtime/knowledge_sandbox.py`、OpenAPI `v1.1.99`、Web 零依赖引擎与 8 个工作台组件、Playwright E2E） |
| 风险级别 | Level C（权限与角色隔离、V52 FORCE RLS、状态机与防环、限流与外部模型沙盒隔离、XSS/v-html 零容忍） |
| 评审方式 | 双轴并行独立只读评审（Standards 轴 + Spec 轴），修复后差量复审 |
| 最终结论 | **PASS（Standards: Blocking 0 / Major 0 / Minor 0；Spec: Blocking 0 / Major 0 / Minor 2）** |

## 一、第一轮双轴评审发现与闭环

### 1. Spec 轴

| 编号 | 级别 | 发现摘要 | 修复与验证 |
|---|---|---|---|
| S-1 | Blocking | `KnowledgeLinkRepository.activateProposedLinks` 未做有向无环检测，且 `rollbackRevision` (`PUBLISH`) 不应顺带转正无关 `PROPOSED` 链接 | `KnowledgeWorkbenchApplicationService.rollbackRevision` 移除 `activateProposedLinks` 调用；`KnowledgeLinkRepository.activateProposedLinks` 先获取单小区 `pg_advisory_xact_lock` 并对 `SUPERSEDES`/`PREREQUISITE` 执行有向可达性防环检测，仅对无环提案通过 `AND status='PROPOSED'` 转正。差量复审 **CLOSED**。 |
| S-2 | Major | 检索沙盒限流使用 JVM 内存 `ConcurrentHashMap` + `synchronized` 而非 PostgreSQL `pg_advisory_xact_lock`，且缺少全链路 25 秒总超时预算 | `KnowledgeRetrievalSandboxApplicationService` 改为短事务 `TransactionTemplate` 内获取 `pg_advisory_xact_lock(hashtextextended(..., 7))`，原子校验 5/分钟、50/日配额并同事务写脱敏 `KNOWLEDGE_RETRIEVAL_SANDBOX_RUN` 审计占位后释放连接；全流程强制 25s 聚合 deadline，按剩余预算调用 `KnowledgeSandboxRuntimeClient` 并在超预算时降级 `SANDBOX_TIMEOUT`。差量复审 **CLOSED**。 |
| S-3 | Major | `GAP_TO_FAQ` 可选 `targetArticleId` 未校验 `PUBLISHED` 状态，可能选中 `DISABLED` 页面 | `KnowledgeCurationJobApplicationService.gapToFaq` 增加 `"PUBLISHED".equals(target.getStatus())` 校验（否则返回 `409 STATE_CONFLICT`）。差量复审 **CLOSED**。 |
| S-4 | Minor | `DELETE /links/{linkId}` 允许删非 `ACTIVE` 记录，可能破坏 `REJECTED` 防重提案留痕 | `KnowledgeLinkApplicationService.deleteLink` 与 `KnowledgeLinkRepository.deleteActiveById` 限制仅删除 `ACTIVE` 链接；`KnowledgeLinksPanel.vue` 仅对 `ACTIVE` 渲染「移除」按钮。差量复审 **CLOSED**。 |
| S-5 | Minor | `approveLink` 加锁前读取状态、`keyword` 缺 `maxLength: 200` 校验 | 全部链接写接口先加单小区锁再重读；`KnowledgeWorkbenchApplicationService` 与 `KnowledgeGapAdminApplicationService` 增加 `keyword.length() > 200` 校验。差量复审 **CLOSED**。 |
| S-6 | Minor | `KnowledgePageReader.vue` 章节目录仅展示静态文本，未支持点击锚点跳转 | 按 `split.sections` 渲染 `[data-section-anchor="sec-N"]`，目录按钮点击平滑滚动至对应章节。差量复审 **CLOSED**。 |
| S-7 | Minor | 链接/缺口目标页选择器复用了筛选后的 `treeNodes` | `KnowledgeBasePage.vue` 维护未筛选全集 `allTreeNodes` 供给链接与缺口目标选择器。差量复审 **CLOSED**。 |

### 2. Standards 轴

| 编号 | 级别 | 发现摘要 | 修复与验证 |
|---|---|---|---|
| ST-1 | Major | 链接与缺口写接口缺少原子状态更新守卫（`AND status=...`）与影响行数检查；`createLink` 对 `RELATED`/`SEE_ALSO` 未加单小区锁 | 全部链接写方法先加 `lockCommunityLinks`，`updateStatusFromProposed`/`deleteActiveById` 均校验 `== 1`；`ignoreGap`/`reopenGap`/`resolveGap` 均加 `lockCommunityGapWrites`（`resolveGap` 同时 `lockArticleInScope`）并校验 `== 1` 后写审计。差量复审 **CLOSED**。 |
| ST-2 | Major | `KnowledgeSandboxRuntimeClient`、`checkEvidenceGateReadOnly`、`extractTargetArticleId` 存在吞异常/无上下文日志 | 均补充带上下文的 `log.warn` 日志，并在 `SandboxRuntimeException` 中透传原始 `Throwable cause`。差量复审 **CLOSED**。 |
| ST-3 | Major | `KnowledgeGapsPanel.vue` 缺迟到响应 `seq` 防护与分页控件 | 增加单调递增 `loadSeq` 防护，并补充 `<el-pagination>` 分页条。差量复审 **CLOSED**。 |
| ST-4 | Minor | `listGaps` 未使用 `REPEATABLE_READ` 共快照 | `KnowledgeGapAdminApplicationService.listGaps` 补齐 `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)`。差量复审 **CLOSED**。 |
| ST-5 | Minor | 新 Vue 组件残留 `11px` 字号与内部枚举原样展示 | 清理全部 `<12px` 字号为 `var(--font-size-secondary)`，并将 `target.status`/`gap.audience`/`catalogMode`/`relation`/`evidenceSufficiency` 全部映射中文标签。差量复审 **CLOSED**。 |
| ST-6 | Minor | Python `runtime/knowledge_sandbox.py` 跨模块导入 `agents.customerservice.wiki` 的 `_` 私有符号 | 在 `agents/customerservice/wiki.py`（位于 P017 `_PROFILE_SOURCES` 之外）公开导出 6 个辅助函数，由 `knowledge_sandbox.py` 正常导入。差量复审 **CLOSED**。 |

## 二、遗留非阻塞项（Minor，供后续迭代参考）

1. **检索沙盒审计前置占位（Spec Minor #1）**：为实现单条 append-only 审计记录原子限流且不在慢 LLM 调用期间持有数据库事务，`KNOWLEDGE_RETRIEVAL_SANDBOX_RUN` 在执行前写入（含脱敏 `questionSummary` 与 `audience`），未再二次追加执行后结果记录（若后续需要同时记录 `outcome`/`totalMs` 可引入独立计数表或完成事件）。
2. **`KnowledgePageEditorDialog.vue` 拆分（Spec Minor #2）**：编辑弹窗（含实时章节切分预览与 `sourceGapId` 绑定）目前内联在 `KnowledgeBasePage.vue` 中，功能与测试完整，后续可独立抽取以降低单文件行数。

## 三、关键合规基线确认

- **零新增生产依赖**：`package.json`、`apps/web/package.json`、`apps/server/pom.xml`、`agent-runtime/pyproject.toml` 均无未授权新增依赖。
- **P017 部署指纹零扰动**：`_PROFILE_SOURCES` 内全部文件零修改。
- **XSS 零容忍**：Phase 2 全部新增/改造组件零 `v-html` / `innerHTML`，并通过 `knowledge-phase2-workbench.spec.ts` 静态门禁锁定。
- **既有功能回归**：`/admin/knowledge/compare` 路由与组件零改动；Phase 1 Wiki 审核、文档导入与设计系统静态契约测试全量通过。
