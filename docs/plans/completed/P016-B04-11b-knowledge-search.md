---
title: P016-B04 Phase 3 11.b 知识搜索实施准备
status: Archived
version: 1.0.0
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-10-08
source_of_truth_for:
  - 11.b搜索切片实施顺序、文件边界和验收证据
related_documents:
  - tasks/P016-B04-11b-knowledge-search-analytics.md
  - docs/reviews/P016-B04-11b-design-review.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - docs/PLANS.md
---

# P016-B04 Phase 3 11.b 知识搜索 ExecPlan

## 1. 元数据

本计划于设计传播后正式Spec Review PASS后创建；2026-10-08负责人M0技术Review PASS并授权编码后转为获准实施状态（Active）。Design Ready YES仅对应搜索切片。实施授权范围为11.b搜索切片的Java/Vue编码与配套测试；Migration/Push/PR/合并仍不自动执行。

2026-10-08负责人独立Review给出Child v0.2.0 PASS、OpenAPI v1.1.41 PASS、Design Ready YES、ExecPlan结构/顺序PASS、ExecPlan技术门槛CONDITIONAL、Coding Ready NO，并授权本轮仅完成M0技术收口（查询取证、错误日志方案、负载基准确认、收口文档），不授权业务编码。M0技术证据见`evidence/P016-B04-11b-m0-technical-evidence.md`。

**2026-10-08负责人M0技术Review PASS并正式授权编码**：Spec Review PASS、Design Ready YES、M0技术Review PASS、Coding Readiness READY、Java/Vue业务编码正式授权。授权范围严格限定11.b搜索切片；按M1（契约/Client）→M2（Java后端）→M3（Vue）→M4（全量回归）→M5（运行验收）串行实施，每里程碑更新进度与证据；M2未过针对性测试不进M3；性能/安全不达标须报告并停止收口。禁止热门排行/命中率/遥测/历史回填/21.b/23.b/23.c，不改Agent searchPublished既有反斜杠技术债，不新增未批准依赖/Schema/索引/扩展。完成后提交实现总结等待负责人独立代码Review与页面验收；不自动M6收口、Push、PR、合并或进入B04 Phase 4。本计划自本记录起为获准实施状态。

## 2. 目标与最终结果

获后续批准并完成实施后，ROLE-001/002/003在可信Tenant/Community范围内按标题/正文keyword、category和status组合搜索知识文章，total/page共谓词共快照，稳定分页，查询加载/空/错误/重试正确。001热门区明确unavailable，其他读取角色不见统计管理区。

这份Draft的当前成果是可审阅实施与验收方案，不是已实现功能。原热门需求、命中率、遥测和历史回填Deferred未实现；来源关联/覆盖/文章时态缺口保留。

## 3. 当前工作区状态

- cwd：`D:\Development\summer_holiday\项目二`；branch：`codex/p016-b04-11b-knowledge-search`。
- 本轮开始已有上轮未提交docs/reviews；tasks主/Child被忽略，不在Git版本历史中。首轮diff与本轮diff/审核快照分别保留，不改忽略规则、不force add。
- Phase1已验收，Phase2 07.b于2026-10-08归档；视觉豁免不延伸至11.b。主Spec旧历史表述由本次11.b批准补充覆盖，不重新审其他Candidate。
- 当前Java只处理status/分页，Vue只传status/分页；新契约与生成Client不是已接线证明。实施前重新git status、分支和Active版本；其他人的变化不能覆盖。

## 4. 工作范围与明确不包含内容

范围：管理列表keyword/category/status/offset/limit、同谓词/快照/排序、安全响应及日志边界、Vue输入/本页建议/异步状态、必要测试/文档与证据。

不包含：热门analysis operation/部分排行榜、命中率、遥测、历史回填、Agent检索/引用/自然语言策略、21.b/23.b/23.c、分类字典/完整候选接口、全库统计卡片、production依赖、索引/扩展/Migration。若性能不足，停在技术方案Review，不偷偷添加索引。

## 5. 关键约束与权威事实

- PRD1.1.32 FR-CS-012/BR-035/AC-048、Product1.1.32 PAGE-KB-001、Domain1.1.15 INV-023/STATE-KB-001、System1.1.25 §5.2/§7.2、OpenAPI1.1.41 listKnowledgeArticles、Quality1.4.43 TEST-KB-002/§15、Traceability1.1.44 FR-CS-012当前切片。
- B01/B02/B03批准值见Child v0.2.0及Review§9；请求/结果/错误只由OpenAPI驱动，不以现有代码缺口覆盖设计。
- category保留大小写/首尾字符、空串精确、未知200空、null非“未分类”，64字符界限按契约校验；keyword trim、不套用Agent200限制，%/_/反斜杠字面转义。
- status省略=DRAFT/PUBLISHED；空/非法400；offset默认0非负int64、limit20且1～100；超total空页保留total。
- count/page共谓词、标题正文括号OR/其余AND、updated_at DESC/id ASC；同一连接只读REPEATABLE_READ，不新增asOf或跨请求冻结。
- Tenant/Community来自可信上下文，显式双域+FORCE RLS；不扩角色。readonly不能替代正确事务连接/RLS GUC证明。
- 400固定“知识列表查询参数无效”/VALIDATION_FAILED；401/403全局，500“服务内部错误”不强制新code，503全局SERVICE_UNAVAILABLE。敏感参数不得进入detail/instance/日志/存储。
- 单knowledge模块查询不适用ADR-021跨模块例外。无状态转换/审计写/幂等键/补偿，不创建新业务事实。

## 6. 目标目录与准确文件清单

| 文件 | 实施影响 |
|---|---|
| `docs/06-api-contract.yaml` | 本轮契约已修订Review；下一轮依批准版本实施，不擅改规则 |
| `packages/api-client/src/generated/types.gen.ts`、`sdk.gen.ts`及生成器实际变更文件 | 仅契约生成产物，禁止手改；本轮生成确定性记录在Review |
| `apps/server/src/main/java/com/propertyagent/server/knowledge/controller/KnowledgeArticleController.java` | 接收keyword/category并安全校验/类型绑定 |
| `apps/server/src/main/java/com/propertyagent/server/knowledge/application/KnowledgeArticleApplicationService.java` | 规范化keyword/请求校验、可信范围、同快照事务 |
| `apps/server/src/main/java/com/propertyagent/server/knowledge/repository/KnowledgeArticleRepository.java` | 增加管理列表查询条件边界，Wrapper不跨层 |
| `apps/server/src/main/java/com/propertyagent/server/knowledge/repository/KnowledgeArticleRepositoryImpl.java` | 共谓词/参数化/双域/稳定排序；不改Agent searchPublished路径 |
| `apps/server/src/main/java/com/propertyagent/server/knowledge/repository/KnowledgeArticleMapper.java` | 仅在显式参数SQL技术Review选定后必要修改；不用跨模块Mapper |
| `apps/server/src/main/java/com/propertyagent/server/config/GlobalExceptionHandler.java` | 知识列表绑定/校验/未知错误的固定响应及敏感日志分支；不重构其他operation |
| `apps/server/src/main/java/com/propertyagent/server/shared/InfrastructureProblemDetailsFilter.java` | 核查/必要调整知识列表503日志分支；仅无query元数据、异常类别，保留原503边界 |
| `apps/web/src/admin/knowledge/KnowledgeBasePage.vue` | 精确输入/本页建议、搜索分页、迟到保护、查询状态与001热门unavailable |
| `apps/server/src/test/java/com/propertyagent/server/knowledge/KnowledgeArticleIntegrationTest.java` | 管理搜索/分类/排序/边界及既有生命周期回归 |
| `apps/server/src/test/java/com/propertyagent/server/knowledge/application/KnowledgeArticleApplicationServiceTest.java`（拟新增） | 规范化/安全校验/共查询参数单元行为 |
| `apps/server/src/test/java/com/propertyagent/server/knowledge/repository/KnowledgeArticleRepositoryIntegrationTest.java`（拟新增） | 参数化/转义/同快照并发屏障/应用角色双域RLS；确需独立类再建 |
| `apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java` | 跨Tenant/同Tenant不同Community的items/total与角色负向 |
| `apps/server/src/test/java/com/propertyagent/server/config/GlobalExceptionHandlerTest.java` | 知识列表参数/500固定响应与日志；其他operation回归 |
| `apps/server/src/test/java/com/propertyagent/server/shared/InfrastructureProblemDetailsFilterTest.java`、`InfrastructureUnavailableHttpIntegrationTest.java`（同目录） | 知识列表Filter/MVC503探针与恢复、已提交响应边界不变 |
| `apps/web/src/__tests__/knowledge-search.spec.ts`（拟新增） | 组件行为、请求逆序、分页/空/错误/权限，不用源码镜像测试冒充交互 |
| `docs/reviews/P016-B04-11b-design-review.md`；获实施授权后的`evidence/P016-B04-11b-evidence.md` | 审批与真实证据分开；证据不含真实检索词/原始消息 |
| Child/Batch、Traceability、P016/CURRENT、index与本计划 | 只同步实际进度；达交付才CHANGELOG |

核查/回归而非计划修改：`KnowledgeSearchServiceImpl.java`及其测试、SecurityConfig读取权限、KnowledgeArticle DTO、Runtime nodes/grounding测试、miniapp。所有新辅助业务类若确需新增，先更新本清单经技术Review，不扩到其他模块。

## 7. 里程碑与实施顺序

| 阶段 | 工作与退出证据 |
|---|---|
| M0设计与技术Review | **已完成（2026-10-08）**：设计传播/契约/Spec Review、负责人独立Review、M0技术收口（evidence/P016-B04-11b-m0-technical-evidence.md）、Coding Readiness READY与编码授权全部闭环 |
| M1契约/生成一致性 | 接受OpenAPI1.1.41及本轮生成产物；OpenAPI/Client确定性通过，不手改Client |
| M2后端查询 | 条件规范化→共参数谓词→只读快照/排序/双域RLS→安全参数与错误日志；定向单元/集成/屏障/权限证据 |
| M3前端 | 严格生成Client接线；分类输入/本页建议、分页回1、loading/empty/error/retry/迟到响应；组件行为与typecheck/lint/build |
| M4回归/全量 | knowledge CRUD/AgentPUBLISHED、SecurityIsolation、customerservice/Runtime/miniapp，统一verify；已知基线失败单列处理不隐藏 |
| M5运行验收 | 可销毁隔离库+真实Nginx/Java认证HTTP、正常/错误日志探针与恢复；代表性知识负载EXPLAIN/k6，负责人页面功能与视觉验收 |
| M6收口 | 已通过的证据/未验收/风险如实记录；必要传播、CHANGELOG与归档；负责人验收前不宣称Phase完成、不自动进入23.b |

M0之后各阶段均未获本轮授权，不得从Draft直接开始业务实施。契约/Client生成不是M2的编码授权。

## 8. 编码就绪门禁

- [x] B01～03批准、Active产品/契约/质量/追踪传播完成；当前搜索切片设计无Blocking。
- [x] 本次正式设计Spec Review PASS、Design Ready YES；独立Draft结构/文件/验收责任准备。
- [x] 负责人独立Spec/ExecPlan Review（2026-10-08）：Child v0.2.0 PASS、契约设计PASS、结构/顺序PASS；技术门槛CONDITIONAL由M0取证收口。
- [x] 管理列表参数化SQL/共谓词/LIKE ESCAPE/排序、同连接REPEATABLE_READ和RLS GUC注入技术Review证据（2026-10-08完成，evidence/P016-B04-11b-m0-technical-evidence.md §2：现状反斜杠漏报已定位、拟改进转义+ESCAPE+绑定参数闭环、application_role双域RLS实证、updated_at DESC/id ASC稳定全序、RR同快照vs RC漂移对照、Agent PUBLISHED路径零共享）。
- [x] 知识列表绑定/校验/MVC/Filter隐私边界及不会影响其他operation的分支方案Review（同evidence §3：L1-L6泄露路径逐条处置、固定400 detail、instance无query（Spring字节码证据）、URI精确匹配分支不波及其他operation、回归清单）。
- [x] 代表性知识文章负载基准确认（2026-10-08负责人确认：500/5,000篇、正文p50 2KiB/p95 16KiB、20类别、60/30/10状态、选择率0/1%/10%/全量、5/20并发、30s预热+120s采样；仅测试负载非容量承诺；数据生成/EXPLAIN/P95方案已冻结于evidence §4）。
- [x] 负责人完整Coding Readiness拍板（2026-10-08：READY）与业务编码授权（Java/Vue，范围限11.b搜索切片）。

自检Not Ready，Coding Ready未批准。未运行的功能/性能/HTTP/视觉检查均为实施后交付门禁，不能伪造为M0已通过。

## 9. 变更传播

本轮设计已按PRD→Product/Domain→System/OpenAPI→Quality/Traceability→Child/Batch/P016/CURRENT/index传播；无Agent行为变化，不改Agent Spec。未来发现新业务/API/Schema规则先回权威文档Review。tasks为工作Spec、docs/reviews审核快照/diff为证据；不得把快照当第二份独立Spec修改。

实施/测试实际进度更新本计划/Child；完成验收才Traceability计交付、CURRENT/CHANGELOG与归档。仅影响必要事实，不整批升版或清理无关技术债。

## 10. 验证和人工验收

### 自动化与权限隔离

逐项执行Child§6/Quality TEST-KB-002：标题/正文/字面特殊字符、分类精确空值/未知/长度、status/分页错误、同时间UUID排序、共谓词/快照与跨请求变化；ROLE001/002/003、004/005/匿名；同Tenant不同Community和不同Tenant同词/分类。应用角色事务连接设GUC，测试无BYPASSRLS，不能用migration_role测RLS。

快照测试设屏障让写事务在count完成后/page之前提交：当前请求items/total仍来自旧一致快照；新请求可见新数据。禁止用sleep碰运气或声称跨请求不漂移。

Web用真实挂载组件/受控API Promise：连续两次筛选逆序完成，断言items/total/loading均来自最新请求；空态与错误不同，重试保留输入且不持久化；清空classification省略参数/回1；只001热门unavailable。不改miniapp/Python业务，仍经统一回归。

### 命令（业务授权后，非本轮已执行结果）

- 根目录：`npm --registry=https://registry.npmmirror.com run verify`，覆盖Web/miniapp类型/构建/测试、OpenAPI/Client、Java verify、Python ruff/mypy/pytest。项目Runtime通过uv使用项目环境，禁止D:/claude_env开发解释器。
- 根目录必要时：`npm --registry=https://registry.npmmirror.com run verify:security`。
- Java目录`apps/server`：`./mvnw.cmd -Dtest=KnowledgeArticleIntegrationTest,SecurityIsolationIntegrationTest,GlobalExceptionHandlerTest,InfrastructureProblemDetailsFilterTest test`，新增测试类落地后加入；JDK17按Active基线，不虚构已通过。
- 根目录Web：`npm --registry=https://registry.npmmirror.com run test:web -- --run src/__tests__/knowledge-search.spec.ts`，再typecheck:web/lint:web/build:web及完整verify。若Vitest workspace参数路径不同，先按现有web脚本确认，不照抄错误命令。
- Client check脚本会重生成并对HEAD，未提交生成差异会使check:client非零；必须区分预期工作diff与非确定性，不能修改门禁脚本使其“全绿”。使用两次生成完整16产物哈希对比记录确定性，Git可提交后再执行正常check:client。

### 真实HTTP与日志隐私

使用唯一命名可销毁本地隔离PostgreSQL，应用/迁移角色分离，try/finally恢复并清理仅该实例；不操作共享/生产库，不执行本轮Migration。获授权后以现有Schema部署隔离实例，不新增Schema。

真实Nginx→Session/Java链路验证搜索/分页/角色/双域和400/401/403/500/503。合成唯一keyword/Referer探针包含%/_/反斜杠；日志在受控环境有界读取，assert不存在原词及URL编码形式，不将探针值/消息正文写共享报告。成功文章本来含词仅合法结果，不误判持久化。503涵盖Session Filter与MVC DB故障及恢复；500故障注入只在测试环境，不开生产调试日志。

Nginx按实际运行server验证property_safe；访问日志不记录query或Referer，Java诊断只无query元数据/异常类别/关联ID。禁止将普通Runtime日志/checkpoint作为热门业务统计。

### 代表性知识负载与性能（基准已冻结）

既有门槛为Quality§15/NFR-PERF-002：代表性非AI查询服务端P95≤1秒、可见结果≤2秒。不套用07.b的Conversation/Message合成数据。

**2026-10-08负责人确认冻结**：固定种子合成两档 **500/5,000篇**，正文p50约2KiB/p95约16KiB，20个自由category、PUBLISHED/DRAFT/DISABLED为60%/30%/10%，选择率0/1%/10%/全量，两个Tenant与同Tenant第二Community的相似文章。该值只为测试负载、不是容量承诺；数据生成、EXPLAIN(ANALYZE,BUFFERS)与k6 P95方案细节冻结于`evidence/P016-B04-11b-m0-technical-evidence.md` §4。

确认后执行无词/标题/仅正文/特殊字符/分类/组合、第一页/较深offset/空结果，EXPLAIN(ANALYZE,BUFFERS)只对合成隔离库；记录SQL参数化形状、数据规模、行估算/扫描/排序、耗时及计数与分页一致性。k6按5/20并发、30秒预热+120秒采样，每场景独立报告P95/错误率、版本/CPU/内存/网络/计划（2026-10-08负责人已确认）。计数含同授权集合、页最大100，不用全量正文物化。

如P95或资源不满足，保留失败证据、停止收口，提出索引/扩展/方案与成本，单独Review后才占Migration号。不能临时截断搜索范围、只搜标题、降数据量或输出假0来过门槛。

### 负责人页面验收

负责人确认keyword标题/正文/特殊字符、精确分类/清空/本页建议、状态/翻页、空/失败/重试及最新请求结果；001热门unavailable、002/003无分析内容；目视检查中文状态、布局/可访问性。07.b视觉豁免不自动应用；无负责人明确验收不关闭Phase。

## 11. 风险与恢复方式

- 不完整引用/文章时态：分析Deferred，保留原需求与未来数据门槛，不回填、不发布部分统计。
- 敏感词错误泄露：先核定列表响应/日志分支，再以绑定/DB/Filter注入和真实Nginx探针验证；失败不得声称隐私验收通过。
- 并行/脏工作：实施前检查状态与基线，不覆盖、不reset/checkout；同文件并行变动先核对再修改。
- 查询性能：负载与SQLReview先行；未批准不增加生产索引/扩展/依赖。无Migration，恢复仅回退本任务代码/部署，不删除业务数据。
- 前端竞态：请求序号/取消防迟到覆盖，失败保留内存输入；无写操作，重复GET安全重试。
- 验证干扰/已有失败：不并行跑同一个target构建；全量失败单列复现与原因，不把既有失败隐藏或批量修改无关模块。

## 12. 进度

- [x] 2026-10-08：静态核查、负责人B01～03批准并传播、契约/正式设计Spec Review PASS，Design Ready YES。
- [x] 2026-10-08：本独立Draft结构/影响/矩阵准备。
- [x] 2026-10-08：负责人独立Review完成（Child v0.2.0 PASS、契约PASS、结构/顺序PASS、技术门槛CONDITIONAL、Coding Ready NO）；授权M0技术收口——查询取证、错误/日志方案、负载基准确认、收口文档完成，证据见`evidence/P016-B04-11b-m0-technical-evidence.md`。
- [x] 2026-10-08：负责人M0技术Review PASS、Coding Readiness READY、正式授权Java/Vue编码（范围限11.b搜索切片）；本计划转获准实施状态。
- [x] M1契约/生成Client一致性验证（2026-10-08：check:openapi 0 errors/68 warnings；generate:client 两次 SHA-256 一致且与 HEAD 零差异；check:client EXIT=0；证据 evidence/P016-B04-11b-m1-client-evidence.md）。
- [x] M2后端查询实施与针对性测试（2026-10-08：主代码7文件（Mapper参数化SQL/Repository转义/Service校验+REPEATABLE_READ/Controller String参数/GlobalExceptionHandler知识列表分支日志脱敏/Filter日志收敛）；六类针对性测试 **61/61 全绿**（单元8、错误日志7、Filter回归6、HTTP搜索13、Repository转义/快照/RLS 7、隔离矩阵20）；Agent检索零改动；证据 evidence/P016-B04-11b-m2-backend-evidence.md）。
- [x] M3前端实施与组件行为测试（2026-10-08：knowledgeSearch.ts 行为模块 + KnowledgeBasePage.vue 接线（keyword/category 输入、本页建议、三态+迟到保护、001 热门 unavailable、移除命中率面板）；knowledge-search.spec.ts 9/9 行为测试；Web 全量 275/275、typecheck/lint/build 通过；证据 evidence/P016-B04-11b-m3-frontend-evidence.md）。
- [x] M4全量回归（2026-10-08：Java **948/948**（923基线+M2新增25）两次独立运行一致；Web 275/275+typecheck/lint/build；miniapp；OpenAPI 0 errors/68 warnings、check:client EXIT=0；Python ruff/mypy src/pytest 全绿；Agent检索回归含于Java全量。环境性阻碍如实记录：repackage 因用户本地8080服务持有target jar句柄未能完成（测试与编译完整）；verify:security 的osv-scanner/gitleaks工具不在环境（GitHub releases不可达），本轮无依赖变更（package-lock/pom/uv.lock零diff））。
- [x] M5运行验收（2026-10-08：一次性隔离库+spring-boot:run真实应用；合成负载500/5,000档（60/30/10精确）；真实HTTP探针 **23/23**（转义/选择率/组合/分页/固定400×7/隐私/401/instance无query）；EXPLAIN 500档1.8-7.6ms、5,000档14.6-56.8ms（Seq Scan+top-N Sort预期形态，无需索引）；P95压测 **全部达标**（5,000档6场景×5/20并发最大P95 564.67ms<1s、零错误；500档抽测达标；k6缺位以等口径Node实现、5s+30s压缩时长如实记录）；日志脱敏探针 **零泄露**（原词/query串0次）；隔离环境已清理、常驻库与用户服务零接触。证据 evidence/P016-B04-11b-m5-runtime-acceptance.md）。
- [x] 实现总结提交负责人独立代码Review与页面验收（2026-10-09 Review修复后复验通过）。
- [x] M6收口（2026-10-09）：负责人手工页面视觉/功能验收通过；CHANGELOG v1.20.0 计交付；本计划与Child Spec归档；Push/PR随后执行，合并由负责人决定。
- [x] 独立Review缺陷修复（2026-10-09）：DEFECT-01 失败后旧结果残留（load开始清空+listState四态互斥）、DEFECT-02 未分类占位误筛选（占位不可点/真实"未分类"独立计数）；行为测试15/15、Web全量281/281（Commit 1c6043f）。
- [x] M4补齐（2026-10-09）：完整verify ALL CHECKS PASSED（Java 948/948 BUILD SUCCESS、Web 281/281、miniapp、OpenAPI/Client、Python）；verify:security本地工具缺失（osv-scanner/gitleaks不可安装）如实标记待GitHub CI验证，不伪称通过。
- [x] M5补齐（2026-10-09）：Nginx→Java→PG真实链路探针23/23、角色矩阵6/6、500注入/503恢复、Java+Nginx双日志零泄露；两档完整时长P95（30s+120s）24轮零错误、最大P95 569.84ms<1s全达标（证据 docs/reviews/P016-B04-11b-review-fixes-evidence.md）。
- [x] 负责人手工页面视觉/功能验收（2026-10-09 通过）。

## 13. 发现与意外

正常引用持久链存在，但nullable来源、非知识ANSWER混用、无最终Run关联、发布文章编辑回草稿无状态事件；不能用现有sources提供可信热门。

现有页面本页分类已明确标注，真正缺的是候选完整性；负责人选择本页建议方案，不增加候选API。GlobalExceptionHandler/InfrastructureFilter当前打印异常，安全错误/日志需要列入后续必要影响。

现有check:client按HEAD判断，未提交生成产物时预期失败不等于生成不确定；本轮采用两次生成完整哈希比较，不改检查脚本。

## 14. 决策日志

| 日期 | 决策/状态 | 理由与边界 |
|---|---|---|
| 2026-10-08 | 负责人B01/02/03批准，映射B04-D27/28/29 | 搜索独立可验收、分析Deferred、分类精确/本页建议、稳定查询/安全错误；不授权业务实施 |
| 2026-10-08 | 正式设计Review PASS | Active传播/契约/验收已闭环；负责人独立Review仍待完成 |
| 2026-10-08 | Draft计划与Not Ready自检 | 查询/隐私技术证据及代表性负载确认未齐；不宣布Coding Ready |
| 2026-10-08 | 负责人独立Review：Child v0.2.0/契约/结构PASS，技术门槛CONDITIONAL，Coding Ready NO；授权M0技术收口 | M0四项技术门槛由本轮取证收口（evidence/P016-B04-11b-m0-technical-evidence.md）；业务编码仍禁止 |
| 2026-10-08 | 转义算法冻结：先转义反斜杠再转义%/_，配合显式ESCAPE '\\'（参数绑定闭环） | 现状searchPublished转义法在keyword含反斜杠时确定性漏报（取证实证）；管理列表用新算法，Agent路径缺陷登记技术债不本轮修 |
| 2026-10-08 | 管理列表查询显式REPEATABLE_READ+显式双域条件（RLS为防御纵深第二层） | 现状默认READ COMMITTED下count/page漂移实证（6 vs 7）；RLS必须以application_role取证（超级用户绕过假阳性已实证） |
| 2026-10-08 | 代表性负载基准冻结：500/5,000篇、2KiB/16KiB、20类、60/30/10、选择率0/1%/10%/全量、5/20并发 | 负责人确认；仅测试负载非容量承诺；不达标即停、单独提索引方案Review |
| 2026-10-08 | 负责人M0技术Review PASS、Coding Readiness READY、正式授权Java/Vue编码 | 范围限11.b搜索切片；M1→M5串行、M2门禁先行；禁热门排行/命中率/遥测/回填/21.b/23.b/23.c/Agent反斜杠债/未批依赖与Schema；M6/Push/PR/合并/Phase 4不自动 |

无新ADR；不变更ADR-021范围。代表性负载数值经负责人2026-10-08确认冻结。

## 15. 结果与复盘

当前完成设计准备+M0技术收口，不是功能交付；搜索尚未接线，未来分析需求保留。M0查询取证/错误日志方案/负载基准已完成并留证（evidence/P016-B04-11b-m0-technical-evidence.md）；剩余负责人完整Coding Readiness拍板与单独编码授权；所有实施后检查未运行、页面验收未做。结果与证据见Review§13与M0 evidence。

## 16. 修订记录

- 2026-10-08 v0.1.0：在传播后Spec Review PASS基础上创建独立Draft；冻结批准边界并列技术Review/测试/HTTP/性能/页面及恢复方案，不授权执行。
- 2026-10-08 v0.2.0：负责人独立Review结论落地（Child/契约/结构PASS、技术门槛CONDITIONAL、Coding Ready NO）；M0技术收口完成——查询取证（转义/RLS/排序/快照）、错误与日志隐私方案、负载基准冻结、收口追溯；证据归`evidence/P016-B04-11b-m0-technical-evidence.md`；保留Design Ready YES，Coding Ready维持未批准。
- 2026-10-08 v0.3.0：负责人M0技术Review PASS、Coding Readiness READY、正式授权Java/Vue编码（限11.b搜索切片）；计划转获准实施状态，登记实施范围/门槛/禁止事项与M1～M5串行进度。
