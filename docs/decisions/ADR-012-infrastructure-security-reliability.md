---
title: 确认 V1 部署、文件、安全与恢复基线
decision_id: ADR-012
status: Active
date: 2026-08-06
owners:
  - 项目负责人
reviewers:
  - 纵向业务负责人
supersedes: null
superseded_by: null
related_documents:
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/04-domain-model.md
  - docs/05-system-design.md
  - docs/decisions/ADR-005-no-redis-v1.md
  - docs/decisions/ADR-009-postgresql-multitenancy.md
  - docs/decisions/ADR-010-outbox-internal-http.md
---

# ADR-012 确认 V1 部署、文件、安全与恢复基线

## 问题

V1 的运行单元和技术栈已经确定，但比赛部署拓扑、文件限制、恢复目标和浏览器认证机制仍会直接影响网络边界、对象存储、API 契约、数据库结构与安全测试。继续悬而不决会让 OpenAPI 和后续实现各自猜一套。

## 最终决定

1. 比赛环境采用单台 Linux VM 与 Docker Compose，运行 Nginx、Vue 静态资源、Java API、Java Worker、Python Agent Runtime 和 PostgreSQL。Nginx 是唯一公网入口，PostgreSQL、Agent Runtime 和内部 Tool API 不直接暴露公网。
2. PostgreSQL 在比赛环境与应用同机部署，但使用独立数据库角色、持久卷和备份路径；进入真实试点前重新评估托管数据库、独立故障域与高可用方案。
3. 业务文件存入私有 S3-compatible 对象存储，不允许公开读。云厂商、地域、域名、TLS 证书和具体对象存储提供商属于交付配置，在 Delivery Plan 中冻结，不属于 System Design 架构 Blocking。
4. 报修图片只允许 JPEG、PNG、WebP，单文件不超过 10 MiB，单次最多 9 张；Excel 导入只允许 `.xlsx`，单文件不超过 10 MiB。前端提示不能替代服务端对扩展名、声明类型、文件头、大小、数量和对象权限的校验。
5. 对象 Key 由服务端生成，原文件名仅保存为元数据；下载前必须进行对象级授权，再返回短时效预签名 URL 或由 API 流式输出。上传内容不在服务器执行。
6. 比赛环境恢复目标为 `RPO ≤ 24 小时`、`RTO ≤ 4 小时`。PostgreSQL 和对象存储元数据每日自动备份，交付前至少完成一次从备份恢复的演练并记录实际耗时与结果。
7. 浏览器认证采用同源服务端 Session。Session 持久化到 PostgreSQL `property_app`，浏览器只保存 `Secure`、`HttpOnly`、`SameSite=Lax` Cookie，不在前端持久化 JWT，也不把 Tenant、角色或业务权限写入 Cookie。
8. 所有状态修改接口启用 CSRF 防护。登录成功后由服务端建立 Tenant、Community、账号状态和角色上下文；账号停用、密码重置或安全事件发生时可以撤销相关 Session。
9. 内部账号与业主账号使用不同登录端点和 Principal 类型；维修人员仍属于内部账号体系。前端路由守卫只负责交互，Java API 必须重新校验 Session、对象归属、角色、状态和字段权限。

## 选择理由

- 单机 Compose 符合双人团队、比赛容量和交付周期，同时保留将 API、Worker、Agent Runtime、数据库和对象存储分别扩出的边界。
- 同源 Session 避开浏览器长期 Token 泄露、跨域 Cookie 和刷新 Token 生命周期的额外复杂度，PostgreSQL 也已是必需基础设施。
- 私有对象存储把二进制文件从业务数据库和容器本地盘中分离，便于授权下载、备份和后续替换服务商。
- 明确文件上限后，前端、API、Nginx、对象存储和安全测试可以使用同一标准。
- RPO/RTO 与恢复演练把“有备份”变成可验证的恢复能力，而不是一张心理安慰券。

## 代价与后果

- 单机比赛环境仍有整机故障域，不宣称高可用；真实试点前必须重新进行容量、安全和故障域评审。
- PostgreSQL Session 会增加数据库读写，只有实际压测证明瓶颈后才能按 `ADR-005` 重新评估 Redis。
- 图片与 Excel 校验需要异步清理孤儿对象，并对伪造类型、超限、越权下载和恶意内容进行安全测试。
- 每日备份最多允许丢失 24 小时数据；如试点或合同要求更低 RPO/RTO，必须创建新 ADR 并调整拓扑和备份频率。
- 精确 Cookie 名称、Session 时长、CSRF Header、备份工具、保留周期和供应商配置在 API Contract、Quality Spec 与 Delivery Plan 中冻结。

## 验证条件

1. 公网扫描只能访问 Nginx 暴露的 HTTPS 入口；数据库、Agent Runtime 和 Tool API 均不可从公网直连。
2. 越权对象、伪造扩展名或文件头、超大小、超数量和非 `.xlsx` 导入全部被服务端拒绝并记录安全事件。
3. Cookie 不可被 JavaScript 读取，状态修改缺少或使用错误 CSRF Token 时被拒绝；账号停用后已有 Session 失效。
4. 跨 Tenant、错误角色、错误状态和错误对象版本的请求，即使绕过前端路由也被 Java API 拒绝。
5. 从每日备份恢复 PostgreSQL 和对象存储元数据，实际数据点满足 RPO，恢复耗时满足 RTO，并保存演练记录。
