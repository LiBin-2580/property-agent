# P018 Ticket 02 独立实施审查

- 审查范围：`codex/p018-llm-wiki` 工作树中未提交的 Ticket 02 实现（`git diff HEAD`，34 文件，含 10 个新增 Java 源文件与 6 个新增测试）。
- 审查方式：双轴独立只读审查（Standards / Spec 各一个全新上下文的子智能体），基于真实 diff、调用路径、OpenAPI 契约与 Ticket 验收标准；不共享上下文，结论分别汇报后由主智能体汇总修复。
- 首轮日期：2026-11-26。
- 结论：首轮 Standards 3 硬性 + 5 判断题，Spec 3 项（2 处实现口径、1 处范围蔓延）；**全部已处置，无 Blocking/Major 遗留**。

## Standards 轴

| 发现 | 处置 |
|---|---|
| `assertKnowledgeEvidence` 把客服回答证据规则写在 Controller（编码约定 §2.2/§2.3） | 新增 `agentbridge/application/KnowledgeEvidenceGate`，Controller 只抽取 sectionId 后交应用层判定 |
| `KnowledgeGapServiceImpl` 用 `IllegalArgumentException` 表达内部不变量（§2.4） | 改为 `BusinessException("INVALID_TOOL_ARGUMENT", 400)` |
| OpenAPI `x-revisions` 按版本升序，1.1.92 条目插入位置乱序（CONTRIBUTING §7） | 1.1.92 条目移至变更记录末尾 |
| 1～3 页与去重的校验在 Controller 与 Service 重复 | Controller 只解析 UUID 列表；数量上限由 `@Size` + Service 统一裁决 |
| `WikiSectionRow` 用同一 `page_id` 填充 `pageId` 与 `articleId`，命名误导 | 行记录删除冗余 `articleId`，由服务以 `pageId` 构造 API DTO（知识页即文章身份） |
| `KnowledgeGapMaintenanceService` 的 `TenantContext` 重载无调用者（Speculative Generality） | 删除 |
| Controller 硬编码 `"CUSTOMER_SERVICE"/"ANSWER"` | 证据门禁统一使用 `AgentRun.TYPE_CUSTOMER_SERVICE` 与 `KnowledgeEvidenceGate.KIND_ANSWER` |
| `seedManyPages` 哑断言、`SecurityIsolation` 字符串包含断言 | 改为精确行数断言与 JSON 字段断言 |

`AgentReplySource` 在 Controller / `customerservice.api` / `customerservice.dto` 三处同构：属于现有分层边界（协议 DTO → 跨模块 API → 响应投影），保留并接受为判断题；模块间不共享 controller 内嵌类型。

## Spec 轴

**S-1（12,000 字预算口径）。** 原实现只按 `sections[].content` 扣预算，未计标题/锚点/标题路径/关联提示，且在内容恰好用满、无实际省略时误置 `truncated=true`。已改为按「返回字段字符总量」计价（页面标题、分类、章节锚点/标题/标题路径、正文、1 跳提示标题与摘要），只有实际截断或省略才置 `truncated`。

**S-2（200 条 OPEN 上限并发越界）。** 原 `INSERT ... WHERE count(*) < 200` 在 `OPEN=199` 时两个并发不同指纹可同时通过。已把事务级 advisory lock 从「按 Agent Run」改为「按 (tenant, community) 串行化缺口写入」，同时覆盖同 Run 重试幂等与上限临界并发；`knowledge_gap_occurrence` 唯一键仍为最后兜底。

**S-3（范围蔓延）。** `MessageResponse.relatedObjectIds` 被误改为 `List<UUID>`（契约仍为 string 数组，Ticket 02 未要求）。已还原为 `List<String>`。

## 已核对无问题

- TOCTOU 复核在 `ToolPipeline` precondition（`IdempotentCommand` 之前）：空 `sources`、缺 `sectionId`、未知/跨租户 `sectionId`、页面停用、移除 `OWNER` 受众均返回 `409 KNOWLEDGE_EVIDENCE_INVALID`，零消息、零幂等占位、REJECTED 审计；`CLARIFY` 空引用通过。
- `wiki-index` / `wiki-read-pages` 仅 `CUSTOMER_SERVICE` 可调用；受众/租户/状态字段一律由 Run 推导，请求体额外字段直接拒绝；`supersededByPageId` 仅计入向 `ACTIVE` 且对端 `PUBLISHED + OWNER`；停用/越域页静默省略。
- 业主端列表/详情/回信回执均经 `ownerMessage` 裁剪 `versionId/sectionId`；管理端详情保留完整追溯字段，`headingPath` 数组可正常反序列化。
- `create-work-item(knowledgeGapReason)` 仅客服可用，脱敏样本不含手机号/身份证/银行卡/账号/房号；同 Run 重放与换幂等键重试均只累加一次；指纹归一化（NFKC/大小写/空白/标点）合并同一问题。
- 旧 `/internal/agent-tools/knowledge-search` 已从 `ToolWhitelist`、控制器与 OpenAPI/生成 Client 移除；`SecurityIsolationIntegrationTest` 以 `wiki-index` 验证 Tenant B 只见本租户目录。

## 验证证据（修复后）

- 新增：`KnowledgeWikiToolIntegrationTest` 10/10、`AgentReplyEvidenceIntegrationTest` 8/8、`KnowledgeGapIntegrationTest` 6/6、`KnowledgeGapRedactorTest` 5/5、`ConversationResponseAssemblerTest` 6/6。
- 回归：`AgentToolContractIntegrationTest` 26/26、`AgentToolGateIntegrationTest` 26/26、`ToolPipelineAuditIntegrationTest` 15/15、`SecurityIsolationIntegrationTest` 20/20、`ModulithStructureTest` 1/1、`StaffFinanceToolControllerTest` 25/25、`ConversationIntegrationTest` 51/51、`KnowledgeArticleIntegrationTest` 18/18、`KnowledgeReadIsolationIntegrationTest` 6/6、`KnowledgeStateMachineIntegrationTest` 15/15、`KnowledgeDocumentImportIntegrationTest` 11/11、`ToolPipelineTest` 3/3、`KnowledgeSearchServiceImplTest` 10/10、`KnowledgeArticleApplicationServiceTest` 10/10。
- 契约与生成物：`check:openapi` 通过（62 条既有 warning，无新增）；Client 再生成完成；`typecheck:web` 通过。
- 未执行：完整 `npm run verify`（含 Web/小程序/Python 全量与迁移矩阵）与 Playwright，按批次门禁留待 Ticket 07 收口；Python 客服图切换属 Ticket 03。
