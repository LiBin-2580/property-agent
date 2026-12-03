---
title: P016-B04 Phase 5 21.b 知识文档文件导入 ExecPlan
status: Archived
version: 1.0.0
owner: 项目负责人
created: 2026-10-11
last_updated: 2026-10-13
related_documents:
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - docs/CURRENT.md
  - docs/plans/completed/P016-admin-api-implementation-roadmap.md
  - tasks/P016-B04-21b-knowledge-document-import.md
---

# P016-B04 Phase 5 21.b 知识文档文件导入 ExecPlan

> 归档结论（2026-10-13）：M0～M5、独立 Review、安全扫描及 2026-10-12 负责人功能/视觉验收通过；PR #58 已合入 main（`f63c260`），并已包含在 PR #60 全门禁成功的 main 基线。按负责人本轮收口指令归档；下文阶段授权/Git 候选记录为历史。公开生产上传的扫描、安全隔离与容量门槛仍未完成。

## 1. 元数据

- Candidate：P014-API-21.b（P016-B04 Phase 5 / W5 文件导入）。
- Child Spec：`tasks/P016-B04-21b-knowledge-document-import.md`（设计已定稿）。
- 负责人：项目负责人（产品/技术）；核心 Review：纵向业务负责人。
- 技术设计依据：System Design §11.3「21.b 演示版实施设计（2026-10-11 定稿，含 PoC 验证）」。
- 契约依据：OpenAPI v1.1.45 `POST /knowledge/documents/import`（`importKnowledgeDocument`；成功重放 201、失败重放返回首次错误状态码）。
- 授权状态：M0～M5 全部通过（含 `verify:security`）；负责人已授权 M5 演示准备、人工验收辅助、必要文档收口与 Git 候选筛选。隔离环境业务闭环已实际完成，负责人功能/视觉验收 PASS（2026-10-12）；本地 Commit 已授权；Push/PR/Merge 未授权。

## 2. 目标与最终结果

允许 ROLE-001 在管理端知识页上传单个 ≤10 MiB、可提取文本的 PDF/DOCX 演示文件，服务端经受限同步解析（独立 Java 子进程）生成一条知识草稿（DRAFT），保留来源元数据与 90 天原件，全程不自动发布、不绕过人工审核。最终交付：

- 管理端知识页单文件导入入口（上传、处理中、成功跳转 DRAFT、失败与重试）。
- Java knowledge 模块同步导入 API、受限解析、MinIO 原件保存、两张新表持久化与定时补偿/清理。
- 按 Quality `TEST-KB-003` 验收矩阵通过自动化与隔离环境验证，经独立代码 Review 与负责人功能/视觉验收后随 B04 批次收口。

## 3. 当前工作区状态

- 分支 `codex/p016-b04-21b-import-preparation`（基于 main `2bef9de`）。M0/M1 基线提交为 `595d5ff feat(knowledge): 建立21.b导入M1基线`；M2/M3 实现及 M5 收口文档组成当前精确本地提交候选；其他任务工作区修改保留。
- 2026-10-11 PoC 位于 `temp/poc-21b/`（git 忽略目录）：17 项用例两轮结果一致，结论已冻结进 System Design §11.3；PoC 程序不进入业务代码，实施完成后可整体删除。
- 23.b/07.b/11.b 已归档；23.c 未授权，不提前实施。

## 4. 工作范围和明确不包含内容

范围内：knowledge 模块导入 API 与解析/存储/持久化、Vue 知识页导入入口、两张新表 Migration、生成 Client 重生成、定向与全量门禁、隔离环境验证、文档同步。

明确不包含：自动发布或覆盖文章、OCR、向量检索/语义改造、恶意软件扫描（演示版不集成，公开生产另行评审）、消息队列或异步任务系统、异步任务查询 API、Excel 导入改动、23.c、其他模块文件上传行为变化。

## 5. 关键约束和权威事实来源

- 业务规则：PRD FR-CS-013 / BR-036 / AC-049（仅 ROLE-001、PDF/DOCX、10 MiB、无 OCR、手工标题、DRAFT、Idempotency-Key 幂等、90 天原件、不写正文进日志）。
- 架构与参数（冻结，不得自行调整数值）：System Design §11.3——子进程 `-Xmx192m`/`-XX:MaxMetaspaceSize=96m`、解析墙钟 8 秒、总预算 15 秒、PDF 200 页/10 万 code point/UTF-8 1 MiB、DOCX 膨胀比 0.01/条目 8 MiB/文本 8 MiB/1,000 条目预扫描、单并发解析进程（繁忙 409）、`destroyForcibly` + 退出确认、启动恢复扫描。
- 持久模型（冻结）：`knowledge_import_credential`（复合主键 `(tenant_id, idem_key)`、91 字符命名空间键、claim_token 条件更新、`object_pending` 保守语义 + `pending_since` 时间门控、24 小时重放窗口）+ `knowledge_article_source`（Article 1:1 唯一外键、**双域复合外键 `(tenant_id, community_id, article_id) → knowledge_article(tenant_id, community_id, id)`**、成功代次追溯字段 `import_claim_token` 保存 `claim_token` 且不设外键、90 天原件到期、清理重试字段）；均双域 FORCE RLS。
- **防孤儿不变量（冻结）**："先标记后上传"——MinIO PUT 必须发生在标记短事务（`object_pending=true` + `pending_since`）提交之后；PUT 后崩溃行必然 `PROCESSING + object_pending=true`，永不满足重 claim 的 `object_pending=false` 条件，旧 `object_key` 不失持久清理依据；补偿删除按 `object_key` 幂等执行，`object_pending` 须过 120 秒宽限期（旧处理者 15 秒总预算的 8 倍）才解除。
- 幂等：B04-D19/D20/D30（同键同载荷 24h 重放、异载荷 409、处理中 409、重放授权顺序、失败重试用新 Key）；键派生跟随 23.b 模式但独立实现，不引用 customerservice 内部 Codec。**重放语义（2026-10-11 修正冻结）**：仅首次成功与成功重放返回 201；失败重放返回与首次相同的 HTTP 状态码与稳定问题码（+`Idempotency-Replayed: true`），不返回 201；同键请求按固定优先级判定（键无行→指纹→状态），过期且无待补偿的记录由 claim 条件捕获重 claim 走首次路径。
- 错误协议：OpenAPI v1.1.45 稳定问题码；Problem Details 风格；不回显原文/原文件名。
- 验证门槛：Quality `TEST-KB-003`、`TEST-SEC-013`、`TEST-REL-004`；合并门禁按 §18/CI。
- Migration 编号：M1 开工时以合并时全局最大编号 +1 分配，并在本计划 §14 登记；不与其他分支抢占。

## 6. 目标目录与准确文件清单

- `apps/server/pom.xml`：新增 `org.apache.pdfbox:pdfbox:3.0.8`（传递引入 fontbox/pdfbox-io/commons-logging 1.3.5）。
- `apps/server/src/main/resources/db/migration/V30__knowledge_document_import.sql`：两张新表、唯一约束、CHECK、索引、FORCE RLS 与双域 Policy。
- `apps/server/src/main/java/com/propertyagent/server/knowledge/`：`controller/KnowledgeDocumentImportController`、`application/DocumentImportService`（含子进程编排、claim/完成/失败事务）、`application/DocumentImportMaintenanceScheduler`（对账/补偿/90 天清理）、`application/DocumentImportKeyCodec`、`domain`/`repository`/`dto`/`api` 相应类；`package-info.java` 无需改。
- `packages/api-client/`：由契约重生成（产物入 Git）。
- `apps/web/src/admin/knowledge/KnowledgeBasePage.vue`：ROLE-001 导入入口、刷新列表并按 articleId 获取草稿详情接入现有编辑弹窗。
- `apps/web/src/admin/knowledge/KnowledgeDocumentImportDialog.vue`、`knowledgeDocumentImport.ts`：单文件表单、导入状态机、错误映射与幂等重试控制。
- 测试：`apps/server/src/test/java/.../knowledge/`（迁移/RLS/claim 并发/补偿/解析限制/HTTP 集成）；`apps/web` 定向 spec。
- 文档：CHANGELOG、00-index、CURRENT、Roadmap、Traceability、Quality、Child Spec（收口时）。

## 7. 里程碑与实施顺序（按已批准授权执行）

- **M1 契约与数据基线**：pom 引入 PDFBox；编写 Migration（两张表 + RLS + 约束，`MigrationTest` 计数更新）；确认 OpenAPI 契约无需再改后重生成 Client（连续两次生成比对 SHA-256 稳定）；定向 Java（Migration/空库升级）与契约检查通过。退出条件：空库升级成功、双域 RLS Policy 生效、Client 与契约一致。
- **M2 后端导入链路**：KeyCodec/claim 事务、临时文件与摘要、子进程解析器（含全部限制参数与启动恢复扫描）、MinIO 单 PUT、完成/失败短事务、定时维护（对账/补偿/90 天清理，复用 23.b 调度模式）；定向单元/集成测试覆盖 claim 并发、异载荷 409、强杀确认、崩溃补偿、晚到 PUT。退出条件：导入 API 真实 HTTP 冒烟通过、定向测试全绿。
- **M3 前端入口**：知识页导入表单（手工标题/分类、演示与未扫描提示）、处理中禁用重复提交、成功按 articleId 打开 DRAFT 编辑、稳定问题码展示；明确业务失败由用户选择新 Key 尝试，网络结果未知及 TASK_IN_PROGRESS/IMPORT_RECOVERING 保留原 Key 手动重试。Web 定向测试覆盖请求字段/Key、状态、错误和页面接线。退出条件：typecheck/lint/build 与定向测试通过；M4 的独立 HTTP 联调不在 M3。
- **M4 风险导向验收**：仓库工程门禁；隔离 PostgreSQL/MinIO 下独立 JAR 的真实 HTTP（PDF/DOCX、DRAFT、重放、角色拒绝、无效文件、私有对象）；浏览器导入与 recovering 交互；复用 M1/M2 核心安全/一致性回归；独立代码 Review。大规模并发、整机崩溃、生产级 Linux 沙箱、性能基准和企业级安全能力不作为本里程碑阻断项，未执行项如实记录。
- **M5 最终验收与交付准备**：在隔离环境完成 PDF/DOCX 导入、DRAFT 编辑、人工发布和 Agent 检索演示；负责人完成页面视觉与核心功能确认后，再按当时授权收口 CHANGELOG/CURRENT/Roadmap，并准备精确 Git 候选。Commit/Push/PR/Merge 需单独授权。

## 8. 编码或实施就绪门禁

- 已达成：Gap Ready（D05/D06/D12/D19/D20/D37 传播）；技术设计冻结（PoC 验证 + 编码前定向修正三项缺口关闭）；契约冻结（OpenAPI v1.1.45，0 errors）；持久模型定稿；M1 测试通过；负责人已确认 M1 验收并授权 M2。
- 当前范围：M0～M5 全部 PASS，负责人已完成功能/视觉验收；本地 Commit 已授权并在本轮执行；Push/PR/Merge 未授权。
- M4 前置：M1～M3 里程碑门禁全绿；独立 Review 在 M4 执行，不因进度压缩跳过。

## 9. 变更传播规则

- API 字段/错误码变化 → 先改 OpenAPI 再改代码，重生成 Client；数据结构 → Migration 为准；重大选择 → ADR。
- 本计划范围冻结，数值调整须经负责人确认并同步 System Design §11.3、Child Spec、Quality `TEST-KB-003`。
- 里程碑完成、阻塞或范围变化时更新本计划 §12 与 CURRENT/Roadmap；CHANGELOG 仅在用户可见交付达成时更新。

## 10. 验证和人工验收方案

- M4 自动验证：复用 M1/M2 已有的 RLS、Claim 并发、事务/补偿、清理和子进程测试；执行仓库 `npm run verify`、隔离环境独立 JAR 真实 HTTP、浏览器核心交互及独立 Review，不重复手工演练整套竞态。`verify:security` 属强制 CI 门禁，不得修改或跳过；未通过时 M4 不得标 PASS。
- M4 非阻断项：大规模并发、真实网络断连/整机崩溃、目标 Linux OS 资源硬限制、P95 性能基准与企业级安全能力；未执行项记录为未验证，不计 PASS 证据。
- M5 隔离演示（2026-10-11）：临时 PostgreSQL 18.4 在隔离库应用 V30，临时 MinIO、独立 JAR、Agent Runtime 与 Vite 分别使用独立端口；持久演示库 V29 未访问写入。使用虚构 `m5-demo-sop.docx` 经 ROLE-001 页面导入，生成 1 条 DRAFT；按 articleId 打开后编辑并保存；经管理端发布确认对话框发布，列表显示 PUBLISHED。业主端先在 DRAFT 阶段发起同主题诉求，真实 Agent Runtime 调用 `knowledge-search` 后走人工工单路径；发布后新诉求返回“首次复查间隔为 9 分钟”，并显示已发布文章及正文来源引用。以上为隔离演示功能证据，不代替负责人手工视觉/功能验收。
- 人工验收（M5 负责人，2026-10-12 PASS）：负责人确认上传成功、草稿生成、内容可编辑、人工发布后为 PUBLISHED、Agent 实际检索已发布知识，页面视觉与交互无明显问题。

## 11. 风险与恢复方式

- 子进程残留（PoC 证实 Windows 不级联终止）：启动恢复扫描专用临时目录并终止脱管进程；M4 用真实崩溃用例验证。
- 解析性能不达标或冷启动慢：预算参数经负责人确认后可调，同步同步——先复测再调参，不得绕过限制；仍不达标时回到负责人决策（同步预算 vs 分批）。
- claim/补偿竞态：全部以条件更新 + 唯一约束兜底；发现死锁或误删路径立即停止扩展，登记缺陷后修复并补测试。
- Migration 失败：Testcontainers 空库与真实库双重验证后才进 PR；破坏性为零（纯新增表）。
- 验证失败：记录实际命令、退出码与未验证项，不以阶段性通过冒充完成。

## 12. 进度

- 2026-10-11：M0（实施前收口）完成——PoC、设计冻结、契约冻结、文档同步；M1～M5 未开始，待授权。
- 2026-10-11：M0 第二轮定向修正完成——孤儿对象防护（先标记后上传）、双域复合外键、失败重放语义三项缺口关闭；M1～M5 未开始，待授权。
- 2026-10-11：**M1 正式授权开工**（仅 M1，M2～M5/Push/PR 未授权）。授权前恢复修正完成（防误删已提交原件、中断快照、宽限期诚实边界）；Migration 编号核对 main `2bef9de` 确认 V30 未被占用。
- 2026-10-11：**M1 实施完成并形成基线前置**——
  - 依赖：`apps/server/pom.xml` 引入 `org.apache.pdfbox:pdfbox:3.0.8`（传递 fontbox/pdfbox-io/commons-logging 1.3.5；POI 5.4.0 不动）；离线 `./mvnw -o compile` 解析通过（dependency:tree 插件离线元数据受限，以 compile 解析与 M4 全量门禁为准）。
  - Migration：`V30__knowledge_document_import.sql`——`knowledge_import_credential`（复合主键/status CHECK/COMPLETED⇒pending=false 不变量 CHECK/3 个部分索引）、`knowledge_article_source`（`import_claim_token` 持久保存成功 `claim_token`、双域复合外键 + `UNIQUE(article_id)` + CHECK×2/清理索引）、`knowledge_article` 双域候选键、双域 FORCE RLS Policy×2；持久业务库当前 V29、V30 未应用，M1 Testcontainers 使用临时容器，可修正未提交 V30。
  - Client：OpenAPI v1.1.45 重生成，连续两次产物 SHA-256 一致（`33496bef…`），`importKnowledgeDocument` 进入 SDK。
  - 定向测试：`KnowledgeDocumentImportMigrationTest` 6/6（约束/复合外键跨域拒绝/1:1/RLS 三态/V30 forward-only 增量）；`MigrationTest` 受影响 3 方法 3/3（迁移计数 34、两新表断言、RLS 扩充）。`git diff --check` 0 问题。
  - `import_claim_token` 字段定稿后复验：`KnowledgeDocumentImportMigrationTest` + `MigrationTest`，18/18 通过，0 failure/error/skip；真实 PostgreSQL 18.4 Testcontainers 验证 V1~V30 空库升级与 V29→V30 增量升级。持久 `property_app` 只读核对仍为 V29，未应用 V30。
- 2026-10-11：**M2 后端实施 PASS（仅 M2；未开始 M3/M4/M5）**——
  - HTTP 链路：知识文章路由新增 ROLE-001 单文件导入；校验 PDF/DOCX 签名与结构、10 MiB、SHA-256、专用临时目录；采用独立 Java 子进程（192 MiB heap/96 MiB metaspace、8 秒解析子预算、15 秒同步总预算）及 PDFBox 3.0.8/POI 5.4.0；子进程强杀确认、带 nonce/PID/启动时刻身份文件的脱管恢复；响应、日志和 AuditEvent 均不包含原文件名/正文。
  - 状态与持久化：独立 `DocumentImportKeyCodec` 和双域/actor/operation 作用域；规范化指纹、并发唯一 Claim、异载荷冲突、成功/失败 24 小时快照重放及授权/来源可见性复查；MinIO I/O 在事务外，PUT 前持久化 `object_pending`，完成事务原子写入 DRAFT、来源、成功审计和 COMPLETED。来源追溯使用 `import_claim_token` 保存成功 `claim_token`。
  - 恢复维护：超时 PROCESSING 对账生成 `IMPORT_INTERRUPTED`；120 秒门控、活跃 PUT 跳过、FAILED 对象幂等 DELETE 后解除 pending；24 小时凭据清理与 90 天原件清理独立，有限批次、退避重试与告警。回收延迟 PUT 的测试确认旧处理者仍活跃时保留清理依据。
  - 定向验证：`cd apps/server; .\mvnw.cmd '-Dtest=KnowledgeDocumentImportIntegrationTest,DocumentImportParserProcessTest,DocumentImportUnknownCommitTest,DocumentImportRequestBudgetTest,GlobalExceptionHandlerTest' test`，23/23 通过。PostgreSQL 18.4 Testcontainers + 临时 MinIO 实测真实 API、RLS/双域不可见、并发 Claim、成功重放/409、失败对账/补偿、事务回滚、24 小时/90 天清理；独立 Java 子进程实测超时强杀、临时文件清理和脱管恢复。M1 Migration 定向复验 18/18 已记录于前条。
  - 范围边界：持久演示数据库仍为 V29；M4 全量门禁、独立代码 Review、独立运行 JAR 的外部 HTTP/目标 Linux 容量测量尚未执行。提交确认丢失路径用事务后提交异常注入单测验证未删对象；真实数据库/MinIO 故障注入覆盖事务回滚、成功对象保留与中断补偿。
- 2026-10-11：**M3 前端实施 PASS（仅 M3；未开始 M4/M5）**——
  - 知识页仅 ROLE-001 显示「导入文档」入口；单文件 PDF/DOCX、10 MiB 前置校验、手工标题（1～200 字符）及可选分类（最长 64 字符），提示当前页分类不是全集并由服务端校验；明确标注仅限受信任演示文件且未执行恶意软件扫描。
  - 使用生成的 `importKnowledgeDocument` 与 SDK multipart 序列化、现有 Session/CSRF；每次新意图生成独立 Key。明确业务失败仅在用户点击后使用新 Key；网络结果未知、503、TASK_IN_PROGRESS、IMPORT_RECOVERING 保留原 Key 并由用户手动重试；处理中/恢复中锁定表单和取消，不轮询、不显示虚构进度。
  - 201 成功刷新当前知识列表，展示 DRAFT 草稿信息；「查看 / 编辑草稿」按响应 articleId 请求详情并接入既有编辑弹窗，不依赖当前筛选命中，也不自动发布。保留手工新建、编辑、发布、停用及搜索/分类/分页/热门 unavailable。
  - 定向测试：`npm run test -w @property-agent/web -- src/__tests__/knowledge-document-import.spec.ts src/__tests__/knowledge-search.spec.ts`，40/40 通过；`npm run typecheck:web` 通过；`npm run lint:web` 通过（0 errors，16 条既有 audit 页面 warning，M3 文件定向 ESLint 0 warning）；`npm run build:web` 通过。
  - 范围边界：未执行独立部署/真实 HTTP 联调；持久演示数据库仍为 V29，未迁移或重置。M4 全量门禁、Review 和隔离端到端仍待独立授权。
- 2026-10-11：**M4 风险导向精简验收 PASS（安全门禁后续解锁；未开始 M5）**——
  - 工程门禁：`npm.cmd run verify --registry=https://registry.npmmirror.com` 最终执行通过（ALL CHECKS PASSED）；Maven 1005 tests、Python pytest 130 passed，前端/小程序类型、Lint、构建与测试及 OpenAPI/Client 检查通过。首次 verify 因本轮 JAR 文件锁失败，停止本轮服务后完整重跑通过；ESLint 0 errors、16 条既有 warning。后续 `npm.cmd run verify:security` 退出码 0：OSV Scanner 2.5.0 与 Gitleaks 8.30.1 均按官方 SHA-256 信息核验；OSV 在当前已批准例外/覆盖规则下无未处理漏洞，Gitleaks 扫描 475 个提交、约 13.96 MB，未发现密钥。扫描脚本和规则未改。
  - 真实 HTTP：隔离 PostgreSQL 18.4 + MinIO 上运行实际打包 JAR，HTTP_RESULT=PASS cases=11；PDF/DOCX 均 201 生成 DRAFT，重放返回同 articleId 且不重复创建，异载荷同 Key 返回 409，ROLE-004 返回 403，无效 PDF 返回 400；数据库为 2 DRAFT/0 PUBLISHED，两个原件可由签名请求读取、匿名请求 403。JAR 独立启动解析子进程；持久演示数据库未修改（V29）。
  - 浏览器：ROLE-001 登录后真实页面上传 PDF 成功并按 articleId 打开 DRAFT 编辑；坏文件展示明确中文错误。recovering 的关闭/重开与同 Key 重试通过前端 503 路由 Mock 验证，未模拟真实网络断开或后端崩溃；不自动轮询或生成新 Key。
  - 关键回归：统一 verify 执行 Java 全套 1005 项；M2 集成测试复用 PostgreSQL/MinIO 验证双域 RLS、并发 Claim、事务/补偿与清理；新增 Windows 进程身份不可读测试后 `DocumentImportParserProcessTest` 4/4 通过。实际 HTTP 验证成功原件保护与私有可见性。
  - 独立 Review：独立审查者完成最终只读复核；Windows 进程身份信息不可读时改用 CIM 核验，身份仍不明确则保留恢复目录，确认修复后无未关闭阻断级或明确高优先级问题。
  - 范围边界：未做大规模压测、真实断网/整机崩溃演练、目标 Linux OS 资源硬限制实证、P95 基准及企业级恶意软件扫描；这些项目仍按 M4 授权范围列为未验证，不构成阻断。Node.js 输出既有 `DEP0190` 子进程参数弃用警告，安全门禁退出码为 0。M5 负责人完整演示验收未开始。
- 2026-10-12：**M5 隔离演示与负责人功能/视觉验收 PASS**——实际 JAR 连接一次性 PostgreSQL 18.4（仅该隔离库应用 V30）与临时 MinIO；管理端使用虚构 DOCX 完成导入、DRAFT 查看/编辑、人工发布；业主端先在 DRAFT 状态查询，未获得知识引用并进入人工工单路径，发布后 Agent Runtime 实际检索并回答 SOP 唯一事实，页面展示文章与正文来源。未写入持久演示数据库 V29。负责人已完成功能/视觉验收；本轮按授权提交本地候选，不 Push、不创建 PR。

## 13. 发现与意外

- PoC 期间发现并修正两个 PoC 自身缺陷（Writer 未缓冲内容导致空页误判、JSON 解析被日志行污染），均已修正后复测两轮一致；与正式实现相关的教训：子进程日志必须与状态行协议分离输出（Log4j 无 provider 警告会写 stdout），PDF 首用例存在一次未复现的冷启动慢。
- POI XWPF 无流式提取 API：DOCX 防 OOM 依赖 ZipSecureFile 读取层限制（按实际读取量生效）+ 提取后 code point 检查，已在 System Design §11.3 如实记录。

## 14. 决策日志

- 2026-10-11：持久模型选方案 A（凭据表 + 来源表）。否决复用通用 `idempotency_record`（V7 表无 `community_id` 列，不满足双域 FORCE RLS；且无法承载"未补偿不随 24h 删除"豁免）；否决单表 attempt 方案（偏离 D20 幂等记录 24 小时物理清理语义）。影响：两张新表 Migration。
- 2026-10-11：解析栈定稿 PDFBox 3.0.8 + commons-logging 1.3.5 + 复用 POI 5.4.0（Apache-2.0、Java 17 兼容、CVE 核查通过）。
- 2026-10-11：失败终态重试语义跟随 B01/23.b 先例（同键 24h 重放快照、显式重试用新 Key），不引入失败后同键重 claim。
- 2026-10-11：MinIO 上传采用单 PUT（10 MiB 内不分片），规避分片碎片清理复杂度。
- 2026-10-11（第二轮定向修正，负责人原则认可后独立检查）：① 孤儿对象——`object_pending` 保守语义 + "先标记后上传"不变量 + 补偿 120 秒时间门控；② 来源表改双域复合外键（Migration 纯新增候选键，forward-only）；③ 失败重放不返回 201、同键判定优先级链冻结。对应竞态用例清单见 Child Spec"编码前定向修正审查"，M4 必须执行。
- 2026-10-11（M1 授权前恢复修正，负责人指示）：① 完成事务 0 行后禁止无条件删对象——先重读凭据行解析实际提交结果（COMPLETED 保留重放 / FAILED 保留交补偿），删除入口唯一化到补偿任务并按"先删后解除"+ 条件更新资格（FAILED + pending + 宽限期）执行；② 对账转换写入合成 `IMPORT_INTERRUPTED` 500 中断快照（不虚构首次响应，同键重放该错误）；③ 宽限期改为诚实边界表述（依赖终止假设链：总预算强杀 + MinIO 客户端显式超时 + 启动恢复扫描；无法确认旧 PUT 终止时不得解除 pending）。竞态用例 7～9 补入 Child Spec。
- 2026-10-11（M1 实施）：Migration 编号取 V30（main `2bef9de` 最大为 V29，origin/main 与工作区一致无并行占用）；V30 单迁移内完成两张表 + 候选键 + RLS（纯新增，符合 V29 单迁移先例）；测试采用纯 JDBC + 双容器（共享容器 + V30 增量专用容器），不起 Spring 上下文——M1 无业务代码，Spring 集成留给 M2。

## 15. 结果与复盘

21.b M0～M5 全部通过。M5 在隔离 PostgreSQL 18.4/V30、临时 MinIO、独立 Java JAR、Agent Runtime 与 Vite 环境完成真实 DOCX 导入、DRAFT 查看/编辑、人工发布和 Agent 检索；发布前 Agent 未引用 DRAFT，发布后回答引用 PUBLISHED 文章。负责人于 2026-10-12 完成功能/视觉验收并确认通过。持久演示数据库仍为 V29，未迁移或写入。
遗留风险：可信演示版未集成恶意软件扫描；公开生产上传需另行安全评审。真实断网/整机崩溃、大规模压力、目标 Linux OS 硬限制及 P95 未验证。M4 已按风险导向范围 PASS。最终本地 Commit 经负责人授权；Push/PR/Merge 不在本轮授权内。

## 16. 修订记录

- 2026-10-11：v0.1.0 创建——实施前收口（PoC/设计冻结/契约冻结）完成后建立，M1～M5 待负责人实施授权后执行。
- 2026-10-11：v0.2.0 编码前定向修正——三项设计缺口（孤儿对象/双域外键/失败重放歧义）关闭，System Design §11.3 v1.1.31、OpenAPI v1.1.44、Child Spec 同步；M4 新增 6 项竞态用例要求。实施门槛不变（Design Ready 待确认、编码待授权）。
- 2026-10-11：v0.3.0 M1 正式授权——负责人确认演示版范围/PDFBox 3.0.8 + POI 5.4.0/同步受限解析/两张表总体设计，授权仅 M1；授权前完成两项恢复设计修正（防误删已提交原件、IMPORT_INTERRUPTED 中断快照、宽限期诚实边界），System Design §11.3 v1.1.32、OpenAPI v1.1.45、Child Spec 竞态用例 7～9 补入。
- 2026-10-11：v0.4.0 M2 后端授权——负责人确认 M1 验收通过，授权仅 M2；核对持久 `property_app` 最高 Flyway 版本 V29 后，在未提交 V30 中以 `import_claim_token` 保存成功代次 `claim_token`，不增加独立来源 ID。
- 2026-10-11：v0.5.0 M3 前端授权与实施——负责人确认 M2 定向验收通过，授权仅 M3；完成角色入口、上传交互、幂等状态恢复、DRAFT 编辑接线与知识库定向验证，M4/M5/Push/PR 仍未授权。
- 2026-10-11：v0.6.0 M4 风险导向精简验收——负责人授权仅 M4；`npm run verify`、隔离真实 JAR HTTP、浏览器核心交互、关键回归与独立 Review 完成；强制 `verify:security` 因本机扫描器缺失且镜像下载受阻未运行，M4 判 FAIL，M5/Push/PR 未授权。
- 2026-10-11：v0.7.0 M4 Security Gate 解锁——使用官方校验和核验的 OSV Scanner 2.5.0 / Gitleaks 8.30.1 执行 `npm.cmd run verify:security` 通过；既有受限 OSV 例外无新增项，Gitleaks 未发现密钥；M4 更新为 PASS，M5 未开始。
- 2026-10-12：v0.9.0 M5 收口——负责人确认隔离演示、功能与视觉验收 PASS；ExecPlan/CURRENT/Roadmap/CHANGELOG/索引和追踪状态收口；授权本地 Commit，不授权 Push/PR/Merge。
