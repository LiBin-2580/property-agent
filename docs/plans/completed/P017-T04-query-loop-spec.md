---
title: P017-T04 员工查询 Loop Agent 设计 Spec
plan_id: P017-T04
status: Archived
owner: 项目负责人
created_at: 2026-11-21
last_updated: 2026-11-27
related_documents:
  - docs/plans/completed/P017-unified-model-gateway.md
  - docs/07-ai-agent-spec.md
  - docs/02-v1-prd.md
---> **归档记录（2026-11-27）**：本计划对应交付已完成，经负责人确认收口并归档；最终状态、验证证据与遗留项以 [docs/CURRENT.md](../../CURRENT.md)、关联 `docs/reviews/` 材料和 Git 历史为准，不再作为活跃计划维护。



# P017-T04 员工查询 Loop Agent — 设计 Spec（v3 · Review）

状态：Draft/Review，待负责人确认后进入文档传播与实施。本 Spec 汇总 2026-11-21 与负责人的全部设计决策：

- **全部走 loop**：正则快路径退役（`finance-intent` 路由卸载，`finance_intent.py` 及测试保留不删、文件头加退役注释，作为 T03 评审基线证据）。
- **通用引擎 + 角色工具矩阵**：loop 引擎一份、角色无关；工具白名单按角色装配，权限判定权威在 Java 业务域。
- **loop 放 Python**（LangGraph subgraph，符合「模型调用必须经 Model Gateway 与 Orchestrator」）。
- **业务 agent 不被环调用**：聊天 loop 只消费共享只读工具层，不嵌套业务 agent。
- `wo.tickets.query` 列批次二（默认不进第一批）。

**已挑明的政策变更**：全部走 loop 意味着员工自然语言问题与工具查询结果将真实发送至 DeepSeek（自有账号、只读数据），突破 P017「自由文本不进请求」的既有边界。写进 Agent Spec 与页面披露文案（「问题与查询结果将发送至 DeepSeek 处理」）。

## 1. 目标与范围

| | 内容 |
|---|---|
| **做** | 「AI 助手 → 工作对话」升级为通用查询 loop：员工自然语言提问，模型自主多步调用只读工具后作答；工具白名单按角色装配；全链路审计、幂等、RLS 沿用 T03 |
| **不做** | 任何写操作进环（继续走 L2 审批）；自由知识检索；SSE 流式；多供应商；业务 agent 被环调用 |

## 2. 架构总览

```text
┌─────────────── 前端（改动最小：加轨迹展示） ───────────────┐
│  StaffFinanceChatPage + useStaffFinanceChat               │
└──────────────┬────────────────────────────────────────────┘
               │ 现有端点不变（submit/read/receipt）
┌──────────────▼────────────── Java（property_app 域）──────┐
│ FinanceChatService ── 幂等 reserve → 签名提交 → 轮询吸纳    │
│   （对外契约不变，内部换脑）                                │
│ StaffQueryLoopClient（新）  StaffToolCatalog（新）          │
│ 工具端点 ×3（新，权威角色校验 + RLS）                        │
│ @Scheduled sweeper（120s 超时收尸）                         │
└──────────────┬────────────────────────────────────────────┘
               │ 签名 REST（SERVICE_AUTH_KEY）
┌──────────────▼────────────── Runtime（Python）─────────────┐
│ runtime/staff_query_loop.py   提交/进度端点 + 后台执行       │
│ agents/staffassistant/queryloop/  ← 新包，自包含             │
│   graph.py: reason ⇄ execute_tool（唯一回边）→ END          │
│   prompt.py: 固定模板 v1 + 角色化目录装配                    │
│   catalog.py: 读 staff_tool_catalog.json + 角色过滤         │
│   nodes.py: schema 校验 / 步数上限 / fail-closed            │
└──────┬──────────────────────────────┬──────────────────────┘
       │ Model Gateway（每步一次调用）  │ ToolExecutor → Java 工具端点
  DeepSeek 官方 API                （带 turnId+actor，权威校验）
```

**引擎唯一性**：loop 引擎（图结构、节点逻辑、提示词骨架、步数/预算上限）全局唯一且角色无关；**角色的全部差异 = 可调用工具的目录子集**（§8 矩阵）与提示词中的角色称呼（展示层文案）。不存在任何按角色分支的图、节点或限额。

**耦合控制三原则**：新 Python 包不 import 业务 agent（反向也不 import，合并前跑 grep 断言防回归）；Java 新代码只通过 `FinanceChatService` 一个接缝接入；共享面收敛到三个稳定契约（Model Gateway、工具目录文件、签名认证）。

**运行时约束**：Runtime 无业务库凭据（P017 铁律），步骤审计由 Java 轮询时吸纳落 `property_app`；Runtime 崩溃 → Java sweeper 超时置 FAILED（可重试）。熔断沿用 P017 已修复的「按型号独立熔断、助手共享总限额」。

## 3. 一次请求的完整时序

```text
员工          前端              Java                      Runtime              DeepSeek
 │ 提问+key     │                 │                          │                    │
 ├────────────►│ POST /turns     │                          │                    │
 │              ├────────────────►│ ①白名单/角色/幂等 reserve   │                    │
 │              │                 │   (engine=LOOP, SUBMITTED)│                    │
 │              │                 │ ②绑定部署(复用AssistantModelService)            │
 │              │                 │ ③签名提交 ───────────────►│ 校验目录/绑定       │
 │              │ ◄─ turnId 立即  │ ◄─── 202 Accepted ───────┤ ④后台任务启动       │
 │              │                 │                          │ reason#1 ────────►│
 │              │                 │                          │◄─ TOOL:unpaid_query│
 │              │                 │ ◄─ 工具调用(签名,turnId+actor)                  │
 │              │                 │ ⑤权威角色校验→RLS查询─►   │                    │
 │              │                 │ ── 结果(≤20行截断) ──────►│ observation        │
 │              │                 │                          │ reason#2 ────────►│
 │              │                 │                          │◄─ FINAL(answer)    │
 │ 轮询          │ GET /turns/{id} │                          │ (loop 结束)        │
 ├────────────►├────────────────►│ ⑥拉进度 ────────────────►│                    │
 │              │                 │ ◄─ steps+终态 ───────────┤                    │
 │              │                 │ ⑦吸纳: step 表逐条审计     │                    │
 │              │                 │   turn 置终态 + 审计        │                    │
 │              │ ◄─ 轨迹+答案     │                          │                    │
 ├────────────►│ 渲染             │                          │                    │
 │              │                 │ sweeper: RUNNING>120s → FAILED(可重试)         │
```

轮询期间每次拉取都是**增量吸纳**（新完成的步骤才写库），失败轮次按 T03 语义可 RETRY。

## 4. 文件清单

### Python（agent-runtime，全自包含新包）

| # | 文件 | 内容 | 估行 |
|---|---|---|---|
| P1 | `agents/staffassistant/queryloop/__init__.py` | 包声明 | 3 |
| P2 | `.../queryloop/contracts.py` | `QueryDecision`（TOOL/FINAL 二选一，frozen, extra=forbid）、`Observation`、`parse_decision` | 80 |
| P3 | `.../queryloop/catalog.py` | 加载 `staff_tool_catalog.json`、角色过滤、schema 校验；目录非法拒绝启动新轮 | 70 |
| P4 | `.../queryloop/prompt.py` | 固定模板 `staff-query-loop-reason-v1` + 上下文拼接/截断/压缩（§6） | 120 |
| P5 | `.../queryloop/nodes.py` | reason（模型调用+schema 校验+重试 1 次）、execute_tool（白名单复核+截断）、forced_final | 200 |
| P6 | `.../queryloop/graph.py` | StateGraph 装配，唯一回边，END 条件 3 出口 | 70 |
| P7 | `runtime/staff_query_loop.py` | 签名端点 POST 提交 / GET 进度；`asyncio.create_task` 后台执行；进程内活跃轮注册表 | 150 |
| P8 | `config/staff_tool_catalog.json` | 工具 × 角色矩阵 + 参数 schema + maxToolSteps | 60 |
| P9 | `main.py` | 挂路由、装载目录、构图（现有行不动） | +25 |
| P10 | `tests/test_query_loop_graph.py` | 多步路径/上限/连续失败/未知工具/非法决策/答案缺字段 | 250 |
| P11 | `tests/test_query_loop_api.py` | 签名门禁/进度增量/并发轮隔离 | 150 |

### Java（apps/server）

| # | 文件 | 内容 | 估行 |
|---|---|---|---|
| J1 | `agentbridge/queryloop/StaffToolCatalog.java`（新） | 加载同版目录；模型所选参数二次校验 | 90 |
| J2 | `agentbridge/queryloop/StaffQueryLoopClient.java`（新） | 签名提交/进度拉取（RestClient，4s 超时） | 120 |
| J3 | `agentbridge/queryloop/LoopProgress.java`（新） | 步骤/终态 DTO | 60 |
| J4 | `FinanceChatService`（改） | `run()` 换为 reserve→提交→返回；新增 `pollAndIngest()`（增量写 step 表+终态+审计）与 `@Scheduled` sweeper；幂等/RETRY/越权重查/提交后再核权限**全部保留** | +170 |
| J5 | `agentbridge/toolapi/StaffFinanceToolController.java`（新） | 3 个只读端点，实现体调现有查询服务；按 turnId 反查 actor **当前**角色权威校验 | 180 |
| J6 | `db/migration/V43__assistant_query_loop.sql` | turn 加 engine/final_step_count；新表 assistant_chat_step（RLS 同款） | 40 |
| J7 | `FinanceChatLoopIntegrationTest.java`（新） | 真实 PG：全链路/同键重放/越权拒绝/sweeper/参数拒绝成观察 | 400 |

### 前端 + 其余

| # | 文件 | 内容 |
|---|---|---|
| F1 | `useStaffFinanceChat.ts`（+60） | 轮询吸附 steps；提交/幂等不变 |
| F2 | `StaffFinanceChatPage.vue`（+80） | 步骤轨迹条、超限/连续失败态、外发披露文案 |
| F3 | api-client | OpenAPI 变更后自动生成 |
| D1-D8 | 文档 | PRD(FR+AC-056~060)、03、05、06 OpenAPI、07 新章节 AGENT-005、08、traceability、P017 计划/CURRENT |

**总量**：Python ~1150（含测试）、Java ~1020（含测试）、前端 ~140、SQL 40。

## 5. Agent Loop 代码设计

### 5.1 `contracts.py` — 决策契约（模型输出的唯一合法形态）

```python
"""查询 Loop 决策契约：模型输出必须严格匹配，多一字段、少一字段都拒收。"""

from __future__ import annotations

import json
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError


class ToolCallDecision(BaseModel):
    """模型要求执行一次工具调用。"""

    model_config = ConfigDict(frozen=True, extra="forbid")
    action: Literal["TOOL"]
    tool_id: str = Field(min_length=1, max_length=64)
    arguments: dict[str, Any] = Field(default_factory=dict)


class FinalDecision(BaseModel):
    """模型决定收口作答；答案必须只引用观察结果。"""

    model_config = ConfigDict(frozen=True, extra="forbid")
    action: Literal["FINAL"]
    answer: str = Field(min_length=1, max_length=2000)


class Observation(BaseModel):
    """一步工具执行的规范化观察，回注下一轮 reason 上下文。"""

    model_config = ConfigDict(frozen=True)
    step_no: int
    tool_id: str
    status: Literal["OK", "TOOL_ERROR", "REJECTED"]
    rows: int
    payload: str          # 截断后的 JSON 文本（≤20 行 + total）
    duration_ms: int


def parse_decision(raw: str) -> BaseModel | None:
    """解析模型输出；尾随内容、重复键、多余字段一律返回 None（由调用方重试）。"""
    try:
        data = json.loads(raw, object_pairs_hook=_reject_duplicate_keys)
    except (ValueError, TypeError):
        return None
    for model in (ToolCallDecision, FinalDecision):
        try:
            return model.model_validate(data)
        except ValidationError:
            continue
    return None
```

要点：**TOOL 和 FINAL 是同一个 JSON 的两种 action**，一次模型调用同时完成「决策+作答」，省掉单独收口调用（每轮最多 6 步工具 + 最终 = 7 次模型调用上界，另见 §7 模型调用预算）。

### 5.2 `state.py` — 环的状态

```python
class StaffQueryLoopState(TypedDict, total=False):
    # —— 受理注入（服务端填充，模型不可见不可改）——
    agent_run_id: str
    question: str            # ≤300 字
    role: str                # ROLE-00X，来自签名载荷
    binding: object          # 部署绑定（ApprovedCompletion 上下文）
    catalog: ToolCatalogView  # 已按角色过滤的工具目录
    limits: LoopLimits       # max_tool_steps、max_model_calls
    # —— 环内演化 ——
    observations: list[Observation]
    step_count: int                    # 已消耗的工具调用数
    model_call_count: int              # 已消耗的模型调用数（预算闸用）
    consecutive_tool_failures: int
    decision: dict[str, Any]           # 本轮 reason 输出（原始 dict）
    final_answer: str
    fail_closed_reason: str            # 非空即终止
```

### 5.3 `nodes.py` — 两个节点 + 路由（全部护栏在此）

```python
"""查询 Loop 节点：所有护栏都在这里，图装配不携带任何业务逻辑。"""

logger = logging.getLogger("staff.queryloop")


async def reason_node(state: StaffQueryLoopState, gateway, prompts) -> dict[str, object]:
    """调模型做一步决策；步数/预算达上限不再询问模型；非法输出重试一次后 fail-closed。"""
    limits: LoopLimits = state["limits"]
    if state.get("step_count", 0) >= limits.max_tool_steps:
        return _forced_final(state, "已达到单轮查询步数上限")
    if state.get("model_call_count", 0) >= limits.max_model_calls:
        return _fail_closed(state, "已达单轮模型调用预算")

    prompt = prompts.reason_prompt(
        question=state["question"], role=state["role"],
        catalog=state["catalog"], observations=state.get("observations", []),
        step_count=state.get("step_count", 0),
    )
    permission = build_loop_completion(state["binding"], prompt)   # staff_templates 新增 QUERY_LOOP 模板

    calls = state.get("model_call_count", 0)
    for _attempt in (1, 2):                       # 非法输出仅重试一次
        completion = await gateway.complete(permission, agent_run_id=state["agent_run_id"])
        calls += 1
        decision = parse_decision(completion.text)
        if decision is None:
            logger.warning("query_loop_invalid_decision agent_run_id=%s", state["agent_run_id"])
            continue
        base = {"model_call_count": calls}
        if isinstance(decision, FinalDecision):
            return {**base, "decision": decision.model_dump(), "final_answer": decision.answer}
        return {**base, "decision": decision.model_dump()}
    return _fail_closed(state, "模型输出连续两次不合法")


async def execute_tool_node(state: StaffQueryLoopState, executor, catalog) -> dict[str, object]:
    """执行工具：角色复核→签名调用→截断→记录观察；连续失败强制收口。"""
    decision = ToolCallDecision.model_validate(state["decision"])
    tool = catalog.find_for_role(state["role"], decision.tool_id)   # ② Runtime 复核
    started = time.monotonic()
    if tool is None:
        return _observe(state, decision.tool_id, "REJECTED", 0, "工具不在当前角色白名单", started)

    try:
        result = await executor.call(decision.tool_id, decision.arguments)   # → Java 工具端点(③权威校验)
        payload = truncate_result(result.text, result.rows)   # ≤20 行 + total + truncated 标记
        observation = _observe(state, decision.tool_id, "OK", result.rows, payload, started)
        return {"observations": state["observations"] + [observation],
                "step_count": state.get("step_count", 0) + 1,
                "consecutive_tool_failures": 0, "decision": {}}
    except ToolExecutionError as exc:
        failures = state.get("consecutive_tool_failures", 0) + 1
        merged = {"observations": state["observations"]
                  + [_observe(state, decision.tool_id, "TOOL_ERROR", 0, exc.code, started)],
                  "consecutive_tool_failures": failures,
                  "step_count": state.get("step_count", 0) + 1, "decision": {}}
        if failures >= 2:
            return {**merged, **_forced_final({**state, **merged}, "查询工具连续失败")}
        return merged
```

（`_observe` 统一构造 Observation 并回填轨迹；`_forced_final`/`_fail_closed` 产出诚实话术并置 `final_answer`/`fail_closed_reason`，均为确定性代码、不调模型。）

### 5.4 `graph.py` — 装配（回边只有一条）

```python
"""员工查询 Loop 图：reason ⇄ execute_tool 的受控回边环。"""

def build_query_loop_graph(gateway, executor, prompts, catalog) -> StateGraph[StaffQueryLoopState]:
    graph: StateGraph[StaffQueryLoopState] = StateGraph(StaffQueryLoopState)

    async def _reason(state): return await reason_node(state, gateway, prompts)
    async def _execute(state): return await execute_tool_node(state, executor, catalog)

    graph.add_node("reason", _reason)
    graph.add_node("execute_tool", _execute)
    graph.set_entry_point("reason")

    graph.add_conditional_edges("reason", route_decision, {
        "execute_tool": "execute_tool",   # TOOL → 执行
        "final": END,                     # FINAL → 答案在 state.final_answer
        "fail_closed": END,               # 重试后仍非法 → 诚实失败
    })
    graph.add_edge("execute_tool", "reason")          # ← 这一条就是 agent loop

    return graph


def route_decision(state: StaffQueryLoopState) -> str:
    if state.get("fail_closed_reason"):
        return "fail_closed"
    decision = state.get("decision") or {}
    if decision.get("action") == "FINAL":
        return "final"
    return "execute_tool"


# 驱动（runtime/staff_query_loop.py 内，后台任务）：
# result = await graph.ainvoke(state, config={"recursion_limit": 2 * max_tool_steps + 4})
```

## 6. Prompt 设计与上下文拼接（prompt.py）

### 6.1 reason 模板（`staff-query-loop-reason-v1`，固定骨架 + 服务端装配槽）

```text
你是物业管理系统「工作对话」的查询助手，服务对象是本小区员工（当前角色：{role_display}）。
你通过调用只读查询工具回答业务问题，永不直接编造数据。

## 铁律
1. 你只能输出一个 JSON 对象；不含任何其他文本、注释或代码块标记。
2. 只能调用「可用工具」中列出的工具；参数严格符合该工具 schema，不得出现未定义字段。
3. 员工所属租户与小区由系统注入，工具参数中没有、也不允许出现这类字段。
4. FINAL 答案中的每一个数字、姓名、房号必须来自「已完成步骤与结果」；
   无数据支撑、无可用工具或工具失败时，如实说明，禁止推测或引用记忆。
5. 工具失败不得用完全相同的参数重试；可换工具或调整参数，仍失败则如实汇报。
6. 最多 {max_steps} 次工具调用；步数将满时优先收口。

## 可用工具
{tool_catalog_for_role}

## 已完成步骤与结果（第 {step_count}/{max_steps} 步）
{observations_block}

## 员工问题
{question}

## 输出（二选一）
{"action":"TOOL","tool_id":"<工具ID>","arguments":{<符合 schema>}}
{"action":"FINAL","answer":"<基于已查结果的完整中文回答>"}
```

### 6.2 上下文拼接实现（唯一的拼装出口，模型只看得到本函数产物）

```python
PROMPT_VERSION = "staff-query-loop-reason-v1"
_MAX_ROWS_PER_RESULT = 20          # 单个工具结果回注模型的最大行数
_OBSERVATION_CHAR_BUDGET = 12_000  # 观察区总字符预算，超出压缩最旧步骤
_ROLE_DISPLAY = {"ROLE-001": "经理", "ROLE-002": "客服", "ROLE-003": "财务"}


def truncate_result(payload_text: str, rows: int) -> str:
    """工具结果回注前的截断：≤20 行 + 总数标记；完整结果只走前端展示。"""
    lines = payload_text.splitlines()
    if len(lines) <= _MAX_ROWS_PER_RESULT:
        return payload_text
    kept = "\n".join(lines[:_MAX_ROWS_PER_RESULT])
    return json.dumps({"truncated": True, "total": rows, "first_rows_json": kept},
                      ensure_ascii=False)


def render_observations(observations: list[Observation]) -> str:
    """观察区拼接；超出总预算时压缩最旧步骤为一行摘要，保留最近步骤全量。"""
    if not observations:
        return "（尚无查询步骤）"
    blocks = [f"步骤{o.step_no} {o.tool_id} {o.status}（{o.rows} 行）\n{o.payload}"
              for o in observations]
    total = sum(len(b) for b in blocks)
    if total <= _OBSERVATION_CHAR_BUDGET:
        return "\n\n".join(blocks)
    kept: list[str] = []
    omitted: list[str] = []
    budget = _OBSERVATION_CHAR_BUDGET
    for block, obs in zip(reversed(blocks), reversed(observations)):
        if len(block) <= budget:
            kept.append(block)
            budget -= len(block)
        else:
            omitted.append(f"步骤{obs.step_no} {obs.tool_id} {obs.status}"
                           f"（{obs.rows} 行，已省略详情）")
    summary = "\n".join(reversed(omitted)) + "\n（更早步骤详情已按预算省略）\n"
    return summary + "\n\n".join(reversed(kept))


def tool_catalog_for_role(catalog_view) -> str:
    """只渲染当前角色可见的工具；无权工具不进入上下文（执法点①）。"""
    entries = [{"toolId": t.tool_id, "description": t.description,
                "parameters": t.parameters} for t in catalog_view.tools]
    return json.dumps({"tools": entries}, ensure_ascii=False, indent=2)


def reason_prompt(*, question: str, role: str, catalog_view,
                  observations: list[Observation], step_count: int, max_steps: int) -> str:
    return _TEMPLATE.format(
        role_display=_ROLE_DISPLAY.get(role, role),
        max_steps=max_steps,
        tool_catalog_for_role=tool_catalog_for_role(catalog_view),
        observations_block=render_observations(observations),
        step_count=step_count,
        question=question.strip(),
    )
```

拼接要点：观察区逐轮累积（state.observations 不清空），每轮重渲染，模型始终可见全部历史；双层防爆（单结果 20 行截断 + 观察区 12000 字符预算折叠最旧步骤）；`PROMPT_VERSION` 随每步审计落库，模板改动必须升版本。

## 7. 最大循环次数（四道闸）

| # | 闸门 | 位置 | 值 |
|---|---|---|---|
| 1 | 工具调用硬上限 | `reason_node` 入口：`step_count >= max_tool_steps` → `_forced_final`（不调模型，确定性收口） | 6（目录 `maxToolSteps`，双端同读） |
| 2 | LangGraph 保险丝 | `ainvoke(config={"recursion_limit": 2*max_tool_steps+4})` | 16 图步 |
| 3 | 连续工具失败上限 | `execute_tool_node`：`consecutive_tool_failures >= 2` → 强制收口置 FAILED | 2 |
| 4 | 模型调用预算 | `reason_node` 调 gateway 前查 `model_call_count >= max_model_calls` → fail-closed | `2*max_tool_steps+2`（=14，从目录派生，不新增可配项） |

终止性结论：任何输入下模型调用 ≤14、工具调用 ≤6、图步 ≤16，全部由代码强制并落审计。

## 8. 角色权限矩阵与三层执法

| 工具 | 经理 001 | 客服 002 | 财务 003 | 批次 |
|---|---|---|---|---|
| `fin.bills.unpaid_query`（未缴明细） | ✓ | ✗ | ✓ | 一 |
| `fin.bills.collection_summary`（收款汇总） | ✓ | ✗ | ✓ | 一 |
| `fin.collection.tasks`（催缴任务） | ✓ | ✗ | ✓ | 一 |
| `wo.tickets.query`（工单只读） | ✓ | ✓ | — | 二 |

上表即角色的**全部**差异——矩阵之外，引擎、图、提示词骨架、上限无任何按角色分支。

三层执法（权限判定权威永远在 Java 业务域，模型只是提货人）：

1. **Prompt 可见性**：reason 只装配当前角色 allowed 的工具，模型根本不知道无权工具存在（执法点①在 `tool_catalog_for_role`）。
2. **Runtime 执行前复核**：`execute_tool_node` 再查 `tool_id ∈ 该角色集合`（防 prompt 漂移）；签名提交时 Java 带上 actor_id + role，Runtime 只信签名载荷。
3. **Java 工具端点（最终权威）**：按 turnId 反查轮次 actor 的**当前**角色（查库不信缓存），角色已变更即拒；拒绝成为规范化观察返回模型，同时记 step(status=REJECTED) 审计；行级安全兜底小区隔离。

拒绝语义：角色无任何可用工具 → loop 拒绝受理「当前角色暂无可用查询工具」；客服问财务 → 目录中无财务工具 → 如实回答无权限（零泄露，AC-060）；越权尝试记审计供安全复查。

## 9. 数据模型（V43）

```sql
ALTER TABLE assistant_finance_chat_turn
  ADD COLUMN engine text NOT NULL DEFAULT 'REGEX',
  ADD COLUMN final_step_count int;
CREATE TABLE assistant_chat_step (
  turn_id uuid NOT NULL REFERENCES assistant_finance_chat_turn(id) ON DELETE CASCADE,
  step_no int NOT NULL,
  tool_id text NOT NULL,
  args_digest text NOT NULL,
  status text NOT NULL,            -- OK / TOOL_ERROR / REJECTED
  duration_ms int NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (turn_id, step_no));
-- RLS/FORCE 与轮次表同款租户/小区策略
```

无新状态机：turn 状态沿用 T03（SUBMITTED→SUCCEEDED/FAILED/CLARIFY），只读语义不变。存量轮次打 REGEX，新轮 LOOP。

## 10. 错误与降级矩阵

| 场景 | 处理 | 用户看到 |
|---|---|---|
| 模型决策 schema 非法 | 重试 1 次 → fail-closed | 「本轮未能完成解析，请重试」 |
| 模型调用预算耗尽 | fail-closed | 同上 |
| 工具连续失败 ≥2 | 强制收口，turn=FAILED | 如实告知已查/失败内容，可重试 |
| 步数达上限 | 强制 FINAL（不调模型） | 已查结果如实汇总 + 未完成说明 |
| DEPLOYMENT_CHANGED | 拒绝受理 | 引导到模型设置重新验证 |
| Runtime 崩溃/无响应 | sweeper 120s → FAILED | 可重试（新 turn） |
| 角色中途变更 | ③ 拒绝 + REJECTED 审计 | 无权限话术 |
| 目录文件非法 | loop 拒绝启动新轮 | 「查询服务不可用」（与型号目录同待遇） |

## 11. 兼容性与耦合控制

**现有代码改动点（全部为最小接入）**：

| 现有文件 | 改动量 | 性质 |
|---|---|---|
| `FinanceChatService` | +170 行 | 内部实现替换，**对外方法签名与端点契约不变** |
| `main.py` | +25 行 | 挂路由/装载，现有行不动 |
| `staff_templates.py` | +30 行 | 新增 `QUERY_LOOP` 模板类型（动态 prompt 载荷走既有 ApprovedCompletion/部署绑定通道） |
| `FinanceChatController` | ~0 | 端点复用 |
| `SecurityConfig` | 0 | T03 已放行同路径 |
| `AdminLayout/router` | 0 | 菜单已存在 |
| Model Gateway / 业务 subgraph / RLS | 0 | 零接触 |

**退役处理**：`finance-intent` 路由从 main.py 卸载；`finance_intent.py` 及其测试保留不删（T03 评审基线证据），文件头加退役注释。

**命名说明**：`FinanceChatService`、`assistant_finance_chat_turn`、`/finance-chat` 端点等 finance 字样为 T03 遗留命名；T04 起它们承载的是**通用**查询 loop（服务所有角色），为控制改动面不重命名。后续若重命名属纯重构，另行安排，不在本批。

**零耦合可验证**：合并前 grep 断言（queryloop 包与业务 agents 双向无 import）写进测试防回归。

## 12. 默认值清单（低风险假设）

MAX_TOOL_STEPS=6（目录可调）；模型调用预算=2×步数+2；Java 提交/拉取超时 4s；工具执行超时 8s；sweeper 120s；结果回注截断 20 行；观察区预算 12000 字符；模型 deepseek-flash（经现有模型设置可切 pro，零代码改动）；每轮成本上界 ~$0.002。

## 13. 测试与门禁

| 层 | 用例 |
|---|---|
| Python 单测 | 决策 schema 拒改/拒多余字段；步数上限强制收口；模型预算闸；工具连续失败；未知/越权工具观察；FINAL 答案缺失拒收 |
| Python 集成 | mock gateway + mock ToolExecutor 跑通两步查询路径；DEPLOYMENT_CHANGED 拒绝 |
| Java 集成 | 真实 PG：提交→吸纳步骤→终态；同键重放；越权；sweeper 超时；工具参数拒绝成观察 |
| E2E | 一条自然语言问题的完整 UI 轨迹 |
| 门禁 | 定向 → `npm run verify` 全量 → 负责人实机真实模型验收 |
