---
title: 内部服务间认证采用 HMAC 签名方案
decision_id: ADR-013
status: Active
date: 2026-08-07
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/07-ai-agent-spec.md
  - docs/decisions/ADR-003-langgraph-agent-runtime.md
  - docs/decisions/ADR-010-outbox-internal-http.md
---

# ADR-013 内部服务间认证采用 HMAC 签名方案

## 问题

Java 可信业务系统与 Python Agent Runtime 之间的内部端点（`x-internal`）需要服务身份认证。方案必须防止未授权方伪造服务请求、重放已捕获请求，并支持密钥在运行期安全轮换，同时保持在 V1 两个服务边界下的实现复杂度可控。`ADR-010` 第 8 条已确认使用独立服务身份、私有网络、内部 HTTPS 和可轮换签名凭证，但精确 Header、签名格式、时间窗口和错误语义此前未冻结（原 `BLK-API-002`、`BLK-AGT-002`）。

## 最终决定

1. 内部服务请求必须携带以下请求头：`X-Service-Id`（服务标识，`java-api` / `agent-runtime`）、`X-Timestamp`（Unix 秒）、`X-Nonce`（UUID）、`X-Body-Hash`（SHA-256(body) 十六进制）与 `Authorization`（HMAC-SHA256 签名）。
2. 签名串为 `"METHOD\nPATH\nX-Timestamp\nX-Nonce\nX-Body-Hash"`，用共享对称密钥计算 `HMAC-SHA256`；Method 为大写，PATH 为请求路径（不含查询串）。
3. 校验规则：时间窗口 ±5 分钟，过期请求直接拒绝；Nonce 去重表保留 ≥10 分钟，重复 Nonce 拒绝；密钥按服务对分配，由环境变量注入，支持双密钥轮换（轮换宽限期 24 小时，新密钥写入后旧密钥在宽限期内仍可验证）。
4. 认证失败统一返回 `401 code=UNAUTHENTICATED`，并写安全审计（NFR-SEC-002）；不泄露内部细节。
5. 精确字段、Header 名与错误语义以 `docs/06-api-contract.yaml` 的 `securitySchemes.serviceAuth` 描述为唯一契约来源，实现不得自行变更。
6. 密钥、Nonce 与签名材料不进入日志、审计正文、错误响应或代码仓库。

## 选择理由

- 对称 HMAC 在仅两个服务、单机部署的 V1 拓扑下实现与运维成本最低，不依赖额外证书体系或第三方 IdP。
- 时间戳 + Nonce + Body-Hash 组合同时防重放、防篡改，且 Body-Hash 与 At-least-once 幂等语义（`ADR-010`）互补：幂等键防业务重复，签名防内容被改。
- 双密钥宽限期轮换避免密钥切换瞬间的联调中断，符合比赛演示与后续商务部署的稳定性要求。
- 未选择 mTLS 或长期 Bearer Token：前者在 V1 运维面引入证书管理复杂度，后者无法防重放且轮换成本高。

## 代价与后果

- 请求方与接收方必须实现一致的签名串拼接、时间同步与 Nonce 存储；Nonce 去重表需要保留期清理任务。
- 时钟偏差超过 ±5 分钟会导致认证失败，需要 NTP 同步和监控。
- 密钥泄露检测依赖环境变量管理与日志排查，V1 不引入独立密钥管理服务；若未来服务数量或安全要求提升，须重新评估 mTLS 或短生命周期凭证。

## 验证条件

1. 合法签名、过期时间戳、重复 Nonce、错误密钥、篡改 Body 与篡改 PATH 的请求分别得到预期结果（通过 / 401），并全部写安全审计。
2. 密钥轮换期间新密钥请求通过、旧密钥在 24 小时宽限期内通过、超过宽限期后拒绝。
3. 内部端点公网不可达，仅服务身份可访问（与 `ADR-012` 网络边界一致）。
4. 契约 `securitySchemes.serviceAuth` 描述与 Agent Spec §16.1 实现一致，跨 Tenant 或越权 Tool 请求在认证后仍被业务授权拒绝。
