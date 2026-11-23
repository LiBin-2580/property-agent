# 双节点 JDBC 会话滚动验证

运行器用两个实际 Spring Boot JAR 共享同一个一次性 PostgreSQL 18.4。第一个节点完成管理员、财务员工和业主的 HTTP 登录后保持在线，再启动第二个节点。运行期间仅访问回环地址，使用合成账号，不启动 Agent Runtime 或调用模型。

## 复现

需要 Python 3.11+、Java 17、指向本机 Docker 引擎的 context，以及本机已有的 `postgres:18.4` 镜像。把基线 `5e60b59` 与修复版 JAR 放到 `temp/session-rollout/` 下，使用新的报告目录。

```powershell
python -B tests/session_rollout/run.py --label old-old --first-jar temp/session-rollout/baseline.jar --second-jar temp/session-rollout/baseline.jar --output temp/session-rollout/red
python -B tests/session_rollout/run.py --label fixed-fixed --first-jar temp/session-rollout/fixed.jar --second-jar temp/session-rollout/fixed.jar --output temp/session-rollout/fixed-fixed
python -B tests/session_rollout/run.py --label old-fixed --first-jar temp/session-rollout/baseline.jar --second-jar temp/session-rollout/fixed.jar --output temp/session-rollout/old-fixed
```

若另用 `4e8d818` 编译第一个 JAR，可按同样命令传入该旧包。该组从 V43 建库并签发会话，再由第二个节点运行 V44～V47。报告目录中的节点日志可核对实际迁移。

`report.json` 记录两个 JAR 的 SHA-256、第一个节点在启动窗口中的健康采样、两端 HTTP 状态和 JDBC 行校验结果。每组在进程内保留同一个原始 Cookie，并将其会话 ID 与数据库中的行及安全上下文关联。报告和控制台不输出 Cookie、会话 ID 或密码。节点日志随隔离报告存放。

- **old-old** 应退出 1。第二个旧节点启动时全局删除会话，旧 Cookie 在两端均返回 401，原 JDBC 行消失。运行器仍继续验证新登录、指定会话过期、跨节点登出和停用。
- **fixed-fixed、old-fixed** 应退出 0。原 Cookie 和在新节点建立的 Cookie 均可在两个节点读取同一身份，并命中原 JDBC 行。
- 在两端验明目标登录状态后，仅让一条合成会话在数据库中超期。旧 Cookie 在两端均应返回 401，有效同账号会话应继续可用。
- 使用仍有效的目标 Cookie 和 CSRF 令牌向第二个节点发送真实登出。应返回 204，目标行应删除，原 Cookie 在两个节点都返回 401，同账号对照会话应继续可用。
- 管理员在第二个节点停用另一个已登录的合成账号。应返回 204，目标会话行应删除，原 Cookie 在两端均返回 401。管理员及独立对照员工的会话保持可用。

## 回滚边界

保留已经在线的旧节点并切入修复版可以保住现有登录。如果原 JAR 通过了启动时的数据库检查并执行旧清理逻辑，会再次删除共享库中的现有会话，包括修复版签发的会话。回滚到该 JAR 若涉及重新启动，须考虑数据库兼容性和用户重新登录。
