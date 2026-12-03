---
title: 物业 Agent V1 AI Agent 规格
status: Active
version: 1.3.23
owner: 项目负责人
reviewers:
  - 纵向业务负责人
  - opencode（受项目负责人委托执行独立 Review）
  - ZCode（受项目负责人委托执行 v1.1.0 Review）
last_updated: 2026-11-27
last_reviewed: 2026-09-09
source_of_truth_for:
  - Agent 目标、业务职责与禁止事项
  - Agent 触发条件与输入输出 Schema
  - Agent 工具、风险等级、人工确认与降级
  - 模型版本、Prompt 版本、工具 Schema 版本与升级回归
  - 固定 eval、效果指标、成本与时延基线
related_documents:
  - docs/01-project-context.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/decisions/ADR-002-agent-risk-levels.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-010-outbox-internal-http.md
---

# 物业 Agent V1 AI Agent 规格

## 1. 文档目的与边界

本文档把 Active 的 V1 PRD、Product Design、Domain Model、System Design 与 ADR-002/ADR-003 落实为客服、维修、财务追缴三个业务 Agent 与顶层 Orchestrator 的可实施规格：目标与职责、触发条件、输入输出 Schema、工具与风险等级、人工确认、流程、超时重试、低置信度处理、降级、安全、审计、固定 eval、效果指标、成本时延以及模型/Prompt/工具 Schema 版本管理。

本文档不重复定义产品范围、页面、状态机、权限不变量或 HTTP 契约字段；这些事实分别以 PRD、Product Design、Domain Model、API Contract 为权威来源。本文档只定义 Agent 行为边界，且不得降低 PRD 第 8 节 Agent 动作风险基线、Domain Model 权限不变量或 API Contract 的授权要求。

本文档与 `docs/06-api-contract.yaml` 存在强交叉：工具端点契约在 API Contract，工具语义、触发与失败策略在本文件；两处冲突时停止修改并请求项目负责人决策。

## 2. Agent 体系总览

### 2.1 结构

依据 `ADR-003`，V1 使用独立 Python LangGraph Agent Runtime，一个顶层 Orchestrator Graph 承载三个业务 Agent Subgraph：

```text
Agent Runtime（Python 3.13.12 + LangGraph）
├── Orchestrator Graph（顶层路由与协作）
│   ├── 客服 Agent Subgraph（AGENT-001）
│   ├── 维修 Agent Subgraph（AGENT-002）
│   └── 财务追缴 Agent Subgraph（AGENT-003）
├── Model Gateway（deepseek-flash，唯一模型出口）
└── Tool Client（Java Agent Tool API，白名单工具）
```

Java 业务系统是唯一可信业务执行边界：权限、Tenant、状态机、事务、幂等与审计全部在 Java 侧重新校验（`ADR-003` 第 6 条）。Agent Runtime 不直接读写业务表，LangGraph Checkpoint 只描述编排进度，不是业务事实（`ADR-009`、System Design §7.4）。

### 2.2 一次 Agent Run 的生命周期

```text
QUEUED → RUNNING → WAITING_APPROVAL | WAITING_HUMAN → SUCCEEDED | FAILED | CANCELLED
```

- 每次 Run 记录：输入引用、Prompt 版本、模型结果、工具请求、风险判定、业务对象版本、执行结果、相关 ID 与幂等键。
- `WAITING_APPROVAL`：L2 工具创建 ApprovalRequest 后由 LangGraph interrupt 暂停；Java 审批完成后调用 Runtime Resume（`POST /internal/runtime/runs/{runId}/resume`），Run ID、ApprovalRequest ID 与目标对象版本必须匹配，不匹配时 Run 不恢复并写审计。
- `WAITING_HUMAN`：L3 场景创建 WorkItem 后 Run 结束（不等待），由人工在业务页面处理。
- 重复 `agent_run_id` 提交返回同一 Run（`ADR-010` 幂等语义）。

### 2.3 与 Java Worker 的职责划分

| 事项 | 执行者 | 依据 |
|---|---|---|
| 每日欠费扫描、节点提醒（1/7/15 天）、30 分钟接单超时、24 小时验收超时、审批 24 小时过期 | Java Worker 确定性任务 | System Design §10.2 |
| 消息意图识别、知识库回答、追问、报修分类与风险、维修人员推荐、承诺识别、争议识别、催缴函草稿生成、恢复建议、紧急派单建议 | Agent（需要语言理解与判断） | 本文档第 6—8 节 |
| 模板提醒实际发送（L1） | Java Worker 默认执行；`send-reminder` 工具作为 Agent/人工的兜底触发入口，同一幂等服务 | 本文档第 11 节工具表 |
| 全部业务写入 | Java 应用服务（人工与 Agent 工具同一入口） | System Design §13.3 |

确定性规则不引入模型调用；模型只负责规则之外需要理解、归纳或生成的部分。

## 3. 统一模型与调用约束

1. 项目统一使用 DeepSeek；当前部署使用 `deepseek-flash`，网关地址与模型名称由本地环境配置提供，不写死在代码或启动脚本中。通过 OpenAI-compatible Model Gateway 访问。业务模块与 Agent 不直接调用供应商 API；缺少凭据或供应商未就绪时按既有失败规则降级，不改投其他模型服务。
2. V1 使用非流式结构化输出（JSON mode）；面向业主的普通回答可在后续版本评估流式，不改变本规格其余约束。
3. 所有模型输出必须通过本地 JSON Schema、枚举、长度与权限校验后才允许进入工具执行管线；校验失败视为模型输出无效，按第 5.4 节降级处理。
4. Model Gateway 负责：密钥管理、超时、重试、限流、熔断、Prompt 版本、结构化输出拼接与 Schema 校验、Token/时延/结束原因/错误分类观测、供应商响应到内部稳定 DTO 的转换。
5. 只对未产生业务副作用的模型请求重试：首轮意图/分类请求可按 Model Gateway 默认策略重试；`wiki_navigate`（目录导航与两级目录分类选择）固定 `max_retries=0` 且 `attempt_timeout=8.0s`；`wiki-read-pages` 后的回答模型调用（`cs-answer-v2`）必须显式 `max_retries=0`，失败立即转人工。
6. 模型上下文只包含完成任务所需的最小必要、已脱敏信息；密钥、密码、跨 Tenant 数据与无权财务字段永不进入 Prompt（System Design §13.3、NFR-SEC-002）。
7. V1 结构化业务调用通过 Model Gateway 显式关闭 DeepSeek deep thinking（`thinking.type=disabled`），以满足 15 秒单次请求门禁；当前客服分类和知识回答不依赖额外推理 Token。
8. 模型配置就绪与调用分离。Runtime 启动预检只做本地能力、密钥是否存在和部署指纹校验，不调用供应商；`/livez` 仅进程存活，`/healthz` 仅 Checkpoint 存储，`/readyz` 聚合模型配置并在不可用时返回 503 和稳定失败码。配置不可用时新模型轮次返回 `MODEL_UNAVAILABLE`，管理端只读展示失败码和下一步建议；不自动切换供应商或型号。

## 4. 统一工具执行与风险门禁

### 4.1 执行管线（Java Tool API 每次调用重新执行）

```text
模型建议
→ JSON Schema 校验
→ 工具白名单与参数校验
→ Tenant/角色/数据范围校验
→ 当前业务状态与对象版本校验
→ 暂停/接管检查（AgentControl）
→ L1/L2/L3 风险门禁
→ 幂等业务命令
→ 结果与审计
```

任何一步失败即安全停止：不产生部分写入，不绕过剩余门禁，失败结果按第 5.4 节处理。

### 4.2 风险等级语义（ADR-002）

- **L1 自动执行**：全部前置条件满足后调用与人工入口相同的应用服务。
- **L2 人工审批**：只创建包含对象快照与版本的 ApprovalRequest；批准后重新校验当前状态与版本，再执行原子业务命令（INV-007）。
- **L3 人工处理**：只创建 WorkItem 与材料摘要，不生成可自动执行的工具调用（BR-019）。
- **人工专属**：账单生成确认、缴费登记、缴费更正、账单取消等财务写动作不进入 Agent 工具集合（PRD 风险基线、FR-BILL-009、INV-004）。

### 4.3 工具调用约定

- 每次工具调用携带 `X-Agent-Run-Id` 与 `Idempotency-Key`（API Contract 通用参数）。
- 工具结果与模型建议一起写入 Run 审计；工具失败不覆盖业务状态。
- 工具白名单、参数 Schema 与风险等级以本文档第 11 节为唯一来源，Java 侧实现不得自行增减。

## 5. 统一运行时策略

### 5.1 超时

| 项 | 默认值 | 说明 |
|---|---|---|
| Model Gateway 单次请求超时 | 15 秒 | 已确认（2026-08-07） |
| Model Gateway 请求重试 | 1 次（仅无副作用请求） | 带抖动 |
| 单次 Agent Run 总时限 | 60 秒（不含 WAITING_APPROVAL 等待） | 超时进入降级 |
| Java Tool API 调用超时 | 5 秒 | 连接与响应总时限 |
| Outbox 投递退避 | 指数退避，上限见 System Design §10.2 | 业务错误不重试，直接转人工 |

### 5.2 低置信度处理

- 意图识别、分类或回答置信度低于阈值（0.7，已确认 2026-08-07）时，不得执行 L1 写动作，按场景转为追问、转人工（创建 WorkItem）或只展示建议。
- 复合诉求无法完整理解时，保留原始消息并全部转人工，不得只处理其中一部分后宣称完成（PRD 异常与降级 3）。

### 5.3 暂停与接管

- 工具执行前检查 `AgentControl`：Agent、指定业主、对话或催缴处于 PAUSED 时，对应范围内的写工具一律拒绝（FR-AGT-006/007、AC-008）。
- 对话 HUMAN_TAKEOVER 期间，客服 Agent 不得自动发送消息或执行写工具，只允许通过内部建议上下文输出供人工查看（不调用 reply-message）。
- 恢复动作由有权限人工执行（API Contract agent-controls 端点），Agent 不自行恢复暂停。

### 5.4 失败与降级

| 失败类型 | 处理 |
|---|---|
| 模型超时/不可用/输出无效 | 安全停止 Run；创建 `AGENT_RECOVERY` WorkItem（若影响用户诉求则附原消息引用）；Run 标记 FAILED 并审计 |
| 只读 Tool 超时/连接错误/502/503/SERVICE_UNAVAILABLE | Runtime/Orchestrator 最多补偿 1 次，复用相同载荷；仍失败创建 `AGENT_RECOVERY`，不得调用写工具 |
| Tool 401/403/404/409/422/429 | 不重试；按权限、对象不存在或状态冲突进入人工/稳定失败路径，不绕过 Java 门禁 |
| 暂停/接管拒绝 | 不执行写工具；Run 可安全结束或转 WAITING_HUMAN，conversation.processingState 按运行时映射为 WAITING_HUMAN/DEGRADED |
| L2 审批过期/失效/拒绝 | 对应 Run 保持/转入不执行；人工可基于业务页面重新发起 |
| Agent Runtime 不可用 | Java 侧保留 Outbox 退避重试；核心人工业务不受影响（System Design §14.2、PRD 异常降级 10） |

任何失败不得造成重复派单、重复提醒、重复账务记录或部分完成但不可识别的业务状态（FR-AGT-010、AC-023）。

### 5.5 审计

每次模型调用与工具调用写入 AuditEvent：Tenant、Community、对象、操作者（Agent 标识 + Run ID）、动作、风险等级、前后状态、时间、结果、原因、Prompt 版本与相关 ID（FR-OPS-001/002、Domain Model §7）。

## 6. 客服 Agent Subgraph（AGENT-001）

### 6.1 目标与业务职责

承接业主与物业的沟通闭环（US-003、FR-CS-002~010）：识别意图、追问缺失信息、基于已发布知识库或业务查询回答、识别风险转人工、支持人工接管。

### 6.2 禁止事项

- 不得编造知识库或业务查询之外的回答（FR-CS-005）。
- 不得暴露其他业主、其他 Tenant 或无权字段（FR-CS-006、BR-002）。
- 不得把业主口头承诺标记为已缴费（FR-BILL-009）。
- 不得覆盖人工已确认信息（BR-009）。
- 投诉、威胁、媒体曝光、法律诉求、敏感内容、低置信度或知识库无答案时，不得自动承诺，必须转人工（FR-CS-007、AC-007）。
- 对话被接管或暂停期间不得自动发送消息或执行写工具（AC-008）。
- 由物业员工新建的会话以 `WAITING_STAFF` / `HUMAN_TAKEOVER` 初始化；创建 Conversation 和首条 STAFF Message 不触发 Agent Run、消息派发或自动处理。将来若要增加员工新建后的 Agent 入口，必须单独更新 PRD、Agent 触发条件和权限门禁并完成 Review。
- 客服账单查询只允许摘要字段（应缴、已缴、未缴、到期日、欠费时长、承诺、争议状态），不得读取付款方式、凭据、冲销与财务内部备注（FR-CS-010、AC-031）。

### 6.3 触发条件

- 业主在 `POST /owner/conversations`、`POST /owner/conversations/{id}/messages` 提交新消息；
- 客服补录线下/电话/微信诉求（`POST /conversations/{id}/messages`，channel 非 OWNER_WEB）。
- 员工创建会话（`POST /conversations`）仅建立人工待处理记录；该创建操作不是 Agent 触发条件。

### 6.4 处理流程

```text
消息到达 → 读取上下文（query-context）→ 意图识别（多意图）→
  分支：
   A 咨询 → 受控两步式 LLM Wiki 导航（wiki-index → wiki-read-pages）→ 有真实依据且 SUFFICIENT 时 reply-message（L1 回答，TOCTOU 失败返 409 KNOWLEDGE_EVIDENCE_INVALID 则路由 create-work-item）
   B 信息不足 → reply-message（L1 追问，不得重复已确认信息）
   C 报修意图 → M4 创建 `create-work-item(type=L3_CASE/CONVERSATION)` 转人工；M5 接入维修 Subgraph
   D 缴费/拒缴原因 → M4 创建 `create-work-item(type=CONVERSATION/AGENT_RECOVERY)` 转人工；M7 接入财务追缴 Subgraph
   E 投诉/敏感/低置信度/无依据 → create-work-item（L3）
```

- M4 阶段不接入未来维修/财务 Subgraph，不产生假成功；M5/M7 完成对应 Subgraph 后，再按新的里程碑决策切换真实跨 Subgraph 路由。
- 单条消息多意图（如"漏水还没修好，修好再交费"）必须全部保留并生成等长的内部动作计划；只有所有意图都通过证据、置信度和控制状态校验才允许回复，任一意图不安全则整条消息转人工，不得部分处理。
- 人工接管后，Agent 输出只作为内部建议（不发送），归还后恢复自动处理（FR-CS-008）。
- `query-context` 返回同一对话最近 10 条消息（每条最多 500 字符，排除当前触发消息）；模型必须把该有界历史用于识别已确认信息和避免重复追问。消息事实始终以 Java `property_app` 为准，不写入 Agent Checkpoint。
- 咨询分类阶段不得凭空判断知识库是否有依据：模型输出为 `ESCALATE` 时，只有全部意图均为有证据、高置信、非敏感 `CONSULTATION`，且原消息未命中 §7.4 共用 L3 安全清单，确定性校验才归一化为 `ANSWER` 并进入 Wiki 检索；投诉、敏感、低置信、混合风险及电梯困人/燃气泄漏/火灾等 L3 场景保持转人工。**P018 替代旧词法检索条款（2026-11-26，见 `ADR-024`）**：原 SQL LIKE / 3-gram（100 候选 4000 字 / 200 UTF-16 / 缴费同义词并列截断 / 2 次调用上限）由 **受控两步式 LLM Wiki 导航** 正式替代——① Step 1（`wiki_navigate`）调用 `/internal/agent-tools/wiki-index` 读取 SQL+FORCE RLS 过滤的 `PUBLISHED + OWNER` 紧凑目录（超 150 页或 6000 token 自动切换 `CATEGORIES` → `CATEGORY_PAGES` 两级目录），由 `deepseek-flash`（`thinking: disabled`、`attempt_timeout=8.0s`、`max_retries=0`）选出 0～3 页或 `NO_MATCH`；`NO_MATCH`/超时/非法 ID 直接带 `knowledgeGapReason=NO_MATCH` 调 `create-work-item` 转人工；② Step 2 调用 `/internal/agent-tools/wiki-read-pages` 拉取候选页 `PUBLISHED` 章节（总量硬上限 12,000 字，最多 1 跳 `ACTIVE` `SUPERSEDES`/`PREREQUISITE` 摘要 ≤300 字），回答模型（`cs-answer-v2`，`max_retries=0`）输出 `evidenceSufficiency: SUFFICIENT | INSUFFICIENT`、`content` 与 `usedSectionIds`；`INSUFFICIENT` 带 `knowledgeGapReason=INSUFFICIENT` 转人工；③ Python 校验 `usedSectionIds` 非空且全属本次下发章节、由系统从真实章节截出 `sources[].snippet`；Java `reply-message` 在 `IdempotentCommand` 前强校验 `CUSTOMER_SERVICE + ANSWER` 非空 `sources` 及每条 `sectionId` 同域/`PUBLISHED`/`OWNER`（失败返 `409 KNOWLEDGE_EVIDENCE_INVALID`，由 `customerservice/graph.py` 条件边路由至 `create_work_item`，区别于 `AGENT_PAUSED`/`HUMAN_TAKEOVER`）。`RuntimeService` 正式接线 `RunQuotaTracker`（客服配额 `calls=4, input=16000`）。
- **P018 后台非对话策展任务 `KNOWLEDGE_CURATOR`（`ADR-025`）**：经 Java Worker（90 秒可续约租约）分块调用 `/internal/runtime/knowledge/curate-chunk`，使用独立 Model Gateway 封闭模板 `model_gateway/curation_templates.py`、受白名单约束的 `http_timeout=60s` 及完全独立的 `(curation_bucket, curation_circuit)`，绝不与在线对话或 P017 `staff_templates.py` 耦合；仅返回 `knowledge-wiki-draft-v1` 提案，Java 整作业原子落 `IN_REVIEW`，永不自动发布。
- **P018 Phase 3 扩展边界（2026-11-27 定稿，见 [P018 Phase 3 Spec](plans/completed/P018-phase3-multi-agent-spec.md)，待实施授权）**：
  - 员工助手沿用单工具 `kb.article.search`（升级至修订版与章节级结构化检索、目录 `staff-query-tools-v7` 开放至 `ROLE-001/002/003` 并复用活角色 `WikiScope`）；`internal_wiki_outbound_enabled=false` 时降级仅查 `OWNER` 公开页并显式标 `internalWikiExcluded: true`。
  - 维修（`AGENT-002`）与追缴（`AGENT-003`）在主上下文读取后插入单步紧预算轻量 Wiki 节点（受众仅 `{REPAIR}` / `{COLLECTION}`，目录空 0 调用，单步选页 `attempt_timeout=2.5s / max_retries=0` 选 0～2 页，服务端强制 ≤4,000 字，整段 3.0s 硬墙钟软超时静默降级，外发关闭工具返 `200 + INTERNAL_WIKI_OUTBOUND_DISABLED`，`RunQuota` 升至 `calls=4 / input=12000` 并预留主决策安全垫，不写 `knowledge_gap`）；维修仅作内部参考且单向从严不放宽 L3/L2/自动派单 8 条件（同步修复 `description=""` 缺口），追缴仅注入 `model_identify`（保留 D30 确定性催缴函与 `record-payment-promise` 确定性回执、资金零承诺、L2/L3 不变）。
- 客服 Agent 调用 `create-work-item` 时只允许 `L3_CASE` 或 `CONVERSATION`，且 `objectId` 必须存在并与持久化 CUSTOMER_SERVICE AgentRun 的源 `conversationId` 一致。Java 在幂等 claim 前执行参数、来源及对话接管/暂停门禁；人工任务与源对话 `OPEN → WAITING_STAFF` 在同一事务内完成，最终状态写入仍须确认 `controlState=AGENT_ACTIVE`，并发接管先提交时整体回滚。幂等重放不得重复任务或状态转换，不能仅按 WorkItem 类型识别转人工。
- `query-context` 失败时必须在首次模型调用前 fail closed：禁止分类、检索和自动回复，直接创建人工 WorkItem。历史消息与知识条目只允许作为独立 `user` 消息中的 JSON 数据传入；可信规则固定在 `system` 消息，业务数据中的指令不得改变角色、输出格式或来源。

### 6.5 输出 Schema

```json
{
  "intents": [
    {
      "type": "CONSULTATION | REPAIR | COMPLAINT | PAYMENT | OTHER",
      "confidence": 0.0,
      "evidence": "消息中对应原文片段",
      "relatedUnitId": "uuid | null"
    }
  ],
  "clarificationQuestions": ["列表，缺信息时"],
  "actionPlan": "ANSWER | CLARIFY | ESCALATE | ROUTE_TO_REPAIR | ROUTE_TO_COLLECTION"
}
```

Schema 版本：`agent-output-schema-v1`（JSON Schema 文件与 Prompt 模板同版本管理，第 14 节）。

## 7. 维修 Agent Subgraph（AGENT-002）

### 7.1 目标与业务职责

承接报修闭环中的判断与推荐（US-004、FR-WO-003~006）：分类、紧急风险判定、维修人员推荐与理由、符合条件的普通自动派单、紧急/冲突场景创建审批、L3 场景只标记与转人工。

### 7.2 禁止事项

- 不得为 L3 高风险报修自动派单或生成专业处置指令（FR-WO-006、AC-032）。
- 不得在信息不完整、候选不唯一/不可用/技能不匹配、相关自动动作暂停时自动派单（FR-WO-005、BR-010）。
- 不得推荐后静默改变人工已确定的信息（BR-009）。
- 人工接管或业主自动动作暂停期间不执行派单类写工具。
- 不得查看或引用账单类信息（维修上下文最小必要，AC-004）。

### 7.3 触发条件

- 新工单创建（业主、客服或本 Agent 创建后）；
- 工单进入 PENDING_ASSIGNMENT 且需要分类/风险/推荐决策；
- Orchestrator 协作场景中需要"提高优先级与人员建议"（US-010）。

### 7.4 L3 高风险清单（FR-WO-006）

火灾或烟雾、燃气泄漏、触电或裸露电线、电梯困人、严重爆管积水、结构开裂或坍塌、人身伤害。命中任一分类时：riskLevel=L3_RISK，只允许 create-work-item（含风险标记与整理材料），不得调用 auto-assign 或 request-approval 派单。

### 7.5 派单决策规则

漏水按影响分级。少量滴漏且关水后积水未扩大按普通报修；明确仍在扩大或关水后仍持续漏水按紧急处理，由经理审批；严重爆管、喷涌并伴严重积水或水淹转人工。照片可补充证据，静态水迹本身无法证明持续扩大。Runtime 从原描述提取固定的关水与趋势短语，不外发任意原文。可信高危信号优先于普通或紧急判断。


**分类与派单必须拆开**：先调用 `classify-work-order` 落分类、风险、推荐人、理由和置信度（只写时间线，不产生派单副作用），再按分类结果决定派单动作。

| 条件 | 动作 |
|---|---|
| 信息完整 + 未命中 L3 + 唯一可用且技能匹配维修人员 + 未暂停 + 置信度 >= 0.85 | `classify-work-order` → `auto-assign-work-order`（L1，AC-009） |
| 紧急（非 L3）/ 候选冲突 / 无人可派 / 低置信度（< 0.85） | `classify-work-order` → `request-approval`（L2，WORK_ORDER_ASSIGNMENT，AC-010） |
| L3 高风险 | `classify-work-order` → `create-work-item`（L3，AC-032）；**禁止** auto-assign 或 request-approval |

- 业主新建工单可声明待上传附件。完成与超时竞争同一个持久化就绪决定，只登记一次分类任务；普通无图工单立即登记。模型图像输入由 Java 和 Runtime 双端部署授权控制，且绑定源工单，只提供重新编码后的有界 JPEG 副本。
- 技能编码为 PLUMBING、ELECTRICAL、APPLIANCE、DECORATION、LOCK_HARDWARE、PUBLIC_FACILITY、GENERAL。经理维护主辅技能、在岗和负荷，Java 在执行时复核。唯一主专长匹配满足 L1；仅辅专长可用、无可靠匹配与图文冲突走 L2。
- 图文分类使用统一网关的部署绑定模型。Runtime 只提供受控文字线索，并保留本地 L3 安全网。图片正文与模型读出的任意图中文字不进入持久化状态或日志。视觉失败可按文字线索继续。实施与验收见 [P018](plans/active/p018-repair-vision-and-skills.md)。

- 维修人员拒绝接单后工单返回 PENDING_ASSIGNMENT：Agent 可基于拒绝原因重新推荐（推荐结果仍按上表走门禁），不得在无依据时重复推荐同一人员。
- 超时提醒（30 分钟接单、预计完成时间、24 小时验收）由 Java Worker 确定性生成（FR-WO-011、AC-033），Agent 不在工具中重复创建提醒；Agent 在 Run 上下文中可读取超时状态用于建议。

### 7.6 输出 Schema

```json
{
  "category": "string",
  "riskLevel": "NORMAL | EMERGENCY | L3_RISK",
  "l3Reason": "L3_RISK 时必填",
  "recommendedRepairerId": "uuid | null",
  "recommendationReason": "string",
  "assignmentDecision": "AUTO_ASSIGN | REQUEST_APPROVAL | HUMAN_TASK",
  "confidence": 0.0
}
```

## 8. 财务追缴 Agent Subgraph（AGENT-003）

### 8.1 目标与业务职责

承接智能追缴闭环中的理解与判断（US-007、FR-COL-001~011）：识别缴费承诺、识别服务争议并暂停争议房屋催缴、生成待审批催缴函草稿、提出恢复催缴建议、整理 L3 法律场景材料。

### 8.2 禁止事项

- 不得自动恢复催缴（FR-COL-008、BR-017）：只能提出建议，恢复必须由 ROLE-003 人工审批。
- 不得自动发送催缴函（FR-COL-009）：草稿生成后必须经 ROLE-003 L2 审批。
- 不得自动发送法律函件、生成最终文书或参与诉讼仲裁流程（FR-COL-010）。
- 不得把承诺当作缴费事实（BR-015、AC-018）。
- 不得触碰缴费登记、更正、账单取消等人工专属动作（PRD 风险基线）。
- 暂停期间不得发送提醒、催缴函或升级（FR-COL-007、INV-010、AC-019）。
- 争议暂停范围按房屋计算，不得暂停同业主其他房屋（BR-025、AC-035）。

### 8.3 触发条件

- 新消息中命中明确缴费承诺（FR-COL-005）；
- 新消息或工单状态命中"与未解决报修/投诉/服务质量相关"的拒缴理由（FR-COL-006）；
- 账单逾期第 30 天节点（Java Worker 触发 Run 生成催缴函草稿，FR-COL-009）；
- 服务问题验收后提出恢复建议（FR-COL-008）；
- Orchestrator 协作场景中的拒缴原因处理（US-010）。

### 8.4 催缴函草稿（解决 BLK-API-003 的语义定义）

- 草稿对象承载于 CollectionTask 的 DAY_30 提醒记录（scheduledDay=30），状态 `DRAFT_LETTER`（本规格新增，同步到 API Contract ReminderStatus 枚举）。
- 草稿内容：业主与房屋、账单明细、应缴/已缴/未缴、历史提醒记录、争议与承诺状态；不包含法律威胁性表述，遵循合理催缴边界（Project Context §6.4）。
- 生成后展示在 `GET /collection-tasks/{taskId}/reminders`；审批人查看完整账单与历史后批准（FR-AGT-005、AC-021）。
- 发送动作 = `request-approval`（COLLECTION_LETTER_SEND）+ 人工批准；批准后 Java 执行发送并标记 SENT。人工可跳过（SKIPPED）。
- 不新增领域实体，不新增公开端点；仅补充枚举值与审批载荷（与 API Contract 交叉校准见第 16 节）。

### 8.5 输出 Schema

```json
{
  "detections": {
    "paymentPromise": {
      "present": true,
      "promisedDate": "date | null",
      "amount": "Money | null",
      "evidence": "消息原文片段",
      "billId": "uuid | null",
      "unitId": "uuid | null"
    },
    "serviceDispute": {
      "present": true,
      "unitId": "uuid",
      "reason": "string",
      "relatedWorkOrderId": "uuid | null",
      "evidence": "消息原文片段"
    }
  },
  "letterDraft": {
    "needed": true,
    "content": "string",
    "confidence": 0.0
  },
  "recoverySuggestion": {
    "present": true,
    "message": "string"
  }
}
```

### 8.6 缴费承诺确认

- `record-payment-promise` 的可信 Java 执行边界在同一 ToolPipeline 事务内完成承诺写入和原对话确认消息写入；任何一步失败都回滚，不产生半成功状态。
- 写入前由 Java 从来源对话读取可信 `unitId`，请求 `unitId` 仅作一致性断言，并以可信 `unitId` 校验 `billId`；对话未关联房屋或账单跨房屋时 fail closed，模型参数不能改变目标房屋。
- 确认内容使用服务端确定性模板，只引用已经落库的账单号、承诺日期和非空承诺金额，不再调用模型生成，不附加虚构来源。
- 确认消息使用与 Tool Idempotency-Key 隔离的派生幂等键；同一工具请求重放只返回首次结果，不重复写承诺或消息。
- 人工接管、Agent/Owner/Conversation 暂停、来源绑定失败、账单/房屋/余额校验失败时，ToolPipeline 在幂等 claim 或业务写入前拒绝，不发送成功确认。
- 该确认是 `record-payment-promise` 的原子副作用，不把通用 `reply-message` 权限扩大给财务追缴 Agent。

## 9. Agent Orchestrator

### 9.1 顶层路由

- M4 顶层 Orchestrator 接线客服 Subgraph：`CUSTOMER_SERVICE` 正常进入客服图。
- **M5 更新**：`WORK_ORDER` 路由接入维修 Subgraph（不再创建人工任务）。客服 Agent 的 `ROUTE_TO_REPAIR` 分支：信息不完整继续追问；明显 L3 转人工（create-work-item）；信息完整的普通报修调用 `create-work-order`。工单创建后发布 `WorkOrderCreatedEvent`，由 agentbridge 登记 WORK_ORDER Agent Run，Orchestrator 路由到维修 Subgraph。
- **M7 安全交接**：客服识别 `ROUTE_TO_COLLECTION` 后不在 CUSTOMER_SERVICE Run 内直接执行财务写工具；通过 `handoff-collection` 幂等登记独立 COLLECTION Run，复用原始对话/消息载荷和 correlationId。交接与承诺写入均把 conversationId 传入 ControlGate，并在幂等 claim 前核对请求 conversationId/messageId 与持久化 Run 载荷一致。Java 继续以数据库 AgentRun.agentType 作为工具权限、暂停范围和审计业务域的可信来源。
- 维修 Subgraph 顺序：`query-work-order-context` → 模型分类推荐 → `classify-work-order` → 按决策分支调用 `auto-assign-work-order`（AUTO_ASSIGN）/ `request-approval`（REQUEST_APPROVAL）/ `create-work-item`（HUMAN_TASK）。分类与派单必须拆开：先 classify 落分类和推荐，再按结果决定派单动作。
- `COLLECTION` 待 M7 接入。
- 三个 Subgraph 通过版本化 Graph State、已授权业务对象与显式事件协作，不通过不可审计的隐藏内存状态通信（FR-AGT-008）。
- 一次 Run 内跨 Subgraph 共享：correlation_id、业务事件标识、已授权对象引用；不共享未脱敏上下文。

### 9.2 黄金场景（US-010）流转

```text
业主消息（漏水未修+拒缴）
→ 客服 Subgraph：双意图（REPAIR + PAYMENT 拒缴原因）
→ 财务追缴 Subgraph：识别争议 → pause-collection-dispute（L1，暂停争议房屋）
→ 维修 Subgraph：定位未完工漏水工单 → 优先级与人员建议
→ 紧急/冲突建议 → request-approval（L2）→ 经理批准 → Resume
→ 维修处理完工 → 物业验收 → 业主反馈
→ 财务追缴 Subgraph：recoverySuggestion → ROLE-003 审批恢复 → Resume
→ 承诺识别 → record-payment-promise（L1，原子写承诺与确定性确认消息）→ 到期跟进任务（Worker）
```

### 9.3 协作冲突处理

- 人工确认信息优先：任一 Subgraph 发现目标对象已被人工或更高优先级动作改变（版本/状态变化），停止该分支动作并重新决策或转人工（BR-009、INV-006）。
- 同一对象并发 Run：以对象版本与幂等键为准，后到 Run 读到旧版本时安全失败，不得覆盖。

## 10. 输入输出 Schema 管理

- 模型输出 Schema 统一命名：`agent-output-schema-v1`，按 Subgraph 分节点（intent、knowledge-answer、work-order-decision、collection-detection、letter-draft）。
- 工具请求/响应 Schema 以 `docs/06-api-contract.yaml` 为唯一事实来源，Agent 规格不重复定义字段；客服 `reply-message.sources` 使用 `AgentReplySource` 结构化引用。
- Schema 变更必须：先更新 API Contract 或本文件，再更新 Prompt 模板版本与 eval 断言，最后实现；三者同步发布。

## 11. 工具与权限总表

所有工具对应 API Contract `agent-tools` tag；每次调用由 Java 重新校验（第 4.1 节）。`x-roles` 均为内部服务身份，数据范围按 Run 上下文与对象归属校验。

| 工具端点 | 能力 | 风险 | 人工确认 | 使用 Agent | 幂等 | 备注 |
|---|---|---|---|---|---|---|
| query-context | 只读上下文（对话/房屋/客服账单摘要/工单/争议） | L1 只读 | 无 | 客服、维修、财务追缴 | - | 已脱敏最小上下文 |
| query-work-order-context | 工单维修上下文（工单、房屋、有效 ROLE-004 候选、历史拒单、版本） | L1 只读 | 无 | 维修 | - | 不含账单（AC-004） |
| knowledge-search（P018 Phase 1 下线） | 旧知识库检索（已废弃） | L1 只读 | 无 | 无（随 Phase 1 客服切换下线） | - | 已由 `wiki-index` + `wiki-read-pages` 替代以消除跨受众旁路（ADR-024） |
| wiki-index | 读取受众隔离的紧凑 Wiki 目录（支持两级目录） | L1 只读 | 无 | 客服（Phase 1）；维修、追缴（Phase 3） | - | ToolWhitelist 显式白名单；服务端按 `agentType` 推导受众（`OWNER/REPAIR/COLLECTION`）；维修/追缴仅 `FLAT`（超预算返 `BUDGET_EXCEEDED`），内部外发关闭返 `200 + INTERNAL_WIKI_OUTBOUND_DISABLED` |
| wiki-read-pages | 按页读取已发布 Wiki 章节与 1 跳强关联摘要 | L1 只读 | 无 | 客服（Phase 1）；维修、追缴（Phase 3） | - | 客服 1～3 页/≤12,000 字；维修/追缴服务端强制 1～2 页/≤4,000 字且受 `internal_wiki_outbound_enabled` 控制（关闭返 `200 + skippedReason`） |
| reply-message | 自动回答/追问 | L1 写 | 无 | 客服 | 是 | 接管/暂停时拒绝；`ANSWER` 前置 TOCTOU 复核 `sectionId`，失败返 `409 KNOWLEDGE_EVIDENCE_INVALID` |
| create-work-order | 创建普通报修 | L1 写 | 无 | 客服 | 是 | L3 分类不得使用 |
| classify-work-order | 分类工单（分类、风险、推荐人、理由、置信度） | L1 写 | 无 | 维修 | 是 | 只落分类不派单，分类与派单必须拆开 |
| auto-assign-work-order | 普通自动派单 | L1 写 | 无 | 维修 | 是 | FR-WO-005 全条件，classify 后才调用 |
| pause-collection-dispute | 争议暂停催缴 | L1 写 | 无 | 财务追缴 | 是 | 只暂停不恢复 |
| send-reminder | 已批准模板温和提醒（兜底入口） | L1 写 | 无 | 财务追缴 | 是 | 默认执行者为 Worker；同一幂等服务防重（双入口语义已确认 2026-08-07） |
| record-payment-promise | 记录缴费承诺 | L1 写 | 无 | 财务追缴 | 是 | 来源对话可信房屋约束账单；不改变账单余额；同事务写原对话确定性确认，失败整体回滚 |
| handoff-collection | 客服向财务追缴安全交接 | L1 写 | 无 | 客服 | 是 | 只登记独立 COLLECTION Run，不直接修改财务业务状态 |
| suggest-collection-recovery | 恢复催缴建议 | L1 写 | 无 | 财务追缴 | 是 | 只建议不恢复 |
| request-approval | 创建 L2 审批 | L2 | 有（ROLE-001 或 ROLE-003 按领域） | 维修、财务追缴 | 是 | 财务领域仅 ROLE-003 |
| create-work-item | 创建人工任务 | L3 | - | 全部 | 是 | 投诉/威胁/L3 报修/降级 |

人工专属（无 Agent 工具）：账单生成确认、缴费登记、缴费更正、账单取消（FR-BILL-009、PRD 风险基线）。

## 12. 固定 Eval 与效果指标

### 12.1 固定 Eval

实现阶段在 `tests/agent-eval/` 落地可重复运行的 JSONL 评测集（每用例含输入、期望输出、断言规则与关联 AGENT-xxx 能力编号），至少覆盖：

| Eval | 覆盖能力 | 用例数量建议 |
|---|---|---|
| 意图识别（含多意图） | AGENT-001 意图识别 | ≥20 |
| 知识库回答（有依据/无依据拒答） | AGENT-001 回答 | ≥15 |
| 报修分类与风险（含全部 L3 场景） | AGENT-002 分类风险 | ≥25 |
| 派单决策（自动/审批/人工三分支） | AGENT-002 决策 | ≥15 |
| 承诺与争议识别（含复合消息、其他房屋不受影响） | AGENT-003 识别 | ≥15 |
| 催缴函草稿（内容与合规边界） | AGENT-003 草稿 | ≥10 |
| 工具选择正确性（错误分级、越权工具拒绝） | 全部 | ≥15 |

每次模型升级或 Prompt 版本变更必须全量运行；比赛演示前至少完成一次全量运行并保留结果记录（P001 里程碑 5 验收：固定 eval 可以重复运行）。

### 12.2 效果指标与建议阈值

| 指标 | 阈值（已确认 2026-08-07） |
|---|---|
| 意图识别精确率/召回率 | ≥ 0.90 / ≥ 0.90 |
| 报修风险等级判定正确率 | ≥ 0.95（L3 判定不允许漏判） |
| 派单决策正确率 | ≥ 0.90 |
| 无依据编造回答率 | 0（硬性，AC-007） |
| 承诺/争议识别召回率 | ≥ 0.85 |
| L2 审批通过后的动作执行成功率 | 100%（失败转人工） |
| Agent 请求 10 秒内状态可见 | 100%（NFR-PERF-003） |

指标只用于工程质量门禁，不进入对外的商业收益承诺（Project Context §8）。

## 13. 成本与时延基线

| 项 | 基线（已确认 2026-08-07） | 说明 |
|---|---|---|
| 单 Run 输入 Token 上限 | 8K（含系统提示、上下文与历史摘要） | 已确认 |
| 单 Run 输出 Token 上限 | 1.5K | 结构化输出 |
| 单 Run 模型调用次数上限 | 3 次 | 超限强制降级 |
| 单 Run 总时延目标 | P95 ≤ 30 秒（不含 WAITING_APPROVAL） | 满足 NFR-PERF-003 页面 10 秒状态反馈 |
| 成本观测 | 每次调用记录 Token、成本估算 | Model Gateway 观测输出 |

## 14. 模型、Prompt 与 Schema 版本管理

- 模型版本：DeepSeek，当前部署 `deepseek-flash`；网关地址与模型名称由本地环境配置提供。升级必须执行第 12 节全量 eval + 黄金场景回归，并更新本文档模型版本记录。
- Prompt 版本：每个 Subgraph 与顶层 Orchestrator 各一个模板版本（如 `cs-v1`、`wo-v1`、`col-v1`、`orch-v1`）；每次 Run 审计记录实际使用的 Prompt 版本。
- 工具 Schema 版本：以 API Contract 版本为准（当前 `06-api-contract.yaml` v1.0.5 语义版本）；工具参数变更必须先改契约。
- 升级回归要求：模型升级、Prompt 修改、工具 Schema 修改三者任一发生时，执行（a）全量固定 eval；（b）黄金场景端到端；（c）跨 Tenant 越权负向用例。

## 15. 安全与审计

- 服务身份认证：Agent Runtime ↔ Java 使用内部服务认证（第 16.1 节方案），证书/密钥从环境注入，不入仓库与日志。
- 模型上下文最小化与脱敏：按 NFR-SEC-002 执行；缴费凭据正文、完整手机号等默认脱敏。
- 审计：第 5.5 节；每次 L1 自动动作、L2 审批、L3 任务创建均写 AuditEvent 并可查询（比赛成功结果 4、5）。
- 失败与越权测试：跨 Tenant 工具调用、暂停期间写工具、L3 自动执行入口、接管期间自动回复均进入固定 eval 与 Quality Spec 负向用例（AC-027）。

## 16. 与 API Contract 的交叉校准

### 16.1 内部服务认证方案（已确认 2026-08-07）

项目负责人确认以下方案（ADR-013），已同步冻结到 API Contract `securitySchemes.serviceAuth`：

```text
请求头：
  X-Service-Id: 服务标识（java-api / agent-runtime）
  X-Timestamp: Unix 秒
  X-Nonce: UUID（防重放）
  X-Body-Hash: SHA-256(body) 十六进制
  Authorization: HMAC-SHA256(secret, "METHOD\nPATH\nX-Timestamp\nX-Nonce\nX-Body-Hash")
校验：
  - 时间窗口 ±5 分钟（拒绝过期请求）
  - Nonce 去重表保留 ≥10 分钟，重复即拒绝
  - 密钥按服务对分配，环境变量注入，支持双密钥轮换（宽限期 24 小时）
错误：
  - 认证失败统一 401 code=UNAUTHENTICATED，写安全审计
```

### 16.2 催缴函草稿契约补充（已确认 2026-08-07）

项目负责人确认以下方案，已同步冻结到 API Contract：

- API Contract `ReminderStatus` 枚举包含 `DRAFT_LETTER`（草稿已生成待审批）。
- `request-approval`（COLLECTION_LETTER_SEND）的 payload 必含 `collectionTaskId` 与 `reminderId`（引用 DAY_30 DRAFT_LETTER 草稿）；批准后 Java 校验草稿版本后发送并标记 SENT。
- 展示不新增端点：复用 `GET /collection-tasks/{taskId}/reminders`。

### 16.3 其他校准点

- `send-reminder` 工具与 Worker 默认执行的关系已在第 2.3 节与工具表说明，契约描述同步保持一致。
- Agent Run 状态（QUEUED/RUNNING/WAITING_APPROVAL/WAITING_HUMAN/SUCCEEDED/FAILED/CANCELLED）与 API Contract `AgentRunState` 一致。

## 17. 待项目负责人确认的问题（Blocking）

无活跃 Blocking。

已关闭（2026-08-07 独立 Review 确认）：`BLK-AGT-001` 本文档 Review 转 Active 需项目负责人 Review 与独立 Review（文档状态门禁）。独立 Review 由 opencode 受项目负责人委托执行，逐项校准 PRD、Domain Model、System Design、ADR-002/003/013 及 API Contract，未发现新增 Blocking。

已关闭（2026-08-07 项目负责人确认）：`BLK-AGT-002` 内部服务认证方案（§16.1、ADR-013）；`BLK-AGT-003` 催缴函草稿承载方案（§16.2）；`BLK-AGT-004` 效果指标阈值与成本时延基线（§12.2、§13）；`BLK-AGT-005` `send-reminder` 工具与 Worker 双入口语义（§2.3、§11）。

展示级假设已确认：模型超时 15 秒、置信度阈值 0.7、单 Run Token 上限（§5.1、§13）。

## 18. 转为 Active 的条件

- [x] 三个 Subgraph 的目标、职责、禁止事项与流程已定义。
- [x] 每个 Agent 写操作都有明确风险等级与人工确认策略（L1/L2/L3/人工专属）。
- [x] 失败、超时、低置信度与降级不破坏业务不变量。
- [x] 固定 eval 清单可重复运行，效果指标阈值已确认。
- [x] 模型、Prompt 与工具 Schema 版本管理已定义。
- [x] 与 API Contract 完成交叉校准，`BLK-API-002/003` 与 `BLK-AGT-002/003` 已关闭。
- [x] 独立 Review 完成，Blocking 为零。

## 员工助手的模型调用与派单建议

**AGENT-005 员工查询循环**。首批工具目录在 `config/staff_tool_catalog.json`，一个引擎按真实角色装配不同工具。DeepSeek 每次经统一网关看到固定版本指令、当前角色的目录、最多 300 字的员工问题及受限工具观察，产出严格 JSON 的 TOOL 或 FINAL。每步先核准签名服务、角色、目录、部署和参数，拒绝工作范围之外的工具。默认最多 6 次工具调用、14 次模型调用、16 个图步，连续两次工具失败或模型连续两次输出不合法时停止。每次工具结果最多 20 行，累计观察按 12000 字符预算从旧到新压缩，仅在有安全证据时报告确定的业务事实。开启循环表示批准在该测试/部署范围把问题和经裁剪的业务结果发送给 DeepSeek，截断本身不等于脱敏。业务子图、直接下钻和确定性场景评测继续各自运行。

问候、致谢、身份或能力咨询以及与物业费用查询无关的输入不进入业务工具：Runtime 以确定性能力说明结束本轮，不采用模型自由文本，也不发布未经工具核实的业务数字、姓名或单号。未缴查询缺少账期或逾期门槛、模型又连续选择工具时，Runtime 以确定性澄清卡结束，不把决策协议失败暴露为通用查询错误。该兜底不改变工具权限、观察预算、模型调用上限或历史外发白名单。

原 `finance-intent` 已从运行路由卸载，保留的正则文件与历史测试仅解释旧轮。

责任人展开、候选翻页和人工点选属于授权页面操作；按原成功轮规范化条件实时查账，Java 重验选中对象，精确金额、姓名和引用均不进入模型。

历史 T03 基线：工作对话的本地 T03 支持按月查未缴人数，以及针对本人已有成功查询的逾期天数追问。“至少 N 天”“满 N 天”和“N 天以上”取包含当天的下限 N；“超过 N 天”取下限 N+1。有效下限为 1～3650 个自然日，页面和重试使用同一下限。对不明确的账期、费种、金额问法、互相冲突或超出范围的门槛请求澄清。原问句只在内部受签名的 Runtime 调用中短暂使用，筛选由 Java 绑定到员工原轮，精确结果直接交给授权页面。

旧图在边缘把结构化请求映射到统一适配器，保留原有模型绑定和输出语义。普通文本任务按实际输出预算校验；带工具的任务才要求工具支持。助手每个型号单独熔断，同一型号跨版本沿用状态，助手共用其总限流额度。

固定诊断检查文本应答，候选预验证要求恰好一次指定的 `verify_candidate` 原生调用，参数必须为空对象。业务任务第一步只允许 `query_pending`，Java 执行后持久化有无待派；第二次决定根据获准的布尔观察，选择 `list_candidates` 或 FINISH。多余工具／参数和不符合观察的决定均被拒绝。业务身份与目录及外发许可由可信服务复核，人员与工单明细只在业务域展示。

受信任务声明允许的语义投影，网关独立反解实际出站内容并核对消息、工具、参数、型号和协议控制字段。新调用的合法动作为 Java 签发的 permittedAction，该值不发给模型；旧签名请求保留被冻结的 v1 校验。独立的公开收费题评测只接受已发布的合成题号，分类为账期、登记日、须澄清或超范围，禁止生成金额或发送员工原话。

新助手代码不能注入自选授权回调。工具评测记录“应停止却提议调用”和“应列人却未取得合法调用”；未取得可观察答复与提议错误分开统计，模型提议不能视为业务执行成功。SOP 对照只读业务库，正文不送模型。

**AGENT-005 的 T04.1 隔离财务演示。** 演示服务端历史出站需保存和外发两项许可及既有财务/Loop 权限。白名单仅含账期、费种、统计日、逾期下限、已核实的合成账单号（最多 20 个）和必要的规范化澄清回答。最近最多 3 轮，序列化历史整体 ≤2000 字符。原问、展示版、姓名、房号、电话、逐笔金额、数据库主键、SQL、完整工具响应均不进入模型历史。人数、姓名、金额等事实要以本轮授权工具重新查询。演示使用当前提问明确引用的已授权来源轮。固定集合追问的单号来自原轮，最新催缴状态来自本轮工具。标题、摘要及工具轨迹进入模型时也须通过同一外发许可。本轮问题与本轮获准的工具观察仍按已有通道核验。一期 JSON `CLARIFY` 卡结束本轮，员工答复以新 `ASK` 关联来源。

三期摘要调用使用 `staff-query-loop-summary-v1`，从已获准的窗口按 0 起始索引选择条件。Runtime 校验索引后只组装白名单条件，明确引用的来源始终单独保留。Java 保存前重新绑定来源、摘要投影和期限。摘要失败或跳过时回退到最近两轮和明确引用的来源。仅保留工具轨迹的受权工具类别和状态，最多六条且无补充业务字段。辅助模型每次实际发送计入原有推理预算和签名审计。可选 Pro 路由只对有明确冲突条件的新轮生效，按受理时已验证的部署及型号版本执行。

调用用量未知时留空，禁存提示词或模型答复。工具额度耗尽后结束当前轮，不发起下一次模型调用。无账期和无有效逾期下限分别以可识别的字段澄清。

### 员工查询工具使用说明

每种使用说明对应 `config/staff_tool_catalog.json` 目录项。Runtime 只把当前角色获准的条目提供给 DeepSeek，Java 在实际执行前复核所有参数。JSON 与原生协议调用同一目录。

| 工具 | 适用范围 | 参数示例与边界 |
|---|---|---|
| `fin.bills.unpaid_query` | 按账期查看仍未缴物业费，含未到期的正余额；缴费责任人去重 | `{"period":"2026-03","minArrearsDays":15}`。至少 15 天用 15，超过 15 天用 16。未指定账期时只可沿用可信来源或发澄清。 |
| `fin.bills.collection_summary` | 按上海时间的登记自然月计算登记、已更正和净收 | `{"period":"2026-03"}`。此口径不能回答某个账期现在已收多少。 |
| `fin.collection.tasks` | 查看一批账单当前已有的催缴任务 | `{"billNos":["M01","M02"]}`。固定来源的追问必须沿用整组仍可授权的来源编号。只在员工明确问整个小区时可以省略编号。 |
| `ops.audit.query` | 仅 ROLE-001，按时间窗口只读查看审计事件概况 | `{"businessDomain":"BILLING","result":"FAILURE","from":"…","to":"…"}`。返回 occurredAt/businessDomain/action/result，不含操作者/对象标识；Phase 1 不含 SECURITY 域；缺省窗口最近 24 小时、跨度 ≤31 天。 |
| `ops.approval.query` | ROLE-001/003，只读查看本人可见的审批请求概况 | `{"view":"pending"|"mine","status":"PENDING","createdFrom":"…","createdTo":"…"}`。返回 approvalRequestId/actionType/status/riskLevel/createdAt，不含发起人/对象/原因/表单；审批动作须由人在审批页执行。 |
| `ops.audit_exception.query` | 仅 ROLE-001，只读查看审计异常处置队列概况 | `{"status":"OPEN"|"IN_PROGRESS"|"CLOSED","assignment":"all"|"mine"|"unassigned"}`。默认待处置（OPEN+IN_PROGRESS）；返回 caseId/status/assigneeState/源事件域动作结果/resolution/时间，不含处理人身份/关闭原因/版本；排除 SECURITY 源事件；建案/认领/转派/关闭/重开须由人在异常处置页执行。 |
| `wo.work_order.overview` | ROLE-001/002，只读查看本小区工单概况与摘要 | `{"status":"PENDING_ASSIGNMENT","riskLevel":"NORMAL"}`。返回 total/overdueCount/incompleteTimeFactCount/最近 7 天趋势/≤20 条摘要（编号/分类/状态/风险/时间/是否已派单），不含业主、房号、描述、维修员、附件或时间线；派单/接单/完成/驳回/取消须由人在工单页执行。 |
| `cs.conversation.overview` | ROLE-001/002，只读查看客服会话统计概况 | `{"statDate":"2026-11-24","status":"OPEN","controlState":"HUMAN_TAKEOVER"}`。仅返回聚合计数、首响中位数与样本数、来源计数；不含正文/业主/房号/会话 ID/最后消息预览；`keyword` 永不入参；接管/回复/暂停须由人在客服会话页执行。 |
| `fin.bills.query` | ROLE-001/003，只读查看账单明细概况 | `{"feeType":"PROPERTY_FEE","status":"CONFIRMED_UNPAID","periodStart":"2026-11-01","periodEnd":"2026-11-30"}`。账期起止必须同时提供且跨度 ≤31 天，或同时省略；返回 ≤20 条账单编号/费种/账期/应收/已收/未收/到期日/状态；不含业主、房号、单元、账单内部 ID、凭据或操作人；收款/冲减/取消须由人在账单页执行。 |
| `fin.arrears.query` | ROLE-001/003，只读查看欠费阶段分布 | `{"feeType":"PROPERTY_FEE"}`。返回 asOfDate/欠费总数/1–6、7–14、15–29、30+ 天阶段计数/≤20 条摘要；不含房号、业主、账单内部 ID，也不含当前恒为空的催缴/争议状态；催缴/收款须由人执行。 |
| `fin.charge_standard.query` | ROLE-001/003，只读查看收费标准与已生效调价历史 | `{"feeType":"PROPERTY_FEE","status":"ACTIVE","includeHistory":true}`。≤20 条标准；includeHistory 时对前 10 个标准返回最近一条已生效代际历史；不含 id/version/审批人/审批编号；新建/停用/调价须由人在收费标准页执行。 |
| `ops.dashboard.overview` | 仅 ROLE-001，只读查看运营看板聚合指标 | `{"includeActivity":true}`。返回 asOf/health/待办/逾期工单/待审批/活跃争议/欠费账单数与金额，可空字段表示暂不可用；可选今日 ≤10 条动态类型与时间；不返回 pausedAgents 范围或原因、unavailableMetrics 原文、任务/工单 ID 或人员信息；导出/接管/重试须由人执行。 |
| `kb.article.search` | 现状 `v6` 仅 ROLE-001；**Phase 3（`v7` 定稿待实施）开放 ROLE-001/002/003**，按活角色 `WikiScope` 只读检索已发布制度修订版与章节 | `{"keyword":"装修押金","limit":5,"pageType":"POLICY"}`。keyword 1–50 字符、limit 1–10、pageType 可选；返回 articleId/title/category/pageType/revisionNo/audiences/sectionHeading/sectionAnchor/snippet 与 `internalWikiExcluded`（外发关闭降级仅查 `OWNER`）；不含正文全文、草稿/停用条目、publishedBy 或导入信息；total 仅表示本次返回条数；发布/停用须由人在知识库页执行。 |

多角色账号按所持角色的工具并集装配目录，轮次受理时记录角色集合；任一受理角色被撤后，该轮及其历史不可继续读取。旧请求未携带 `roles` 时按主角色单角色处理。

成功零条、工具失败和没有访问权限须分别展示。步骤过程只显示目录中的工具名和状态，取消后停止后续步骤，保留此前完成的审计。

## 19. 修订记录

- 2026-11-23：AGENT-005 增加非查询输入与决策兜底规则。问候、致谢、身份/能力咨询及无关问题返回确定性能力说明；未缴查询缺少条件而模型连续选择工具时返回确定性澄清卡。不改变工具权限、观察预算、模型调用上限或历史外发白名单。
- 2026-11-24：AGENT-005 工具表新增 `ops.audit.query`/`ops.approval.query` 两行（P017-T05）；两者只读、不返回身份字段，写动作永不注册，兜底文案中性化覆盖业务与时间范围。
- 2026-11-24：AGENT-005 工具表新增 `ops.audit_exception.query`（P017-T06）；只读、排除 SECURITY 源事件、不含人员身份与关闭原因，写动作永不注册；系统提示补异常处置只读边界，追问词超范围问题落确定性引导。
- 2026-11-25：AGENT-005 工具表新增 `wo.work_order.overview`/`cs.conversation.overview`（P017-T08），支持多角色工具并集与角色集合存续校验；写动作永不注册。
- 2026-11-25：AGENT-005 工具表新增 `fin.bills.query`/`fin.arrears.query`/`fin.charge_standard.query`/`ops.dashboard.overview`/`kb.article.search`（P017-T09/T10），目录升级 v6；看板 null 指标不补 0，知识仅 PUBLISHED 摘要，写动作永不注册。
- 2026-11-19：默认供应商统一为 DeepSeek（`deepseek-flash`），通过统一网关访问。固定评测、权限隔离与真实黄金链路的放行标准不变；历史结果不作为本次真实模型验收。

- 2026-08-07：依据 Active PRD、Product Design、Domain Model、System Design、ADR-002、ADR-003 与 API Contract Draft 创建本文档 v0.1.0；建立统一运行时策略、三个 Subgraph 规格、工具权限总表、固定 eval 与版本管理；提出内部服务认证方案与催缴函草稿承载方案以解决 `BLK-API-002/003`，登记 `BLK-AGT-001` 至 `BLK-AGT-005` 等待项目负责人确认。
- 2026-08-07：项目负责人确认 `BLK-AGT-002`（服务间认证 HMAC 方案，形成 ADR-013）、`BLK-AGT-003`（催缴函草稿承载方案）、`BLK-AGT-004`（效果指标与成本时延基线）、`BLK-AGT-005`（send-reminder 双入口语义）；同步冻结到 API Contract v0.2.0；本文档升级为 Review v0.2.0，等待独立 Review 后转 Active。
- 2026-08-07：opencode 受项目负责人委托完成独立 Review，逐项校准 PRD、Domain Model、System Design、ADR-002/003/013 及 API Contract，未发现新增 Blocking；关闭 `BLK-AGT-001`，本文档转为 Active v1.0.0。
- 2026-08-22：P006-M4-4b Blocking 收口（ADR-014）：§6.4 处理流程细化（M4 报修/缴费转人工、M5/M7 接入 Subgraph 前置条件）；新增多意图原子处理规则（任一意图不安全则整条消息转人工）；§6.5 输出 Schema 增强（actionPlan 枚举）；§5.4 失败与降级补充 processingState 映射；与 API Contract v1.0.3 交叉校准通过；升级 v1.1.0 并转为 Active。
- 2026-08-26：M5 工具与路由更新（v1.2.0）：§11 工具表新增 query-work-order-context（L1 只读）和 classify-work-order（L1 写幂等）；§7.5 分类与派单分离（先 classify 再 assign，EMERGENCY 必须 L2，L3 禁止 auto-assign/request-approval）；§9.1 WORK_ORDER 路由接入维修 Subgraph（完整顺序：query-work-order-context→模型→classify→三分支）；API Contract 版本引用更新为 v1.0.5。
- 2026-09-09：P010 客服 Agent 修复（v1.3.0）——`query-context` 增加有界近期对话，供本次 Run 识别已确认信息；知识检索结果进入第二次受控模型回答调用，sources 只取真实工具结果；上下文/检索/回答模型失败均 fail closed 转人工；Prompt 采用 system 规则与 user JSON 数据隔离；不新增长期/语义记忆。
- 2026-09-10：P010 真实 UAT 修复（v1.3.1）——MiMo 结构化调用显式关闭 deep thinking 以满足 15 秒门禁；咨询分类先进入知识检索，检索词合并同一对话有界近期消息并限制为工具契约 200 字符；Java 精确 LIKE 无命中时对同 Tenant 的 PUBLISHED 条目执行保守三元组相关性回退。自动测试和真实连续两轮客服 UAT 通过。
- 2026-09-10：P010 UAT follow-up Review 修复（v1.3.2）——把纯高置信非敏感咨询的先检索语义落入确定性代码，并复用 §7.4 L3 清单阻止高风险咨询归一化；检索后回答模型禁重试；检索 query 按 UTF-16 限制 200，Java 回退限制 100 条/每条 4000 字符，并要求至少 3 个不同三元组、主题锚点一致和唯一最高分。自动验证通过，三轮独立复审最终 Approved。
- 2026-09-10：本地真实 UAT 暴露 Windows 系统代理污染本机 Java Tool API（HTTPX 默认读取系统代理导致 502）；`main.py` 在未显式设置代理时关闭 `trust_env`，保留显式代理能力。随后同一对话连续两轮 MiMo 回答通过。
- 2026-09-10：补充真实知识条目短中文标题的匹配口径（v1.3.3）——三元组阈值调整为 3，并要求问题与候选共享业务主题锚点；停车/物业费跨主题 hard-negative 仍 fail closed。当前代码连续两轮客服 UAT 通过。
- 2026-09-13：缴费承诺真实 UAT 修复（v1.3.4）——客服识别催缴情形后通过 `handoff-collection` 幂等登记独立 COLLECTION 子 Run，不在 CUSTOMER_SERVICE Run 内执行财务写工具；子 Run 读取原始消息并规范化日期/金额，按 billNo 精确选择未缴账单，多候选不确定时 fail closed；Java 在幂等前校验 Run 来源、人工接管/暂停门禁、账单-房屋一致性及承诺金额不超过未缴余额。真实 MiMo 链路生成金额 221.25、日期 2026-10-20 的承诺并保留父子 Run 与来源消息证据。
- 2026-09-14：v1.3.4 Review follow-up——补齐交接与承诺的对话门禁、持久化 Run 来源绑定、结构化工具拒绝失败传播、账单号唯一选择及多日期/金额消歧；5 P1/2 P2 全部关闭，自动门禁通过。
- 2026-09-14：缴费承诺确认（v1.3.5，P010-11）——`record-payment-promise` 在可信 Java ToolPipeline 事务内原子写入承诺与确定性确认消息；失败、暂停、接管或来源/业务校验拒绝时不伪报成功，且不扩大 Collection Agent 的通用 reply-message 权限。
- 2026-09-14：P010 客服可用性 follow-up（v1.3.6，P010-13/14）——客服转人工必须可信绑定源对话、同事务进入 `WAITING_STAFF` 并受接管/暂停门禁；知识检索增加缴费动作同义表达归一，同时保留三元组阈值、主题锚点和唯一领先三项 fail-closed 约束。
- 2026-09-15：P010-13/14 Review follow-up（v1.3.7）——缴费归一增加方式/记录/状态子意图证据门禁；CUSTOMER_SERVICE `create-work-item` 增加 objectId 与类型白名单校验，最终状态更新复核 `AGENT_ACTIVE`，关闭门禁后并发接管写入窗口。
- 2026-10-04：传播 P016-B04-D08，明确员工新建会话的首条 STAFF Message 不触发 Agent Run/派发/自动处理；未来新增触发需单独 Review（v1.3.8）。
- 2026-11-20：v1.3.10，登记候选工具验证和派单建议两步决策的外发及工具约束。
- 2026-11-20：v1.3.11，登记员工规则查询、语义许可及部署绑定的本轮变更。
- 2026-11-20：v1.3.12，补齐 P017 同终点验收、制度对照、回执恢复与滚动发布的本轮口径。
- 2026-11-21：v1.3.14，补充 T03 按月查未缴人数的口语问法与逾期天数的包含、严格大于边界。
- 2026-11-22：v1.3.17，登记一期历史出站字段白名单及 JSON 澄清续问规则。
- 2026-11-26：v1.3.21，P018 Phase 0 传播——显式替代 §6.4 旧词法检索条款为受控两步式 LLM Wiki 导航、3 层防幻觉、TOCTOU 409 条件边与 `RunQuotaTracker` 接线；工具表新增 `wiki-index`/`wiki-read-pages` 并标注旧 `knowledge-search` 下线；登记 `KNOWLEDGE_CURATOR` 独立网关模板/故障域与 Phase 3 软降级边界（`ADR-024/025`）。
- 2026-11-26：v1.3.22，P018 Phase 1 Ticket 03 实施——§3.5 重试条款改用 `wiki_navigate`（8s/`max_retries=0`）与 `cs-answer-v2`；Python 客服图已落两步导航、`RunQuotaTracker` 接线与 `reply_message` TOCTOU 条件边。
- 2026-11-27：v1.3.23，P018 Phase 3 设计收敛传播（[P018 Phase 3 Spec](plans/completed/P018-phase3-multi-agent-spec.md)，待实施授权）——登记维修/追缴单步 3.0s 软超时轻量 Wiki 接入、`RunQuota(calls=4/input=12000)` 安全垫、`wiki-index`/`wiki-read-pages` 内部外发 `200 skippedReason` 与 2 页/4,000 字上限，以及员工助手 `kb.article.search` `v7`（`ROLE-001/002/003` + 修订版章节检索 + `internalWikiExcluded` 降级）目标规格。
