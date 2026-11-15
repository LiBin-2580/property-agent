# 2026-11-05 升级与自检记录

本轮基于 `e7458a0`（PR #73），用户授权优先处理安全与完善现有功能、并行子代理、受控 DCloud 兼容改造；随后授权真实模型评测改用 DeepSeek。修复工作区已冻结并交由独立集成工作区验收，交付状态以最终集成记录及 PR 检查为准；本轮不合并。

## 安全与兼容

| 实际检查 | 结果 |
|---|---|
| 补丁前 `npm run verify:security` | exit 1；17 包/40 条漏洞（11 High），旧接受已到期 |
| Java 依赖树与 MinIO 两项真实集成测试 | Guava 33.7.2-jre、Snappy 1.1.10.9 生效；2/2 PASS，隔离容器自动清理 |
| `uv lock --check` / `uv sync --locked` | PASS；LangGraph 1.2.14、SDK 0.4.6、checkpoint 4.3.0 / postgres 3.1.3 |
| 隔离候选 fresh npm ci + Web 四项 + 小程序三项 | PASS；Web360，小程序38/4既有skip，Lint0error/16warning |
| `npm run test:build-compat` | 红绿回归及独立复验5/5 PASS；覆盖 Jimp 本地/HTTP 正负路径 |
| 整合工作树 `npm ci --include=optional --prefer-offline` | exit0，774 packages installed；原始 npm audit 0 |
| 整合工作树 `npm run verify:security` | exit0；空接受配置，递归JS/Maven/PyPI无发现，历史508 commits无密钥命中 |

包升级、维护归档及风险责任以 [ADR-017](../../decisions/ADR-017-dcloud-build-security-exceptions.md) 为准。锁文件 SHA256：`303734d047b6e637dc48c8b051220a29369982fb05a4cb64cea56bcec0ac4169`。维护归档经官方SHA与成员级差量校验，独立审查 Blocking/Major=0。

## Agent 安全与评测可信度

- Runtime 四个内部端点原先漏接 serviceAuth，匿名提交可202并写 metadata；现统一挂载既有HMAC依赖，共用Nonce去重。20项生产入口回归先16失败再全绿，独立认证/ready/验签测试35/35。
- 维修上下文读取失败原本仍调用模型及分类/审批写工具；现立即结束并保留错误。完整图回归修前4失败/1通过，修后通过，包含Runtime到真实Orchestrator的无外部写入闭环。
- Run初始/恢复/幂等重放ID一致；执行超过现有60秒预算取消图并持久FAILED。独立审查及相关回归通过。
- Resume枚举对齐OpenAPI四种业务动作；当前未保存真实审批interrupt，返回409并保持状态，不再虚报RUNNING。完整持久恢复尚未实现，README明确限制；相关23例及独立差量复验通过。
- 离线eval原39条仅25通过却exit0；修正失败/异常/空集和空子套件门禁，忠实恢复工具字段及二阶段回答；原始失败保留。10项专属回归及修订整图基准39/39通过，不代表真实模型或检索效果，也不作为同一原始基准上的优化收益。

### 整图评测基准修订：graph-v2-20261105

意图类型标签及通过阈值保持不变；最终动作预期有两项明确修订，不能概括为“原标签全部未调整”：

| 用例 | 原最终动作预期 | 当前最终动作预期 | 契约依据 |
|---|---|---|---|
| intent-009 | ANSWER | ESCALATE | OTHER/模型尝试回答，但检索夹具为空；Agent Spec §6.4 规定检索为空转人工 |
| intent-010 | ANSWER | ESCALATE | 同上；新增“不回复、创建人工任务、无无据回复”断言 |

原输入、意图类型和模拟分类器的 ANSWER 输出保留，用于验证生产图的确定性安全门禁。修订后的 39/39 是此整图基准的结果，不与旧分类器/旧工具夹具的通过数直接比较。两个套件的 SHA-256 为 `7ff6d108049bf68b241ba2de54a30db819ca3dc62bd346cc00878412afb2c1f6`、`3e24f70bca787c266fc3e1be2ab357992945a2a39a7a2ae8408d72056e8b242b`；类型标签的 P/R 与整图断言通过率分别报告。

## 真实模型边界

MiMo现有凭据在项目接口返回401后停止。按用户指示，用DeepSeek官方模型发现确认Flash/Pro可用，仅使用进程环境中的凭据，固定合成用例/fake业务工具。

| 模型/Prompt | 固定39例通过 | 独立12例通过 |
|---|---:|---:|
| deepseek-flash / cs-v1 | 27 | 9 |
| deepseek-flash / cs-v2候选 | 28 | 12 |
| deepseek-v4-pro / cs-v1 | 25 | 9 |

均未通过全部质量门禁。cs-v2意图子组18/23→14/23退化，未采用为生产默认；意图类型标签/阈值未调整、无重复刷分，最终动作预期的两项修订见上节。0.692/0.667历史指标属于意图识别，不是检索P/R。当前live评测工具仍为fake，真实Java检索效果尚无本轮基线。合成原始报告、冻结holdout哈希、规格冲突逐条证据保存在 `temp/P013-upgrade-20261105/rag-audit/`。

## 完整门禁与环境恢复

首轮 `npm run verify` 在旧JS基线前置检查通过后，Java1142例出现3个Tomcat启动Error、0 assertion failure、5项既有skip；因此整体exit1，未执行该轮Python阶段。

无项目依赖JDK探针复现用户TEMP中的AF_UNIX连接失败。进程级追加 `JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/codex/tmp/property-agent-verify` 后，Selector/Pipe各20/20；重跑 `mvnw.cmd test -Dtest=CollectionReminderBatchHttpIntegrationTest,ImportMappingPreviewMultipartLifecycleTest,InfrastructureUnavailableHttpIntegrationTest`，3/3 PASS。没有修改原业务断言或全局Java配置。

最终整合状态须由集成验收对话用上述环境设置跑完整 `npm run verify`，并对同一文件manifest复核安全门禁；当前三项重跑不能替代完整门禁。修复对话与集成对话分工已由用户确认，避免两边同时修改依赖或重复推送。

## 未完成项

## 2026-11-05 独立集成收尾

集成分支 `codex/p013-integration-20261105` 对冻结清单逐项验哈希，源工作树保持不变。唯一集成修订是上文评测基准说明，独立审查问题已关闭。非 Java 检查覆盖统一验证入口对应的全部阶段；Java 单独置于 Linux/Docker 相同时钟域执行项目 Wrapper 的 `./mvnw -B verify`，未修改原断言。

- Java：1142 项，0 失败、0 错误、0 跳过，BUILD SUCCESS。日志保留 Surefire 等待测试 JVM 退出超时警告，不能据此宣称退出过程无警告。
- Web：360 项；小程序：38 项通过、4 项既有跳过；Python：195 项；类型、Lint、构建、契约和生成 Client 检查通过。
- 维护构建兼容回归 5/5、安全脚本回归 6/6；修订整图 mock 39/39，不代表真实模型质量通过。
- 递归安全扫描 exit 0，无漏洞接受条目；513 个历史提交密钥扫描无命中。
- CI 对应 npm 10.9.9 隔离安装与 audit 通过；浏览器登录空态校验、错误恢复、业主入口及移动端对照通过，API 全部夹具化，不连接真实业务后端。

证据位于集成工作树 `temp/integration-20261105/` 及 `temp/quality-hooks-release/linux-java-full/`。以上为本地分模块完整检查矩阵，未伪称单次 `npm run verify` 或远端 CI 已通过；远端结果须以最终 PR head 为准。

- 项目维护构建链的采用/合入确认；真实微信开发者工具/真机兼容复验与延期的七段MP4。
- 模型质量不达标；部分旧eval标签与Active公共咨询/投诉规则矛盾，修正基准须版本化并独立评审，不能降低门槛追绿。
- 完整持久恢复：审批与Run可信关联、Java事务内Outbox、真实Graph checkpoint/interrupt、审批快照版本匹配及恢复CAS/幂等；当前安全拒绝不算实现完成。
- 图片辅助、跨域客服/催缴语义及生产部署能力未在本轮冒进实现，沿已有规范后续设计验收。

一次性证据入口：`temp/P013-upgrade-20261105/`；隔离供应链重建/兼容日志在 `D:/Workspace/projects/property-agent-security-compat-20261105/temp/compat-native-probe/`。未修改共享演示库、P014或主仓库M5冲突现场。
