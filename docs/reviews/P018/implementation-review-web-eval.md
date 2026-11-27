# P018 Phase 1 独立代码 Review：管理端 Web（Ticket 06）与检索评测（Ticket 07）

- 日期：2026-11-27
- 分支：`codex/p018-llm-wiki`（`git diff main...HEAD` + 未跟踪文件）
- 结论：**FAIL**（Blocking 0 / Major 2 / Minor 9）
- 差量复审（2026-11-27）修订结论：**FAIL**（Blocking 1 / Major 1 / Minor 3），见「差量复审」章节
- 最终差量确认（2026-11-27 第二/三次）：**PASS**（Blocking 0 / Major 0 / Minor 0），见「最终差量确认」章节
- 范围：`apps/web/src/admin/knowledge/*`、`apps/web/src/shared/api/errors.ts`、`apps/web/src/__tests__/knowledge-wiki-admin.spec.ts`、`apps/web/src/__tests__/knowledge-search.spec.ts`、生成 Client 的知识端点、`tests/agent_eval/wiki_retrieval/*`、`agent-runtime/tests/test_wiki_retrieval_eval.py`、`docs/reviews/P018/retrieval-eval.md`。

## Scope and method

只读审查：对 main 到工作区的真实 diff 与未跟踪材料逐文件核对；对照 Ticket 06/07、`P018-llm-wiki-knowledge-spec.md` §7/§10、`docs/03-product-design.md` PAGE-KB-001 P018 节、`docs/design-system.md`、`docs/coding-conventions.md`、`docs/08-quality-spec.md` TEST-AGENT-002/TEST-KB-004/005、`docs/06-api-contract.yaml`，并追到服务端 `KnowledgeArticleApplicationService`/`KnowledgeAudienceRule`/生成 Client 与 Python `wiki_navigate`/`compose_answer` 的真实调用路径。

复跑验证（只读）：
- `npx vitest run --root apps/web src/__tests__/knowledge-wiki-admin.spec.ts src/__tests__/knowledge-search.spec.ts` → 46/46 通过（30 + 16）。
- `agent-runtime/.venv/Scripts/python.exe -m pytest tests/test_wiki_retrieval_eval.py -q` → 4/4 通过。
- 评测集静态校验：30 页/77 章节/107 题（92 可回答 + 15 无答案），id 唯一，`expectedPageId`/`expectedSectionId`/`acceptablePageIds` 全部可解析。
- `ruff check`（agent-runtime 项目配置）：1 项 I001（见 Minor）。

## Findings

### Blocking

无。角色门禁（`canManage`）、外发开关、策展区、修订版筛选均未见非 ROLE-001 可达路径；未发现跨受众/跨域泄漏或伪造 PASS 证据。

### Major

**M1. 编辑已发布/停用页会静默丢弃已存在的工作草稿（数据丢失）。**
`apps/web/src/admin/knowledge/KnowledgeBasePage.vue:150-167` 的 `openEdit` 用列表行填充 `form.title/content/summary/aliases`；但列表/详情返回的 `content` 是投影列、`summary/aliases` 取自已发布修订版（`apps/server/src/main/java/com/propertyagent/server/knowledge/application/KnowledgeArticleApplicationService.java:664-676`），而 `updateDraftProjection` 只在 `status=DRAFT` 时执行（同文件 `:214-220`）；停用还会清空 `published_version_id`（`.../repository/KnowledgeArticleMapper.java:303`），故 DISABLED 页返回 `summary=null、aliases=[]`。
影响：已发布页第二次点「编辑」（或该页已有 `DRAFT` 工作草稿）时，标题/摘要/别名/正文回到旧发布态；`submitForm` 的 `updateKnowledgeArticle`（`KnowledgeBasePage.vue:199-210`）整体替换唯一活跃工作修订版，于是上一次保存的草稿内容无提示丢失。DISABLED 页连第一次编辑后的摘要/别名都无法回填。
要求：当 `row.status !== 'DRAFT' && row.workingVersionStatus === 'DRAFT'` 时，用只读 `getKnowledgeWorkingRevision`（ROLE-001，支持 DRAFT/IN_REVIEW，`KnowledgeArticleApplicationService.java:299-308`）回填全部字段，或以明确的「存在工作草稿，请到待审/审核入口处理」阻断；并补行为测试。
测试缺口：现有 30 个用例无一覆盖 `openEdit` 的取值来源。

**M2. 页面级安全门禁只有 `?raw` 字符串断言，不构成行为测试。**
`apps/web/src/__tests__/knowledge-wiki-admin.spec.ts:470-516` 用 `expect(pageSource).toContain(...)` 断言 `canManage`、`isAudienceBroadening`、`confirmOwnerExposure: true`、禁用一键批准等；真正的门禁 `submitForm`（`KnowledgeBasePage.vue:184-197`，`broadening` 时提前 `return` 并弹窗）与 `confirmAudienceChange`（`:252-260`）没有行为用例。
影响：删除弹窗前的 `return`、漏传 `confirmOwnerExposure`、或把「内容先保存、受众后保存」的差量报告顺序改坏，测试仍全绿；Ticket 06 明确要求「组件行为测试」。
要求：不新增依赖（apps/web 无 `@vue/test-utils`/DOM 环境），把提交门禁抽到 `knowledgeWikiMeta.ts`/composable 级别并用 Vitest 覆盖：未勾选不得提交、确认后才带 `confirmOwnerExposure`、内容成功/受众失败如实报告、发布/停用入口可见性。

### Minor

1. `docs/reviews/P018/retrieval-eval.md:18` 写「12 条域外（NO_MATCH）+ 3 条域内（INSUFFICIENT）」，实际 JSONL 为 **NO_MATCH 10 / INSUFFICIENT 5**；`:19` 写「多页可接受 7」，实际 `acceptablePageIds` 长度 >1 的可回答题为 **9**。需改为真实数字。
2. 同文件 `:90` 称新代码 `ruff check` 通过；以 agent-runtime 项目配置运行 `ruff check ../tests/agent_eval/wiki_retrieval tests/test_wiki_retrieval_eval.py` 返回 1 个 I001（`harness.py:39` import 排序）。`scripts/verify.mjs:94` 的 ruff 只在 `agent-runtime` 内运行，故不阻断 CI，但记录不实，建议顺手修正 import 顺序。
3. `tests/agent_eval/wiki_retrieval/fixtures/wiki_pages.json:829` 的 `pageType: "SLA"` 不在 `KnowledgePageType` 枚举（`FAQ/POLICY/SOP/TROUBLESHOOTING/GLOSSARY`，`packages/api-client/src/generated/types.gen.ts:1106`），fixture 目录与 `wiki-index` 契约不一致，真实服务不会下发该值。
4. `apps/web/src/admin/knowledge/knowledgeWikiMeta.ts:268-274` 对未知 PII/动态事实码回显原始枚举（测试 `knowledge-wiki-admin.spec.ts:163` 还断言 `'UNKNOWN'`），与 design-system「未知状态使用安全兜底文案，不直接暴露内部枚举」冲突；`proposalConflictText`（`:281-286`）同样拼出原始 reason。
5. 新建路径无法携带 `confirmOwnerExposure`：`KnowledgeArticleCreateRequest`（`docs/06-api-contract.yaml:9304-9319`）无该字段，但 `POST /knowledge/articles` 的 409 写明可返回 `OWNER_EXPOSURE_CONFIRMATION_REQUIRED`（`:2949`）。UI 的创建弹窗确认（`KnowledgeBasePage.vue:189-193`）在创建时被丢弃（`:229` 只发 `audiences`），若服务端将来落实该 409，重试也永远无法满足。
6. `apps/web/src/admin/knowledge/knowledgeCuration.ts:421-425` 的 `dispose()` 只递增 `requestSeq`；在途 `openReviewRevision` 仍可在卸载后写 `reviewRevision`（`reviewSeq` 未递增）。无可见影响，但与「卸载丢弃迟到响应」的声明不一致。
7. `KnowledgeBasePage.vue:409-411` 的 `outboundBlocked()` 在 `outboundSettings` 为 null（设置加载失败）时也返回 true，提示「请先开启策展外发」，而非「外发设置加载失败」，会误导经理。
8. `knowledge-wiki-admin.spec.ts:220` 用例名「不覆盖本次草稿」与实现不符：页面 `watch(outboundSettings)`（`KnowledgeBasePage.vue:325-329`）会用刷新后的服务端值覆盖 `outboundForm`，测试只断言了 `settings.value`。改标题或补断言。
9. 指标口径不对称：`harness.py:395-400` 的 Recall@3 用 `acceptablePageIds`，Precision@1 却严格要求 `expectedPageId`；9 条多页可接受题（约 10%）会单边压低 Precision@1。可保留保守口径，但需在评测记录中写明，并与 Minor 1 的计数一致。

## Non-blocking observations

- **真实模型评测未执行且如实阻断**：`retrieval-eval.md:7,60-81` 明确不得判 ADR-024 PASS；mock JSON 为 `baseline_only: true`、`threshold_met: null`（`temp/p018-t07/wiki-retrieval-mock.json`），`harness.py:481-486,532` 在缺配置时退出码 2、mock 恒退出 0 且不套门槛。此非代码缺陷，但意味着 Ticket 07 的 `Recall@3 ≥ 90% / Precision@1 ≥ 85%` 验收仍未成立，Phase 1 不能据此标记完成；`docs/CURRENT.md` 尚未记录该待验证状态与手工闭环清单。
- **忠实度指标接近结构同义反复**：`harness.py:370-383` 校验的是系统从真实下发章节截取的 `snippet`，生产 `compose_answer` 本就由系统生成引用（`agent-runtime/src/agents/customerservice/wiki.py:419-445`），因此 1.0 只证明引用管线未被绕过，不证明语义正确；文档已披露这一点，可接受但不应被当作回答质量证据。
- 服务端 `toResponse` 对 ROLE-002/003 仍下发 `workingVersionId/workingVersionStatus`（`KnowledgeArticleApplicationService.java:681-682`），UI 已隐藏该列；建议服务端对非经理省略，作为纵深防御。
- `CONFLICT_SKIPPED` 提案卡片仍会渲染「引用已核验」标签（`KnowledgeBasePage.vue:987-994`），跳过类提案实际无引用，语义误导。
- 策展轮询失败时 `jobError` 文案与继续轮询并存（`KnowledgeBasePage.vue:968`）；并发第二次批准/退回只得到通用「失败」，可提示「正在处理」。
- 列表 `useKnowledgeSearch`（`knowledgeSearch.ts:68-69`）无卸载级 `dispose`，卸载后迟到响应仍写 refs（无可见影响）。
- 受众扩大判定与 `KnowledgeAudienceRule.broaderThan`（`.../domain/KnowledgeAudienceRule.java:74-91`）语义逐分支一致；外发开关 409 刷新、保存失败不误报加载失败、迟到响应丢弃均有真实行为测试；`confirmOwnerExposure` 仅在 `broadening` 时发送，创建/更新路径无绕过。
- 生成 Client 与契约一致：`revisionStatus` 枚举、`workingVersionStatus` 可空、working-revision 四个 operation、`KnowledgeCitationEditRequest` 的 `id/quote/locator` 均与 `docs/06-api-contract.yaml` 对齐；审核区对 404 有专用文案、对外部 ID 只展示截断作业号并提供复制。
- 评测数据本身可审查：题目为手写口语表达（`temp/p018-t07/build_dataset.py:391` 的 `QUESTIONS` 常量，不由页面文本自动生成），抽查的口语题与期望章节内容吻合，未见通过删除 hard-negative 抬分的证据。
- Ticket 07 的交付物目前均未跟踪（`git status --short`：`tests/agent_eval/wiki_retrieval/`、`agent-runtime/tests/test_wiki_retrieval_eval.py`、`docs/reviews/P018/retrieval-eval.md`），提交前需按批准范围纳入版本控制。

## Final conclusion

**FAIL**：Blocking 0 / Major 2 / Minor 9。

M1（重复编辑静默覆盖工作草稿）与 M2（页面安全门禁无行为测试）需修复并做差量复审；其余 Minor 应在收口前处理或明确接受。Ticket 07 的真实模型评测仍处阻断状态，不能据此判定 ADR-024 门槛 PASS。

---

## 差量复审（2026-11-27）

### 复核范围与方法

仅复核相对上轮报告的工作区差量：`KnowledgeBasePage.vue`、`knowledgeCuration.ts`、`knowledgeWikiMeta.ts`、新增 `knowledgeEditor.ts`、`knowledge-wiki-admin.spec.ts`、`KnowledgeArticleApplicationService`/`KnowledgeArticleCreateRequest`/`KnowledgeRevisionRepositoryImpl` 及其集成测试、`docs/06-api-contract.yaml` v1.1.97 与生成类型、`tests/agent_eval/wiki_retrieval/*`、`retrieval-eval.md`、`docs/08-quality-spec.md`。

只读复跑：Vitest `knowledge-wiki-admin.spec.ts` **34/34 通过**；ESLint（`apps/web/src/admin/knowledge` + 该 spec）无输出；pytest `test_wiki_retrieval_eval.py` **4/4 通过**；`--gateway mock` 全量 107 例复跑（Recall@3 0.772 / Precision@1 0.652 / 无答案 0.867 / 忠实度 1.000，与文档一致）；`ruff check`（agent-runtime 项目配置）**仍有 1 项 I001**。

### 上轮发现处置

| 项 | 状态 | 说明 |
|---|---|---|
| M1 | 部分修复 | `openEdit` 已按 `editorNeedsWorkingRevision` 调用 `getKnowledgeWorkingRevision` 回填 title/summary/aliases/contentMd 且加载失败不打开；服务端 DISABLED 摘要/别名与集成测试已补。**残留 category，见 M1r** |
| M2 | 部分修复 | 门禁/校验/可见性已抽为纯函数并有 4 例行为测试，覆盖未确认阻断、确认后放行、受众再变化重新确认、默认受众与发布可见性。**但 `confirmOwnerExposure` 载荷决策未覆盖，触发 B1** |
| m1 | 已修复 | 报告改为 NO_MATCH 10 / INSUFFICIENT 5、多页可接受 9，与 JSONL 一致 |
| m2 | **未修复** | `harness.py:39` import 顺序未变，项目配置下仍报 I001；`retrieval-eval.md:90` 仍称 ruff 通过 |
| m3 | 已修复 | fixture 无枚举外 pageType（30 页/77 章节不变），pytest 数据集用例通过 |
| m4 | 已修复 | 未知 PII/动态事实码改为「其他敏感信息/其他动态事项」，未知冲突原因不再回显内部码 |
| m5（服务端/契约） | 已修复 | create 补 `confirmOwnerExposure`（含 OWNER 未确认 409，`:134-139`）、OpenAPI v1.1.97 与生成类型一致、集成测试覆盖；**前端路径由 B1 阻断** |
| m6 | 已修复 | `dispose()` 递增 `reviewSeq` 并清空审核态 |
| m7 | 已修复 | 加载中/加载失败/开关关闭三态分别提示 |
| m8 | 已修复 | 用例标题改为「409 冲突刷新最新版本并提示重试」 |
| m9 | 已修复 | 评测记录写明 Precision@1 保守口径 |
| 非经理工作修订版元数据 | 已修复 | `toResponse(article, access.manager())` 对 002/003 置空，且有隔离集成测试 |
| 忠实度指标 | 部分改进 | `_faithful` 增加数字 token 回溯，pytest 已覆盖 2.8/9.9 两例；但评测记录 §2 定义未同步，见 N2 |

### 新发现

**B1（Blocking）受众二次确认后 `confirmOwnerExposure` 永远不再发送，OWNER/角色放宽保存必然 409 死循环。**
`KnowledgeBasePage.vue:211-216` 把 `prepareAudienceSubmission(...).requiresConfirmation` 命名为 `broadening`；而 `confirmedBroadening` 一旦记录本次受众，`requiresConfirmation` 即为 false（`knowledgeEditor.ts:57-68`）。两处写请求仍用该变量决定确认标记：`:242`（编辑）与 `:267`（新建后受众接口）——因此确认弹窗之后提交的 `body` 永远不含 `confirmOwnerExposure: true`，服务端 `updateKnowledgeArticleAudiences` 对扩大受众返回 `409 OWNER_EXPOSURE_CONFIRMATION_REQUIRED`（`KnowledgeArticleApplicationService.java:483-485`）。用户重试时 `confirmedBroadening` 仍匹配，不再弹窗、也不会补标记，形成永久失败；新建带 OWNER 的页面只能落默认 STAFF。
要求：`prepareAudienceSubmission` 同时返回 `broadened` 与 `requiresConfirmation`（或 `confirmationGranted`），写请求改用 `broadened`；把请求体构造抽成可测纯函数，新增「确认后 PUT 携带 confirmOwnerExposure=true」行为测试，并补一次编辑/新建 OWNER 受众的端到端验证。
测试缺口：新增的 4 例只断言 `requiresConfirmation`，`pageSource` 仍只做字符串包含，未覆盖载荷；该回归正是上轮 M2 指出的「文案存在但行为可被改坏」。

**M1r（Major）工作草稿 `category` 仍未回填，重复编辑会静默回退该字段。**
`KnowledgeBasePage.vue:163` 无条件用列表行 `category`，`:174-177` 只回填 title/summary/aliases/contentMd，遗漏 `revision.category`（`KnowledgeRevisionResponse` 有该字段，服务端 `updateKnowledgeArticle` 也按修订版保存 category，`KnowledgeArticleApplicationService.java:186-207`）。已发布/停用页存在 DRAFT 工作草稿时，改过的分类在下次编辑回显旧发布分类，保存即覆盖。
要求：回填处补 `form.category = revision.category ?? ''`；将修订版→表单映射抽成纯函数并纳入行为测试，避免再漏字段。

**N1（Minor）DISABLED 页「最近修订版」可能取到被拒绝的草稿，摘要/别名与投影正文不一致。**
服务端按 `max(versionNo)` 选 `latest`（`KnowledgeArticleApplicationService.java:692-696`、`KnowledgeRevisionRepositoryImpl.java:411`），而停用会把并发工作草稿置 `REJECTED`（版本号更高）。因此「先编辑已发布页、再停用」时摘要/别名来自被拒绝草稿，正文/标题仍来自发布投影；新测试只覆盖 publish→disable 无草稿场景。建议取 PUBLISHED/SUPERSEDED 中最大版本，或校验 `content_hash` 与投影一致，并补「存在更高版本 REJECTED 草稿再停用」用例。

**N2（Minor）忠实度定义未与 `_faithful` 数字校验同步，且可能对列表序号/问题复述数字误判。**
`retrieval-eval.md` §2 仍只描述 sectionId/snippet 落地；`harness.py:374-398` 新增「回答中每个数字 token 必须出现在被引用章节」。文档需同步定义与已知局限（编号列表、从问题复述的年份/数量可能误判），否则 live 结果的忠实度口径无法复核。

**N3（保留未决 Minor，原 m2）** ruff I001 与评测记录 §5 的「ruff check 通过」声明均未更新。

### 修订结论

**FAIL：Blocking 1 / Major 1 / Minor 3。**

B1 是 I9 受众确认主路径的回归，直接违反 Ticket 06 验收「受众二次确认后可保存」；M1r 与 B1 同属编辑/受众写路径，建议同一轮修复后一起做差量复审。其余 Minor 可在收口前处理。Ticket 07 真实模型评测仍为阻断状态，修订结论不影响该结论：ADR-024 门槛与 Phase 1 验收仍不得标 PASS。

---

## 最终差量确认（2026-11-27 第二次）

仅复核上轮 B1/M1r/N1/N2/N3 的修复差量，并只读复跑受影响检查。

### 复跑证据

- Vitest `apps/web/src/__tests__/knowledge-wiki-admin.spec.ts`：**34/34 通过**（含新增 `broadened` 断言）。
- `npm run typecheck -w @property-agent/web`：通过（无输出错误）。
- `npx eslint apps/web/src/admin/knowledge apps/web/src/__tests__/knowledge-wiki-admin.spec.ts`：exit 0，无输出。
- pytest `agent-runtime/tests/test_wiki_retrieval_eval.py`：**4/4 通过**；`--gateway mock` 全量 107 例数值不变（Recall@3 0.772 / Precision@1 0.652 / 无答案 0.867 / 忠实度 1.000 / 0 异常）。
- `ruff check --config agent-runtime/pyproject.toml ...`（仓库根目录执行，与处置说明同命令）：**All checks passed**。
- `ruff format --check --config agent-runtime/pyproject.toml ...`：**失败**（`harness.py:425` 需重排为多行 `if`），见 N3r。

### 逐项结论

| 项 | 结论 | 证据 |
|---|---|---|
| B1 受众确认标记 | **已修复** | `knowledgeEditor.ts:60-72` 返回 `{rules, broadened, requiresConfirmation}`；`KnowledgeBasePage.vue:212-220` 弹窗改用 `requiresConfirmation`、两条写路径 `:243`/`:268` 改用 `broadening = audience.broadened`。确认后 `broadened=true` 且页面源码带 `confirmOwnerExposure: true`（spec `:564-568` 断言 `const broadening = audience.broadened`），行为测试 `:509-531` 断言确认后 `broadened=true / requiresConfirmation=false` |
| M1r category 回填 | **已修复** | `KnowledgeBasePage.vue:180` 补 `form.category = revision.category ?? ''` |
| N1 DISABLED 摘要 | **单条接口已修复，列表路径仍有残留（N1r）** | `KnowledgeArticleApplicationService.java:673-679` 过滤 DRAFT/IN_REVIEW/REJECTED；集成测试新增 version_no=2 REJECTED 草稿并断言详情为停用前摘要 |
| N2 忠实度/无答案定义 | **已修复** | `harness.py:425-426` 无答案识别排除 `last_error_code`；`retrieval-eval.md` §2 同步数字 token 与 `last_error_code` 口径 |
| N3 ruff/gitleaks | **check 已修复，format 仍失败（N3r）** | 处置说明的命令 `ruff check` 通过；`ruff format --check` 仍报 1 处。`.gitleaks.toml` 已改为 `[[allowlists]]` + 路径限定（TOML 结构有效），但路径 `agent-runtime/tests/test_repair_leak_risk.py` 在当前树中不存在（仅 `454b16e` 历史提交），该条目为失效配置；因已移除全局正则，属更严格方向，无安全影响 |

### 残留（Minor，不阻断）

**N1r（Minor）列表路径 `latest` 未过滤 REJECTED，DISABLED 页列表摘要仍可能取自被拒草稿。**
`KnowledgeArticleApplicationService.java:577-579` 的 `latestByArticle.merge` 只按 `versionNo` 取最大，未复用 `:673-679` 的状态过滤；`listKnowledgeArticles` 把它传给 `toResponse`。列表响应为此类 DISABLED 页返回被拒草稿的 summary/aliases，而详情返回停用前摘要，两侧不一致；编辑器从列表行回填（DISABLED 无工作修订版时 `workingVersionStatus=null`），仍会带入被拒草稿摘要。
要求：列表装配复用同一过滤谓词（或直接按 `status IN (PUBLISHED, SUPERSEDED)` 取最大版本），并把集成测试扩展到 `GET /api/v1/knowledge/articles` 列表。

**N3r（Minor）`ruff format --check` 未通过且评测记录声明未更正。**
`harness.py:425-426` 的 `if` 需按 ruff format 展开；`retrieval-eval.md:92` 仍写「`ruff check` / `ruff format --check` 通过」，应改文件或改声明（`verify.mjs` 的 Python 门禁只跑 `ruff check`，故不影响 CI）。

### 修订结论

**PASS：Blocking 0 / Major 0 / Minor 2（N1r、N3r）。**

上轮 Blocking（B1）与 Major（M1r）均已按最小修复关闭并有测试/源码断言；N2 完整关闭。剩余两项为 Minor：N1r 只影响 DISABLED 页列表摘要来源一致性，N3r 只影响格式检查与记录准确性，均不构成受众/权限/状态机/数据丢失风险。Ticket 07 的真实模型评测仍为阻断状态，本 PASS 仅针对本次 Web/评测实现代码，不代表 Phase 1 验收或 ADR-024 门槛 PASS。

### 第三次最终确认（2026-11-27）：N1r / N3r 关闭

- **N1r 已修复**：列表装配 `KnowledgeArticleApplicationService.java:577-582` 的 `latestByArticle.merge` 现只合并非 `DRAFT/IN_REVIEW/REJECTED` 修订版，与详情 `:673-679` 同谓词；仓库查询的最大版本子查询同时收窄为 `status IN ('PUBLISHED','SUPERSEDED')`（`KnowledgeRevisionRepositoryImpl.java:411-416`），因此停用清空 `published_version_id` 后仍能取到停用前修订版。`KnowledgeArticleIntegrationTest#disabledPageKeepsLastRevisionSummaryAndAliases` 已扩展到 `GET /knowledge/articles?status=DISABLED` 并断言列表 summary 为「停用前摘要」（helper `listArticles` 见同文件 `:981`）。本轮以代码/测试内容核对为准，未独立重跑 Testcontainers 集成测试（按处置说明的定向通过结论）。
- **N3r 已修复**：`ruff check --config agent-runtime/pyproject.toml tests/agent_eval/wiki_retrieval agent-runtime/tests/test_wiki_retrieval_eval.py` → `All checks passed`；`ruff format --check`（同参数）→ `4 files already formatted`；`docs/reviews/P018/retrieval-eval.md:92` 的 check+format 声明现属实。

**最终结论：PASS（Blocking 0 / Major 0 / Minor 0）。**

上轮 B1（Blocking）与 M1/M1r（Major）已关闭；m1～m9、N1r、N3r 全部关闭或按记录口径更正。剩余仅为此前已列明、明确接受的非阻断观察项（mock 仅为基线、忠实度指标结构同义反复、`.gitleaks.toml` 路径条目指向历史文件等），不计入 Blocking/Major/Minor。Ticket 07 的真实模型评测仍为阻断状态：本 PASS 仅针对 Web/评测实现与本次修复，不代表 Phase 1 验收、ADR-024 门槛或负责人手工验收 PASS。
