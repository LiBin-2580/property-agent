# 任务级 Spec: P002-M1-4-A Agent Runtime 骨架（FastAPI + LangGraph + Model Gateway）
> 状态：已完成 | 2026-08-11

> 状态：已完成 | 2026-08-11（验证证据：evidence/P002-M1-4-agent-runtime-evidence.md）

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-4（第 1 条）
- 权威事实：ADR-003（Python 3.13.14 + LangGraph 独立 Runtime）、ADR-004（Python 3.13.14）、System Design §4/§5.1/§13（Agent Runtime 目录、Model Gateway 职责）、Agent Spec §2/§16、Quality Spec §5 第 3 条（ruff/mypy/pytest）

## 目标
初始化 `agent-runtime`：Python 3.13.14 + FastAPI 应用骨架、ruff/mypy/pytest 门禁、LangGraph 依赖引入与空图骨架（Orchestrator 顶层图 + 三个 Agent Subgraph 占位）、Model Gateway 最小客户端（超时/重试框架，mock 网关优先）、健康检查端点。serviceAuth 与 Java 侧验签属于 Spec B。

## 假设（请用户确认）
1. **Python 环境管理**：使用 `uv` 管理 Python 版本（`uv python install 3.13.14`）与虚拟环境，`agent-runtime/pyproject.toml` + `uv.lock` 锁定依赖；本机现有 Python 3.14.0 不用于本工程。
2. **运行端口**：Agent Runtime 本地开发端口 `8081`（Java 为 8080）；健康检查 `GET /healthz` 返回 200（公开只读），内部端点统一 `x-internal` 风格前缀（`/internal/*`）且由 Spec B 加 serviceAuth 保护。
3. **源码布局**：System Design §5.1 五个目录（`orchestrator/`、`agents/`、`model_gateway/`、`tool_client/`、`checkpoints/`）填充实现；新增 `src/service_auth/`（Spec B）与 `src/main.py` 作为 FastAPI 入口，属技术基础包补充，不改变已确认架构。
4. **Model Gateway 最小客户端**：直接使用 httpx 调 OpenAI-compatible Chat Completions（不经 langchain-openai，M1 不引入额外 SDK 依赖），Pydantic DTO 输出内部稳定类型；超时 15 秒（Agent Spec §13 已确认），无副作用请求重试 1 次带抖动（Agent Spec §13）；测试用 `httpx.MockTransport` 注入，不依赖真实 MiMo 密钥。
5. **LangGraph 空图**：langgraph 1.2.10，Orchestrator 顶层 `StateGraph`（路由节点占位）+ 三个 Subgraph builder 注册占位；M1 不接 PostgreSQL Checkpoint（不引入 checkpoint-postgres 依赖），`checkpoints/` 只放配置占位，持久化在 M4 落地。
6. **agent-runtime 不进 docker-compose**：M1 本地以 `uv run uvicorn` 运行验证，容器化与 Nginx 内部路由属部署里程碑；不修改 `infra/compose`。
7. **依赖版本**（已从 PyPI 核实当前最新）：Python 3.13.14、fastapi 0.141.1、httpx 0.28.1、uvicorn 0.52.1、pydantic 2.13.4、langgraph 1.2.10、ruff 0.16.2、mypy 2.3.0、pytest 9.1.1；锁文件 `uv.lock` 生成后冻结。

## 文件清单
- [ ] 创建：`agent-runtime/pyproject.toml` - uv 工程配置（Python 3.13.14、依赖、ruff/mypy/pytest 配置、`uv run` 命令入口）
- [ ] 创建：`agent-runtime/.python-version` - 固定 `3.13.14`
- [ ] 创建：`agent-runtime/uv.lock` - `uv lock` 生成并冻结
- [ ] 创建：`agent-runtime/src/main.py` - FastAPI 应用工厂 + `GET /healthz`（返回服务标识与版本）
- [ ] 创建：`agent-runtime/src/model_gateway/schemas.py` - Pydantic DTO（ChatCompletionRequest/Response 内部稳定类型）
- [ ] 创建：`agent-runtime/src/model_gateway/client.py` - ModelGatewayClient（httpx、超时 15s、重试 1 次带抖动、MockTransport 可注入）
- [ ] 创建：`agent-runtime/src/orchestrator/graph.py` - 顶层空图（StartNode → route → END，Subgraph 注册占位）
- [ ] 创建：`agent-runtime/src/agents/builders.py` - 三个 Subgraph builder 占位（客服/维修/财务追缴，仅注册名称与空节点）
- [ ] 创建：`agent-runtime/src/checkpoints/config.py` - Checkpoint 配置占位（M1 不启用 PG，注释说明 M4 落地）
- [ ] 创建：`agent-runtime/tests/test_health.py` - `/healthz` 200 + 服务标识断言
- [ ] 创建：`agent-runtime/tests/test_model_gateway.py` - MockTransport 连通、超时/重试行为、DTO 解析断言
- [ ] 创建：`agent-runtime/tests/test_orchestrator.py` - 空图构建可执行（一次 run 到 END）
- [ ] 修改：`.env.example` - 补充 `AGENT_RUNTIME_*` 段（端口等；MiMo 密钥段已有，本轮只读不新增密钥项）
- [ ] 修改：`.gitignore` - 补充 `agent-runtime` 运行产物（`.venv/`、`__pycache__/` 等，检查现有规则是否已覆盖）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Python | 3.13.14 | ADR-004 |
| fastapi | 0.141.1 | System Design §4（PyPI 最新，冻结） |
| httpx | 0.28.1 | System Design §4（Agent HTTP） |
| uvicorn | 0.52.1 | FastAPI 运行 |
| pydantic | 2.13.4 | System Design §4 |
| langgraph | 1.2.10 | ADR-003 |
| ruff / mypy / pytest | 0.16.2 / 2.3.0 / 9.1.1 | Quality Spec §5 第 3 条 |

## 关键配置
- 应用端口：`8081`；`AGENT_RUNTIME_PORT` 环境变量可覆盖
- 健康检查：`GET /healthz` → 200 `{"service": "agent-runtime", "version": "0.1.0", "status": "ok"}`
- Model Gateway：默认 `MIMO_BASE_URL`（.env.example 已有），超时 15s，重试 1 次（仅无副作用请求，带 0.1~0.3s 随机抖动）
- mypy：严格模式（`strict = true`）；ruff：line-length 100，E/F/I/UP 规则集；pytest：`agent-runtime/tests/`

## 执行步骤

### 步骤 1：uv 初始化 agent-runtime 工程
**目的**：建立 Python 3.13.14 可复现构建环境。

**操作**：
1. `uv python install 3.13.14`（首次需要下载）
2. 在 `agent-runtime/` 创建 `pyproject.toml`（项目元数据 + 依赖 + ruff/mypy/pytest 配置）+ `.python-version`
3. `uv venv` + `uv sync` 生成 `uv.lock`

**验证**：
- [ ] `uv run python --version` 输出 `Python 3.13.14`
- [ ] `uv.lock` 存在且 `uv sync` 无错误

**预期结果**：虚拟环境就绪，全部依赖锁定。

### 步骤 2：FastAPI 应用与健康检查
**目的**：Agent Runtime 最小可启动服务。

**操作**：
1. 编写 `src/main.py`（应用工厂 + `/healthz`）
2. 编写 `tests/test_health.py`

**验证**：
- [ ] `uv run pytest` 通过
- [ ] `uv run uvicorn src.main:app --port 8081` 启动后 `GET /healthz` 返回 200

**预期结果**：健康检查可达。

### 步骤 3：Model Gateway 最小客户端
**目的**：唯一模型出口的骨架，含超时/重试框架与 DTO。

**操作**：
1. 编写 `src/model_gateway/schemas.py`（ChatRequest/ChatResponse 内部 DTO）
2. 编写 `src/model_gateway/client.py`（httpx client、超时、重试、MockTransport 注入点）
3. 编写 `tests/test_model_gateway.py`（MockTransport 断言请求路径 `/v1/chat/completions`、超时与重试行为、响应解析）

**验证**：
- [ ] `uv run pytest` 通过（mock 网关连通）
- [ ] 重试仅在可重试场景发生；超时配置为 15s

**预期结果**：不依赖真实密钥即可验证网关契约。

### 步骤 4：LangGraph 空图骨架
**目的**：Orchestrator 顶层图 + 三个 Subgraph 占位。

**操作**：
1. 编写 `src/orchestrator/graph.py`（StateGraph：start → route → END；route 节点按占位意图分发）
2. 编写 `src/agents/builders.py`（三个 Subgraph builder，注册到 Orchestrator）
3. 编写 `src/checkpoints/config.py`（占位配置，注释 M4 启用 PG）
4. 编写 `tests/test_orchestrator.py`（空图可执行到 END）

**验证**：
- [ ] `uv run pytest` 通过
- [ ] `uv run mypy src` 与 `uv run ruff check src tests` 通过

**预期结果**：空图可运行，静态检查全绿。

### 步骤 5：环境变量与忽略规则
**目的**：本地启动变量契约与仓库卫生。

**操作**：
1. `.env.example` 补充 `AGENT_RUNTIME_PORT=8081` 等（不新增真实密钥）
2. `.gitignore` 检查/补充 `agent-runtime` 产物规则

**验证**：
- [ ] `.env.example` 无真实密钥
- [ ] `git status --short` 无 `.venv`/`__pycache__` 等产物

**预期结果**：仓库干净。

## 验收标准
- [ ] `uv run ruff check .`、`uv run mypy src`、`uv run pytest` 全部通过（Quality Spec §5 第 3 条）
- [ ] uvicorn 启动后 `GET /healthz` 返回 200
- [ ] Model Gateway 客户端经 MockTransport 连通验证通过（mock 网关优先，ExecPlan M1-4 第 3 条）
- [ ] LangGraph 空图可构建可运行（Orchestrator + 三 Subgraph 占位）
- [ ] 未引入未批准依赖（全部来自上表，PyPI 核实；M1 不引入 langchain-openai / checkpoint-postgres）

## 测试标准
- [ ] 验证命令：`uv run ruff check .; uv run mypy src; uv run pytest`
- [ ] 单元测试：test_health / test_model_gateway / test_orchestrator
- [ ] 手动验证：`uv run uvicorn src.main:app --port 8081` + curl `/healthz`

## 边界
### Always do（必须做）
- Python 版本严格 3.13.14（uv 管理），不得用本机 3.14
- 模型出口只走 Model Gateway；M1 不散接 MiMo
- 目录与 System Design §5.1 一致（新增 service_auth 属技术基础包）
- 密钥、Token 不进代码与仓库

### Ask first（需要确认）
- 端口 8081（假设 2）
- 新增 `src/service_auth/` 技术基础包（假设 3）
- Model Gateway 不经 langchain-openai（假设 4）
- M1 不接 PostgreSQL Checkpoint（假设 5）

### Never do（禁止做）
- 不实现任何业务实体、Agent 行为、工具调用与风险门禁（属 M4）
- 不修改 `infra/compose` 与 `apps/server`
- 不引入 langchain-openai、checkpoint-postgres 等未批准依赖
- 不创建业务数据库表

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-4
- System Design：`docs/05-system-design.md` §4、§5.1、§13
- Agent Spec：`docs/07-ai-agent-spec.md` §2、§13、§16.1
- ADR-003、ADR-004、Quality Spec §5
