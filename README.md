---
title: 物业 Agent 项目说明与运行入口
status: Active
version: 1.8.7
owner: 李彬
reviewers:
  - 曾旭辉
last_updated: 2026-11-19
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

本项目当前及后续统一使用 DeepSeek。Agent Runtime 和 live 评测的网关地址与模型名称必须由本地 `.env` 或进程环境提供（`MODEL_GATEWAY_BASE_URL`、`MODEL_GATEWAY_MODEL`），代码和启动脚本不内置默认端点或默认模型；本地离线测试使用 mock。不提供官方密钥时不能执行真实官方模型调用，不回退到其他供应商。已有部署请删除旧供应商的地址、模型和密钥覆盖；不要把官方密钥写入 `MODEL_GATEWAY_API_KEY`。

### 员工查询与模型设置

经理、客服打开「AI 助手 → 待派工单与候选查询」，一次读取当前小区的待派状态与合格名单；有待派工单时可直接进入已过滤的工单页。此查询不排序推荐、不执行派单，零模型调用，也无需启用数据外发。原两步 AI 任务保留在 `/admin/staff-assistant/dispatch-advice/verification`，供经授权的小区回看、恢复和验证型号切换。此前已知的 Run 定位仍按登录身份核权。[三入口同题实验与复跑方法](tests/dispatch_benchmark/README.md)

物业经理／管理员打开「AI 助手 → 模型设置」可查看两种型号的公开合成题实测正确数、用时和费用估算；这份参考报告不向供应商发送新请求。真实合成评测与本小区的候选验证用途独立。选候选、验证工具调用、显式保存后才影响新任务。当前型号遇到部署变化时也可重新验证并保存，实现同型号重新绑定。[评测口径和复跑方法](tests/agent_eval/README-staff.md)

Java 与 Python 使用同版本的 [型号目录](config/model_catalog.json)；部署外部文件时向两个进程指定 `P017_MODEL_CATALOG_PATH` 的绝对路径。旧 `defaultModel` 字段可兼容读取。受理轮次记录型号与设置版本。新的成功候选证明同时绑定实际供应商端点、选中的凭据、有效 HTTPS 代理、目标型号能力及 Runtime 协议和发布标识。Java 在短事务外重新查询签名部署信息，保存时再核本人、范围、版本、时效与证明；已绑定的新轮在实际执行实例放行前再次比对。部署变更会以 DEPLOYMENT_CHANGED 拒绝，额外校验不消耗供应商 token。指纹只在受信内网和业务库使用，不能证明供应商内部权重不变。可选 `P017_GATEWAY_RELEASE` 用于标识发布，可选的独立 `P017_DEPLOYMENT_PROOF_KEY` 由 Runtime 安全注入（32 字节随机密钥，以 64 位十六进制表示）；未配置时沿用签名活动密钥，签名轮换使旧证明过期。指纹覆盖可执行语法、关键依赖和显式代次，单改注释或排版不会使之失效。首次从旧算法升级应排空、逐小区重新验证同名型号，不沿用无法验证的旧证明。

默认关闭两步 AI 工作流。只有对特定环境、小区与一项布尔观察取得许可后，才在 Java 与 Runtime 设置 `P017_DISPATCH_ADVICE_ENABLED=true`，并在 Java 的 `P017_DISPATCH_ADVICE_SCOPES` 明确列出 `租户UUID/小区UUID`。规则查询、候选验证与 T04 公开合成评测均不发送姓名、账务或工单明细。

部署顺序为兼容新旧请求的 Runtime、V40/V41 迁移、新 Java、管理端。V40 的旧版派单领取入口停止接新步骤，新 worker 可排空历史；V41 后旧 Java 不能写新设置或受理无协议的新轮。历史协议的普通诊断可排空；旧候选成功不产生可提升证明。升级前尚未绑定部署的设置保留原兼容语义，可用“重新验证当前部署”完成首次绑定。普通 `DRAINING` 可排空；紧急撤销须封锁相关外发并更新所有执行实例。回退时先 `P017_MODEL_CHECK_ACCEPTING=false` 停新受理，保留能识别新许可、步骤及指纹的兼容 worker 直至排空，之后才关闭 `P017_UNIFIED_GATEWAY_ENABLED`。

### 员工查询工作对话

管理端「AI 助手 → 工作对话」对获准角色显示只读工具和执行轨迹。财务或经理可以问“查三月未缴物业费，如果有未缴，再查这些账单的催缴任务”，也可以按实际收款登记月份查询登记、更正和净收金额。没有未缴时可以直接回答。客服首批没有财务工具。页面轮询进度，已成功的未缴结果仍可按该轮原条件点责任人、看候选账单并打开原详情。财务写入、发送催缴仍走原业务页。

Java 与 Runtime 共用有效服务签名密钥，Python Runtime 配置受控的 `DEEPSEEK_API_KEY` 并启用统一网关，Java 的 `AGENT_RUNTIME_URL` 与 Runtime 的 `JAVA_TOOL_API_BASE_URL` 应指向能够相互访问的实际服务。Java 只有在 `P017_FINANCE_CHAT_SCOPES`（历史与业务权限范围）及 `P017_QUERY_LOOP_SCOPES`（本次模型外发授权）同时列入相应 `tenantUUID/communityUUID` 后才受理新查询。两项配置默认空，不能把原有本地正则查询的批准当作上传业务资料的同意。工具目录默认读取构建内置版本，使用 `P017_STAFF_TOOL_CATALOG_PATH` 时两端的目录内容须一致。已绑定旧部署的设置在升级前应排空任务并在新部署重新验证。

员工问题及每次查询的有限结果会发送至 DeepSeek，收款与催缴状态均以 Java 的行级隔离业务查询为依据。历史 REGEX 元数据仍可查询；新轮没有正则快路径。开启生产前确认该环境允许外发的业务数据，并完成页面告知和负责人实机验收。

**隔离财务对话演示。** 在上述两项范围的基础上，Java 的 `P017_CHAT_HISTORY_SCOPES` 允许按当前登录身份保存与回看本人的问答（最长 30 天），`P017_CHAT_CONTEXT_SCOPES` 单独允许向 DeepSeek 发送历史查询条件及已核实的合成账单号。两项默认空。要测试完整流程，只在隔离测试库把四项范围均设为同一组演示 `tenantUUID/communityUUID`。用 `start-dev.ps1` 启动时在根目录 `.env` 配置有效的 `SERVICE_AUTH_KEY_ACTIVE`，Java 和 Python 分开启动时给各自的进程配置相同的服务密钥。DeepSeek 凭据只提供给 Runtime。

用财务账号打开「AI 助手 → 工作对话」，问“3 月还有谁没交物业费？”，再问“这些账单有催缴吗？”。后一句查询刚才那批账单当前的催缴状态。刷新仍可找回同一段对话。点「新对话」后只问“帮我查未缴”，选择澄清卡里的账期即可继续。客户端只保存登录范围内的定位信息。每个员工默认每分钟受理 10 轮、每小时 120 轮、每 24 小时 600 轮。每段会话默认 10 分钟内可调用 30 次业务工具，单轮最多 6 次业务工具调用。

已开启历史保存的演示小区可点「历史对话」回看、改名或删除本人会话。在答复下打开「执行时间线与反馈」，可查看本轮型号、模型和工具的耗时，以及已记录的用量，也可保存本人的反馈。展示和反馈只需要开启历史保存。演示澄清另需配置 `P017_CHAT_CLARIFY_ENABLED=true`。更新调用审计契约时先部署兼容 Runtime，再更新 Java。

隔离演示可单独开启 `P017_CHAT_STREAM_ENABLED`（实时进度和停止）、`P017_QUERY_LOOP_NATIVE_TOOLS`（原生工具协议）、`P017_CHAT_SUMMARY_ENABLED`（白名单历史压缩）、`P017_CHAT_TOOL_TRACE_PROMPT`（工具类别和状态）和 `P017_CHAT_AMBIGUITY_PRO_ENABLED`（已验证 Pro 的新歧义轮）。这些开关默认关闭。压缩、历史工具提示和歧义型号灰度要求同时开启本小区的历史保存和外发许可。Runtime 可通过 `P017_CHAT_ESTIMATE_CNY_PER_MTOKENS` 提供部署费率。界面将已知用量按未缓存输入费率和输出费率粗估，未配置或用量缺失时标记不可用。

### 办理、对照与滚动发布

客服从工作台直接进入工单页即可办理；需要确认小区待派状态和合格人员时使用「待派工单与候选查询」。从同一工作台到同一张单、同一人员已选且未提交的三路实验与真人包操作说明见[派单基准](tests/dispatch_benchmark/README.md)。真实员工操作与浏览器驱动分别统计。

「知识库 → 对照已发布制度」适用于经理、客服和财务。选择两篇当前已发布的制度，查看两边的版本与正文；刷新只保存编号和版本并重新读取。版本变化请重选，任一来源不可见即隐藏旧对照。当前制度库没有替代关系或适用范围证据，时限不一致应由知识负责人确认，不能用发布时间推断。

普通发布可保持旧 Runtime 服务在受控网络内短暂排空。Java 同时配置 `P017_DRAIN_RUNTIME_URL` 与带时区的 `P017_DRAIN_ACCEPTED_BEFORE` 才能启用该路由。到截点后，只有数据库受理时间不晚于截点且带已绑定指纹的任务可尝试旧节点。主节点须对该用途返回有效资料；与原绑定不同时才查旧节点，旧节点精确匹配才发送。主节点拒绝、撤销或未知时不转发；真正的模型调用发出后禁止跨节点补发。候选和未绑定任务始终使用主节点。两侧需先支持用途感知的签名资料查询。排空结束移除两项配置。三小区的操作数、恢复与拒发统计及重跑方法见[发布演练](tests/staff_rollout/README.md)。紧急撤销或疑似凭据泄露时应关闭旧路由并封锁出站，不能以排空续用已撤销许可。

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
- **Agent Runtime（PyCharm / VS Code）**：运行配置从 `agent-runtime/.env` 或 IDE 环境变量读取 `AGENT_RUNTIME_DATABASE_URL`（`agent_role`）、`DEEPSEEK_API_KEY`、`MODEL_GATEWAY_*`、`SERVICE_AUTH_KEY_*` 和 `JAVA_TOOL_API_BASE_URL`。不要提供迁移或业务库凭据。推荐运行 `agent-runtime/src/main.py`；使用 Uvicorn 时端口必须与 `AGENT_RUNTIME_PORT` 一致（默认 8081）。

健康检查地址：Java `http://127.0.0.1:8080/actuator/health`、Agent Runtime `http://127.0.0.1:8081/livez`（进程存活）、`http://127.0.0.1:8081/healthz`（Checkpoint 存储）、`http://127.0.0.1:8081/readyz`（Checkpoint + 本地模型配置）、Nginx `http://127.0.0.1/healthz`。

### 小程序

本地安全升级候选使用项目维护的 DCloud 插件/Jimp 兼容包，已随仓库保存，`npm ci` 直接安装；来源、SHA校验、重建方式和维护边界见 [构建链维护说明](vendor/dcloud-compat/README.md)。`npm run test:build-compat` 覆盖图片本地及HTTP读写兼容，已纳入 `npm run verify`。采用决策以 ADR-017 为准。

Windows/JDK 17 如在 Tomcat 启动时出现 `PipeImpl` / `UnixDomainSockets.connect0: Invalid argument: connect`，本机最小探针验证以下进程级设置可恢复；仅在该环境故障出现时使用，不改变全局配置：

```powershell
New-Item -ItemType Directory -Force 'C:/codex/tmp/property-agent-verify' | Out-Null
$env:JAVA_TOOL_OPTIONS = ($env:JAVA_TOOL_OPTIONS + ' -Djdk.net.unixdomain.tmpdir=C:/codex/tmp/property-agent-verify').Trim()
```

小程序使用微信开发者工具本地运行。依赖、构建命令、导入目录、认证调试和代理演示步骤见 [小程序 README](apps/miniapp/README.md)。

## 目录与产物

业务代码继续按 `apps/web`、`apps/miniapp`、`apps/server`、`agent-runtime` 和 `packages/api-client` 的既有职责组织。

| 内容 | 目录或入口 |
|---|---|
| 当前焦点、阻塞与下一步 | [docs/CURRENT.md](docs/CURRENT.md) |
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

正式默认配置见 [AI Agent Spec §3](docs/07-ai-agent-spec.md) 和 [.env.example](.env.example)。运行时与 live 评测使用同一 Model Gateway：官方 HTTPS 端点只读取 `DEEPSEEK_API_KEY`；如使用受控的 DeepSeek 代理，仅为代理设置它自己的 `MODEL_GATEWAY_API_KEY`。以下示例从受控环境取得官方凭据，不复制到通用变量：

```powershell
if (-not $env:DEEPSEEK_API_KEY) {
    $env:DEEPSEEK_API_KEY = [Environment]::GetEnvironmentVariable('DEEPSEEK_API_KEY', 'User')
}
if (-not $env:DEEPSEEK_API_KEY) { throw '缺少受控的 DEEPSEEK_API_KEY' }
if (-not $env:MODEL_GATEWAY_BASE_URL) { throw '缺少本地 MODEL_GATEWAY_BASE_URL' }
if (-not $env:MODEL_GATEWAY_MODEL) { throw '缺少本地 MODEL_GATEWAY_MODEL' }
```

`MODEL_GATEWAY_BASE_URL` 和 `MODEL_GATEWAY_MODEL` 从本地 `.env` 或受控环境注入，不在命令、脚本或源码中写死。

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

`.codex/hooks.json` 是本地配置（`.codex/` 被 Git 忽略、不随仓库分发），由安装器生成或更新。已验证的 Codex 0.160.0 在 Git worktree 中从**主工作区**读取 Hook 文件，因此安装器在关联工作树默认拒绝写入；确认安装器提示的共享配置位置后，显式执行：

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
7. Runtime `/readyz` 返回 503 时读取 JSON 中的 `model.failureCode`：`MISSING_BASE_URL`/`MISSING_MODEL` 检查 `MODEL_GATEWAY_*`，`MISSING_API_KEY` 检查本地 `.env` 或密钥服务，`MISSING_DEPLOYMENT_KEY` 检查 `SERVICE_AUTH_KEY_ACTIVE` 是否为正式值，`CATALOG_UNAVAILABLE`/`MODEL_NOT_IN_CATALOG`/`MODEL_REVOKED`/`MODEL_NOT_ACTIVE` 检查 `config/model_catalog.json`。`/readyz` 预检不调用供应商、不消耗 token。
8. Java 到 Agent 工具调用返回 502 时，确认 Runtime 正常且 `JAVA_TOOL_API_BASE_URL` 指向可访问地址；Java 本机调用保持直连。

完整数据库职责、安全边界和恢复说明以 [System Design](docs/05-system-design.md) 为准。

## 环境变量与安全

根目录 `.env.example` 是项目环境变量入口。Agent Runtime 专属配置可放在 `agent-runtime/.env`，仅配置运行所需白名单变量；迁移凭据只供独立初始化进程使用。真实凭据不得写入仓库、录屏或日志。
