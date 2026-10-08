# P016-B04 11.b M0 技术收口证据：查询方案、错误日志边界与负载基准

> 取证时间：2026-10-08 | 环境：一次性隔离 PostgreSQL 18.4 容器（`postgres:18.4`，与 `infra/compose` 同镜像）
> 范围：M0 技术门槛取证（负责人 2026-10-08 授权 M0 技术收口）；未改任何业务代码、Migration、索引或依赖，未 Commit/Push/PR。
> 本文件是编码前技术证据，不是功能/性能验收结果；实际功能、性能与页面验收属实施后 M4/M5 门槛。

## 1. 环境与取证边界

- 一次性隔离容器 `p016b04-11b-sql-forensics`（端口 5439，独立数据目录），取证完成后销毁；**常驻演示库 `property-agent-db` 全程零接触**。
- 最小 Schema 按 V9 `knowledge_article` 语义建模（tenant/community/knowledge_article、`ENABLE + FORCE ROW LEVEL SECURITY`、双域 RLS Policy 与生产 DDL 一致），另建 `application_role`（`rolsuper=f`、`rolbypassrls=f`，与 System Design §7.2 应用角色属性一致）。
- 数据全部为合成探针（`100%`、`a_b`、`back\slash`、`tail\`、`50%_off\promo` 等），无真实检索词、无业务数据。
- 本轮未运行 Java/Web/Python 测试与真实 HTTP；Java 层证据为源码级事实（文件:行号），运行验证属实施后 M2/M5。

## 2. 查询方案取证

### 2.1 共同筛选谓词（keyword/category/status + 双域）

冻结的参数化查询形状（count 与 page 共用同一 WHERE 构造器，page 追加排序与 LIMIT/OFFSET）：

```sql
-- page（count 同谓词去掉 ORDER BY/LIMIT/OFFSET）
SELECT id, title, content, category, status, version,
       published_at, published_by, created_at, updated_at
FROM knowledge_article
WHERE tenant_id = ?                 -- 可信上下文 tenantId（显式）
  AND community_id = ?              -- 可信上下文 communityId（显式，防御纵深）
  AND status = ?                    -- 显式状态：? = DRAFT/PUBLISHED/DISABLED
                                    -- 省略 status 时：status IN ('DRAFT','PUBLISHED')
  AND category = ?                  -- 显式分类精确匹配（可为空字符串；null 表示不加该条件）
  AND (   title   ILIKE ? ESCAPE '\'   -- keyword 转义后 pattern
       OR content ILIKE ? ESCAPE '\')
ORDER BY updated_at DESC, id ASC
LIMIT ? OFFSET ?;
```

谓词语义（2026-10-08 批准值，契约 `listKnowledgeArticles`）：标题/正文 OR 在括号内，status/category/双域 AND；过滤先于 LIMIT/OFFSET；count/page 共谓词。

取证结果（application_role + 事务局部 GUC=T1/C1，数据含跨社区/跨租户相似文章）：

| 断言 | 输入 | 结果 |
|---|---|---|
| 组合过滤命中 | keyword=`缴费` AND category=`财务` AND status=`PUBLISHED` | 命中 1 行（`普通缴费说明`），count=1 与 items 一致 ✓ |
| 未知分类语义 | category=`不存在分类` | 0 行（契约 200/total=0/items=[]）✓ |
| 转义+分类组合 | keyword=`tail\`（含尾部反斜杠）AND category=`测试` | 精确命中 `尾部反斜杠 tail\` 1 行 ✓ |
| 双域隔离 | 同 keyword=`缴费` 在 T1/C2、T2/C1 | 各命中自己的 1 行，互相不可见 ✓ |

### 2.2 LIKE 字面子串与 `%`/`_`/反斜杠转义（PostgreSQL ESCAPE + MyBatis 参数绑定）

**现状缺口确认**（`KnowledgeArticleRepositoryImpl.java:93`，Agent `searchPublished` 现状转义法）：`keyword.replace("%", "\%").replace("_", "\_")` —— 反斜杠本身不转义，pattern 含 `\x` 时被 LIKE 解释为转义 `x`，语义破坏。

取证对比（同一数据集，pattern 按两种转义策略生成后绑定；期望=命中含该字面的行）：

| keyword | 现状转义 pattern | 现状结果 | 拟改进 pattern | 拟改进结果 |
|---|---|---|---|---|
| `100%` | `%100\%%` | ✓ 1 行 | `%100\%%` | ✓ 1 行 |
| `a_b` | `%a\_b%` | ✓ 1 行（仅 `a_b`，不命中 `aXb`） | `%a\_b%` | ✓ 1 行 |
| `back\slash` | `%back\slash%`（`\s`→字面 `s`） | **✗ 0 行漏报** | `%back\\slash%`（`\\`→字面 `\`） | ✓ 1 行 |
| `tail\` | `%tail\%`（`\%`→字面 `%`） | **✗ 0 行漏报** | `%tail\\%` | ✓ 1 行 |
| `50%_off\promo` | `%50\%\_off\promo%`（`\p`→字面 `p`） | **✗ 0 行漏报** | `%50\%\_off\\promo%` | ✓ 1 行 |

**结论**：现状转义法在 keyword 含反斜杠时确定性漏报；keyword 不含反斜杠时正确。拟改进转义法（先转义反斜杠本身，再转义 `%`/`_`，配合显式 `ESCAPE '\'`）五组全对。

**冻结转义算法**（MyBatis `#{}` 参数绑定值，Java）：

```java
// 顺序不可换：反斜杠必须最先转义，否则二次转义
String escaped = keyword
        .replace("\\", "\\\\")   // 字面反斜杠
        .replace("%", "\\%")     // LIKE 通配符 → 字面
        .replace("_", "\\_");    // LIKE 单字符通配符 → 字面
String pattern = "%" + escaped + "%";
// SQL：title ILIKE #{pattern} ESCAPE '\' OR content ILIKE #{pattern} ESCAPE '\'
```

**PostgreSQL ESCAPE 语义最小验证**（SQL 字面量）：

| 表达式 | 结果 | 含义 |
|---|---|---|
| `'a_b' LIKE '%a\_b%' ESCAPE '\'` | t | `\_` 解释为字面 `_` |
| `'aXb' LIKE '%a\_b%' ESCAPE '\'` | f | 转义生效，`_` 不再是通配符 |
| `'a_b' LIKE '%a_b%'`（无 ESCAPE） | t | 默认转义字符即 `\`，`_` 是通配符（危险） |

**MyBatis 参数绑定语义验证**：以 `PREPARE kw_query(text)` + `EXECUTE`（等价于 JDBC `PreparedStatement.setString` 的绑定参数路径，区别于 SQL 字面量）执行拟改进 pattern，五组 keyword 全部精确命中正确行。绑定参数中的反斜杠是字面字节传输（不受 SQL 字面量 `standard_conforming_strings` 规则影响），LIKE 引擎按 `ESCAPE '\'` 统一解释——**Java 转义 + 绑定参数 + 显式 ESCAPE 三者语义闭环**。

反面验证（未转义直接绑定）：`a_b` 命中 2 行（`_` 通配符误报 `aXb`）、`back\slash` 0 行（`\s` 吞字符漏报）——不转义不可接受。

**大小写不敏感**：契约要求"大小写不敏感的字面子串匹配"，采用 `ILIKE ... ESCAPE '\'`（实测 `ILIKE '%abc%'` 命中 `ABX 与 abx` 的 `ABC/abc`）。中文无大小写概念不受影响。

### 2.3 显式 Tenant/Community 双域过滤 + FORCE RLS

- 现状缺口确认：`KnowledgeArticleRepositoryImpl.listArticles/countArticles`（:38/:53）仅有 `tenant_id` 显式条件，无 `community_id`；RLS Policy 是唯一社区边界。拟改方案补显式 `community_id` 条件（防御纵深，与 INV-001 及契约"可信双域约束"一致）。
- RLS 事实（V9:52-61，与取证 Schema 一致）：`ENABLE + FORCE ROW LEVEL SECURITY`，Policy `tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid AND community_id = NULLIF(current_setting('app.community_id', true), '')::uuid`。
- **RLS 取证必须用 application_role**：本轮曾用 postgres 超级用户跑同一查询，`title LIKE '%缴费%'` 返回 3 行（T1C2/T2C1 全可见）——超级用户默认绕过 RLS，与 RLS 是否生效无关。这正是 Child Spec"不能用 migration_role/superuser 测 RLS"的实证。

application_role 取证结果：

| 断言 | 结果 |
|---|---|
| `rolsuper=f`、`rolbypassrls=f` | ✓ 应用角色无 BYPASSRLS |
| 无 GUC 全表 count | **0 行**（FORCE RLS，INV-001）✓ |
| GUC=T1/C1 | 仅 T1C1 8 行；`缴费` 仅命中本社区 1 行（跨社区/跨租户同词文章隔离）✓ |
| GUC=T1/C2 | 仅 1 行（`跨社区 缴费说明`）✓ |
| GUC=T2/C1 | 仅 1 行（`跨租户 缴费说明`）✓ |
| 事务 COMMIT 后（GUC 失效）再查 | **0 行**（`set_config(..., true)` 事务局部性）✓ |
| 显式双域条件与 GUC 不一致 | 0 行（显式条件+RLS 双重防护）✓ |

### 2.4 稳定排序 `updated_at DESC, id ASC`

- 现状缺口确认：`listArticles` 仅 `orderByDesc(updatedAt)`（:48），同 `updated_at` 多行时次序不确定；Agent `findPublishedSearchCandidates`（:85-86）已有 `updated_at DESC, id ASC` 先例可循。
- 取证：构造 3 行相同 `updated_at`，`ORDER BY updated_at DESC, id ASC` 返回确定的 id 升序（`0001→0002→0005`）；对照组仅 `updated_at DESC` 返回不稳定次序（同组内顺序与 id 无关）。**次排序是稳定分页的必要条件**，翻页不重不漏依赖全序。

### 2.5 单连接只读 REPEATABLE_READ 与 TenantSqlInterceptor GUC 注入时序

**事务边界（拟改）**：`listKnowledgeArticles` 保持单一 `@Transactional` 方法内完成 count + page 两条 SQL（现状 `KnowledgeArticleApplicationService.java:164-172` 已是单方法单事务），显式 `isolation = Isolation.REPEATABLE_READ`、`readOnly = true`。

**现状缺口确认**：现状 `@Transactional(readOnly = true)` 未指定隔离级别，Spring 默认 `DEFAULT` → 跟随 PostgreSQL 默认 **READ COMMITTED** → count/page 两次语句间存在快照漂移。

双连接屏障取证（连接 A 开事务执行 count → 3 秒屏障 → 执行 page；屏障期间连接 B 提交 1 行新数据）：

| 隔离级别 | count | page 行数 | 判定 |
|---|---|---|---|
| **REPEATABLE READ** | 5 | 5（不含屏障新行） | ✓ total/items 同快照一致 |
| READ COMMITTED（对照） | 6 | **7**（含屏障新行） | ✗ total/items 漂移（现状行为） |

**TenantSqlInterceptor 注入时序**（`config/TenantSqlInterceptor.java`）：

1. `beforeQuery/beforeUpdate` 在**每条 SQL 执行前**于 `executor.getTransaction().getConnection()`（当前事务连接）执行 `set_config('app.tenant_id'/'app.community_id', ?, true)`——第三参数 `true` = 事务局部变量（:60-70）。
2. 仅在 `TransactionSynchronizationManager.isSynchronizationActive()`（存在活动事务）时注入（:52-54）；无事务不注入，防止 GUC 泄漏为会话级。
3. **不缓存跳过、每事务每语句重复注入**（:26-30 注释）：REQUIRES_NEW 新事务可能复用旧连接且上下文已清，重复 `set_config` 同值覆盖无害。
4. 时序闭环：`@Transactional(REPEATABLE_READ)` 开启事务 → 拿到单连接 → 第一条 SQL（count）前拦截器注入 GUC → 第二条 SQL（page）前重复注入同值 → 两条 SQL 在**同一快照**（REPEATABLE READ 首语句定快照）+ **同一 RLS 上下文**（事务局部 GUC 全程有效）下执行 → COMMIT 释放，GUC 随事务失效（§2.3 实证）。
5. 取证确认事务局部性：事务内两次查询 GUC 持续有效（§2.3 多查询同事务）；COMMIT 后立即失效（0 行）。**连接归还连接池时事务局部设置随事务结束自动失效**（ADR-009 §5），无跨事务 Session 泄漏。

**"单连接只读"的准确含义**：单请求单事务单连接（Spring `@Transactional` 保证同一事务绑定同一 JDBC 连接），count/page 共用；`readOnly=true` 仅是连接只读提示（对 PostgreSQL 设置 transaction read only），**不能替代 REPEATABLE_READ 与 GUC 证明**——READ COMMITTED 只读事务同样漂移（上表对照）。

### 2.6 不影响现有 Agent 的 PUBLISHED 检索逻辑

- Agent 检索路径：`KnowledgeSearchServiceImpl.searchPublished` → `repository.searchPublished`（`KnowledgeArticleRepositoryImpl:91-105`，精确 LIKE + 三元组自然语言回退 `findPublishedSearchCandidates:75-88`），过滤恒 `status='PUBLISHED'`（BR-008/AGENT-001）。
- 拟改方案**不修改**这两个方法与 `KnowledgeSearchServiceImpl`、Runtime nodes：管理列表新增独立查询方法（`listArticlesManaged/countArticlesManaged` 或等价命名），与 Agent 路径零共享代码。管理列表是全状态（含 DRAFT/DISABLED）的经理视图，Agent 是 PUBLISHED 检索，两者谓词天然不同，不合并。
- 回归锁定（实施后 M2/M4）：`KnowledgeSearchServiceImplTest` 全量、`KnowledgeArticleIntegrationTest` 既有 Agent 检索用例（:295/:324/:353）、Runtime grounding 测试必须原样通过；若需改动这些测试即为越界信号。
- 注意：Agent `searchPublished` 现状转义法同样存在 §2.2 的反斜杠漏报缺陷。**本轮不改它**（Out of Scope，不改 Agent 检索语义）；缺陷登记为技术债（与 07.b 遗留的 `escapeLike` 四处重复收敛同类），由后续批次统一处理。

## 3. 安全错误与日志技术方案

### 3.1 参数校验与绑定失败（status/category/offset/limit/keyword）

| 参数 | 校验规则（2026-10-08 批准） | 失败响应 |
|---|---|---|
| status | 省略→`DRAFT/PUBLISHED`；显式仅接受 `DRAFT/PUBLISHED/DISABLED`；空串/非法值 400 | 固定 400 |
| category | 省略→不加条件；空串精确匹配空串；保留大小写/首尾字符不 trim；`>64` 字符 400；null 不映射"未分类" | 固定 400 |
| keyword | trim 后字面子串；纯空白=无过滤；无长度上限（不套 Agent 200 限制） | 无失败路径 |
| offset | 默认 0，非负 int64；负数/非整数/溢出 400 | 固定 400 |
| limit | 默认 20，1～100；0/负数/>100/非整数/溢出 400 | 固定 400 |

**两条校验通道**（拟改）：

1. **业务校验**（Application Service 显式校验）：status 枚举/空串、category 长度、offset/limit 范围语义——抛 `BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "知识列表查询参数无效")`，经现有 `GlobalExceptionHandler.handleBusiness`（:37-44）输出 `code=VALIDATION_FAILED` + 固定 detail。
2. **框架绑定失败**（进不了业务代码）：`offset=abc` 的 `MethodArgumentTypeMismatchException`、`@Min/@Max` 越界的 `HandlerMethodValidationException`/`ConstraintViolationException`——在 `GlobalExceptionHandler` 增加**知识列表定向分支**（仅 GET `/api/v1/knowledge/articles` 路径），输出同一固定 400；其他 operation 保持现状响应不变。

现状泄露/不合规点（实施必须修）：

- `handleMethodValidation`（:82-91）detail 拼接 `getDefaultMessage()`，且 fallback 用 **`e.toString()`**——可能含 rejectedValue（查询词）；且 detail 可变、非固定文案。
- `handleBadRequest`（:93-98）detail 固定"请求格式错误"但**无 `code=VALIDATION_FAILED`**，不满足契约。

**推荐实现**：知识列表 Controller 参数中 status/keyword/category 用 `String` 接收、offset/limit 亦接收原始值后显式解析（`Long.parseLong`/`Integer.parseInt` 捕获 `NumberFormatException`），把**全部参数失败收敛到业务校验通道**，固定 400 一出口；GlobalExceptionHandler 定向分支仅作防御兜底（万一仍有绑定异常漏网）。这样不依赖 Spring 各版本异常映射差异，可测试性强。

### 3.2 400 响应（VALIDATION_FAILED + 固定安全 detail）

```json
HTTP/1.1 400 Bad Request
Content-Type: application/problem+json

{
  "type": "urn:problem:validation_failed",
  "title": "VALIDATION_FAILED",
  "status": 400,
  "detail": "知识列表查询参数无效",
  "instance": "/api/v1/knowledge/articles",
  "code": "VALIDATION_FAILED"
}
```

- detail 恒为固定文案，**不含 rejectedValue、查询词、SQL、内部异常**（契约 400 描述）。
- `instance` 由 Spring 自动填充为 `HttpServletRequest.getRequestURI()`（**不含 query string**）——已反编译 Spring Framework 7.0.8 `HttpEntityMethodProcessor` 确认：`ProblemDetail.getInstance()==null` 时 `setInstance(URI.create(request.getRequestURI()))`（getRequestURI 不含查询串）。契约"instance 不带查询串"由框架行为满足；实施时以回归测试**锁定**该行为（断言 instance 不含 `?`/查询词），防 Spring 升级回退。
- 401/403 手写响应体（`SecurityConfig.writeProblem:238-247`）**无 instance 字段**，天然安全。

### 3.3 401/403 既有角色门禁（不改）

- `SecurityConfig:137-140`：GET `/api/v1/knowledge/articles` 限 `ROLE-001/002/003`，写操作 `ROLE-001`；401 由 `authenticationEntryPoint`（:226）输出 `code=UNAUTHENTICATED`、detail 固定"未登录或会话已过期"；403 由 `internalAccountAccessDeniedHandler` 输出 `code=FORBIDDEN` 固定 detail。
- 拟改搜索参数**不扩角色、不改匹配顺序**（新增 keyword/category 是查询参数，不新增路由）。
- 回归：ROLE-004/005/匿名对列表的 401/403 断言（`SecurityIsolationIntegrationTest` 扩展）；响应体不含查询参数。

### 3.4 MVC 500 与数据库 503

| 故障 | 路径 | 响应（不改） | 日志（拟改） |
|---|---|---|---|
| 业务/未知异常 | `handleGeneric`（:119-127） | 500 `"服务内部错误"` | 知识列表分支：仅异常类别+关联 ID+无 query 路径 |
| DB 连接故障（MVC 内） | `handleGeneric` → `isDatabaseUnavailable`（:121-123） | 503 `SERVICE_UNAVAILABLE` `"服务暂时不可用，请稍后重试"` | 同上，不打印 message/堆栈 |
| DB 连接故障（Filter 层） | `InfrastructureProblemDetailsFilter`（:30-54） | 503 同上（已提交响应边界保留） | 仅 method/uri（getRequestURI 无 query）/异常类名 |
| Session Filter 链 DB 故障 | 同上 Filter（位于 Session Filter 外侧） | 503 同上 | 同上 |

- 500/503 响应 body 的 detail 固定，**不含异常细节**（现状响应已满足，`InfrastructureUnavailableHttpIntegrationTest` 已验证"响应不含 JDBC/异常细节"）。
- 503 分类边界不改：`isDatabaseUnavailable` 只识别连接/资源类（`CannotCreateTransactionException`/`TransactionSystemException`/`CannotGetJdbcConnectionException`/`SQLTransientConnectionException`/`SQLNonTransientConnectionException`/`SQLRecoverableException`/SQLState `08*`/`57P*`），普通 SQL/业务约束错误不升 503；`57014` 查询取消不映射 503（既有事实）。

### 3.5 Session Filter 与异常堆栈泄露查询参数的路径

逐一核定的泄露路径与处置：

| # | 路径 | 泄露机制 | 处置 |
|---|---|---|---|
| L1 | `GlobalExceptionHandler.handleGeneric` `log.error("未处理异常", ex)`（:125） | MyBatis `PersistenceException` message 含 `### SQL: ... LIKE '%查询词%'` 与绑定参数值，堆栈全量入日志 | 知识列表分支改记**异常类别 + 关联 ID + 无 query 路径**；不打印 message/堆栈/SQL 绑定值 |
| L2 | `handleMethodValidation` `e.toString()` fallback（:86） | toString 含参数名与 rejectedValue（即查询词） | 知识列表分支固定 detail + 不进该 fallback |
| L3 | `InfrastructureProblemDetailsFilter` `log.warn(..., failure)`（:46-47） | 异常 message 链（如 SQL 异常）随堆栈入日志 | 改记异常类名（`failure.getClass().getName()`）；uri 用 `getRequestURI()`（已无 query） |
| L4 | `handleGeneric` DB 分支 `log.warn(..., ex)`（:122） | 同 L1（连接类异常 message 一般无查询词，但事务包装异常可能带 SQL） | 知识列表分支同 L1 处置 |
| L5 | 401/403 writeProblem、400/500/503 响应 body | —（响应体固定文案/无 instance query） | 已安全，测试锁定 |
| L6 | `handleValidation`（MethodArgumentNotValid，body 校验） | detail 拼字段错误消息 | 知识列表是 GET 无 body，不经过该路径；**不动**（其他 operation 现状） |

**日志允许内容（知识列表）**：无 query 的 `requestURI`、HTTP 方法、状态码、异常**类名**、关联 ID（`request_id`）。**禁止**：异常 message、堆栈、SQL 文本、绑定参数值、keyword/category 原值、URL query、Referer。

### 3.6 Nginx access log / Referer 保护边界

- 既有 `infra/nginx/nginx.conf` D15 配置（已验证）：`log_format property_safe '$time_iso8601 method=$request_method path=$uri status=$status duration=$request_time request_id=$request_id'`——`$uri` 为**不含 query** 的路径，**不记录 Referer**（format 中无 `$http_referer`）。
- 边界声明：
  - keyword 作为 GET 查询参数必然存在于 HTTP 请求 URL（API 层），但 Nginx `$uri` 截断 query，access log 不落查询词 ✓；
  - 浏览器侧：前端不把 keyword 写入地址栏/`router query`/localStorage/sessionStorage/埋点（Child Spec §4），Referer 头不携带 keyword；即便异常跳转携带，Nginx 不记 Referer ✓；
  - Java 应用日志按 §3.5 收敛后不含查询词 ✓；
  - **保护边界外**：TLS 层明文前的网络抓包、浏览器开发者工具、用户屏幕——客户端可见性不属于服务端日志防护范围。
- 实施后 M5 真实 HTTP 探针验证（唯一合成 keyword 含 `%`/`_`/反斜杠）：Nginx access log 与 Java 日志有界读取，断言不含原词及其 URL 编码形式；探针值不写入共享报告。

### 3.7 其他 operation 不受影响的证明方式

- `GlobalExceptionHandler` 新增分支按 **URI 精确匹配 GET `/api/v1/knowledge/articles`**（不做前缀通配，避免波及 `/knowledge/articles/{id}` 等），其余异常处理分支代码路径零改动；`InfrastructureProblemDetailsFilter` 仅改日志语句（响应逻辑不动），影响面=所有 operation 的日志格式（安全增强，无行为变化）。
- 回归证明（实施后 M2/M4）：`GlobalExceptionHandlerTest` 全量（其他 operation 的 400/409/413/404/405 现状响应断言不变）、`InfrastructureProblemDetailsFilterTest`/`InfrastructureUnavailableHttpIntegrationTest` 全量、`SecurityIsolationIntegrationTest` 全量、定向 `KnowledgeArticleIntegrationTest`。

## 4. 代表性负载验证基准（2026-10-08 负责人确认冻结）

**以下为测试负载规格，不是产品容量承诺**（负责人已确认采用 ExecPlan 建议值；实际性能结果属实施后 M5 验收，本轮不要求预跑）：

| 项 | 冻结值 |
|---|---|
| 数据量两档 | **500 / 5,000** 篇合成知识文章（固定随机种子，可复现） |
| 正文长度 | p50 ≈ 2KiB、p95 ≈ 16KiB（分段分布生成） |
| 分类 | 20 个自由 category（非字典接口，生成时随机赋值） |
| 状态分布 | PUBLISHED / DRAFT / DISABLED = **60% / 30% / 10%** |
| keyword 选择率 | 0% / 1% / 10% / 100%（全量）四档 |
| 多域 | 两个 Tenant + 同 Tenant 第二 Community 的相似文章（验证双域过滤不串数据） |
| 查询场景 | 无词/标题命中/仅正文命中/特殊字符（`%`/`_`/反斜杠）/分类/组合筛选；第一页/较深 offset/空结果 |
| 并发 | **5 / 20**（k6）；30 秒预热 + 120 秒采样，每场景独立报告 P95/错误率 |
| SQL 证据 | `EXPLAIN (ANALYZE, BUFFERS)` 只对合成隔离库；记录行估算/扫描/排序/耗时与 count/page 一致性 |
| 门槛 | Quality §15 / NFR-PERF-002：服务端 P95 ≤ 1 秒、可见结果 ≤ 2 秒 |

**数据生成方案（编码前确认，M5 执行）**：固定种子脚本生成 INSERT（或 COPY）批量灌入一次性隔离库；正文长度按分段分布抽样（p50 2KiB/p95 16KiB）；标题含可控选择率的探针词（common/mid/rare 三档词根），正文独立分布以区分"标题命中/仅正文命中"；生成后 `count(*)` 按状态/分类核对分布（偏差记录不强行归零）。

**EXPLAIN 方案**：对 §2.1 冻结形状的参数化 SQL（绑定真实 pattern）在两档数据量下执行 `EXPLAIN (ANALYZE, BUFFERS)`；预判：`ILIKE '%...%'` 前导通配无法走 B-tree 索引，执行计划为 (tenant/status 索引或全表) + Filter + Sort 是预期形态——**5,000 行规模内存扫描+排序应在毫秒级**，若 5,000 篇即逼近 1 秒门槛则记录证据、停止收口、单独提索引/扩展方案 Review（不预授权、不占 Migration 号）。现有索引 `idx_kb_article_tenant_status`、`idx_kb_article_community`（V9:29-30）仅支撑状态/双域过滤，正文子串无索引可用——符合"本轮不加索引"边界。

**P95 方案**：k6 以真实 Nginx→Java→DB 链路（隔离库）打上述场景，5/20 并发各 30s 预热 + 120s 采样；每场景独立统计 P50/P95/错误率，记录版本/CPU/内存；**达标与否都在 M5 如实记录**，不达标即停（不截断搜索范围、不只搜标题、不降数据量、不造假 0）。

## 5. 结论

| 项 | 结论 |
|---|---|
| 共同谓词（keyword/category/status + 双域） | **通过**：冻结形状 + 取证实证，count/page 共谓词 |
| LIKE 字面转义（`%`/`_`/`\`）+ ESCAPE + 参数绑定 | **通过**：现状缺陷已定位（反斜杠漏报），拟改进算法五组全对，绑定参数语义闭环 |
| 显式双域 + FORCE RLS | **通过**：application_role 无 BYPASSRLS 实证；无 GUC 0 行；跨社区/跨租户隔离；超级用户假阳性已排除 |
| `updated_at DESC, id ASC` | **通过**：同 updated_at 三行稳定全序实证 |
| REPEATABLE_READ 同快照 + GUC 注入时序 | **通过**：RR 一致 vs RC 漂移（6 vs 7）对照实证；拦截器每语句事务局部注入时序闭环 |
| Agent PUBLISHED 检索不受影响 | **通过（源码级）**：独立方法零共享；回归清单已列；运行验证属 M2/M4 |
| 参数校验/400/401/403/500/503 方案 | **通过（方案级）**：逐路径核定，固定安全 detail，instance 无 query（Spring 字节码证据）；运行探针属 M5 |
| 日志/异常堆栈泄露路径 | **通过（方案级）**：L1-L6 逐条处置，知识列表分支收敛，其他 operation 现状保留 |
| Nginx access log/Referer | **通过（配置级）**：D15 property_safe 已验证 `$uri` 无 query、不记 Referer；M5 探针复核 |
| 代表性负载基准 | **已冻结**（负责人 2026-10-08 确认）：500/5,000 篇、2KiB/16KiB、20 类、60/30/10、5/20 并发 |

未做（如实记录）：Java/Web/Python 任何测试、真实 HTTP、性能压测、页面视觉验收、业务代码修改、Migration/索引/依赖变更、Commit/Push/PR。本证据不构成 Coding Ready 拍板（负责人保留）。
