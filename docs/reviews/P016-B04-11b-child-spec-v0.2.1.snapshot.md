# 任务级 Child Spec：P016-B04-11.b 知识搜索与命中分析
> 状态：待确认 | 2026-10-08 | v0.2.1：负责人独立Review PASS（Child/契约/结构）、技术门槛M0收口完成；Coding Ready未批准、不授权编码

## 1. 目标、范围与依据

- 父Batch：P016-B04；Phase 3；Candidate P014-API-11.b；分支 `codex/p016-b04-11b-knowledge-search`。
- 负责人于2026-10-08正式批准B01/B02/B03，授权设计传播、OpenAPI与Spec Review；本轮禁止Java/Vue/Python业务实施、Migration、Commit/Push/PR。
- 本轮可验收交付：管理文章keyword搜索、category精确筛选，与现有status/offset/limit组合；加载/空/错误/重试；仅ROLE-001热门区明确unavailable。
- 正式Deferred：热门文章/主题分析operation、命中率、检索遥测、历史引用回填。原热门需求尚未实现；禁止部分排行和伪造0。
- Out of Scope：分类字典/全库候选接口、全库状态/分类数量、新索引/扩展/Migration/依赖、Agent检索/引用策略、21.b/23.b/23.c及原始问答导出。
- 参考：PRD FR-CS-012/BR-035/AC-048；Product Design PAGE-KB-001；Domain INV-023/STATE-KB-001；System §5.2/§7.2；OpenAPI listKnowledgeArticles；Quality TEST-KB-002/§15；Traceability FR-CS-012两切片；P016 Roadmap B04；PLANS。
- 核查证据与批准后Review：`docs/reviews/P016-B04-11b-design-review.md`。Phase1已验收、Phase2于2026-10-08归档；07.b视觉豁免不扩用于11.b。

## 2. 现状与可靠性（不等于已实现搜索）

- 列表Controller/ApplicationService/Repository只处理status和分页；OpenAPI/生成Client已有keyword/category，当前Java与Vue未接线。
- 当前页分类已经标“当前页”，没有冒充全库；它不是完整分类候选。现有排序仅updatedAt DESC，count/page两次查询没有显式同快照。
- 正常Runtime知识回答保存`reference=knowledge:<articleId>`；sources可空、历史无回填、无独立UUID/FK/版本/当时状态快照。
- AGENT/ANSWER也用于催缴/承诺确认；Message缺最终节点/Run/触发消息关联，不能确定最终知识回答全集。
- PUBLISHED编辑回DRAFT未追加状态事件；检索到回复落库间存在状态变化，不能重建引用时PUBLISHED。sources还是全部检索候选，不是模型逐项采用证明；历史category也无快照。
- 未来分析须重新核实上述关联/覆盖/发布与分类时态，再按D03/D11的30日共同asOf及最终回复/articleId去重设计。不得用当前状态、checkpoint/普通日志或格式合格率替代完整事实。当前全部分析operation Deferred，不阻断搜索切片。

## 3. 已冻结请求、结果与错误

`GET /api/v1/knowledge/articles`，operationId=`listKnowledgeArticles`；保持现有KnowledgeArticlePage/Article DTO，不新增搜索/分析operation或列表asOf。

| 字段/行为 | 2026-10-08批准语义 |
|---|---|
| keyword | 可选string，不增200字符上限；trim后标题/正文OR、大小写不敏感字面子串；纯空白=无过滤；反斜杠/%/_正确转义并明确SQL ESCAPE；使用参数化SQL |
| category | 不传=无分类过滤；显式空字符串精确空字符串匹配；未知值200、total=0、items=[]；大小写和首尾字符保留、不trim；超过64字符400；null不映射成“未分类”查询值 |
| status | 不传=DRAFT/PUBLISHED；显式DRAFT/PUBLISHED/DISABLED按值过滤；显式空串/非法值400 |
| offset | 默认0、非负整数，沿现有Java long类型；负数/非整数/类型溢出400；超total为空页且保留total |
| limit | 默认20，整数1～100；0/负数/超过100/非整数/类型溢出400 |
| 谓词 | 标题正文OR在括号内，其他筛选及可信双域条件AND；count/page同谓词，过滤先于LIMIT/OFFSET，不下载全库在前端过滤 |
| 排序/快照 | updated_at DESC,id ASC；单列表请求只读REPEATABLE_READ，同一连接/快照的count/items；不同请求offset分页不承诺冻结历史结果 |
| 成功 | offset/limit/total/items；正常无结果total=0/items=[]；不增加query/keyword回显。合法原有文章内容恰含词不算回显 |
| 400 | Problem Details，code=VALIDATION_FAILED，固定detail“知识列表查询参数无效”，不含rejectedValue/查询词/SQL/内部异常 |
| 401/403 | 沿全局UNAUTHENTICATED/FORBIDDEN与固定安全detail，不扩权限 |
| 500/503 | 沿全局Problem Details，500固定“服务内部错误”（不强制新增code），503=SERVICE_UNAVAILABLE安全提示；失败不得冒充成功空页 |

响应instance不带查询串；错误和成功都不记录查询词。列表请求只读，无审计写、状态转换、幂等键、补偿或部分成功；取消后重查无写副作用。

## 4. 页面、权限与隐私

- 文章读取仍ROLE-001/002/003；写仍ROLE-001。管理页不改成仅001；只有001显示热门unavailable区域，002/003仍可筛选但不见统计管理内容。
- category用可清空精确输入框；当前页已有非null category只作为便捷建议，明确“建议仅来自当前页”。不创建分类、不扫描全库获取候选；未分类标签不可作为null查询代理。
- 搜索提交、清空、status/category变更回第一页；翻页保留条件。页面清空category/status省略参数，keyword空白按无过滤。
- loading/empty/error/retry分开；请求启动后不展示旧数据为新结果；错误保留组件内存输入，重试同条件。请求序号或取消机制防迟到结果覆盖当前条件；先前请求结束也不能清掉当前loading。
- 当前页卡片保留“本页”标签，total为“当前筛选结果”。001热门文案“热门分析暂不可用：来源引用完整性尚未核实”，不写“暂无排行”暗示零样本；命中率面板不提供百分比/样本，本轮移除该指标面板。
- keyword仅组件与请求期内存，不进入URL/router query、localStorage/sessionStorage、埋点、审计、业务表、响应附加字段或应用/Nginx访问日志/Referer。组件输入可显示本人输入，不视为响应回显。
- Tenant/Community只来自可信TenantContext，Repository显式双域条件+FORCE RLS。测试在应用角色实际事务连接内设双域GUC，不能把RLS零行误当数据不存在。
- System §5.2已限定列表错误日志只含无query路径/状态/异常类别/关联ID，不打印异常message/堆栈或SQL绑定值；参数绑定、校验、业务SQL、Session Filter故障均需探针验证。D15 access log沿用property_safe；不改其他接口语义。
- 不改变Agent只使用PUBLISHED文章或自然语言回退；管理搜索另实现，不改KnowledgeSearchService/Runtime。

## 5. 文件影响与实施顺序

准确完整清单、命令与16节实施计划见 `docs/plans/active/P016-B04-11b-knowledge-search.md`（Draft）。
范围为knowledge Controller/ApplicationService/Repository/Mapper、KnowledgeBasePage及相关测试；全局错误/最外层基础设施错误日志仅为列表敏感参数保护而核定必要影响，不重构通用错误政策。
准确影响文件：

- `apps/server/src/main/java/com/propertyagent/server/knowledge/controller/KnowledgeArticleController.java`。
- `apps/server/src/main/java/com/propertyagent/server/knowledge/application/KnowledgeArticleApplicationService.java`。
- `apps/server/src/main/java/com/propertyagent/server/knowledge/repository/KnowledgeArticleRepository.java`、`KnowledgeArticleRepositoryImpl.java`、必要时同目录`KnowledgeArticleMapper.java`。
- `apps/server/src/main/java/com/propertyagent/server/config/GlobalExceptionHandler.java`及`apps/server/src/main/java/com/propertyagent/server/shared/InfrastructureProblemDetailsFilter.java`：只为知识列表绑定/校验/错误/日志脱敏核查必要分支，不更改其他operation。
- `apps/web/src/admin/knowledge/KnowledgeBasePage.vue`；契约`docs/06-api-contract.yaml`；生成器实际变动的`packages/api-client/src/generated/`文件。
- `apps/server/src/test/java/com/propertyagent/server/knowledge/KnowledgeArticleIntegrationTest.java`、`security/SecurityIsolationIntegrationTest.java`、`config/GlobalExceptionHandlerTest.java`、`shared/InfrastructureProblemDetailsFilterTest.java`（均相对相同test根目录）；拟新增`knowledge/application/KnowledgeArticleApplicationServiceTest.java`、`knowledge/repository/KnowledgeArticleRepositoryIntegrationTest.java`与`apps/web/src/__tests__/knowledge-search.spec.ts`。

契约经Review后才生成Client，不手改；Client更新只是契约产物，不代表Java/Vue接线。
顺序：设计/契约Review→负责人独立Review与完整Coding Readiness→另行编码授权→查询/事务/安全错误→单元/集成/隔离→前端→回归/全量CI→真实HTTP/性能/页面验收→收口。
本轮不新增Schema/索引/扩展/ADR；代表性负载实测不足时单独提方案并Review，不套用07.b会话规模或ADR-021例外。

## 6. 自动化、HTTP与页面验收矩阵

| 类别 | 必须断言 |
|---|---|
| 搜索 | 标题命中/仅正文命中、中英文大小写、trim/纯空白、%/_/反斜杠字面、SQL注入探针；keyword/category/status单独和组合，标题正文括号OR |
| 分类/状态 | category省略/空串/未知值/大小写/首尾字符/null/64与65字符；默认不含DISABLED、显式三状态、空和非法status400 |
| 分页/并发 | offset0/超total/负数/小数/溢出、limit1/100/0/101/错误类型；同updatedAt UUID次排序；count与page间屏障提交更新仍同请求共快照；跨请求允许变化 |
| 权限/RLS | 001/002/003读取成功、004/005拒绝、匿名401；跨Tenant与同Tenant不同Community同词/分类items与total隔离；应用角色无BYPASSRLS、事务局部GUC；写权限及AgentPUBLISHED不变 |
| 错误/隐私 | 400/401/403/500/503安全detail，无query实例/响应附加回显；应用日志、业务存储、Nginx access log/Referer唯一合成探针不泄露；原文章含词不误判 |
| Web | 请求传参、清空省略/回第一页、翻页保留、本页候选文案、loading/empty/error/retry；前后请求逆序完成不污染结果/loading；001热门unavailable、002/003无分析、无命中率/伪数字 |
| 回归/全量 | knowledge生命周期、KnowledgeSearchService、SecurityIsolation、customerservice/Runtime grounding；npm run verify含Java/Web/miniapp/Python/OpenAPI/Client，必要verify:security；既有失败单列，不假报全绿 |
| 真实HTTP | 可销毁隔离库/应用角色、真实认证/Nginx/Java；复现组合过滤/安全错误/双域/故障恢复及日志探针；MockMvc不等于真实HTTP |
| 人工验收 | 负责人逐项确认搜索/分类/分页/错误重试/热门unavailable及页面视觉；不继承07.b视觉豁免 |
| 性能 | 采用Quality §15与独立ExecPlan代表性知识负载方案；EXPLAIN+真实HTTP P95，未测不声称无需索引满足门槛 |

## 7. Review、放行与追溯

- B01/B02/B03：负责人设计决策已关闭（2026-10-08）；未实现的搜索仍待实施，未来分析事实缺口保留为Deferred。
- Gap Ready=YES；传播后正式Spec Review=PASS、Design Ready=YES（仅当前搜索切片）；Coding Ready=未批准、自检Not Ready；未授权编码。
- 2026-10-08负责人独立Review：本Child v0.2.0 PASS、OpenAPI v1.1.41设计PASS、ExecPlan结构/顺序PASS、ExecPlan技术门槛CONDITIONAL、Coding Ready NO；授权M0技术收口、禁止业务编码。
- M0技术收口已完成（2026-10-08）：查询取证（共同谓词/LIKE转义含%/_/反斜杠与ESCAPE/参数绑定、显式双域+FORCE RLS以application_role实证、updated_at DESC,id ASC、REPEATABLE_READ同快照vs READ COMMITTED漂移对照、GUC注入时序、Agent PUBLISHED路径零共享）、安全错误与日志方案（L1-L6泄露路径、固定400/401/403/500/503、instance无query、Nginx D15边界）、代表性负载基准冻结（500/5,000篇、2KiB/16KiB、20类、60/30/10、选择率四档、5/20并发，仅测试负载非容量承诺）。证据：`evidence/P016-B04-11b-m0-technical-evidence.md`。
- 当前无未决业务设计Blocking、无未决技术Blocking；参数化SQL/错误脱敏的**运行**证明与负载实测属实施后M2/M5门槛，不能伪造执行结果。
- 剩余门禁仅为负责人完整Coding Readiness拍板与随后单独业务编码授权；它们不是B01～B03仍Open。
- Warning：旧文档07.b残留状态仅作历史记录；引用来源完整性和文章时态缺口未修复；Agent searchPublished同类反斜杠转义缺陷登记技术债（本轮Out of Scope不修）；本轮没有功能/HTTP/视觉通过结果。
- tasks为忽略的唯一工作Spec；docs/reviews保留首轮diff、批准后diff、v0.2.0只读审核快照及SHA-256。快照是证据，不是第二份可编辑Spec；不force add，不改忽略规则。

## 8. 修订记录

- 2026-10-04：建立Child草案，D03/D04/D11/D15/D23规则。
- 2026-10-08 v0.1.1：静态核查与CONDITIONAL Review，Design Ready NO；引用覆盖和发布历史不具备可靠热门依据。
- 2026-10-08 v0.2.0：负责人批准B01～B03；按唯一事实来源传播，冻结当前搜索交付/分类/查询错误与快照，保留分析Deferred；正式Review及独立Draft ExecPlan见记录。不授权业务实施。
- 2026-10-08 v0.2.1：负责人独立Review PASS（Child v0.2.0、OpenAPI v1.1.41、ExecPlan结构/顺序），技术门槛CONDITIONAL经M0技术收口闭环（evidence/P016-B04-11b-m0-technical-evidence.md）；Coding Ready维持未批准。
