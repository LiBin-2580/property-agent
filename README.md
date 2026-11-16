---
title: 物业 Agent 项目说明与运行入口
status: Active
version: 1.8.5
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-11-05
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
  - docs/decisions/ADR-016-owner-repair-miniapp.md
---

# 物业 Agent

面向住宅小区物业团队的 AI 运营系统，通过多个 Agent 处理低风险重复工作，并协助物业人员审批或接管高风险业务。项目持续建设完整 V1，并在比赛交付后继续用于商务推广和产品化。

GitHub 私有仓库：`git@github.com:LiBin-2580/property-agent.git`。

## 从这里开始

| 想了解什么 | 入口 |
|---|---|
| 当前进度、阻塞和下一步 | [docs/CURRENT.md](docs/CURRENT.md) |
| 完整文档地图与权威范围 | [docs/00-index.md](docs/00-index.md) |
| 架构、模块和工程约束 | [docs/05-system-design.md](docs/05-system-design.md) |
| 分支、Pull Request 和 Review 约定 | [CONTRIBUTING.md](CONTRIBUTING.md) |
| 本地演示用业主/维修微信小程序的决定 | [ADR-016](docs/decisions/ADR-016-owner-repair-miniapp.md) |
| 小程序开发和本地运行 | [apps/miniapp/README.md](apps/miniapp/README.md) |
| 小程序演示、录屏和验收对象保护 | [本地演示与录屏手册](docs/runbooks/P012-miniapp-local-demo.md) |
| 环境变量示例 | [.env.example](.env.example) |

管理端和原业主/维修移动 Web 位于 `apps/web`；业主/维修微信小程序是增量本地演示渠道，不替代原移动 Web。更完整的产品范围、权限和架构事实以文档地图列出的 Active 文档为准。

## 本地启动

### 环境要求

- Docker Desktop：本地 PostgreSQL、MinIO 和 Nginx
- JDK 17：Java 服务
- Node.js `>=22.12.0`：前端和统一验证命令
- uv：Agent Runtime，Python 3.13 环境由项目配置管理
- `osv-scanner` 和 `gitleaks`：仅执行 `verify:security` 时需要，并加入 PATH

首次获取依赖：

```powershell
npm ci --registry=https://registry.npmmirror.com
```

### 一键启动（推荐）

```powershell
.\start-dev.ps1          # 启动数据库容器、Java API 和 Agent Runtime，并等待健康检查
.\start-dev.ps1 -Status  # 查看服务状态
.\start-dev.ps1 -Stop    # 停止后端服务进程，保留 Docker 容器
```

本地变量默认使用 `.env.example` 中的开发占位值。如需覆盖，复制为根目录 `.env` 后修改；真实密钥、Token 和生产数据不得提交。

启动脚本使用本机缓存镜像，不执行镜像拉取或删除容器、镜像、数据库 volume。它会查找 JDK 17，先独立初始化 Agent Checkpoint，再启动 Runtime，并从 Runtime 服务进程环境中移除迁移/业务库凭据。健康检查失败会返回非零退出码。

Agent Runtime 默认使用 DeepSeek 的 `deepseek-flash`，地址为 `https://api.deepseek.com`。在本地 `.env` 或受控环境中提供 `DEEPSEEK_API_KEY`。已有本地配置时，将 `MODEL_GATEWAY_BASE_URL` 和 `MODEL_GATEWAY_MODEL` 更新为上述 DeepSeek 值。自定义网关使用显式 `MODEL_GATEWAY_API_KEY`，网关 URL 使用无用户名和密码的地址。Windows 启动脚本在启动 Checkpoint 初始化和 Java 时剥离这两种模型密钥。Checkpoint 初始化仍使用独立迁移 DSN，后续 Runtime 读取模型密钥。模型密钥缺失或地址含内嵌凭据时，人工业务可继续使用，模型调用按不可用处理。

### 手动启动

```powershell
# 数据库和中间件（仓库根目录）
docker compose -f infra/compose/docker-compose.yml up -d --pull never

# 在 agent-runtime/src/ 下，用项目虚拟环境的 Python 独立初始化 Checkpoint：
# uv run python -m checkpoints.bootstrap
# 初始化进程退出后，在 agent-runtime/ 下启动 Runtime：
uv run uvicorn main:app --app-dir src --port 8081

# 在 apps/server/ 下启动 Java API；密码取自本地 .env 或受控环境变量：
$env:POSTGRES_APP_PASSWORD = "app_placeholder_2026"
$env:POSTGRES_MIGRATION_PASSWORD = "mig_placeholder_2026"
mvnw.cmd spring-boot:run
```

Checkpoint 初始化细节、IDE 配置和健康检查地址见 [架构文档](docs/05-system-design.md) 及 `start-dev.ps1`。不要把迁移密码配置到 Agent Runtime 常驻服务。

当前 Runtime 重启后只重建 Run 查询与幂等记录，Graph 断点续跑和持久审批恢复尚未接入。缺少可验证的审批中断时，`POST /internal/runtime/runs/{runId}/resume` 返回 `409 STATE_CONFLICT` 并保留原状态；业务审批继续通过现有 Java 审批入口执行。

### IDE 启动

- **Java（IntelliJ IDEA / VS Code）**：IDE 不会自动读取根 `.env`。先启动 PostgreSQL，再为 Run Configuration 激活 `local` profile；命令行等价写法为 `mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=local`。也可以手动配置 `POSTGRES_APP_PASSWORD` 和 `POSTGRES_MIGRATION_PASSWORD`。
- **Agent Runtime（PyCharm / VS Code）**：运行配置从 `agent-runtime/.env` 或 IDE 环境变量读取 `AGENT_RUNTIME_DATABASE_URL`（`agent_role`）、`MODEL_GATEWAY_*`、`SERVICE_AUTH_KEY_*` 和 `JAVA_TOOL_API_BASE_URL`。不要提供迁移或业务库凭据。推荐运行 `agent-runtime/src/main.py`；使用 Uvicorn 时端口必须与 `AGENT_RUNTIME_PORT` 一致（默认 8081）。

健康检查地址：Java `http://127.0.0.1:8080/actuator/health`、Agent Runtime `http://127.0.0.1:8081/healthz`、Nginx `http://127.0.0.1/healthz`。

### 小程序

本地安全升级候选使用项目维护的 DCloud 插件/Jimp 兼容包，已随仓库保存，`npm ci` 直接安装；来源、SHA校验、重建方式和维护边界见 [构建链维护说明](vendor/dcloud-compat/README.md)。`npm run test:build-compat` 覆盖图片本地及HTTP读写兼容，已纳入 `npm run verify`。采用决策以 ADR-017 为准。

Windows/JDK 17 如在 Tomcat 启动时出现 `PipeImpl` / `UnixDomainSockets.connect0: Invalid argument: connect`，本机最小探针验证以下进程级设置可恢复；仅在该环境故障出现时使用，不改变全局配置：

```powershell
New-Item -ItemType Directory -Force 'C:/codex/tmp/property-agent-verify' | Out-Null
$env:JAVA_TOOL_OPTIONS = ($env:JAVA_TOOL_OPTIONS + ' -Djdk.net.unixdomain.tmpdir=C:/codex/tmp/property-agent-verify').Trim()
```

小程序使用微信开发者工具本地运行。依赖、构建命令、导入目录、认证调试和代理演示步骤见 [小程序 README](apps/miniapp/README.md) 与[本地演示手册](docs/runbooks/P012-miniapp-local-demo.md)。

## 目录与产物

业务代码继续按 `apps/web`、`apps/miniapp`、`apps/server`、`agent-runtime` 和 `packages/api-client` 的既有职责组织。

| 内容 | 目录或入口 |
|---|---|
| 当前焦点、阻塞与下一步 | [docs/CURRENT.md](docs/CURRENT.md) |
| 历史状态快照 | `docs/history/`；固定归档，不继续同步当前状态 |
| 有独立保存价值的 Review | [docs/reviews/README.md](docs/reviews/README.md)；新材料按任务归组，旧材料保持原路径 |
| 一次性日志、截图、验证报告和临时脚本 | `temp/<任务 ID>/`，按需使用 `logs/`、`screenshots/`、`reports/` 子目录 |
| 默认 Playwright 结果与 HTML 报告 | `temp/e2e/results/`、`temp/e2e/report/` |
| P012 移动端功能 E2E 结果 | `temp/P012/results/` |

后续本地临时产物统一放入 `temp/`。编译工具生成的 `dist/`、`target/` 等沿用工具默认位置。原有 `output/`、截图、日志和测试产物保留，必要时按具体任务确认后清理，不自动搬迁或删除。`temp/` 已被忽略；忽略规则不等于取消已有文件的 Git 跟踪，不批量取消跟踪。

## 验证

```powershell
npm run verify          # 类型检查、Lint、构建、测试、API 契约与生成 Client 检查
npm run verify:security # 依赖漏洞与密钥扫描；需要 osv-scanner 和 gitleaks
```

统一验证入口由 `scripts/verify.mjs` 编排，包含 Web、小程序、OpenAPI/Client、Java 和 Agent Runtime 检查。扫描器版本和质量门禁以 [Quality Spec](docs/08-quality-spec.md) 与锁定配置为准。

客服 Agent 固定评测可从仓库根目录独立运行（先完成 `agent-runtime` 的 `uv sync --locked`）：

```powershell
$env:PYTHONPATH = (Join-Path $PWD 'tests') + ';' + (Join-Path $PWD 'agent-runtime/src')
$env:PYTHONUTF8 = '1'
uv run --project agent-runtime --locked python -m agent_eval --suite all --gateway mock --json-report temp/agent-eval/mock.json
```

39 条用例覆盖生产客服图的意图、回答引用、无依据转人工与 COLLECTION 交接。任何断言失败、图执行异常、空评测集或指标未达标均返回非零退出码；不能只看精确率/召回率判断通过。Mock 模式不调用外部模型或业务服务，分类与二阶段回答分别由 `mockModelResponse`、`mockAnswerResponse` 提供，检索夹具遵循 `items/articleId/title/snippet` 工具契约。报告中的 P/R 是意图识别指标；即使使用 `--gateway live`，工具仍为 fake，不能据此宣称真实检索效果、真实回复质量或端到端业务验收通过。Live 模式需受控凭据并产生真实模型调用，不属于上述离线检查。

官方 DeepSeek HTTPS 地址由 Model Gateway 从当前进程读取 `DEEPSEEK_API_KEY`。以下示例从本机受控环境加载凭据。

```powershell
if (-not $env:DEEPSEEK_API_KEY) {
    $env:DEEPSEEK_API_KEY = [Environment]::GetEnvironmentVariable('DEEPSEEK_API_KEY', 'User')
}
if (-not $env:DEEPSEEK_API_KEY) { throw '缺少受控的 DEEPSEEK_API_KEY' }
$env:MODEL_GATEWAY_BASE_URL = 'https://api.deepseek.com'
$env:MODEL_GATEWAY_MODEL = 'deepseek-flash'
```

上述变量同时适用于 Runtime 和固定评测；在已配置 `PYTHONPATH` 后，将评测命令的 `--gateway mock` 改为 `--gateway live` 即可调用真实模型。真实调用会产生用量；运行前确认官方 `/models` 仍提供目标模型，并先用单例确认鉴权。遇 401/403/429 时停止排查，不连续重跑评测。官方 [Chat API](https://api-docs.deepseek.com/api/create-chat-completion/) 支持当前请求使用的 `thinking: {"type":"disabled"}`；无需绕过统一网关。模型可调用与效果达标分别验证，历史未达标记录不因更换供应商自动关闭。

生产分类 Prompt 保持 `cs-v1`，回答仍为 `cs-answer-v1`；`cs-v2.txt` 作为独立实验候选保留，因固定评测的 intent 子组出现退化，尚未采纳为生产默认。生产路由、Schema 和工具权限不变。独立合成评测集 `agent-runtime/tests/agent-eval/customer_service_holdout.jsonl` 覆盖同义问法、混合诉求、提示注入和不明确输入，用于检查泛化与退化；不得根据它的真实模型输出反复调参，也不混入原有 39 条基准计算提升。

首次运行 Java 的 `MinioSdkIntegrationTest` 前，用 Go 1.24.2、Bash 和 Docker 执行 `bash scripts/build-minio-test-image.sh`（还需 curl、tar 和 sha256sum）。脚本校验固定官方 release commit 的源码归档 SHA-256，构建独立的 `property-agent-minio-test:07c3a429bfed` 镜像；CI 会自动执行。原 MinIO 官方镜像入口已不可用，本镜像仅供真实 SDK 集成测试，不替换生产部署镜像，也不宣称与原发布镜像字节相同。构建需要联网获取源码和 Go 模块，模块校验沿用源码的 `go.sum`；临时构建目录会清理，本地测试镜像保留以便复跑。

Windows JVM 与 Docker Desktop 中的 PostgreSQL 可能存在时钟偏差。若集成测试出现新收款未进入 `asOf` 快照、台账最近编辑时间未前进或到期任务仍未领取，先比较 JVM 的 `Instant.now()` 与对应测试容器的 `SELECT clock_timestamp()`，按 epoch 比较并计入查询往返耗时；不要只比较时区显示或据此修改业务断言。

排除跨时钟域影响时，让 JDK 17 与隔离 Testcontainers 数据库运行在同一个 Linux 时钟域，再于 `apps/server` 执行 `./mvnw verify`（Wrapper 锁定 Maven 版本）。保留原失败日志和全部测试断言；Java 单独通过不代表统一验证或安全扫描已通过。

### Codex 自动检查（本地可选）

在需要启用的工作树根目录执行：

```powershell
node scripts/install-codex-hooks.mjs --install
node --test scripts/codex-quality-hook.test.mjs
```

独立检出会使用当前仓库的 `.codex/hooks.json`。已验证的 Codex 0.160.0 在 Git worktree 中从**主工作区**读取 Hook 文件，因此安装器在关联工作树默认拒绝写入；确认安装器提示的共享配置位置后，显式执行：

```powershell
node scripts/install-codex-hooks.mjs --install --shared-config
```

共享模式只在主工作区的 `.codex/hooks.json` 注册当前工作树的定义；每条命令携带目标路径，脚本先校验会话所属工作树，其他工作树立即跳过，不执行检查或创建缓存。安装器保留其他 Hook 和其他目标的定义；重复安装不会重复添加。`.codex/` 继续保持本地忽略，脚本随仓库版本管理，其他工作树需要分别安装。

Windows 安装器会生成兼容 PowerShell 的启动命令，支持带空格的 Node 与工作树路径。安装或升级后，在 Codex 的 **Settings > Hooks**（CLI 使用 `/hooks`）审核并信任新增或变更的定义；项目的 `.codex/` 配置层也需要被信任。未经信任的 Hook 会被跳过。事件、信任和执行语义见 [Codex 官方 Hook 文档](https://learn.chatgpt.com/docs/hooks)。

- `PostToolUse` 在编辑及命令结束后执行轻量检查：改动的 Node 脚本语法、Web 文件 ESLint、Python 文件 Ruff。检查只读，不自动格式化或修复。
- `Stop` 在准备结束时按改动范围执行工程脚本回归、Web/小程序类型与测试、Python Ruff/mypy/pytest、OpenAPI 校验。Java 仅自动编译主代码和测试，行为回归仍需按项目要求执行；Client 一致性检查会重新生成文件，因此留给代理显式运行。
- 检查范围是当前工作树相对 `HEAD` 的全部改动，包含已暂存、未暂存及未跟踪文件，也包含安装前已存在的改动。仅文档变化无需运行业务测试；未解决的 Git 冲突会明确反馈，Hook 不处理冲突。
- 通过结果只用于当前会话去重；代码、依赖声明、锁文件或 `HEAD` 变化后重新检查。失败结果不缓存。缓存位于忽略目录 `temp/codex-quality-hooks/`。
- 检查失败、工具缺失或超时会反馈具体原因。`Stop` 最多请求一次自动续跑；续跑后仍失败会显示 `FAILED/UNVERIFIED`，需继续处理，不能据此报告交付通过。

Hook 不替代 `npm run verify`、`npm run verify:security`、独立 Review 或人工验收，也不自动启动业务服务、Docker 或执行安全扫描。Node 工具回归已接入统一验证入口。删除本工具拥有的 Hook 定义可执行：

```powershell
node scripts/install-codex-hooks.mjs --uninstall
# 关联工作树使用：node scripts/install-codex-hooks.mjs --uninstall --shared-config
```

## 本地排障

PostgreSQL 容器承载两个隔离的逻辑数据库：`property_app` 保存 Java 业务事实，`agent_runtime` 保存 Agent Checkpoint。普通重启不会重建数据库；不要通过删除 volume 排查常规连接问题。

1. 查看容器状态：`docker compose -f infra/compose/docker-compose.yml ps`，确认数据库为 Healthy。
2. 检查业务库迁移版本：`docker exec property-agent-db psql -U migration_role -d property_app -c "SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1;"`
3. 检查 Runtime Checkpoint 表：`docker exec property-agent-db psql -U agent_role -d agent_runtime -c "SELECT to_regclass('public.checkpoints');"`
4. Java 登录失败时检查 `.env` 中 `POSTGRES_APP_PASSWORD`、`POSTGRES_MIGRATION_PASSWORD` 是否与初始化数据库时一致。
5. Runtime Checkpoint 报错时检查 `AGENT_RUNTIME_DATABASE_URL` 是否指向 `agent_runtime`；服务运行身份为 `agent_role`。
6. Runtime `/healthz` 返回 503 时检查 Checkpoint 初始化、数据库连接和权限；`/livez` 只表示进程存活。
7. Java 到 Agent 工具调用返回 502 时，确认 Runtime 正常且 `JAVA_TOOL_API_BASE_URL` 指向可访问地址；Java 本机调用保持直连。

完整数据库职责、安全边界和恢复说明以 [System Design](docs/05-system-design.md) 与 [本地演示手册](docs/runbooks/P012-miniapp-local-demo.md) 为准。

## 环境变量与安全

根目录 `.env.example` 是项目环境变量入口。Agent Runtime 专属配置可放在 `agent-runtime/.env`，仅配置运行所需白名单变量；迁移凭据只供独立初始化进程使用。真实凭据不得写入仓库、录屏或日志。
