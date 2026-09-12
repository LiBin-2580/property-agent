# P010 Runtime 凭据与就绪边界修复

- 日期：2026-09-12。
- 基线：777d805；代码提交：2915f66。
- 状态：已实现并完成自动验证；独立 Review 已 Approved。不是人工 UAT，不沿用上一轮 Approved。

## 缺陷与根因

1. P1：Runtime 配置持有 migration_dsn，并强制 agent_role 同时配置迁移连接；高权限单连接却可绕过限制。
2. P1：Checkpoint setup 失败后仍启动，healthz 固定 200；实际持久化读取会抛异常。
3. P2：start-dev 仅按端口判断就绪，HTTP 503、超时或不正确健康内容仍可能退出成功。

修复前最小测试实际复现：未初始化 healthz=200、故障 healthz=200、迁移凭据进入 Runtime 环境，共 3 个测试失败。

## 修复

- 新增独立 checkpoints.bootstrap 初始化命令；以 migration_role 建表和授权后退出。失败返回非零退出码，输出固定错误，不暴露 DSN。
- CheckpointConfig 删除迁移配置，只允许 agent_role/agent_runtime，拒绝高权限用户、业务库及覆盖会话选项；服务连接不运行 DDL。
- 启动器创建 Runtime 子进程之前移除迁移、业务库和不属于运行白名单的项目环境变量；IDE 默认只加载 agent-runtime/.env 白名单，不读项目根 .env。
- 服务 setup 只有在连接和存储验证全部通过后才设置可用状态；故障关闭连接。健康检查校验角色、Schema 版本、表和每项必要 DML 权限。
- /livez 只表明存活；/healthz 不可用返回 503；依赖 Checkpoint 的 Runtime HTTP 请求在不可用时拒绝为 503。
- start-dev 使用 HTTP 200 + JSON status 门禁，支持 Java 健康响应的 UTF-8 字节数组；超时或失败抛异常、返回非零。

本地同一 Windows 用户仍可读取工作区文件，环境过滤不等于 OS 沙箱。生产应使用独立初始化作业、分离 Secret/文件挂载和运行身份，禁止把根 .env 挂到 Runtime。

## 验证

以下 Python 命令在 agent-runtime 目录使用现有 .venv 执行：

- `.venv/Scripts/python.exe -m pytest -q`：首轮 122/122 通过；后续 Saver 实连接修复增加 1 个回归，最终结果见下节。
- `.venv/Scripts/python.exe -m ruff check src tests scripts`：通过。
- `.venv/Scripts/python.exe -m mypy src`：52 个源文件通过。
- `.venv/Scripts/python.exe scripts/checkpoint_smoke.py`：通过。使用本机已缓存 postgres:18.4、--pull never、独立临时容器/tmpfs，无项目 volume。
  - 空 Schema 初始化前不能就绪。
  - 独立初始化、重复初始化及 Checkpoint 数据保留成功。
  - agent_role 写入、读取、关闭连接后重新恢复成功。
  - agent_role 无 Schema CREATE，无法连接 property_app。
  - 真正停止测试数据库后，healthz 与 Runtime HTTP 请求均返回 503。
- 仓库根 `./scripts/test-start-dev-health.ps1`：健康字符串/字节数组、503、错误状态、无效 JSON、超时、子进程非零退出码全部通过。
- 仓库根 `./start-dev.ps1`：独立初始化成功，Java/Runtime HTTP 健康通过，最终退出码 0；没有拉取镜像。
- 首次脚本实跑发现 Java 健康内容为 Byte[]，导致误判且非零退出；已加入 UTF-8 解码与回归测试，最终同命令通过。
- `git diff --check`：通过。

Java/Web 业务与 OpenAPI/Client 未改，不重复原基线的 Java 693/Web 95 门禁；本轮不声称重新执行。未执行人工浏览器 UAT、真实模型业务回归、录屏或签字。

## 后续

本轮独立复审 Approved（0 Blocking/P1/P2），确认凭据分离、Saver 实连接探测、锁释放与退出码变异测试均通过。接下来核查 M5/M6/M7 跨模块联动，再按 TEST-UAT-001 继续人工验收；P009/P010 继续 Active，M9 未启动。

## 第二轮审查修复：实际连接与退出码测试

- 第二轮 Not Approved：1 P1（新探针连接正常掩盖持久化连接已断开）、1 P2（测试自己抛错导致退出码断言假通过）。
- 修复前：新增单元用例失败；临时 PostgreSQL 中仅终止 Saver backend 后，healthz 仍为 200，实连接读取报 AdminShutdown。
- 修复：is_ready 在 Saver 自身锁保护下对实际连接执行 SELECT 1，获取锁最多等待 1 秒，故障返回不可用并释放锁；保留数据库角色、Schema 版本和权限验证。
- 临时数据库实跑：只终止 Saver 连接时 healthz/Runtime 请求均 503；显式关闭并重建连接后恢复 200，原 Checkpoint 保留。随后停止整个测试数据库仍返回 503。
- 退出码测试：子进程意外正常返回时退出 0，让父进程判为失败；删除强制抛错。正常测试退出 0；使用 -NoopGuard 把被测检查替换为空实现后，完整测试退出 1。
- 最终自动检查：Python 123/123，ruff、mypy（52 源文件）通过；start-dev 实跑 HTTP/JSON 就绪通过且退出 0；git diff --check 通过。Java/Web 未改，未重复其全量门禁。
- 本节已完成实现与自动验证，独立复审已 Approved；代码已提交为 2915f66；未 push，没有人工 UAT 结论。

## 最终复审

2026-09-12：独立复审 Approved，0 Blocking/P1/P2。补验锁被占用时有界返回不可用、不释放其他持有者的锁，正常探测后正确释放锁。未重复已通过的全量门禁。本结论仅覆盖 Runtime 专项修复，不能代替人工 UAT。
