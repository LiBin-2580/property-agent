# 任务级 Spec: P002-M1-4-B serviceAuth 契约（HMAC 签名/验签 + TEST-CON-004）
> 状态：已完成 | 2026-08-11

> 状态：已完成 | 2026-08-11（验证证据：evidence/P002-M1-4-service-auth-evidence.md）

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-4（第 2、3 条）
- 权威事实：ADR-013（HMAC 方案全部细节）、API Contract `securitySchemes.serviceAuth`（唯一契约来源）、Agent Spec §16.1、Quality Spec §8 TEST-CON-004、System Design §15（安全审计 NFR-SEC-002）

## 目标
实现 `serviceAuth` 双向认证骨架：Python Agent Runtime 侧签名客户端与验签中间件（含时间窗口 ±5 分钟、Nonce 去重最小实现、失败统一 401 `code=UNAUTHENTICATED`、写安全审计），并按 M1-2 spec 预留升级 Java 侧 `/internal/healthz` 为 HMAC 验签保护；落地最小契约测试 `TEST-CON-004`（ADR-013 验证条件 1 的六类场景）。

## 假设（请用户确认）
1. **Authorization 头值格式**：为裸 HMAC-SHA256 十六进制签名（无 `Bearer` 前缀），以契约描述 `Authorization: HMAC-SHA256(secret, "...")` 为准；OpenAPI `scheme: bearer` 仅为类型占位。签名串 `"METHOD\nPATH\nX-Timestamp\nX-Nonce\nX-Body-Hash"`，METHOD 大写，PATH 不含查询串；Body 为空时 `X-Body-Hash = SHA-256("")`。
2. **Java 侧升级**：`apps/server` 的 `/internal/healthz` 由匿名占位升级为 HMAC 验签保护（M1-2 spec 已注明"HMAC 验签属于 P002-M1-4"）；其余端点不动。Java 侧实现放 `shared` 模块（技术基础类型）。
3. **密钥注入**：`SERVICE_AUTH_KEY_ACTIVE`（必填）+ `SERVICE_AUTH_KEY_PREVIOUS`（可选，轮换宽限期 24 小时内的旧密钥）环境变量；Java 与 Python 同源注入（`.env.example` 同步占位，不写真实值）。
4. **Nonce 去重最小实现**：内存存储——Python `dict + 惰性清理`，Java `ConcurrentHashMap + @Scheduled` 定时清理，保留 ≥10 分钟；进程重启丢失可接受（M1 单进程最小实现，多实例时再评估共享存储）。
5. **安全审计最小实现**：两端结构化日志输出（脱敏：不记密钥、Nonce、签名与 Body 内容），注明 NFR-SEC-002 审计落库在后续里程碑（Java AuditEvent 实体）。
6. **验证范围**：契约测试在两端各自独立执行——Python 用 FastAPI TestClient（六类场景 + 合法场景 + 审计断言）；Java 用 MockMvc 负向/正向用例；跨服务真实签名往返手工验证一次（Python 签名客户端 → Java `/internal/healthz`，本机双进程）。

## 文件清单
### Python 侧（agent-runtime）
- [ ] 创建：`agent-runtime/src/service_auth/signing.py` - 签名器（构造五头 + HMAC 签名串）
- [ ] 创建：`agent-runtime/src/service_auth/nonce_store.py` - 内存 Nonce 去重（保留 10 分钟，惰性清理）
- [ ] 创建：`agent-runtime/src/service_auth/verifier.py` - 验签逻辑（时间窗口、Nonce、双密钥、Body-Hash、路径校验）
- [ ] 创建：`agent-runtime/src/service_auth/dependencies.py` - FastAPI 依赖（失败统一 401 `UNAUTHENTICATED` + 审计日志）
- [ ] 创建：`agent-runtime/tests/test_service_auth.py` - TEST-CON-004 契约测试
### Java 侧（apps/server）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/shared/serviceauth/HmacServiceAuthFilter.java` - 验签过滤器（仅保护 `/internal/*`）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/shared/serviceauth/NonceStore.java` - ConcurrentHashMap 去重 + 定时清理
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/InternalServiceAuthTest.java` - MockMvc 契约测试
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java` - 白名单调整（`/internal/healthz` 从匿名放行改为由过滤器处理）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/config/GlobalExceptionHandler.java` - 补充 `UNAUTHENTICATED` ProblemDetail 映射（如需）
### 公共
- [ ] 修改：`.env.example` - 补充 `SERVICE_AUTH_KEY_ACTIVE` / `SERVICE_AUTH_KEY_PREVIOUS` 占位（`SERVICE_AUTH_KEY_ACTIVE` 本地默认与 Java 一致）
- [ ] 修改：`agent-runtime/src/main.py` - 注册受保护端点 `GET /internal/healthz`（镜像 Java，Spec A 之后补）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Python（Spec A 已冻结） | 3.13.14 | ADR-004 |
| Java JDK / Spring Security | 17 / Boot 4.1.0 BOM | ADR-004 / ADR-008 |
| HMAC 实现 | JDK `javax.crypto.Mac` / Python `hmac` 标准库 | ADR-013（无新增依赖） |

## 关键配置
- 请求头契约（与 API Contract `securitySchemes.serviceAuth` 完全一致）：
  `X-Service-Id`（`java-api` / `agent-runtime`）、`X-Timestamp`（Unix 秒）、`X-Nonce`（UUID）、`X-Body-Hash`（SHA-256 hex）、`Authorization`（裸 HMAC hex）
- 校验：时间窗口 ±5 分钟；Nonce 保留 ≥10 分钟重复拒绝；双密钥（ACTIVE 必填、PREVIOUS 可选）；认证失败统一 `401 {"code": "UNAUTHENTICATED"}`（Java ProblemDetail / Python FastAPI JSON）
- Java 侧过滤器仅匹配 `/internal/*`；`/actuator/health` 保持匿名放行
- 安全审计：结构化日志（服务标识、远端、结果、原因类别），不记密钥/Nonce/Body

## 执行步骤

### 步骤 1：Python 签名器与 Nonce 存储
**目的**：请求方签名能力与接收方防重放。

**操作**：
1. 编写 `signing.py`（`sign_headers(method, path, body, service_id, secret) -> dict[str, str]`）
2. 编写 `nonce_store.py`（`check_and_register(nonce) -> bool`，10 分钟窗口，惰性清理过期项）

**验证**：
- [ ] 签名串拼装与契约描述逐字一致（METHOD\nPATH\nX-Timestamp\nX-Nonce\nX-Body-Hash）

**预期结果**：签名/防重放原语就绪。

### 步骤 2：Python 验签依赖与受保护端点
**目的**：接收方校验与统一 401 语义。

**操作**：
1. 编写 `verifier.py`（时间窗口 → Nonce → 服务标识 → Body-Hash → HMAC 双密钥比对，逐项返回原因）
2. 编写 `dependencies.py`（FastAPI dependency，失败抛 401 `UNAUTHENTICATED` + 审计日志）
3. `main.py` 注册 `GET /internal/healthz`（挂验签依赖）

**验证**：
- [ ] 六个失败场景与合法场景行为符合 ADR-013 验证条件 1

**预期结果**：Python 侧契约可用。

### 步骤 3：Python 契约测试（TEST-CON-004）
**目的**：把契约固化为自动测试。

**操作**：
1. 编写 `tests/test_service_auth.py`，覆盖：
   - 合法签名 → 200
   - 过期时间戳（±5 分钟外）→ 401
   - 重复 Nonce → 401
   - 错误密钥 → 401
   - 篡改 Body → 401
   - 篡改 PATH → 401
   - 缺头 → 401
   - 每次失败均产生审计日志（caplog 断言）
   - 双密钥：PREVIOUS 密钥在宽限期内通过

**验证**：
- [ ] `uv run pytest` 全绿

**预期结果**：TEST-CON-004 Python 侧通过。

### 步骤 4：Java 侧 HMAC 验签过滤器
**目的**：Java 侧对 `/internal/*` 提供同等契约保护（M1-2 预留）。

**操作**：
1. 编写 `NonceStore.java`（ConcurrentHashMap + `@Scheduled` 清理）
2. 编写 `HmacServiceAuthFilter.java`（OncePerRequestFilter：读五头 → 时间窗 → Nonce → Body-Hash → 双密钥比对；失败 401 `UNAUTHENTICATED` ProblemDetail + 审计日志）
3. `SecurityConfig` 调整白名单；注册过滤器至 `/internal/*`
4. `GlobalExceptionHandler` 补充 `UNAUTHENTICATED` 映射（如需）

**验证**：
- [ ] `mvnw.cmd -q test` 通过（InternalServiceAuthTest）

**预期结果**：Java 侧契约生效。

### 步骤 5：Java 契约测试（TEST-CON-004 Java 侧）
**目的**：负向/正向用例固化。

**操作**：
1. 编写 `InternalServiceAuthTest.java`（MockMvc）：无头 401、错误密钥 401、篡改 Body 401、过期时间戳 401、重复 Nonce 401、合法签名 200
2. 断言失败响应 `code=UNAUTHENTICATED` 且无内部细节泄露

**验证**：
- [ ] `mvnw.cmd -q test` 全绿（不破坏既有 Modulith/MIG 测试）

**预期结果**：Java 侧契约测试通过。

### 步骤 6：跨服务手工验证与 .env.example
**目的**：真实双向往返冒烟与变量契约。

**操作**：
1. `.env.example` 补充 `SERVICE_AUTH_KEY_ACTIVE`（本地占位值，两端一致）与 `SERVICE_AUTH_KEY_PREVIOUS`（可选）
2. 本机起 Java（8080）与 uvicorn（8081）；用 Python `signing.py` 签名请求打到 Java `/internal/healthz` → 200；缺头/错误密钥 → 401

**验证**：
- [ ] Python 签名客户端 → Java `/internal/healthz` 200
- [ ] 错误密钥/篡改请求 → 401 `UNAUTHENTICATED`

**预期结果**：双向契约冒烟通过。

## 验收标准
- [ ] `TEST-CON-004` 两端全绿：Python pytest 六场景 + Java MockMvc 六场景
- [ ] 失败统一 `401 code=UNAUTHENTICATED` 且写安全审计（日志断言）
- [ ] 密钥、Nonce、签名材料不进日志、错误响应与仓库（`.env.example` 仅占位）
- [ ] 时间窗口 ±5 分钟、Nonce 保留 ≥10 分钟、双密钥宽限期 24 小时语义落地
- [ ] 未引入未批准依赖（标准库实现 HMAC）

## 测试标准
- [ ] Python：`uv run pytest`（test_service_auth）
- [ ] Java：`mvnw.cmd -q test`（InternalServiceAuthTest + 回归既有测试）
- [ ] 手工：跨服务签名往返（步骤 6）

## 边界
### Always do（必须做）
- 头名、签名串、时间窗口、错误语义与 API Contract `securitySchemes.serviceAuth` 逐字一致（契约唯一来源）
- 认证失败响应不泄露内部细节（不回显密钥、Nonce、签名、Body）
- 审计日志脱敏
- 密钥只从环境变量注入，`.env.example` 仅占位

### Ask first（需要确认）
- Authorization 裸 hex 无 Bearer 前缀（假设 1）
- Java 侧本轮升级 `/internal/healthz` 验签（假设 2，M1-2 已预留）
- Nonce 内存实现（假设 4）、审计先日志后落库（假设 5）

### Never do（禁止做）
- 不改变契约字段、Header 名与错误语义（实现不得自行变更，ADR-013 第 5 条）
- 不实现业务审计表（M1 无业务实体）
- 不把真实密钥写入 `.env.example` 或提交
- 不改动 `/actuator/health` 匿名放行与既有行为

## 参考文档
- ADR-013：`docs/decisions/ADR-013-internal-service-auth.md`（验证条件 1）
- API Contract：`docs/06-api-contract.yaml` `securitySchemes.serviceAuth`（3187-3196 行）
- Agent Spec：`docs/07-ai-agent-spec.md` §16.1
- Quality Spec：`docs/08-quality-spec.md` §8（TEST-CON-004）、§15（NFR-SEC-002）
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-4
