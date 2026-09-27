# 任务级 Spec：P012-UI-7 客服、知识库与 Agent 控制视觉迁移

> 状态：已完成 | 2026-09-27

## 来源

- ExecPlan：`docs/plans/active/P012-trusted-ai-visual-system-migration.md` §6、§11
- 视觉权威：`docs/design-system.md` Active v2.0.2
- 页面与流程：`PAGE-KB-001`、`PAGE-CS-001`、`PAGE-CS-002`、`PAGE-AGT-002`、客服/账单摘要组件
- 需求与追踪：`FR-CS-001`～`FR-CS-010`、`FR-AGT-006`～`FR-AGT-010`、`FR-BILL-007`；对应追踪矩阵均为 `Ready`
- 质量门禁：`docs/08-quality-spec.md` §3、§6、§9、§10；视觉 Review 遵循 Design System §12

## 目标

将管理端知识库、客服对话列表/详情、客服账单摘要和 Agent 控制/失败任务页面迁移到“可信智能运营”视觉基线。只调整页面层级、Design Token、字号、间距、圆角、阴影、表格/Dialog 响应式与状态语义；不改变 API、角色域、轮询、人工接管、账单字段授权、暂停/恢复/接管/重试状态机或幂等/版本条件。

## 编码就绪

结论：`Ready`。

已确认：

- Design System v2.0.2、Product Design、Quality Spec 和 Traceability Matrix 均为 Active/Ready。
- 本批最多修改 5 个生产页面/组件；配套只新增本任务 Spec 与单一视觉契约测试。
- 知识库人工维护当前由 `ROLE-001` helper 门禁，发布/停用状态与 Agent 可用依据语义不变。
- 客服列表/详情当前由路由角色 `ROLE-001/002` 控制；详情保留状态、接管状态、`PROCESSING/WAITING_HUMAN/DEGRADED/FAILED` 处理状态和 2 秒 polling composable。
- `BillSummaryCard` 只读展示客服授权摘要，不得增加付款方式、凭据、更正备注等敏感字段。
- Agent 控制角色域、scope 选项分页/远程搜索、pause/resume 的 `Idempotency-Key`/`If-Match`、失败任务 takeover/retry 的 `Idempotency-Key`/`If-Match` 和 409 `current` 刷新均是现有行为事实。
- 目标视口为管理端 `1440 × 900`；窄屏要求表格/消息区可滚动、Dialog 有 viewport 约束，正式截图统一留 UI-10。

已知但不在本批裁决的差异：

- 页面、路由和服务端对客服/Agent 控制的角色域裁剪可能存在多角色并集差异，本批保留现有 helper 与 API 入口，不扩权、不收权。
- 这些页面没有新增独立业务状态；L1/L2/L3 风险和 Agent 阶段仍以现有业务/处理状态文案表达，不因视觉迁移虚构风险等级或自动执行事实。

Blocking：无。

## 文件清单

生产页面/组件（本批唯一生产修改范围，共 5 个）：

| 文件 | 视觉操作 |
|---|---|
| `apps/web/src/admin/knowledge/KnowledgeBasePage.vue` | 知识状态、筛选表格、编辑 Dialog 和发布/停用操作层级 |
| `apps/web/src/admin/customerservice/ConversationListPage.vue` | 对话状态/接管状态筛选、状态说明、表格和长字段响应式 |
| `apps/web/src/admin/customerservice/ConversationDetailPage.vue` | 处理状态、接管横幅、消息/引用、账单摘要、发送区和接管 Dialog |
| `apps/web/src/admin/customerservice/components/BillSummaryCard.vue` | 授权账单摘要、失败重试、金额/状态层级和隐私字段边界 |
| `apps/web/src/admin/agent/AgentControlPage.vue` | 控制项/失败任务 Tab、scope 选择、暂停恢复、接管重试和冲突状态 |

配套控制文件：

| 文件 | 操作 |
|---|---|
| `apps/web/src/__tests__/customer-agent-visual.spec.ts` | 新增 raw-import 静态视觉与关键行为防回归契约 |
| `docs/plans/active/P012-trusted-ai-visual-system-migration.md` | UI-7 完成后回填进度、发现和验证证据 |
| `docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md` | 达到批次完成条件后回填进度与用户可见变化 |

## 必须保持的行为

### 知识库（`KnowledgeBasePage.vue`）

- `listKnowledgeArticles` 继续按状态、offset、limit 查询；筛选、分页、加载/空状态不变。
- `ROLE-001` `canManage` 继续控制新建、编辑、发布、停用入口；其它角色不获得写按钮。
- `createKnowledgeArticle`、`updateKnowledgeArticle` 的 title/content/category body、标题/正文/分类校验和发布后编辑回草稿语义不变。
- `publishKnowledgeArticle` 与 `disableKnowledgeArticle` 继续二次确认、CanceledError 静默处理、成功后刷新；发布条目作为客服 Agent 依据、停用条目不再作为依据的文案不变。

### 客服对话列表（`ConversationListPage.vue`）

- `listConversations` 继续传递 status、controlState、keyword、offset、limit；搜索/重置/分页和空状态不变。
- OPEN、WAITING_OWNER、WAITING_STAFF、RESOLVED 与 AGENT_ACTIVE、HUMAN_TAKEOVER、PAUSED 的文字和语义映射不被视觉替换成裸枚举或仅颜色。
- 行点击与“查看详情”继续跳转 `/admin/conversations/:id`；状态说明继续解释等待态收到新消息后回到待处理以及接管/暂停下 Agent 不执行写操作。

### 客服详情与接管（`ConversationDetailPage.vue`）

- `getConversation` 初次加载、错误重试、返回列表、消息列表、渠道选择、客服补录和 `createStaffMessage` 幂等键不变；消息长度上限 4000 不变。
- `useProcessingPolling` 继续在进入页面和发送消息后评估；`PROCESSING` 每 2 秒轮询，终态/失败/降级/等待人工状态语义和卸载清理由 composable 保持。
- `WAITING_STAFF + AGENT_ACTIVE` 继续展示“Agent 已转人工”；`HUMAN_TAKEOVER` 继续展示人工控制横幅，接管期间 Agent 只读建议，归还后恢复自动处理。
- `takeoverConversation` 原因必填/最多 500 字、`releaseConversation` 二次确认、成功/失败刷新和 loading 不变；不新增自动回复或审批副作用。
- `detail.relatedObjects.billIds` 非空时继续渲染 `BillSummaryCard`；Agent 消息的 kind、followUpQuestions、sources 继续结构化展示，不展示模型原始推理。

### 客服账单摘要（`BillSummaryCard.vue`）

- `getCustomerServiceBillSummary` 按 billId 只读加载；失败显示安全错误与重试，空数据显示空状态。
- 继续展示费用类型、账期、应缴、已缴、未缴、到期日、欠费时长、状态、缴费承诺和服务争议占位；金额与状态映射继续复用 `billSummary.ts`。
- 不新增或渲染 `paymentMethod`、`voucherReference`、`adjustmentNotes` 等财务敏感字段；组件保持客服授权摘要边界。
- 未缴金额和失败状态同时有文字/语义组件，不只依赖颜色；摘要栅格窄屏可读。

### Agent 控制与失败任务（`AgentControlPage.vue`）

- `listAgentControls` 继续按 scopeType、offset、limit 查询；`getAllowedScopes`/`canPauseScope` 继续决定角色可见 scope：ROLE-001 全部、ROLE-002 CONVERSATION、ROLE-003 COLLECTION，未知/ROLE-004 无入口。
- pause scope 选项继续由 `loadScopeOptionPage`、`SCOPE_OPTION_PAGE_SIZE` 和 OWNER/CONVERSATION 远程关键词搜索提供，不能退回手输 UUID；请求竞态以 `scopeOptionRequest` 丢弃旧结果。
- `pauseAgentControl` 原因必填、范围必选并携带 `Idempotency-Key`；409 `current` 直接刷新当前项/列表，不重复产生副作用。
- resume 继续由当前 control.version 生成 `If-Match` 与 `Idempotency-Key`，原因必填；成功/409 current/普通错误提示和 loading 不变。
- 失败任务继续展示 sourceType/sourceId、status（FAILED/TAKEN_OVER/RETRY_SUBMITTED/RECOVERED）、businessDomain、attempts/maxAttempts、lastErrorCode、retryable、correlationId、接管信息与重试任务。
- takeover/retry 按 `canTakeover`/`canRetry` 状态与 retryable 门禁，继续携带 `Idempotency-Key` + `If-Match`；409 `current` 刷新当前项/列表，不把失败任务误报为成功。
- 页面状态同时表达自动控制、暂停、人工接管、重试中、已恢复和失败，不凭视觉迁移新增 L1/L2/L3 自动执行权限。

## 视觉约束

- 五个页面只使用 `tokens.css` 活动 Token；不得新增 Legacy alias、十六进制颜色、硬编码字号、非 Token 阴影/圆角或固定间距。
- 禁止模板 inline spacing（包括 `margin`、`padding`、`gap`、`width`、`height` 等）；页面私有 CSS 的间距、圆角和颜色使用 Token。
- 知识库、接管、暂停/恢复 Dialog 使用 viewport 宽度约束；对话消息、表格、失败任务长 ID 和账单摘要在窄屏可读滚动/换行。
- L1/L2/L3/处理中/等待人工/失败/暂停/接管/重试状态必须有文字或结构化组件表达，不以颜色单独表达；BillSummary 继续最小授权字段和脱敏边界。
- 正式 `1440 × 900` 截图、人工焦点/表格可读性结论和 UI-10 验收仍 Pending。

## 自动契约设计

`customer-agent-visual.spec.ts` 从五个 Vue raw source 检查：

1. Legacy alias 完整零命中（含精确 `--color-text` 边界，不误伤 `--color-text-primary` 等活动后缀），同时阻止 hex、硬编码 font/shadow/radius 和模板 inline spacing。
2. Knowledge CRUD/发布停用、Conversation query/权限入口/轮询/接管、BillSummary 隐私字段、Agent scope 角色权限与 pause/resume/takeover/retry 的 If-Match/Idempotency/409 current 接线不丢失。
3. 处理状态、接管状态、失败任务四态、L1/L2/L3/人工语义、账单隐私和响应式 Dialog/表格/消息区有明确静态契约。

首轮在生产页面尚未迁移时应红灯，至少记录 Legacy alias、ConversationDetail 的硬编码颜色/间距、Knowledge/AgentControl inline spacing 与固定 Dialog 宽度；生产页面完成后重跑并作为本批视觉门禁之一。

## 验收标准

1. 五个生产页面中 Legacy alias、hex、硬编码 font/shadow/radius 和 inline spacing 零命中。
2. 知识库、客服轮询/接管、BillSummary 隐私、Agent scope/状态/冲突/幂等/版本行为契约通过。
3. Dialog、消息区、表格和失败任务长字段在窄屏具备 viewport 约束或滚动表达；状态语义不只依赖颜色。
4. 定向测试、Web typecheck、Lint、全量测试、生产构建与 `git diff --check` 通过；失败命令必须记录并区分存量环境噪声。
5. UI-10 之前不生成或宣称管理端正式视觉截图通过。

## 验证

```powershell
npm run test -w @property-agent/web -- customer-agent-visual.spec.ts
npm run typecheck -w @property-agent/web
npm run lint -w @property-agent/web
npm run test -w @property-agent/web
npm run build -w @property-agent/web
git diff --check
```

## Never do

- 不修改上述 5 个生产页面之外的生产文件、路由、API、角色权限、状态机或 Agent 工具边界。
- 不把客服建议、账单摘要或 Agent 控制状态渲染成已执行事实；不展示 Chain of Thought 或敏感账单字段。
- 不绕过 scope 权限、对象选择器、If-Match、Idempotency-Key、409 current 刷新或失败任务状态门禁。
- 不通过删除行为断言、跳过测试或放宽 Legacy 正则制造绿灯。
- 不把自动测试结果当作 UI-10 人工截图验收，不在本批新增依赖或图标/字体。

## 实施结果

- 5 个生产页面完成 Active Token、客服状态/接管/Agent证据层级、账单摘要隐私、Agent控制表格/Dialog与窄屏布局；Legacy alias、hex、硬编码 font/shadow/radius/spacing 和 inline spacing 清零。
- 五页 `<script setup>` 与 UI-7 前基线哈希一致；知识库状态机、客服轮询/接管/幂等、账单摘要字段级隐私、Agent scope/If-Match/幂等/409 current 均保持不变。
- UI-7 视觉契约 5/5；Web 全量 163/163、typecheck、Lint（0 error）、生产构建和 `git diff --check` 通过。
- 两路独立 Luna Max Review 均为 `Ready`，无 P1/P2；未知未来失败任务状态回显是非阻塞 P3，正式截图仍留 UI-10。
