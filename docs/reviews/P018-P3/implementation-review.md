# P018 Phase 3（多 Agent Wiki 扩展）Level C 独立代码评审记录

| 字段 | 值 |
|---|---|
| 评审日期 | 2026-11-27 |
| 评审基线 | `codex/p018-llm-wiki`（相对基线提交 `4583a5f` 的全部工作区变更与新增 Phase 3 文件，零 DB Migration） |
| 评审范围 | `P018-P3-T01`～`T05`：Java `WikiScope`/工具白名单/修订版与章节检索/`staff-query-tools-v7`/多受众检索调试沙盒、OpenAPI `v1.1.100` 与生成 Client、Python 员工助手 `v7`/共享 3.0s 软超时轻量 Wiki 模块/维修 `wo-v2`/追缴 `col-v2`/沙盒 `SELECT_INTERNAL_PAGES`、Web 多受众沙盒与外发开关文案、多 Agent 固定 Eval（mock + live `deepseek-flash`） |
| 风险级别 | Level C（跨 Agent 权限与活角色隔离、PostgreSQL FORCE RLS 与事务边界、`internal_wiki_outbound_enabled` 外发闸门、配额安全垫与 3.0s 硬墙钟软降级、Prompt 注入隔离、L2/L3 与资金红线） |
| 评审方式 | 双轴并行独立只读评审（Standards 轴 + Spec & Security 轴），全部 Major/Minor 修复后执行独立差量复审 |
| 最终结论 | **PASS（Standards: Blocking 0 / Major 0 / Minor 0；Spec & Security: Blocking 0 / Major 0 / Remaining Code Minors 0；Q1～Q12 全部 PASS）** |

## 一、第一轮双轴评审发现与闭环

### 1. Standards 轴

| 编号 | 级别 | 发现摘要 | 修复与验证 |
|---|---|---|---|
| ST-1 | Major | `KnowledgeSearchServiceImpl.extractSectionSnippet()` 中段截取加前后 `...` 最长可达 206 字，而 Python `facts.py` `_long_field(row, "snippet", 203)` 与 `sectionHeading`（80 字 vs DB `VARCHAR(300)`）会静默丢弃合法片段与长章节标题 | `extractSectionSnippet()` / `boundedSnippet()` 将含 `...` 总长严格封顶至 `≤200` 字并按代理对码点安全截断；`facts.py` 将 `sectionHeading` 提升至 300、`snippet` 提升至 210；在 `KnowledgeSearchServiceImplTest` 与 `test_p018_phase3_multi_agent_wiki.py` 补长标题与中段 200 字回归。差量复审 **CLOSED**。 |
| ST-2 | Major | `searchPublishedWiki()` 无 SQL 关键字预筛直接 `LIMIT 100` 并全量拉取 100 页未截断 `s.content`，社区超 100 页存在静默漏检及堆/超时风险 | `KnowledgeWikiRepository` 新增 `searchDirectPublishedPages`（SQL 参数化 `ILIKE ... ESCAPE '\'` 覆盖全部已发布页标题/摘要/别名/`headings_json` 数组元素/章节标题与正文，保留 FORCE RLS 与 `audiencePredicate`）与 `listPublishedSectionsPreview(..., 4000)`（SQL `LEFT(s.content, ?)`）；`KnowledgeSearchServiceImpl` 先直查再做有界 n-gram 回退。差量复审 **CLOSED**。 |
| ST-3 | Minor | `headingsJson` 原始 JSON 字符串匹配会导致 `[` `"` `,` 误命中 | `KnowledgeSearchServiceImpl` 解析 `headingsJson` 为 `List<String>` 后逐项匹配，并补标点负向单测。差量复审 **CLOSED**。 |
| ST-4 | Minor | `StaffFinanceToolController.java` 残留未使用 `WikiScope` 导入 | 移除未使用导入。差量复审 **CLOSED**。 |
| ST-5 | Minor | `internal_wiki.py` / `repair/nodes.py` / `collection/nodes.py` 在异步路径内重复同步读盘加载 Prompt；`collection/nodes.py` 内联导入 `lookup_internal_wiki` | Prompt 读取统一加 `@lru_cache`；`collection/nodes.py` 提升顶层导入。差量复审 **CLOSED**。 |
| ST-6 | Minor | `runtime/knowledge_sandbox.py` `SELECT_INTERNAL_PAGES` 未拒绝 `audience="OWNER"` 或缺失 | `stage_payload_present()` 强制 `audience in ("REPAIR", "COLLECTION")`，补 422 回归单测。差量复审 **CLOSED**。 |
| ST-7 | Minor | `KnowledgeSandboxPanel.vue` 存在硬编码 px、`v-for` 索引 key 与手工重复枚举类型；沙盒与 `internal_wiki.py` 局部重复辅助逻辑；`kb-article-004` 关键词拷贝笔误与 4 个 Java 文件 CRLF | Vue 全部迁移至 `tokens.css` 变量、稳定 key 与 `@property-agent/api-client` 派生类型；抽取共享过滤/截断/压缩辅助函数；修正 `kb-article-004` 关键词为 `"客服接待"` 并归一化 4 个 Java 文件为 LF。差量复审 **CLOSED**。 |

### 2. Spec & Security 轴

| 编号 | 级别 | 发现摘要 | 修复与验证 |
|---|---|---|---|
| S-1 | Major | 同 ST-1：`facts.py` 静默丢弃 204～206 字摘要与 81～300 字章节标题（Q7 / §4.1 / `TEST-KB-010`） | 同 ST-1 修复并补双端回归。差量复审 **CLOSED**。 |
| S-2 | Major | `agent-runtime/src/agents/staffassistant/queryloop/demo.py` 未同步 Phase 3：含“欠费/逾期”的制度问句与 `SOP/规范/指引/FAQ` 问句在 `conversationMode` 下可能被误拦补录账期或判定为非业务闲聊（Q2 / Q8 / §4.1） | 扩展 `_KNOWLEDGE_QUERY`（含 `规范|指引|手册|常见问题|条款|口径|SOP|FAQ`，对 `_KNOWLEDGE_QUERY` 与 `_QUERY_TOKEN` 启用 `re.IGNORECASE`）；新增 `_skip_unpaid_clarification` 放行制度问句及非 `fin.bills.unpaid_query` 追问场景下的无账单权限角色；新增 `ROLE-002/003` 欠费制度与 SOP 问句回归（`clarifyEnabled=True/False`），并保持既有 `test_finance_follow_up_still_requires_period` 全绿。差量复审 **CLOSED**。 |
| S-3 | Minor | `kb-article-004` 关键词笔误；`internal_wiki.py` 非错误路径缺统一结构化 `wikiOutcome`/`wikiPageIds`/`wikiLatencyMs` 日志；`wiki-index` `SKIPPED` 未显式带 `"pages": []`；沙盒 `readPages` 未处理中途外发关闭 TOCTOU | 逐项补齐，差量复审全部 **CLOSED**。 |

## 二、自动化验证证据摘要（最终修改后复跑）

| 类别 | 命令 | 结果 |
|---|---|---|
| Java 定向 + 真实库集成 + Modulith | `mvn -f apps/server/pom.xml test "-Dtest=KnowledgeSearchServiceImplTest,KnowledgeWikiToolIntegrationTest,KnowledgeRetrievalSandboxIntegrationTest,StaffToolCatalogTest,StaffFinanceToolControllerTest,FinanceChatIntegrationTest,AgentToolGateIntegrationTest,ModulithStructureTest"` | **PASS**（141 tests, 0 failures, 0 errors, 0 skipped；含 Testcontainers PostgreSQL FORCE RLS 与 Modulith 1/1） |
| Python 全量测试 + Lint + Typecheck | `agent-runtime`: `pytest -q`, `ruff check src tests`, `mypy src` | **PASS**（`pytest` 955 passed / 3 skipped / 0 failed，`ruff` 0 错，`mypy` 88 files 0 错） |
| Web 测试 + 类型 + Lint + 构建 | `npm run test:web`, `npm run typecheck:web`, `npm run lint:web`, `npm run build:web` | **PASS**（61 files / 446 tests passed，`typecheck` 0 错，`lint` 0 error，`build` 成功） |
| 小程序回归 + 契约 + Diff | `npm run test:miniapp`, `npm run check:openapi`, `git diff --check` | **PASS**（miniapp 12 passed / 2 skipped，38 tests passed；OpenAPI v1.1.100 0 errors；Client 已再生成；`git diff --check` 退出码 0） |
| 真实模型 Live Smoke Eval | `.\agent-runtime\.venv\Scripts\python.exe tests\agent_eval\p018_phase3_eval.py --gateway live --output temp/p018-p3/multi-agent-eval-live.json` | **PASS**（`deepseek-flash` **11/11 passed, 0 failed**：覆盖维修 6 场景 + 追缴 5 场景，含 L3 注入不可降级、3.0s 软超时静默降级、外发关闭跳过、空目录 0 导航调用） |
| 本地安全扫描 | `npm run verify:security` | **未完成（环境缺工具）**：退出码 1，本机 Windows 缺少锁定版本 `osv-scanner` v2.5.0 与 `gitleaks` v8.30.1，需在 CI 或具备二进制的环境补跑 |
| Playwright / 负责人手工验收 | — | **待负责人手工验收**（见 [page-acceptance-checklist.md](./page-acceptance-checklist.md)） |

## 三、关键合规基线确认

- **零数据库 Migration**：`apps/server/src/main/resources/db/migration` 零新增、零修改。
- **零新增生产依赖**：Maven / npm / Python 依赖零新增；不立项向量层与 `pg_trgm`。
- **P017 历史兼容与 `deployment_proof`**：目录升级为 `staff-query-tools-v7`，保留 `V6_DIGEST`～`V1_DIGEST` 历史只读兼容；`queryloop/*.py` 变更已通过 `test_query_loop_api.py` 回归，部署时按既有流程执行 `staff_model_check`。
- **Spring Modulith 与 FORCE RLS**：`agentbridge` 仅依赖 `knowledge.api`；全部知识库查询与外发配置读取均在活跃事务内激活 `KnowledgeJdbcScope`（`SET LOCAL`）。
