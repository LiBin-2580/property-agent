# 任务级 Spec: P002-M1-6 MiMo 最小连通验证（mock 网关）
> 状态：已完成 | 2026-08-12

> 状态：已完成 | 2026-08-12

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-6 步骤 3、§10 风险表（MiMo 真实密钥不可用 → mock 网关先行）
- 步骤：P002-M1-6（冻结记录与里程碑验收）——本文件覆盖"MiMo 最小连通验证记录（真实密钥或 mock 网关，注明验证级别）"。质量/性能冻结见 `tasks/P002-M1-6-browser-perf-freeze.md`，验收与文档同步见 `tasks/P002-M1-6-m1-acceptance.md`。

## 目标
对 Model Gateway 最小客户端完成 MiMo 最小连通验证并形成记录：以本地 mock OpenAI-compatible `/chat/completions` 服务跑通真实 HTTP 调用（非仅进程内 MockTransport），验证级别明确标注为 **mock**；真实密钥验证按 Quality Spec 假设 1 延后到 M4，不阻塞本里程碑。验证结果写入 evidence。

## 假设（项目负责人 2026-08-12 已确认）
1. **验证级别**：mock 网关占位（本地 mock OpenAI-compatible 服务，验证 Model Gateway 真实 HTTP 连通），注明验证级别 mock；真实密钥延后 M4。
2. **现状**：`agent-runtime/tests/test_model_gateway.py` 已有进程内 `httpx.MockTransport` 测试（4 个用例，覆盖成功/超时/重试/格式非法）；本次补一个"真实 HTTP mock 服务"连通验证，与 MockTransport 测试互补。
3. **实现方式**：新增一个最小连通验证脚本或 pytest 用例，起本地 `HTTPServer` 模拟 `POST /v1/chat/completions`（OpenAI-compatible 返回结构），用 `ModelGatewayClient(base_url=http://127.0.0.1:port/v1)` 真实 HTTP 调用断言返回 DTO；不引入任何新生产依赖（复用标准库 `http.server`/`threading`，与现有测试风格一致）。
4. **运行方式**：以 pytest 用例形式加入 `agent-runtime/tests/`，随 `uv run pytest` 一起运行并纳入 `npm run verify`（现有 Python 测试步骤即跑全部用例），无需单独脚本入口。
5. **不连真实网络**：mock 服务绑定 `127.0.0.1` 随机端口，测试只走回环，CI 无需外网。
6. **密钥不入库**：mock 密钥用测试占位值 `test-key`，与现有测试一致。

## 文件清单
- [ ] 创建：`agent-runtime/tests/test_model_gateway_http_connectivity.py` - 真实 HTTP mock 服务连通验证（成功路径 + 校验 DTO + 可选 401 场景）
- [ ] 创建：`evidence/P002-M1-6-mimo-connectivity-evidence.md` - 验证记录（验证级别 mock、执行结果、真实密钥延后 M4 说明）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Python（标准库 http.server/threading） | 3.13.12 | `.python-version` |
| httpx / pytest | 现有锁定（uv.lock） | P002-M1-4 |
| 模型 ID（mock 响应） | `mimo-v2.5` | 契约与 Agent Spec |

## 关键配置
- mock 服务：`http.server.HTTPServer` + `BaseHTTPRequestHandler`，响应 `POST /v1/chat/completions` 返回 OpenAI-compatible JSON（id/model/choices/message.content/finish_reason/usage）。
- 客户端：`ModelGatewayClient(base_url=f"http://127.0.0.1:{port}/v1", api_key="test-key", model="mimo-v2.5")`，真实网络栈（无 transport 注入）。
- 断言：`resp.content`、`finish_reason`、`usage` 字段与 mock 响应一致；请求头 Authorization 为 `Bearer test-key`。
- 清理：`server.shutdown()` + `thread.join()`（沿用现有 `test_timeout_raises_model_gateway_error` 模式）。

## 执行步骤

### 步骤 1：编写真实 HTTP 连通 pytest 用例
**目的**：用真实 TCP 回环验证 Model Gateway 到 OpenAI-compatible 端点的 HTTP 连通。

**操作**：
1. 新建 `agent-runtime/tests/test_model_gateway_http_connectivity.py`。
2. 定义 mock handler：校验路径以 `/chat/completions` 结尾、Authorization 头为 `Bearer test-key`、请求体含 `messages`，返回 OpenAI-compatible 响应体。
3. 起 `HTTPServer`（`127.0.0.1`, 0），取实际端口。
4. 用 `ModelGatewayClient`（不注入 transport）执行 `chat()`，断言 DTO 内容与 mock 响应一致。
5. `finally` 中 `shutdown()` + `join()` 清理。
6. 可选补一个 mock 返回 401 的用例：断言抛 `ModelGatewayError`（`非预期状态码 401`）。

**验证**：
- [ ] `uv run pytest agent-runtime/tests/test_model_gateway_http_connectivity.py` 通过
- [ ] 用例不访问外网（仅回环），CI 可运行

**预期结果**：真实 HTTP 连通 mock 网关成功，DTO 解析正确。

### 步骤 2：全量回归 + 写验证记录
**目的**：确认新增用例不影响既有测试，并固化验证证据。

**操作**：
1. `cd agent-runtime && uv run pytest`（原 21 个 + 新增用例全绿）。
2. 写 `evidence/P002-M1-6-mimo-connectivity-evidence.md`：验证级别 **mock**、执行日期、命令与结果、用例清单、真实密钥验证延后 M4 的原因（Quality Spec 假设 1）。

**验证**：
- [ ] `uv run pytest` 全绿（新增用例通过）
- [ ] evidence 注明验证级别 mock 与真实密钥延后说明

**预期结果**：MiMo 最小连通验证记录完备，验证级别明确。

## 验收标准
- [ ] 新增真实 HTTP mock 连通 pytest 用例通过并纳入 `npm run verify`
- [ ] evidence 记录验证级别为 **mock**，注明真实密钥验证延后 M4
- [ ] 未引入任何新生产/测试依赖
- [ ] 未连真实 MiMo 网络，未使用真实密钥

## 测试标准
- [ ] 验证命令：`cd agent-runtime && uv run pytest`（含新增用例）；`npm run verify` 全绿
- [ ] 手动验证：evidence 可检索验证级别与执行结果

## 边界
### Always do（必须做）
- 验证级别明确标注 mock，不冒充真实联调
- 复用标准库与现有测试风格，不新增依赖

### Ask first（需要确认）
- 是否需补 mock 401/500 负向用例（默认补 401 一个，其余不必要）
- 若后续拿到真实密钥，是否在 M1-6 内追加一次真实连通（默认延后 M4，符合风险表）

### Never do（禁止做）
- 不写死真实 MiMo API Key 到仓库或测试
- 不访问外网依赖网络可用性
- 不把 mock 验证写成"真实网关已验证"
- 不提交 `tasks/`、`evidence/` 到 GitHub

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-6、§10 风险表
- Agent Runtime：`agent-runtime/src/model_gateway/client.py`、`agent-runtime/tests/test_model_gateway.py`
- Quality Spec：`docs/08-quality-spec.md` §22.2 假设 1
- System Design：`docs/05-system-design.md` §13.1（Model Gateway）
- Delivery Plan：`docs/09-delivery-plan.md` M1 节（MiMo 联调最小连接验证）
