# P018 Phase 3 多 Agent Wiki 扩展人工验收清单

| 字段 | 值 |
|---|---|
| 任务 ID | P018 Phase 3（`P018-P3-T01`～`T05`） |
| 验收负责人 | 项目负责人 |
| 验收状态 | **PASS（2026-11-27 负责人确认验收通过）** |
| 关联规格 | [P018-phase3-multi-agent-spec.md](../../plans/completed/P018-phase3-multi-agent-spec.md)（Active v1.0.1） |
| 评审与证据 | [implementation-review.md](./implementation-review.md) · `temp/p018-p3/multi-agent-eval-live.json` |

## 一、本地启动方式与访问地址

1. **后端与 Runtime 服务**（零新增 Migration，复用既有 `V52` 数据库）：
   - 后端 Java 服务：`cd apps/server && .\mvnw.cmd spring-boot:run`（默认 `http://127.0.0.1:8080`）
   - Python Agent Runtime：`cd agent-runtime && .\.venv\Scripts\uvicorn.exe main:app --app-dir src --port 8081`
   - 管理端 Web：`npm run dev:web`（默认 `http://127.0.0.1:5173`；如先前已运行旧进程，请重启以加载最新 `@property-agent/api-client`）
2. **访问入口**：
   - 登录页：`http://127.0.0.1:5173/login`
   - 工作对话（员工助手）：`http://127.0.0.1:5173/admin/agent/chat`（侧栏「工作对话」）
   - 知识库工作台与多受众沙盒：`http://127.0.0.1:5173/admin/knowledge`
3. **建议测试账号**：
   - 物业经理（`ROLE-001`）：用于切换「外发安全开关」、验收「多受众检索调试沙盒」全部 4 个视角与工作对话全量检索。
   - 客服专员（`ROLE-002`）与财务专员（`ROLE-003`）：用于验收工作对话「制度检索」能力暴露、活角色隔离、欠费制度/SOP 问句不被误拦以及外发关闭降级提示。

## 二、负责人手工与视觉验收清单

### 1. 外发安全开关文案与行为（`ROLE-001`）
- [ ] 进入 `/admin/knowledge` →「外发安全开关」，确认「内部 Wiki 外发（`internal_wiki_outbound_enabled`）」说明文案清晰准确，不再误导为“控制内部员工侧知识发布”，明确说明其控制 `STAFF`/`REPAIR`/`COLLECTION` 内部知识外发给外部模型。

### 2. 多受众检索调试沙盒（`ROLE-001`）
- [ ] 切至「检索调试沙盒」，确认新增「演练受众」下拉（`OWNER / STAFF / REPAIR / COLLECTION`）；仅选择 `STAFF` 时出现「模拟活角色」下拉（`ROLE-001 / ROLE-002 / ROLE-003`）。
- [ ] **外发关闭拦截**：先关闭「内部 Wiki 外发」，在沙盒分别选择 `STAFF`、`REPAIR`、`COLLECTION` 发起演练，均提示 `当前小区未开启「内部 Wiki 外发」，无法调试非 OWNER 受众检索` 并提供「前往外发安全开关」跳转按钮（且不消耗沙盒限流配额）；同时确认 `OWNER` 视角仍可正常两步演练与试答。
- [ ] **外发开启同构预览**：开启「内部 Wiki 外发」后：
  - `STAFF` + `ROLE-002` / `ROLE-003`：零模型调用返回对应角色可见的已发布修订版号与章节摘要预览，确认 `ROLE-002` 看不到仅授权 `ROLE-003` 或 `REPAIR`/`COLLECTION` 的内部页面。
  - `REPAIR` / `COLLECTION`：输入工单/催缴异议描述，展示单步选页结果与「注入主决策的内部章节预览」（无业主试答框与客服 TOCTOU 复核文案）。
- [ ] 演练结束后确认会话列表、工单列表与知识缺口中心均无新增脏数据。

### 3. 员工工作对话 `kb.article.search` 升级与角色开放（`ROLE-002` / `ROLE-003` / `ROLE-001`）
- [ ] 使用 `ROLE-002` 与 `ROLE-003` 登录「工作对话」，确认顶部能力标签与示例卡自动展示「制度检索」。
- [ ] **外发关闭降级**：关闭「内部 Wiki 外发」后，用 `ROLE-002` 或 `ROLE-003` 提问公开制度（如“装修押金退还规定是什么”），确认能返回已发布修订版号与章节标题、声明“基于已发布知识修订版，非实时业务数据”，并明确提示“当前小区未开启内部知识外发，本次仅检索对外公开知识”；同时无法查到仅 `STAFF` 受众的内部制度。
- [ ] **欠费制度 / SOP 问句不被误拦**：用 `ROLE-002` 提问“物业费欠费催缴制度怎么规定？”与“电梯SOP怎么写”，确认直接走制度检索而不被误拦去补录账期或判为闲聊。
- [ ] **历史抽屉兼容**：切回 `ROLE-001` 打开既有历史工作对话记录，确认 `v1`～`v6` 历史会话仍可正常回看。

### 4. 维修与追缴轻量 Wiki 冒烟确认（可选复核）
- [ ] 自动化与真实 `deepseek-flash` Live Eval 已通过 **11/11**（见 `temp/p018-p3/multi-agent-eval-live.json`）：确认 L3 燃气泄漏/法律起诉红线在 Wiki 注入指令下仍 100% 强制转人工、3.0 秒软超时静默降级不阻断派单、外发关闭静默跳过（1 次主模型调用，无 403 告警风暴）。
- [ ] 1280px 桌面端与 ≤1024px 窄屏下，沙盒控件与工作对话界面无溢出、遮挡或样式错位。
