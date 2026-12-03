---
title: 物业 Agent V1 编码约定
status: Active
version: 1.4.5
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-11-27
last_reviewed: 2026-08-14
source_of_truth_for:
  - Java、Python 与前端代码的命名、分层、组织与实现约定
  - 测试编写约定（不重复测试方法与门禁细节）
related_documents:
  - docs/00-index.md
  - docs/05-system-design.md
  - docs/decisions/ADR-021-b04-conversation-statistics-readonly-query.md
  - docs/decisions/ADR-023-b05-arrears-task-readonly-query.md
  - docs/07-ai-agent-spec.md
  - docs/08-quality-spec.md
  - docs/09-delivery-plan.md
  - docs/design-system.md
---

# 物业 Agent V1 编码约定

## 1. 文档目的与范围

本文档补充各工具门禁（eslint、vue-tsc、checkstyle、spotless、CI）不强制、但要求团队与 AI 一致遵守的编码约定，保证多 Agent 并行产出的代码风格统一、可互审。本文档**不重复**以下既有事实，只引用：

- 架构、模块边界、依赖方向、存储与部署：`docs/05-system-design.md`（§4 工程约束、§5 模块边界、§8 数据约定）；
- 测试方法、覆盖率、质量门禁：`docs/08-quality-spec.md`；
- 页面状态、交互：`docs/03-product-design.md`；
- 视觉表现：`docs/design-system.md`（token 一律从 tokens.css 取值，禁止硬编码色值/间距/字号）。

## 2. Java 约定

### 2.1 命名（对齐阿里巴巴 Java 开发手册，黄山版 2022.2.3 强制级）

- 类名 UpperCamelCase（DTO/VO/DO 除外，按类型后缀区分）；方法、参数、局部变量 lowerCamelCase；常量全大写加下划线；包名小写单词。
- 布尔字段**不加 `is` 前缀**（POJO 属性名与 JSON 字段一致，避免 Jackson/MyBatis 映射歧义）。
- 抽象类以 `Abstract` 或 `Base` 开头；异常类以 `Exception` 结尾；测试类以 `Test` 结尾；枚举类名以 `Type`/`Status` 结尾（业务含义后缀），枚举常量全大写下划线。
- 分层类后缀固定：Controller、ApplicationService（Application Service）、Repository、Mapper、DomainService、DTO（入参/出参按用途再细分）、DO（数据对象）、Converter、Worker、Scheduler。

### 2.2 分层与依赖

- Controller 只做协议适配（参数校验、状态码映射），不含业务逻辑；事务与领域规则一律在 Application Service（命令 = 事务边界，事务内重读校验）。
- 依赖前置状态的 `UPDATE`/`DELETE` 须在事务锁（`FOR UPDATE` 或 PostgreSQL `pg_advisory_xact_lock`）之后重读，SQL 带状态守卫（如 `AND status = ?`），并断言受影响行数 `== 1` 后才追加 `AuditEvent`；跨请求限流、配额与防并发写入统一使用 PostgreSQL 咨询锁，避免使用 JVM 进程内 `ConcurrentHashMap`/`synchronized` 内存锁（对齐 ADR-005）。
- 模块间（Modulith）只经 Application Service 互调，禁止跨模块访问 Repository 或领域对象；同模块内 Repository 仅供本模块 Application Service 使用。受限只读组合查询例外分别由 ADR-021 批准 P016-B04 07.b、ADR-023 批准 P016-B05 14.d；各自必须满足 System Design §5.2 的对象、SQL、Tenant/Community、RLS 与事务限制，不得推广到其他 Candidate。
- 公共工具与基础类型放 `shared` 模块，禁止在业务模块内复制公共代码。

### 2.3 DTO 与字段级授权

- 出参 DTO 按场景（列表/详情/导出）分别定义，禁止一个 DTO 通吃；无权字段**不返回**（不返回 null 占位）。
- DTO 字段名与 `docs/06-api-contract.yaml` 完全一致；时间一律 `Instant`（序列化为 ISO-8601 UTC）；金额一律 `BigDecimal`，禁止 `double`。
- 入参 DTO 必须声明 Bean Validation 注解（字段级规则以 API Contract 为准）。

### 2.4 异常

- 业务异常统一抛 `BusinessException`（携带稳定错误码 `xxx_yyy`），由全局异常处理器转换为 RFC 9457 Problem Details（`type` 为错误码、`title`/`detail` 为中文文案）。
- 错误码与文案在 API Contract 与错误码清单中登记；禁止向客户端泄露堆栈、SQL 或内部路径。
- 禁止吞异常；日志必须带上下文（租户、操作对象 ID、请求追踪 ID）。

### 2.5 数据与审计

- 主键 UUID，时间 `timestamptz`（UTC 存储），金额 `BigDecimal`；变更类实体必须带 `@Version` 乐观锁。
- 审计字段（created_by/created_at/updated_by/updated_at）由基类统一维护；敏感操作（权限、删除、导出、收款）同时写结构化日志，M2 只落日志，审计事件表在 M8 落地。

### 2.6 MyBatis-Plus

- 简单查询用 Wrapper，但**禁止**把 Wrapper 传出 Repository 边界；复杂查询用 XML Mapper，SQL 必须显式携带租户条件（RLS 之外的双保险）。
- 批量写入用批量方法，禁止循环单条 insert/update；`selectById` 等单条查询在租户上下文内使用，防止跨租户读取。

## 3. Python 约定

本节约定适用于 `agent-runtime/` 下的 Python Agent Runtime（LangGraph + FastAPI），补充各工具门禁（Ruff、mypy、CI）不强制、但要求团队与 AI 一致遵守的编码约定。架构边界与技术栈以 `docs/05-system-design.md` 为权威来源。

### 3.1 代码风格与格式化

- **格式化工具**：统一使用 [Ruff](https://docs.astral.sh/ruff/)（同时承担格式化与 Lint 职责，替代 Black + isort + flake8）。
- **行长**：代码 88 字符（Ruff 默认），注释/文档字符串可放宽至 100 字符。
- **缩进**：4 空格，禁止 Tab。
- **引号**：统一双引号 `"string"`（与 Ruff format 默认一致）。
- **导入顺序**：Ruff isort 规则强制——标准库 → 第三方 → 本地模块，组间空行。
- **尾逗号**：多行结构（列表、字典、函数参数）强制尾逗号，减少 Git diff 噪音。

### 3.2 命名（对齐 PEP 8 + Google Python Style Guide）

| 类型 | 风格 | 示例 |
|---|---|---|
| 模块/包 | `snake_case` | `tool_client.py`, `orchestrator/` |
| 类 | `PascalCase` | `BillSummaryTool`, `TenantContext` |
| 函数/方法/变量 | `snake_case` | `get_bill_summary()`, `tenant_id` |
| 常量 | `UPPER_SNAKE_CASE` | `MAX_RETRY_COUNT`, `DEFAULT_PAGE_SIZE` |
| 私有属性 | 单下划线前缀 | `_internal_cache`, `_validate_tenant()` |
| 魔术方法 | 双下划线包围 | `__init__`, `__str__` |
| 类型变量 | `PascalCase` | `ItemType`, `UserId` |
| Pydantic 模型字段 | `snake_case`（与 JSON 一致） | `created_at: datetime` |

- 布尔变量/字段用 `is_`/`has_`/`can_`/`should_` 前缀（与 Java POJO 约定不同，Python 无映射歧义）。
- 异常类以 `Error` 结尾（`TenantNotFoundError`），不以 `Exception` 结尾（避免与内置 `Exception` 混淆）。
- 抽象基类以 `Base` 开头（`BaseRepository`）。
- Agent/Tool 类以 `Agent`/`Tool` 结尾（`CustomerServiceAgent`, `CreateBillTool`）。
- Prompt 模板文件使用 `UPPER_SNAKE_CASE`（`SYSTEM_PROMPT.md`, `FEW_SHOT_EXAMPLES.json`）。

### 3.3 类型提示（Type Hints）

- **所有公开函数/方法必须有完整的类型提示**（参数 + 返回值）；内部函数至少标注参数类型。
- 使用现代语法：Python 3.10+ 用 `X | Y` 替代 `Union[X, Y]`，用 `list[str]` 替代 `List[str]`。
- 可选类型用 `X | None`，不用 `Optional[X]`。
- 复杂类型用 `TypeAlias`（Python 3.12+ `type` 关键字）或 `TypeAlias` 注解提升可读性。
- Pydantic 模型字段必须显式声明类型，禁止 `Any`（除非确实无法确定并附注释说明）。
- LangGraph State 使用 `TypedDict` 定义，字段用 `Annotated` 标注 reducer（如 `Annotated[list[BaseMessage], add_messages]`）。

```python
# ✅ 推荐
def get_bill_summary(tenant_id: str, bill_id: str) -> BillSummaryDTO: ...

# ❌ 避免
def get_bill_summary(tenant_id, bill_id): ...
```

### 3.4 分层与依赖（对齐 System Design §5.1）

Agent Runtime 内部分层：

| 层 | 职责 | 示例 |
|---|---|---|
| `orchestrator/` | 顶层 Graph 定义与路由 | `graph.py` — 主图、条件边 |
| `agents/` | 各业务 Agent Subgraph | `customer_service/`, `workorder/`, `billing/` |
| `model_gateway/` | DeepSeek 统一适配（超时、重试、结构化输出） | `gateway.py` |
| `tool_client/` | Java Agent Tool API Client（白名单工具） | `client.py`, `tools/` |
| `checkpoints/` | Checkpoint 配置与持久化适配 | `postgres.py` |

依赖规则：
- 模块间单向依赖：`orchestrator` → `agents` → `tool_client` / `model_gateway`，禁止反向依赖。
- `tool_client` 只调用 Java Agent Tool API（白名单端点），禁止直接访问业务数据库。
- `model_gateway` 是唯一模型出口，业务模块不得直接调用 DeepSeek API。
- 公共类型（State Schema、DTO、工具基类）放 `shared/` 或模块级 `__init__.py`。

### 3.5 Agent 开发规范（LangGraph）

#### 3.5.1 Graph 设计

- 使用 `StateGraph` 定义图，节点函数为纯函数（接收 State，返回部分 State 更新）。
- 节点函数保持单一职责，不超过 50 行逻辑；复杂逻辑拆为子函数。
- 条件路由用 `add_conditional_edges`，禁止在节点内用 if/else 跳转其他节点。
- Subgraph 封装独立业务域（客服、维修、财务），通过入口/出口节点与主图交互。

```python
# ✅ 推荐：纯函数节点
async def classify_intent(state: AgentState) -> dict[str, str]:
    result = await model_gateway.classify(state["messages"])
    return {"intent": result.intent}

# ❌ 避免：节点内跳转
async def classify_and_route(state: AgentState) -> dict:
    intent = await classify(state)
    if intent == "billing":
        return goto_billing(state)  # 禁止
```

#### 3.5.2 State 管理

- State 使用 `TypedDict` 定义，字段类型必须显式标注。
- 消息列表用 `Annotated[list[BaseMessage], add_messages]` reducer。
- 只传递节点间必需的数据，禁止把整个业务对象塞入 State。
- Checkpoint 只描述编排进度，不是业务事实（业务事实以 Java 数据库为准）。

```python
from typing import TypedDict, Annotated
from langgraph.graph import add_messages
from langchain_core.messages import BaseMessage

class AgentState(TypedDict):
    messages: Annotated[list[BaseMessage], add_messages]
    tenant_id: str
    intent: str | None
    tool_results: list[dict]
```

#### 3.5.3 Human-in-the-Loop

- L2 风险操作使用 `interrupt()` 暂停，等待人工审批后 Resume。
- `interrupt_before` / `interrupt_after` 绑定到具体节点，禁止全图中断。
- Resume 时必须校验 Run ID、ApprovalRequest ID 与目标对象版本，不匹配时不恢复并写审计。

### 3.6 Agent Tool 设计规范

#### 3.6.1 工具定义

- 每个工具只做一件事（单一职责），工具名用动词短语（`create_bill`, `send_reminder`）。
- 工具输入/输出使用 Pydantic 模型定义，字段名与 Java Tool API 契约一致。
- 工具描述必须清晰、简洁，帮助 LLM 选择正确工具；禁止模糊描述（如"处理数据"）。
- 工具函数必须标注完整类型提示，返回结构化结果（成功/失败 + 错误码）。

```python
from pydantic import BaseModel, Field

class CreateBillInput(BaseModel):
    """创建账单工具输入"""
    owner_id: str = Field(description="业主 ID")
    amount: Decimal = Field(ge=0, description="账单金额")
    billing_period: str = Field(description="账单周期（YYYY-MM）")

class CreateBillOutput(BaseModel):
    """创建账单工具输出"""
    success: bool
    bill_id: str | None = None
    error_code: str | None = None
    error_message: str | None = None
```

#### 3.6.2 工具执行

- 工具调用 Java Tool API 时必须携带：`tenant_id`, `agent_run_id`, `idempotency_key`。
- 工具必须实现幂等：相同 `idempotency_key` 重复调用返回同一结果。
- 工具失败时返回结构化错误（`error_code` + `error_message`），禁止抛异常让 LLM 猜原因。
- 工具必须校验输入参数，无效输入返回 `INVALID_INPUT` 错误，不调用 Java API。

```python
# ✅ 推荐：结构化错误返回
async def create_bill(input: CreateBillInput) -> CreateBillOutput:
    if input.amount <= 0:
        return CreateBillOutput(
            success=False,
            error_code="INVALID_INPUT",
            error_message="金额必须大于 0"
        )
    try:
        result = await tool_client.call("create_bill", input.model_dump())
        return CreateBillOutput(success=True, bill_id=result["bill_id"])
    except JavaAPIError as e:
        return CreateBillOutput(
            success=False,
            error_code=e.error_code,
            error_message=str(e)
        )

# ❌ 禁止：抛异常让 LLM 处理
async def create_bill(input: CreateBillInput) -> dict:
    return await tool_client.call("create_bill", input.model_dump())  # 可能抛异常
```

#### 3.6.3 工具注册与白名单

- 工具必须在 `tool_client/registry.py` 注册，未注册的工具禁止调用。
- 工具注册时声明风险等级（L1/L2/L3），L2/L3 工具必须实现中断/审批逻辑。
- CI 验证工具注册表与 Java Tool API 契约一致性。

### 3.7 Prompt 管理规范

- Prompt 模板存放在模块级 `prompts/` 目录，使用 YAML 或 Markdown 格式，禁止硬编码在代码中。
- Prompt 版本与代码版本同步，修改 Prompt 必须更新版本号并记录变更原因。
- System Prompt 与 User Prompt 分离；Few-shot 示例独立管理，支持 A/B 测试。
- Prompt 中的变量用 `{{variable}}` 占位符（Jinja2 语法），禁止 Python f-string 拼接。
- 模型输出必须通过 JSON Schema 校验后才允许进入工具执行管线；校验失败视为模型输出无效。

```
agents/customer_service/
├── prompts/
│   ├── system_prompt.md        # 系统角色定义
│   ├── classify_intent.yaml    # 意图分类 Prompt
│   └── few_shot/               # Few-shot 示例
│       ├── billing_examples.json
│       └── workorder_examples.json
├── graph.py                    # Subgraph 定义
├── nodes.py                    # 节点函数
└── state.py                    # State Schema
```

### 3.8 Java 服务协作规范

#### 3.8.1 HTTP 调用

- 调用 Java Tool API 使用 `httpx.AsyncClient`，禁止同步 `requests`。
- `httpx.AsyncClient` 在 FastAPI `lifespan` 中创建，存入 `app.state`，请求间复用连接。
- 必须设置超时（`timeout=httpx.Timeout(30.0, connect=5.0)`），禁止无限等待。
- 使用连接池限制（`httpx.Limits(max_connections=100, max_keepalive_connections=20)`）。

```python
from contextlib import asynccontextmanager
from fastapi import FastAPI
import httpx

@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.http_client = httpx.AsyncClient(
        timeout=httpx.Timeout(30.0, connect=5.0),
        limits=httpx.Limits(max_connections=100, max_keepalive_connections=20),
    )
    yield
    await app.state.http_client.aclose()
```

#### 3.8.2 错误处理与重试

- Java API 返回非 2xx 时，解析错误码（RFC 9457），映射为内部错误类型。
- 网络超时、5xx 错误使用指数退避重试（最多 3 次），4xx 错误不重试。
- 重试使用 `tenacity` 库，禁止手写循环；只对未产生业务副作用的请求重试。
- Java API 不可用时，Agent 返回降级响应（`SERVICE_UNAVAILABLE`），不阻塞整个流程。

```python
from tenacity import retry, stop_after_attempt, wait_exponential, retry_if_exception_type

@retry(
    retry=retry_if_exception_type(httpx.TimeoutException),
    stop=stop_after_attempt(3),
    wait=wait_exponential(multiplier=1, min=1, max=10),
)
async def call_java_tool(tool_name: str, params: dict) -> dict:
    response = await http_client.post(f"/internal/agent-tools/{tool_name}", json=params)
    response.raise_for_status()
    return response.json()
```

#### 3.8.3 请求追踪

- 每次 Agent Run 生成 `agent_run_id`，调用 Java API 时通过 `X-Agent-Run-Id` Header 传递。
- Java API 返回的 `correlation_id` 记录到日志，用于跨服务问题排查。
- 日志必须包含：`agent_run_id`, `tool_name`, `tenant_id`, `http_status`, `latency_ms`。

### 3.9 FastAPI 规范

#### 3.9.1 应用入口

- 使用 `lifespan` 上下文管理器初始化/清理资源，禁止废弃的 `@app.on_event("startup")`。
- 路由按功能分组（`/internal/runtime/`, `/internal/agent-tools/`），使用 `APIRouter`。
- 依赖注入通过 `Depends()` 实现，禁止在路由函数内手动创建服务实例。

```python
from fastapi import Depends, Request
import httpx

async def get_http_client(request: Request) -> httpx.AsyncClient:
    return request.app.state.http_client

@app.get("/internal/runtime/runs/{run_id}")
async def get_run(run_id: str, client: httpx.AsyncClient = Depends(get_http_client)):
    ...
```

#### 3.9.2 请求/响应模型

- 入参/出参使用 Pydantic 模型，字段名与 `docs/06-api-contract.yaml` 一致。
- 时间一律 `datetime`（UTC），金额用 `Decimal`（禁止 `float`）。
- 无权字段不返回（不在 Response Schema 中声明，而非返回 null 占位）。

#### 3.9.3 异常处理

- 业务异常统一继承 `AppException`（携带稳定错误码 `xxx_yyy`），由全局异常处理器转换为 RFC 9457 Problem Details。
- 禁止裸 `except:`；必须指定具体异常类型，或至少 `except Exception` 并记录日志。
- 禁止向客户端泄露堆栈、SQL 或内部路径。

```python
# ✅ 推荐
try:
    result = await tool_client.call(tool_name, params)
except httpx.TimeoutException:
    raise ToolTimeoutError(tool_name=tool_name)
except httpx.HTTPStatusError as e:
    raise JavaAPIError(error_code=e.response.json().get("type"), detail=str(e))

# ❌ 禁止
try:
    result = await tool_client.call(tool_name, params)
except:
    return {"error": "something went wrong"}
```

### 3.10 异步编程

- I/O 密集操作（HTTP 调用、数据库查询）一律使用 `async/await`；CPU 密集操作用 `asyncio.to_thread()` 或进程池。
- 禁止在异步函数中调用阻塞 I/O（如同步的 `requests.get()`）。
- 并发调用多个独立 API 时使用 `asyncio.gather()`，禁止串行等待。

```python
# ✅ 推荐：并发调用
results = await asyncio.gather(
    call_java_tool("get_bill", {"bill_id": bill_id}),
    call_java_tool("get_owner", {"owner_id": owner_id}),
)

# ❌ 避免：串行调用
bill = await call_java_tool("get_bill", {"bill_id": bill_id})
owner = await call_java_tool("get_owner", {"owner_id": owner_id})
```

### 3.11 数据与审计

- 主键 UUID（`uuid.uuid4()`），时间 `timestamptz`（UTC 存储），金额 `Decimal`。
- Agent Run 必须记录：输入引用、Prompt 版本、模型结果、工具请求、风险判定、业务对象版本、执行结果。
- 敏感操作（L2 审批、L3 人工处理）同时写结构化日志，日志必须带上下文（`agent_run_id`, `tenant_id`, `tool_name`）。

### 3.12 工具链配置

在 `pyproject.toml` 中统一配置，禁止散落在多个文件：

```toml
[project]
name = "agent-runtime"
requires-python = ">=3.13"

[tool.ruff]
line-length = 88
target-version = "py313"

[tool.ruff.lint]
select = [
    "E",     # pycodestyle errors
    "W",     # pycodestyle warnings
    "F",     # pyflakes
    "I",     # isort
    "N",     # pep8-naming
    "UP",    # pyupgrade
    "B",     # flake8-bugbear
    "SIM",   # flake8-simplify
    "RUF",   # ruff-specific rules
]
ignore = ["E501"]  # 行长由 formatter 处理

[tool.ruff.lint.per-file-ignores]
"tests/**/*.py" = ["D"]       # 测试文件不强制 docstring
"__init__.py" = ["F401"]      # __init__ 允许未使用的导入

[tool.ruff.format]
quote-style = "double"
indent-style = "space"

[tool.mypy]
python_version = "3.13"
strict = true
warn_return_any = true
warn_unused_configs = true

[tool.pytest.ini_options]
testpaths = ["tests"]
asyncio_mode = "auto"          # pytest-asyncio 自动模式
markers = [
    "slow: 运行较慢的测试",
    "integration: 需要外部服务的集成测试",
]
```

### 3.13 项目目录结构

目录结构以 `docs/05-system-design.md` §5.1 为权威来源，本节只引用不重复定义：

```text
agent-runtime/               # Python LangGraph Agent Runtime
├── src/
│   ├── orchestrator/        # 顶层 Graph 与路由
│   │   ├── graph.py         # 主图定义
│   │   └── routing.py       # 条件路由逻辑
│   ├── agents/              # 客服、维修和财务追缴 Subgraph
│   │   ├── customer_service/
│   │   ├── workorder/
│   │   └── billing/
│   ├── model_gateway/       # DeepSeek 统一适配
│   │   └── gateway.py       # 超时、重试、结构化输出
│   ├── tool_client/         # Java Agent Tool API Client
│   │   ├── client.py        # HTTP 客户端封装
│   │   ├── registry.py      # 工具注册表
│   │   └── tools/           # 各工具实现
│   ├── checkpoints/         # Checkpoint 配置与持久化适配
│   └── shared/              # 公共类型（State Schema、DTO、工具基类）
├── tests/                   # 测试目录（镜像 src 结构）
│   ├── conftest.py          # 全局 fixtures
│   ├── unit/
│   └── integration/
└── pyproject.toml
```

依赖方向：`orchestrator` → `agents` → `tool_client` / `model_gateway`，禁止反向依赖。`tool_client` 只调用 Java Agent Tool API（白名单端点），禁止直接访问业务数据库。

## 4. 前端约定

### 4.1 API 调用

- **唯一 HTTP 层**是 `packages/api-client` 生成的 Client；页面与 store 禁止直接使用 axios/fetch 裸请求。
- 页面内不内联类型定义接口响应：类型一律来自 api-client 导出；接口返回的字段在进入组件前完成规范化（默认值、枚举映射），组件内不再做防御性兜底。

### 4.2 目录与组件划分

- `views/` 按三端分区（admin/repair/owner），域内按业务分子目录；页面私有组件放各自 `views/<分区>/<域>/components/`，禁止全局挂载。
- 跨页面复用的通用组件放 `shared/components/`；基础组件不建独立目录，直接使用 Element Plus。
- `composables`（`useXxx`，含响应式状态逻辑）与 `utils`（纯函数，无副作用）分目录；禁止在 utils 中引入响应式 API。

### 4.3 组件规范（对齐 Vue 官方风格指南 Priority A）

- 组件名多词（PascalCase 文件 + PascalCase 模板引用），禁止与原生 HTML 冲突。
- prop 定义必须详细（至少 `type` 必填，必要时 `required`/`validator`）；`v-for` 必须带 `key`；禁止 `v-if` 与 `v-for` 同元素。
- 组件样式一律 `scoped`（App/布局级全局样式除外）；颜色、间距、字号一律取 tokens.css 或 EP 变量，禁止魔法值。

### 4.4 状态管理

- Pinia store 按领域拆分（如 `auth-store`）；单页局部状态（表单、列表筛选）留在组件/composable，禁止升仓。
- 异步 UI 状态用判别联合 `status: 'idle' | 'loading' | 'success' | 'error'`（配合 `error` 信息），禁止用多个 boolean 组合表达；页面状态覆盖范围见 `docs/03-product-design.md` 第 6 章。
- 错误提示统一走错误码映射的文案，禁止在组件内硬编码后端错误文案。

### 4.5 样式

- 布局与页面级样式使用 scoped CSS；全局样式只允许存在于 `shared/styles/`（tokens.css、theme.css）。
- `docs/design-system.md` 是视觉期望的唯一事实来源；管理端 Design Token 只在 `apps/web/src/shared/styles/tokens.css` 定义，Element Plus 映射只在 `theme.css` 定义。
- 颜色、阴影、间距、字号、圆角、动效时长不得在页面和业务组件中硬编码；必须引用 Design Token 或已映射的 Element Plus 变量。
- 禁止内联样式（数据驱动值除外，如进度条宽度和图表坐标）；数据驱动的颜色也必须从预定义语义映射取得，禁止接口返回任意 CSS 色值。
- 禁止 `!important`；覆盖 Element Plus 时优先使用主题变量，其次使用可维护的作用域选择器，不 fork 组件源码。
- 图标统一使用设计系统规定的线性图标；禁止 Emoji 充当正式功能或状态图标。
- 旧橙色 Zapier 主题进入 Legacy。管理端使用 `docs/design-system.md` §6.1 的原型蓝局部 Token；业主/维修端继续使用共享靛蓝。不得在单页混用旧橙色主题与新品牌主色。
- 管理端原型局部 Token 在 `tokens.css` 按管理端路由作用域定义，Element Plus 对应映射仍集中在 `theme.css`；页面不直接复制原型十六进制色值。

### 4.6 三端实现约束

- 管理端使用深色导航、浅色工作区和较高信息密度；Agent 建议嵌入业务对象，推荐与已执行事实分区展示。
- 业主端隐藏内部置信度、工具调用、审批编号和模型错误；业务结果使用结构化卡片，不把所有能力做成聊天。
- 维修端主操作触控目标优先不小于 48px，地点、时间、风险和下一动作不得使用低对比弱化文字。
- 小程序技术方案确认后，必须建立全局 WXSS Token 文件并与 `docs/design-system.md` 的语义名称和值一致；不得在页面 WXSS 中复制品牌色和语义色。
- Vue、H5 与小程序可以使用不同组件实现，但同一业务状态、风险等级和 Agent 阶段必须使用一致文案与视觉语义。

### 4.7 视觉 Review

- 前端任务级 Spec 必须引用 `docs/design-system.md`，列出端类型、目标视口、主要 Token、页面状态和 Legacy 迁移范围。
- 涉及管理端视觉变化时提供 `1440 × 900` 截图；涉及业主/维修移动端时提供 `390 × 844` 截图和窄屏检查。
- Review 必须检查主操作唯一性、完整页面状态、Agent/Risk 语义、键盘焦点、触控目标和非颜色信息表达。
- 原型截图只证明方向，不替代真实组件、真实数据状态和交互验收。
- P014 的管理端高还原页面必须与 HTML 原型在相同 `1440 × 900` 视口、缩放及页面状态下截图并列核对；优先修复壳层、卡片、列宽、表格行高和空态差异。

### 4.8 P013 小程序约定（历史实施标签 P012）

- `apps/miniapp` 使用 uni-app + Vue 3 + TypeScript；业主与维修页面按 `pages-owner/`、`pages-repair/` 分区，禁止跨身份引用业务页面或敏感 store。
- 页面禁止直接调用 `uni.request`/`wx.request`；请求通过小程序 transport，类型来自 `packages/api-client`，生成文件不得手改。
- Cookie jar、XSRF、上传和错误映射集中在 `src/api/`；密码、Tenant、角色和业务权限不得写入本地持久化。
- 页面生命周期必须清理轮询和上传临时状态；终态轮询必须先完成最后一次加载再停止，加载失败不得误判为完成。
- 样式使用小程序 Token 与 `rpx`/安全区工具，不引入 Element Plus 或第二套大型 UI 组件库。

## 5. 测试约定

- 测试框架、覆盖率、命名与门禁以 `docs/08-quality-spec.md` 为准；本文档只补充：
  - Java 集成测试基类与 Testcontainers 模板的复制场景见 `quality-spec` 与 P002 已确认模式；`audit_event` 表受 append-only 触发器保护不可 `DELETE`/`UPDATE`，集成测试按执行前后增量差值断言审计记录；
  - `apps/web` 未引入 `@vue/test-utils`：Vitest 单元测试聚焦纯 TS 领域模块与 `?raw` 静态契约检查，真实组件渲染与 Element Plus 交互由 Playwright E2E 覆盖（本地隔离执行使用 `npm run test:e2e:isolated`）；
  - 所有测试必须可离线运行（不依赖外部网络与真实云服务）。

### 5.1 Python 测试约定

- **测试框架**：统一 pytest，禁止 unittest（除非与已有代码兼容）。
- **文件命名**：`test_*.py` 或 `*_test.py`（推荐前者，与模块名一一对应）。
- **函数命名**：`test_<被测函数>_<场景>_<期望结果>`，如 `test_create_bill_with_valid_input_returns_success`。
- **类命名**：`Test*`（仅用于逻辑分组，不写 `setUp`/`tearDown`，用 fixture 替代）。
- **断言**：直接用 `assert`（pytest 原生，错误信息更清晰），禁止 `self.assertEqual()`。
- **fixtures**：共享 fixtures 放 `conftest.py`；用 `@pytest.fixture` 定义，用 `@pytest.mark.parametrize` 测试多组输入。
- **异步测试**：用 `pytest-asyncio`，`asyncio_mode = "auto"`（自动识别异步测试函数）。
- **标记**：用 `@pytest.mark.slow` 标记慢测试，`@pytest.mark.integration` 标记需外部服务的集成测试。
- **测试独立性**：每个测试必须能独立运行，不依赖其他测试的执行顺序或共享状态。
- **文件 I/O**：用 `tmp_path` fixture，禁止写入真实目录。

### 5.2 Agent 测试约定

- **节点函数测试**：LangGraph 节点是纯函数，直接测试输入 State → 输出 State 更新。
- **工具测试**：Mock Java Tool API 响应，测试工具的输入校验、错误处理和幂等性。
- **Mock LLM 调用**：单元测试禁止调用真实模型；用固定响应或 `langchain_core.messages.HumanMessage` 模拟。
- **集成测试**：使用真实 PostgreSQL Testcontainers 测试 Checkpoint 持久化和工具端到端流程。
- **Prompt 测试**：验证 Prompt 模板渲染结果，不验证 LLM 输出质量（质量评估用独立 eval 框架）。

```python
# ✅ 节点函数测试示例
async def test_classify_intent_returns_billing():
    state = {"messages": [HumanMessage(content="查询账单")]}
    result = await classify_intent(state)
    assert result["intent"] == "billing"

# ✅ 工具测试示例（Mock Java API）
async def test_create_bill_validates_amount():
    tool = CreateBillTool(http_client=mock_client)
    result = await tool.run({"owner_id": "123", "amount": -100})
    assert result.success is False
    assert result.error_code == "INVALID_INPUT"
```

## 6. 参考来源

- Vue 官方风格指南（Priority A / B）：https://vuejs.org/style-guide/
- 阿里巴巴 Java 开发手册（黄山版 2022.2.3）：https://github.com/alibaba/p3c
- 社区 Vue 3 + TypeScript 工程实践（目录分层、composables 与 utils 区分、状态联合判别）：开源社区共识整理（详见 `docs/design-system.md` 与 P003 决策日志）
- 视觉 token 与样式取值：`docs/design-system.md`
- PEP 8 Python 代码风格：https://peps.python.org/pep-0008/
- Google Python Style Guide：https://google.github.io/styleguide/pyguide.html
- Ruff 官方文档（格式化 + Lint）：https://docs.astral.sh/ruff/
- FastAPI 项目结构最佳实践：https://fastapi.tiangolo.com/tutorial/bigger-applications/
- Pytest 测试最佳实践：https://docs.pytest.org/en/stable/how-to/goodpractices.html
- Pydantic v2 文档：https://docs.pydantic.dev/latest/
- LangGraph 官方文档：https://langchain-ai.github.io/langgraph/
- LangChain 工具调用指南：https://python.langchain.com/docs/concepts/tool_calling
- Anthropic Tool Use 文档：https://docs.anthropic.com/en/docs/build-with-claude/tool-use
- httpx 异步客户端文档：https://www.python-httpx.org/async/
- tenacity 重试库文档：https://tenacity.readthedocs.io/

## 7. 修订记录

| 版本 | 日期 | 变更 | 状态 |
|---|---|---|---|
| 0.1.0 | 2026-08-14 | 首版：Java（P3C 适配）与前端（Vue 官方 A 级 + 社区实践适配）编码约定 | Draft |
| 1.0.0 | 2026-08-14 | 项目负责人确认定稿，转 Active（不经独立 Review，P003 决策 4） | Active |
| 1.0.0 | 2026-08-19 | 元数据修正：related_documents 移除已归档 ExecPlan 引用（P003 归档 completed/） | Active |
| 1.1.0 | 2026-08-21 | 新增 Python 编码约定（§3）：PEP 8 + Google Style 适配、Ruff 工具链、类型提示、分层规范、Pydantic 模型、异步编程、目录结构；前端子章节编号顺调（§4） | Active |
| 1.2.0 | 2026-08-21 | Python 约定优化：强化 Agent 开发规范（LangGraph Graph/State/Tool 设计、Prompt 管理）、Java 服务协作规范（httpx 异步调用、tenacity 重试、请求追踪）、FastAPI 规范（lifespan、依赖注入）；目录结构引用 `docs/05-system-design.md` §5.1；补充 Agent 测试约定（§5.2）；新增 LangGraph、httpx、tenacity 等参考来源 | Active |
| 1.3.0 | 2026-09-21 | 落实“可信智能运营”视觉基线：增加三端 Token 使用、Legacy 主题停止扩散、小程序 WXSS 映射与视觉截图 Review 门禁 | Superseded |
| 1.4.0 | 2026-09-25 | 增加管理端原型蓝局部 Token 与同屏截图对照规则，移动端共享品牌基线保持不变 | Active |
| 1.4.1 | 2026-09-27 | 补齐已落地小程序的页面隔离、请求适配、安全存储、轮询和样式约定 | Active |
| 1.4.2 | 2026-10-07 | 引用 ADR-021 与 System Design §5.2，记录 P016-B04 07.b 专用只读组合 Mapper 的窄范围例外及禁止扩用边界 | Active |
| 1.4.3 | 2026-10-13 | 引用 ADR-023，新增仅 P016-B05 14.d 催缴任务筛选的窄范围只读组合查询例外 | Active |
| 1.4.5 | 2026-11-27 | P018 Phase 2 复盘护栏：补齐 §2.2 事务先锁后读/状态守卫/受影响行数断言与 PostgreSQL 咨询锁约定，修正 §5 Web 无 `@vue/test-utils` 与 `audit_event` append-only 测试前提 | Active |
