# P016-B04 11.b 独立 Review 修复与 M4/M5 验收补齐证据摘要

> 2026-10-09 | 分支 `codex/p016-b04-11b-knowledge-search`
> 本文是实施证据的**可跟踪摘要**（完整 evidence 文件按项目惯例在被忽略的 `evidence/` 目录留存）；
> 不含真实密码、Token、Cookie、原始检索词或原始日志。视觉验收由负责人手工执行，本文仅提供验收准备。

## 1. 里程碑与 Commit 对应

| Commit | 内容 | 里程碑 |
|---|---|---|
| `d4add87` | 设计基线、M0 技术收口与编码授权记录 | M0 |
| `987bde7` | Java 后端查询/错误/日志（针对性测试 61/61） | M2 |
| `6ca63b0` | Vue 前端搜索接线与行为测试（Web 275/275） | M3 |
| `0f9723f` | M4/M5 进度记录 | M4/M5 |
| `1c6043f` | **Review 缺陷修复 DEFECT-01/02**（行为测试 15/15、Web 全量 281/281） | 本轮 P0 |
| （待提交） | M4/M5 补齐验收记录 | 本轮 P0/P1 |

## 2. Review 缺陷修复（P0）

### DEFECT-01 搜索失败后旧结果残留（`apps/web/src/admin/knowledge/knowledgeSearch.ts`、`KnowledgeBasePage.vue`）

- 修复：`load()` 在新请求开始即清空 `items/total/statsLoaded`；失败保持空列表 + `error` 态，不回退旧结果；新增 `listState` 四态互斥（loading/error/empty/ready），表格仅 success 态渲染；请求序号迟到保护保持。
- 测试：新增 3 项运行时行为测试（成功→改条件→失败不显旧数据；旧请求迟到成功不覆盖失败态；失败→重试→恢复 success）。定向 15/15，Web 全量 **281/281**。

### DEFECT-02 “未分类”占位误作查询分类（同上两文件）

- 修复：null/空分类归并为占位“未分类”标签（`selectable=false`，按钮 disabled + 防御性拦截）；数据库真实字符串“未分类”独立分组、可点击、与占位分开计数；仅真实非空分类字符串可触发精确筛选。不新增全库分类接口（Child Spec 边界保持）。
- 测试：新增 3 项（占位归并不可点；真实“未分类”与 NULL 分开计数可点；点击占位不发请求、真实分类精确筛选）。

## 3. M4 完整构建与门禁（P0）

| 门禁 | 结果 |
|---|---|
| Java 完整 Maven 构建 | **BUILD SUCCESS**（`mvnw verify` 全链路 ALL CHECKS PASSED） |
| Java 测试 | **948/948**，0 failure/error/skip |
| Web | **281/281**（41 文件，含缺陷行为测试 15）、typecheck/lint（0 error）/build 通过 |
| miniapp | verify 内通过 |
| OpenAPI / Client | 0 errors / 68 warnings；`check:client` EXIT=0 |
| Python | ruff / `mypy src` / pytest 130 全绿 |
| `verify:security` | **本地未执行：osv-scanner v2.5.0 与 gitleaks v8.30.1 不在环境（GitHub releases 不可达，无法安装）→ 待 GitHub CI 验证**（不伪称通过）。本轮依赖文件零变更（package-lock/pom/uv.lock 无 diff）。 |

JAR 文件锁说明：本轮执行时负责人 8080 服务已停止，无文件锁，完整构建直接通过（未使用独立构建目录）。

## 4. M5 真实运行验收（P1，Nginx → Java → PostgreSQL 链路）

受控隔离环境：一次性 PostgreSQL 容器（挂载 `infra/compose/pg-init` 初始化）+ fat jar 应用（JDK 17，8083）+ 隔离 Nginx 容器（8888，挂载与生产同源的 `nginx.conf` 仅改 `proxy_pass`，D15 `property_safe` 日志格式原样）。**取证后已清理；常驻演示库与负责人服务零接触。**

| 验证项 | 结果 |
|---|---|
| 功能探针（登录/联合筛选/选择率/转义/分页/固定 400×7/隐私/instance） | **23/23 PASS**（经 Nginx） |
| Session 认证与角色矩阵 | **6/6**：ROLE-001/002/003 列表 200；ROLE-004 403；匿名 401 |
| Tenant/Community 隔离 | 跨社区/跨租户同词文章不混入（探针含断言） |
| 400 安全响应 | 固定 `VALIDATION_FAILED` + “知识列表查询参数无效”，无 rejectedValue/查询词；instance 无 query |
| 500 注入（重命名表触发业务 SQL 错误） | 固定“服务内部错误”500；Java 日志仅 `未处理异常（知识列表，已脱敏）：uri=… cause=异常类名`（无堆栈/SQL/参数） |
| 503 故障恢复 | 停库→503 `SERVICE_UNAVAILABLE` 安全响应；恢复→200 |
| Java 日志脱敏探针 | 合成敏感词（含 `%`/`_`/反斜杠）请求后，应用日志原词 **0 次**、query 串 **0 次** |
| **Nginx access log** | `property_safe` 格式（`method/path/status/duration/request_id`）；原词 **0 次**、`keyword=` query 串 **0 次**、无 Referer 字段 |

## 5. 性能验证（P1，冻结负载完整时长）

- 负载：500 / 5,000 篇、正文 p50≈2KiB/p95≈16KiB、20 分类、60/30/10 状态分布（合成种子数据）。
- 工具：k6 不可用（GitHub releases 不可达），沿用 Node 等口径并发压测（`node:http` keep-alive，连接复用数=并发数）；**预热 30s + 采样 120s 与冻结基准一致**（本轮不缩短）；每场景独立 P50/P95/P99/状态分布；5/20 并发。
- 链路口径：P95 直连应用 8083（与上轮 P95 口径一致）；Nginx→Java 链路的功能/安全验收见 §4（全绿）。声明：Docker Desktop 的 `host.docker.internal` 转发在持续高并发下会产生 502 环境噪声（实测复现），属宿主网关转发限制而非服务端性能，故 P95 不经该转发路径。
- P95 结果（完整时长实测）：

| 场景 | 500 档 5并发 P95 | 500 档 20并发 P95 | 5,000 档 5并发 P95 | 5,000 档 20并发 P95 |
|---|---|---|---|---|
| 无词分页 | 15.90ms | 58.32ms | 19.19ms | 57.17ms |
| 1% 稀缺词 | 56.71ms | 84.91ms | 198.26ms | **569.84ms** |
| 10% 中频词 | 49.18ms | 98.14ms | 190.10ms | 505.65ms |
| 全量词（最重） | 31.13ms | 75.83ms | 169.54ms | 441.31ms |
| 组合筛选 | 36.30ms | 92.75ms | 73.78ms | 174.39ms |
| 深翻页 offset 深处 | 11.30ms | 57.35ms | 20.93ms | 59.77ms |

两档全场景 24 轮状态分布均为 `{"200": n}` **零错误**，样本 3,377～67,166/场景；**最大 P95 569.84ms（5,000 档 20 并发 1% 稀缺词）< 1s 门槛，全部达标**。（注：该场景最大单请求 1,133ms 为个别长尾，P95 达标；长尾来自 20 并发下 5,000 行×双列 ILIKE 的排队，无索引可加的既定边界内。）

- 门槛：NFR-PERF-002 服务端 P95 ≤ 1s。工具差异如实声明：Node 实现与 k6 非完全等价，请求场景/并发/P95 计算规则一致；结果供技术判定，k6 原生复测可在工具可用后补做。
- EXPLAIN（隔离库实测，两档）：组合筛选 1.83ms（500 档）/14.61ms（5,000 档）；全量词 count 56.81ms（5,000 档）；Seq Scan + top-N heapsort（`updated_at DESC, id`），无需索引。

## 6. 负责人手工页面视觉验收准备

**（本节仅准备，不执行视觉验收；ZCode 不标记视觉验收结果）**

### 6.1 启动方式

```bash
# 前置：数据库（常驻 compose 服务 property-agent-db 已在运行）
cd apps/server
D:/JAVA/JDK_17/bin/java -jar target/server-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
# 前端开发服务（另开终端）
npm run dev:web
```

- 页面地址：管理端知识库 `http://localhost:5173/admin/knowledge`（dev server 端口以实际输出为准；生产形态经 Nginx 80 同源访问）。
- 后端 API：`http://localhost:8080`（或经 Nginx `http://localhost`）。

### 6.2 测试账号（密码不在本文件记录，沿用项目本地种子口令/测试夹具惯例）

| 账号 | 角色 | 预期 |
|---|---|---|
| `seed-admin` | ROLE-001 | 可搜索/筛选/管理操作；**可见“热门分析暂不可用”区域** |
| `iso-agent` | ROLE-002 | 可搜索/筛选；**无分析区域、无写操作按钮** |
| `iso-staff` | ROLE-003 | 同 ROLE-002 |
| `iso-repair` | ROLE-004 | 知识列表 403（负向） |

（`iso-*` 三个账号为 M5 验收时创建的测试账号，位于隔离库；负责人本地库若无，可按 `SecurityIsolationIntegrationTest` 夹具方式创建或仅用 seed-admin + 检查 canManage 分支。）

### 6.3 功能与视觉检查清单（负责人手工）

| # | 检查项 | 预期 |
|---|---|---|
| 1 | 关键词输入（标题/正文）+ 回车/搜索 | 字面匹配、大小写不敏感；含 `%`/`_`/反斜杠按字面搜索 |
| 2 | 分类精确输入 + 清空 | 精确匹配；清空省略过滤并回第一页 |
| 3 | 本页分类建议 | 显示当前页分类；**“未分类”占位灰显不可点**；真实分类点击回第一页精确筛选 |
| 4 | 状态筛选 + 分页 | 组合生效；翻页保留条件；超 total 空页保留真实 total |
| 5 | 加载/空/错误/重试 | 四态清晰互斥；**失败后不显示旧结果**；重试保留输入 |
| 6 | ROLE-001 热门分析区 | 显示“热门分析暂不可用：来源引用完整性尚未核实”（不暗示零样本、无假数字） |
| 7 | ROLE-002/003 页面 | 无分析区、无新建/编辑/发布/停用按钮 |
| 8 | 布局/间距/颜色/字体/按钮/弹窗/提示 | 符合 design-system 与现有原型风格；响应式 1100px/700px 断点正常 |

### 6.4 本轮新增/修改的前端区域

| 文件 | 区域 |
|---|---|
| `apps/web/src/admin/knowledge/knowledgeSearch.ts` | 行为模块（四态、分类建议 selectable、迟到保护） |
| `apps/web/src/admin/knowledge/KnowledgeBasePage.vue` | 筛选工具条（keyword/分类输入、搜索/清空按钮）、分类建议按钮（disabled 态）、列表四态（loading/error+重试/empty/表格）、热门分析 aside（canManage） |
| 新样式类 | `keyword-input`、`category-input`、`category-suggestion`（含 `:disabled`）、`list-state` |

### 6.5 已知限制与人工关注点

- 命中率面板已按 B01 移除；热门分析为 unavailable 占位（无数据）。
- “未分类”占位不可筛选是预期行为（NULL 不可用 category 查询）；如需按未分类过滤属新需求。
- 分类建议仅来自当前页（非全库候选，Child Spec 边界）。
- 本轮视觉未由自动化工具检查（按本轮授权明确禁止浏览器自动化）。

## 7. 已知风险与未验收事项

1. `verify:security` 待 GitHub CI 验证（本地工具缺失）。
2. k6 原生 P95 未跑（工具不可达）；Node 等口径完整时长数据见 §5。
3. ~~页面视觉/功能验收待负责人手工执行~~ **已通过：2026-10-09 负责人（李彬）手工页面视觉/功能验收确认通过**（§6.3 清单范围）。
4. Agent `searchPublished` 反斜杠转义技术债保持未修（授权范围外）。
5. ROLE-005（业主）403 负向由 `SecurityIsolationIntegrationTest` 覆盖，真实 HTTP 链路未含业主账号（隔离库无业主种子）。

## 8. Remaining Blocking 与 PR 建议

- 技术门禁：无 Blocking（§3/§4 全绿；§5 数据见表格；CI 安全扫描待流水线确认）。
- 流程门禁：**负责人手工页面视觉/功能验收已于 2026-10-09 通过**。
- 剩余决策（负责人）：是否进入 M6 收口与最终 PR 流程——按授权边界，M6/Push/PR 不自动执行。
