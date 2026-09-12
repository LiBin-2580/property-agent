---
title: 物业 Agent 项目说明与运行入口
status: Active
version: 1.8.2
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-09-12
last_reviewed: 2026-08-05
source_of_truth_for:
  - 项目安装与运行入口
  - 开发环境和常用命令入口
related_documents:
  - AGENTS.md
  - CLAUDE.md
  - docs/00-index.md
  - docs/01-project-context.md
  - docs/05-system-design.md
---

# 物业 Agent

面向 200—500 户住宅小区的 AI 物业运营系统，通过多个 Agent 自动处理低风险重复工作，并协助物业人员审批或接管高风险业务，帮助 3—8 人的物业团队稳定完成业主沟通、报修信息收集、维修派单和物业费追缴。

GitHub 私有仓库：`git@github.com:LiBin-2580/property-agent.git`。

## 项目目标

- 2026 年 9 月 5 日前完成比赛项目交付和演示。
- 比赛结束后继续完善，作为商务推广和产品化基础。
- 当前建设完整 V1，不以一次性演示原型为目标。

## 已确认架构边界

- 采用前后端分离架构。
- 采用多租户逻辑底座。
- V1 每个 Tenant 只开放一个有效小区，不提供多小区管理界面。
- 产品通过 Web 页面使用，不开发独立 App 或小程序。
- 大模型使用小米 `mimo-v2.5` 托管 API。
- 多 Agent 编排采用独立 Python LangGraph Runtime；客服、维修和财务追缴三个 Agent 作为同一 Runtime 内的 Subgraph，业务写入仍由 Java 系统授权和执行。
- Java 业务系统运行时使用 JDK 17，Python Agent Runtime 使用 Python 3.13.12。
- V1 不引入 Redis；Session、任务状态与 Agent Checkpoint 使用 PostgreSQL，服务间异步投递不引入消息 Broker。
- 一个 Vue 项目承载 `/admin` 物业管理端、`/repair` 维修移动端和 `/owner` 业主移动端；三端不直接通信，共用一个 Java API 并由服务端强制授权。
- 前端采用 Vue 3 + TypeScript + Vite、Vue Router、Pinia、Element Plus 和 npm；OpenAPI 生成 TypeScript API Client，严格类型检查作为 AI Coding 和 CI 门禁。
- Java 后端采用 JDK 17 + Spring Boot 4.1.x、Maven Wrapper、Spring Modulith 2.1.x、MyBatis-Plus 和 Flyway；常规 CRUD 使用 Mapper，复杂统计、任务领取与 RLS 相关路径使用显式 SQL。
- 数据库采用 PostgreSQL 18.x；单实例内分离 `property_app` 业务库与 `agent_runtime` Checkpoint 库，业务表使用显式 Tenant/Community、应用授权与 `FORCE RLS` 多层隔离。
- Java 与 Agent Runtime 使用 PostgreSQL Outbox、`SKIP LOCKED`、至少一次投递和幂等内部 HTTPS/REST；V1 不引入 RabbitMQ/Kafka。
- 比赛环境采用单台 Linux VM + Docker Compose + Nginx；文件进入私有 S3-compatible 对象存储，认证采用同源服务端 Session + HttpOnly Cookie + CSRF。
- Agent 动作采用 `L1 自动执行 / L2 人工审批 / L3 人工处理` 的风险分级；未完成分级的写操作不得自动执行。
- 精确依赖 patch、锁文件、统一验证命令和部署供应商在对应实现或交付阶段冻结，不改变已确认的系统架构。

## 当前状态

M1—M7 已完成并归档；M8/P010 的代码与自动验证已收口，当前等待剩余人工浏览器 UAT、兼容性、缴费承诺、录屏和负责人签字。准确进度、阻塞和下一步以 `docs/CURRENT.md` 为准。

## 技术栈

已确认：

- 前后端分离；
- Web 产品；
- 小米 `mimo-v2.5`；
- Vue 3 + TypeScript + Vite 前端；
- JDK 17 + Spring Boot 4.1.x + MyBatis-Plus 后端；
- PostgreSQL 18.x；
- Python 3.13.12 + LangGraph Agent Runtime；
- OpenAI-compatible 模型接入方式，模型调用必须经过统一 Model Gateway 和 Agent Orchestrator；
- PostgreSQL Outbox、私有 S3-compatible 对象存储和单机 Docker Compose 比赛拓扑。

待后续文档或实现阶段冻结：

- HTTP API 字段、错误码与幂等协议；
- Agent 工具 Schema、提示词、评测集与降级细则；
- 云厂商、域名、TLS 证书、对象存储提供商与备份工具。

已冻结：

- 统一验证命令 `npm run verify`（含 `verify:security`，锁 osv-scanner v2.5.0 / gitleaks v8.30.1）；
- 精确依赖 patch 与锁文件（P002-M1，2026-08）；
- 浏览器兼容性冻结版本与性能测试基准（见 `docs/08-quality-spec.md` §15、§16.1，2026-08）。

## 安装、启动与验证

### 依赖

- Docker Desktop（PostgreSQL 18、MinIO、Nginx 本地容器）
- JDK 17（`apps/server`，通过 `JAVA_HOME` 定位，可用 `D:\JAVA\JDK_17`）
- uv（Agent Runtime，Python 3.13，首次运行自动创建 `.venv`）
- Node.js（前端与统一验证命令需要）
- osv-scanner（`verify:security` 依赖漏洞扫描，锁定 v2.5.0，需加入 PATH）
- gitleaks（`verify:security` 密钥扫描，锁定 v8.30.1，需加入 PATH）

### 一键启动（推荐）

```powershell
.\start-dev.ps1          # 拉起数据库容器 + Java API + Agent Runtime，并等待健康检查
.\start-dev.ps1 -Status  # 查看当前服务状态
.\start-dev.ps1 -Stop    # 停止两个后端服务进程（Docker 容器保留）
```

本地变量（数据库账号密码、serviceAuth 密钥等）默认取 `.env.example`；如需覆盖，复制为根目录 `.env`（不入库）后修改。

脚本会强制使用已缓存镜像（`--pull never`），不会删除容器、镜像或数据库 volume；同时会忽略错误指向 Java 8 的 `JAVA_HOME`，自动寻找 JDK 17。Windows 上 Java 子进程使用 `C:\Temp`，规避用户 8.3 TEMP 路径导致的 `Unable to establish loopback connection`。脚本先运行独立 Checkpoint 初始化进程，成功后才启动 Runtime，并在创建服务子进程前去除业务库和迁移凭据。Runtime 仅使用 `agent_role`。就绪判断要求 HTTP 200 和正确 JSON 健康状态，失败返回非零退出码。

> 注意：无 `.env` 的环境（CI、换机器）下 `MODEL_GATEWAY_API_KEY` 会落到 Agent Runtime 的占位默认值 `dev-placeholder`，真实 MiMo 联调必须配置 `.env` 或显式导出该变量。

### 手动启动（等价命令）

```powershell
# 1. 数据库与中间件
docker compose -f infra/compose/docker-compose.yml up -d --pull never

# 2. 先在独立进程初始化 Checkpoint（建议使用上方 start-dev.ps1 自动完成）
# IDE/部署手动初始化：工作目录 agent-runtime/src，使用虚拟环境 Python 执行
# python -m checkpoints.bootstrap；该进程仅接收迁移 DSN，服务进程不得继承。
# 再启动 Agent Runtime（端口 8081）
uv run uvicorn main:app --app-dir src --port 8081   # 在 agent-runtime/ 下执行

# 3. Java API（端口 8080；密码来自 .env 或手动导出）
$env:POSTGRES_APP_PASSWORD = "app_placeholder_2026"
$env:POSTGRES_MIGRATION_PASSWORD = "mig_placeholder_2026"
mvnw.cmd spring-boot:run                            # 在 apps/server/ 下执行
```

### IDE 启动 Java 后端（IntelliJ IDEA / VS Code）

IDE 不读取 `.env`，直接运行 `main` 会报 `SCRAM-based authentication, but the password is an empty string`（数据库密码为空）。二选一：

- **推荐：激活本地 profile**（`application-local.yml` 已内置占位密码）——IDEA：Run Configuration → Active profiles 填 `local`；命令行等价：`mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=local`
- 或在 Run Configuration 的 Environment variables 手动配置 `POSTGRES_APP_PASSWORD=app_placeholder_2026`、`POSTGRES_MIGRATION_PASSWORD=mig_placeholder_2026`

前置条件：先 `docker compose -f infra/compose/docker-compose.yml up -d` 保证 PostgreSQL 在 `127.0.0.1:5432`。

### IDE 启动 Agent Runtime（PyCharm / VS Code）

Agent Runtime 只从 `agent-runtime/.env` 加载运行配置白名单，不再读取项目根 `.env`。IDE 运行请在专属环境文件或 IDE 配置中提供 `AGENT_RUNTIME_DATABASE_URL`（agent_role）、`MODEL_GATEWAY_*`、`SERVICE_AUTH_KEY_*` 和 `JAVA_TOOL_API_BASE_URL`；不要配置迁移/业务库凭据。数据库需先用初始化命令准备。

- **推荐：直接运行 `agent-runtime/src/main.py`**——`__main__` 入口按 `AGENT_RUNTIME_PORT`（默认 8081）启动，与 `start-dev.ps1` 行为一致。
- 或配置 Run Configuration 运行 `uvicorn main:app --app-dir src --port 8081`（注意：`--port` 必须与 `AGENT_RUNTIME_PORT` 一致，不能写死 8000，否则 Java 投递不到）。
- 确保 8081 端口未被其他进程/容器占用（如 `trace-back-app-dist`）。

健康检查：`http://127.0.0.1:8080/actuator/health`（Java）、`http://127.0.0.1:8081/healthz`（Agent Runtime）、`http://127.0.0.1/healthz`（Nginx）。

### 双数据库职责与排障

同一个 PostgreSQL 容器承载两个相互隔离的逻辑数据库：

- `property_app`：Java 业务事实库。Flyway V1～V24.4、账号、台账、对话、工单、账单、催缴、审批、审计和 Spring Session 都在这里；Java 运行使用 `application_role`，迁移使用 `migration_role`。
- `agent_runtime`：Python/LangGraph Checkpoint 库，只保存编排进度和 Run metadata，不保存或替代业务事实；独立命令 `python -m checkpoints.bootstrap`（工作目录 `agent-runtime/src`）通过 `AGENT_RUNTIME_MIGRATION_DATABASE_URL` 执行 `PostgresSaver.setup()` 和授权，命令退出后才启动服务；该变量不得注入 Runtime 服务。持久化连接 `AGENT_RUNTIME_DATABASE_URL` 使用 `agent_role`，后者仅有 Checkpoint 必要 DML、没有 Schema CREATE，也不能连接 `property_app`。

首次创建 PostgreSQL volume 时，`infra/compose/pg-init/01-create-databases.sql` 会创建两个数据库；该脚本只在空 volume 初始化时执行。日常 `stop/start` 不会重建数据库。不要为解决普通连接问题删除 volume。

排障顺序：

1. `docker compose -f infra/compose/docker-compose.yml ps`：确认 `property-agent-db` 为 Healthy。
2. `docker exec property-agent-db psql -U migration_role -d property_app -c "SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;"`：确认业务库 Migration。
3. `docker exec property-agent-db psql -U agent_role -d agent_runtime -c "SELECT to_regclass('public.checkpoints');"`：确认 Runtime Checkpoint 表。
4. Java 出现 SCRAM/空密码时检查 `POSTGRES_APP_PASSWORD` 与 `POSTGRES_MIGRATION_PASSWORD`；Runtime 出现 Checkpoint 错误时检查 `AGENT_RUNTIME_DATABASE_URL` 是否误指向 `property_app`。
5. 服务端口正常但 Agent 工具返回 502 时，检查系统代理；Runtime 未显式配置代理时不会继承 Windows 系统代理，本机 Java 调用保持直连。
6. Runtime `/healthz` 返回 503 时，检查独立初始化是否成功、数据库连通性与 Checkpoint 权限；修复后重启服务。`/livez` 只表示进程存活，不能替代就绪检查。存储不可用时 Runtime 端点返回 503。

部署时初始化作业和服务使用分离的 Secret、文件挂载和系统身份；不要把项目根 `.env` 挂入 Runtime 容器。本机同一 Windows 用户仍可访问工作区文件，环境过滤不构成操作系统沙箱。

### 验证

统一验证命令（P002-M1-5 交付物，System Design §17）：

```powershell
npm run verify           # 全部日常检查：前端类型/Lint/构建/测试 + OpenAPI 契约与生成 Client 一致性 + Java 构建测试 + Python ruff/mypy/pytest
npm run verify:security  # 依赖漏洞扫描（osv-scanner）+ 密钥扫描（gitleaks）
```

任一检查失败立即非零退出（fail-fast）；不降级。单独执行等价命令：

```powershell
npm run typecheck:web; npm run lint:web; npm run build:web; npm run test:web   # 前端
npm run check:openapi; npm run check:client                                     # 契约与生成 Client
mvnw.cmd verify                                                # Java（apps/server/，含测试）
uv run ruff check .; uv run mypy src; uv run pytest           # Agent Runtime（agent-runtime/）
```

## 环境变量

以 `.env.example` 为环境变量契约。真实密钥、Token、账号和生产数据不得提交到仓库。

当前已确定的小米 MiMo 变量：

- `MODEL_GATEWAY_API_KEY`
- `MODEL_GATEWAY_BASE_URL`
- `MODEL_GATEWAY_MODEL`
- `AGENT_RUNTIME_DATABASE_URL`（agent_role，仅运行期 DML）
- `AGENT_RUNTIME_MIGRATION_DATABASE_URL`（仅独立初始化进程，migration_role）

## 项目负责人

- 产品负责人、技术负责人、最终验收和合并决策：李彬。
- 纵向业务功能实现、核心 PR Review 和回归验证：曾旭辉。
- V1 范围、状态机、权限、API、数据库关键结构、Agent 权限和完成定义必须共同确认。

## 文档入口

- Codex 工作规则：`AGENTS.md`
- Claude Code 工作入口：`CLAUDE.md`
- 项目文档地图：`docs/00-index.md`
- 当前项目状态：`docs/CURRENT.md`
- 活跃执行计划：`docs/plans/active/`
- ExecPlan 规范：`docs/PLANS.md`
- 重大决策：`docs/decisions/`
