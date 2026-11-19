---
title: 业主端与维修端微信小程序实施计划（P013）
status: Archived
version: 1.10.20
owner: 曾旭辉
reviewers:
  - 李彬
last_updated: 2026-11-19
source_of_truth_for:
  - 业主端与维修端小程序实施顺序
  - 小程序首期范围、门禁与验收
  - 参考视频到现有功能的映射
  - 原 P012-* 实施标签与证据的历史映射
related_documents:
  - docs/features/F001-owner-repair-miniapp.md
  - docs/decisions/ADR-016-owner-repair-miniapp.md
  - docs/decisions/ADR-017-dcloud-build-security-exceptions.md
  - docs/02-v1-prd.md
  - docs/03-product-design.md
  - docs/05-system-design.md
  - docs/06-api-contract.yaml
  - docs/08-quality-spec.md
  - docs/traceability-matrix.md
  - docs/CURRENT.md
---

# 业主端与维修端微信小程序实施计划

> **归档记录（2026-11-19）**：负责人确认本计划收口并批准归档，覆盖原"录屏未补齐前不归档"门禁。以下遗留项记为延期、不计交付，不标为已验收：七段正式微信录屏及元数据/索引仍缺失；ADR-017 安全维护方案最终集成与采用确认未完成（ADR-017 保持 Review）；11月5日升级候选与 PR #73 未提交/合并。录屏手册（docs/runbooks/P012-miniapp-local-demo.md）已删除，恢复录屏时从 Git 历史找回。未来重启上述事项须新建任务并重新确认授权。

> 编号说明：本计划最初在并行分支使用 P012，相关实现步骤、截图和证据文件已形成 `P012-*` 历史标签。2026-09-22 同步 main 时发现项目负责人已将“可信智能运营视觉迁移”登记为 P012；为保证 ExecPlan 编号唯一，本计划 canonical 编号顺延为 **P013**。历史标签不批量改名，避免破坏证据引用；新增进度与后续工作统一使用 P013。

## 1 目标与最终结果

在现有 monorepo 中新增一个可由微信开发者工具本地运行的小程序应用，覆盖当前业主 Web 和维修 Web 已交付的主要业务能力。管理端、Java API、Agent Runtime 以及原业主/维修 Web 保持可运行。最终演示应能分别以业主和维修身份完成真实 API 链路，并形成可录屏、可回退、可复验的交付物。

本计划先解决技术与文档门禁，再实现页面。最高风险是微信运行时对现有 Session Cookie + CSRF 认证的兼容性，因此认证 PoC 是页面开发的硬前置，不允许跳过。

## 2 当前工作区状态

### 2026-11-05 升级实施范围与验收

当前结果：Java/Python兼容安全补丁和受控DCloud/Jimp维护候选已整合，空接受配置的完整递归扫描通过；Runtime验签、维修失败门禁、ID/超时/Resume安全拒绝及离线eval可信度修复已通过红绿回归与独立Review。真实DeepSeek对照仍未满足全部质量门禁，生产保留cs-v1。最终完整集成由另一对话承接，依据[本轮验证记录](../../reviews/P013-upgrade-20261105/verification.md)及临时manifest核对版本。未提交/推送，未关闭P013。

用户授权按优先级持续完善项目并自检，允许同等级子代理并行。第一阶段沿用本计划恢复安全交付基线：复核 PR #73、重跑到期后的递归扫描、核对上游兼容修复并退出无效例外；不自动续期。其次在已有 Agent 权限/契约内核查真实评测及恢复缺口，先复现再修复；涉及新图像能力或跨域业务语义时先明确设计与可观察验收。正式录屏延期决定继续有效，人工证据缺失不标完成。

- 当前基线：`e7458a0`，PR #73 Draft/Open，旧 head 的统一验证和安全检查均成功；旧安全结果不能覆盖 10 月 31 日到期后的状态。
- 验证：安全门禁单测、当前递归 OSV/gitleaks；任何依赖修复做安装/对应构建与回归，最终运行完整必需门禁。Agent 修复必须有失败到通过的回归、Python ruff/mypy/pytest、相关集成/契约及独立 Review。
- 所有一次性产物放 `temp/P013-upgrade-20261105/`；保持原工作区冲突、演示数据和已归档验收对象。
- 本轮完成条件：自动可验证修改真实通过，独立 Review 问题关闭；无兼容依赖路径、缺模型凭据或人工验证等阻塞分别留证，不使用新豁免代替修复。

2026-10-21 接手时，独立 worktree `D:/Workspace/projects/property-agent-p012-6b-closeout` 位于 `codex/p012-6b-status-20260927` / `751b65b`，无未提交改动；fetch 后确认其落后 `origin/main` 107 个提交、无独有提交。已从最新 main `e5006cd` 建立 `codex/p013-security-recheck-20261021`，只推进本计划的交付状态与安全升级路径复核。主仓库 M5 的 cherry-pick 冲突保持原状，不推进 P012 视觉迁移或 P014。

PR #51 已合并；ADR-017 当前批准范围、升级路径和例外期限以该 ADR 为唯一事实来源。正式录屏继续按用户决定延期，P012-6b 未完成，P013 保持 Active。10 月 21 日最初的 follow-redirects 与共享 Vite 补丁只改三个锁条目；随后已按用户授权实施递归门禁、Java/Python 依赖升级及 MinIO 回归。10 月 22 日本轮已迁入解析恢复生产修复和两处日期夹具修正，本工作区完整 Java、递归扫描、未提交差异密钥扫描及独立技术 Review 均已通过。当前范围见 §12；最新授权允许按既定五笔创建本地提交，不推送或创建 PR，扫描例外始终未扩大或续期。

以下为 2026-09-20 建立计划时的历史环境，不能作为当前导入路径或分支指引：

- 工作树：`D:/Workspace/projects/property-agent/.worktrees/miniapp`。
- 分支：`feat/owner-repair-miniapp`，基线 `3509e1b`（PR #42 合入后的 `origin/main`）。
- 当前 Git 状态在计划创建前为 clean。
- 现有移动能力全部位于 `apps/web`：业主 `/owner/*`，维修 `/repair/*`。
- 现有后端公开 API 已覆盖首期业务，但请求层依赖浏览器 Cookie、`document.cookie` 和 `X-XSRF-TOKEN`。
- Active Project Context/PRD 原先把小程序列为范围外；2026-09-20 已确认 P012 作为本地演示增量渠道，相关稳定文档正在本计划 P012-0 传播。批量页面编码仍受认证 PoC 门禁约束。

## 3 工作范围

### 3.1 包含

1. 新增小程序 workspace 应用、开发者工具配置示例、环境配置和统一验证命令。
2. 完成认证/请求 PoC：业主登录、维修登录、Session/CSRF、退出、401/403/409 错误和身份互斥。
3. 业主：首页、房屋摘要、账单列表/详情、报修列表/创建/详情/取消/反馈、对话列表/详情/发送消息/Agent 处理状态。
4. 维修：首页、本人工单列表/详情、接单、驳回、过程记录、图片上传和完工。
5. 复用现有 API 契约和业务权限，不新增数据库、不修改状态机、不扩大 Agent 权限。
6. 按视频提炼移动视觉，不复制视频品牌、素材或未实现功能。
7. 更新受影响的稳定文档、测试责任、追踪矩阵、CURRENT 和 CHANGELOG。

### 3.2 不包含

- 管理端小程序化或管理端新增功能。
- AppID、微信登录/手机号授权、微信支付、模板消息、生产域名、体验版/正式版、审核发布。
- AI 紧急度评分、角色切换、星级/标签评价，以及视频中超出现有系统的功能。
- 新后端业务 API、Migration、领域状态、Agent 工具或风险等级。
- 删除或替换原业主/维修 Web。

## 4 参考视频拆解与功能映射

本地视频时长约 11 分 55 秒、1280×720。约前 6 分钟为小程序参考，后半段为管理后台，后半段不进入 P012。

| 视频参考 | P012 对应页面 | 处理方式 |
|---|---|---|
| 蓝色渐变首页、快捷入口、统计卡片、最近工单 | 业主首页、维修首页 | 采用信息层级和视觉语言，数据使用现有 summary/list API |
| 报修分类、描述、图片上传 | 业主报修创建 | 复用现有分类、描述和最多 9 张图片规则 |
| 工单详情、进度时间线 | 业主/维修工单详情 | 复用既有详情与时间线字段 |
| 维修任务列表、接单、处理进度、完工图片 | 维修工单 | 首期完整迁移 |
| 业主评价 | 现有满意/不满意 + 文本反馈 | 不新增星级和标签 |
| AI 紧急度分数和智能建议 | 无 | 明确延期，不伪造后端能力 |
| 角色切换 | 无 | 维持业主/内部账号边界，不实现 |
| 视频后半段管理后台 | 现有 admin Web | 李彬后续处理，P012 不修改 |

视觉基线：浅灰背景、蓝色渐变品牌区、白色圆角卡片、状态色标签、24px 左右页面边距、单列信息流、底部导航、全宽主按钮、图片上传网格和纵向时间线。精确 token 在 Product Design/Design System 更新时冻结。

## 5 关键约束和权威事实来源

- `docs/features/F001-owner-repair-miniapp.md`：首期功能与验收。
- `docs/decisions/ADR-016-owner-repair-miniapp.md`：推荐工程形态与认证 PoC 门禁；Active 前不得安装新生产依赖。
- `docs/02-v1-prd.md`、`docs/03-product-design.md`：既有业主/维修业务、页面、角色与流程。
- `docs/04-domain-model.md`：工单、对话和账单状态机不变。
- `docs/06-api-contract.yaml`：请求/响应字段与公开端点；页面不手写重复接口类型。
- `docs/07-ai-agent-spec.md`：小程序只显示已有 Agent 结果，不新增 Agent 工具。
- `docs/08-quality-spec.md`：权限、契约、状态机、移动端 UAT 和回归责任。
- `docs/decisions/ADR-012-infrastructure-security-reliability.md`：服务端 Session + CSRF 安全基线；PoC 不能绕过。

## 6 目标目录与受影响文件

计划目录（ADR Active 后才能创建实现文件）：

```text
apps/miniapp/
├── src/
│   ├── pages/                 # 登录/身份入口等主包页面
│   ├── pages-owner/           # 业主页分包
│   ├── pages-repair/          # 维修页分包
│   ├── api/                   # 微信 transport、Cookie/CSRF、上传与错误适配
│   ├── stores/                # 业主/维修认证与最小跨页状态
│   ├── components/            # 小程序内复用组件
│   ├── styles/                # token、主题与安全区适配
│   └── utils/                 # 无副作用纯函数
├── manifest.json              # 本地开发配置，不提交真实密钥
├── pages.json
├── package.json
└── tests/
```

其他可能受影响文件：

- 根 `package.json`、`package-lock.json`、`scripts/verify.mjs`
- `packages/api-client` 的可复用类型/transport 边界（不手改生成文件）
- `docs/01-project-context.md`、`docs/02-v1-prd.md`、`docs/03-product-design.md`
- `docs/05-system-design.md`、`docs/08-quality-spec.md`、`docs/09-delivery-plan.md`
- `docs/design-system.md`、`docs/coding-conventions.md`、`docs/traceability-matrix.md`
- `docs/CURRENT.md`、`docs/00-index.md`、`CHANGELOG.md`

## 7 里程碑与实施顺序

### P012-0 文档与技术决策冻结

1. 李彬 Review `F001`、`ADR-016` 和本计划。
2. 确认 uni-app + Vue 3 + TypeScript、本地账号登录和首期范围。
3. 把 Project Context、PRD、Product Design、System Design、Quality Spec、Delivery Plan 和 Traceability Matrix 的冲突传播完毕。
4. ADR/Feature/ExecPlan 转 Active，完成编码就绪复核。

验收：文档无未关闭 Blocking；编码就绪从 Not Ready 变为 Ready。

### P012-1 工程 Spike 与认证 PoC

1. 创建最小 `apps/miniapp`，锁定兼容版本和构建命令。
2. 实现 `wx.request` transport、Cookie jar、XSRF Token、Problem Details/error mapping。
3. 验证业主登录/查询/修改/退出和维修登录/查询/修改/退出。
4. 验证两个 Principal 不串号、Session 失效可恢复、CSRF 缺失会被服务端拒绝。
5. 记录开发者工具设置与本地 API Base URL；不提交真实 AppID 或账号密码。

停止条件：Cookie/CSRF 无法稳定工作时停止，不开始页面迁移，转认证 ADR 评审。

### P012-2 小程序基础 UI 与导航

1. 建立 token、状态标签、卡片、空/加载/错误页、图片选择和底部导航。
2. 建立业主与维修独立认证 store、页面守卫和身份错误页。
3. 以视频参考实现首页视觉骨架，数据必须来自真实 API。

验收：两种身份首页在微信开发者工具可打开；未登录/错误角色正确跳转。

### P012-3 业主账单与报修

1. 账单列表、筛选、分页和详情。
2. 报修列表、创建、图片上传、详情、时间线、取消和反馈。
3. 附件部分失败、空数据、接口失败和版本冲突行为。

验收：AC-MP-002/003 通过，服务端权限负向测试保持通过。

### P012-4 业主物业对话

1. 对话列表/详情、创建和发送消息。
2. Agent processing 状态、先最终加载再停止轮询、失败重试和转人工提示。
3. 引用依据按现有字段展示，不泄露管理端字段。

验收：AC-MP-004 通过；不会复现终态漏拉最后一条 Agent 回复。

### P012-5 维修工单

1. 本人工单列表和详情。
2. 接单、驳回、过程记录、图片上传和完工。
3. 权限、状态与 `If-Match` 版本冲突提示。

验收：AC-MP-005 通过；未分配工单不可见/不可操作。

### P012-6 回归、演示与交付

1. 小程序静态、单元、构建和微信开发者工具冒烟。
2. Web/OpenAPI/Java 受影响专项；若只新增前端 channel，不重复无关 Python 全量。
3. Chrome/Edge 原移动 Web 回归，确认可回退。
4. 录制业主和维修关键链路，归档截图/录屏索引、已知限制和本地运行说明。
5. 独立 Review 后修复问题，更新 CURRENT/CHANGELOG 并提交 PR。

## 8 编码就绪门禁

当前结论：**Ready**。

已确认：

- 用户要求把业主端和维修端改造成微信小程序。
- 首期只在本地完成和录屏，不需要 AppID 或域名。
- 先按现有功能实现；管理端和视频新增功能不属于 P012。
- 现有角色、权限、API、状态机和 Agent 边界不变。

已关闭：

- `BLK-P012-001`（Closed，2026-09-20）：确认 uni-app + Vue 3 + TypeScript、本地账号登录、原 Web 保留。
- `BLK-P012-002`（Closed，2026-09-20）：F001、ADR-016 转 Active，稳定文档完成 P012 增量传播。
- `BLK-P012-003`（Closed，2026-09-20）：微信开发者工具人工验证业主/维修登录、Session 查询和 CSRF 退出全部通过，证据见 `evidence/P012-miniapp-evidence.md`。

关联稳定文档均为 Active、追踪矩阵为 Ready、无未关闭 Blocking，允许按 P012-2～6 顺序实施。

## 9 变更传播规则

1. 小程序从范围外变为增量渠道：先更新 Project Context 和 PRD。
2. 页面、导航、状态和异常交互：更新 Product Design 与 Design System。
3. 新应用、transport、认证边界和部署：更新 System Design、ADR-006/007/012 的关联说明及 ADR-016。
4. 若 API 不变，只更新调用渠道说明；若 PoC 证明必须改 API，先更新 OpenAPI 并单独评审。
5. 测试责任：更新 Quality Spec 和 Traceability Matrix。
6. 计划/进度变化：更新本计划、CURRENT 和索引；达到用户可见交付后更新 CHANGELOG。

## 10 验证与人工验收

### 最小自动门禁

- 小程序：类型检查、Lint、单元测试、生产构建（具体命令在 P012-1 锁定并回填）。
- 契约：`npm run check:openapi`、`npm run check:client`，仅当调用/适配边界受影响。
- Web：`npm run typecheck:web`、`npm run lint:web`、`npm run test:web`、`npm run build:web`。
- Java：认证与 owner/repair 相关目标集成测试；只有后端发生变更时才扩大到完整 Java 门禁。
- 安全：跨业主、未分配维修工单、错误角色、缺失 CSRF、过期 Session 和附件越权。

### 微信开发者工具人工 UAT

1. 业主登录 → 首页 → 账单详情。
2. 创建带图片报修 → 详情时间线 → 取消或反馈（按状态选择）。
3. 发送咨询 → 处理中 → Agent 回复或转人工。
4. 维修登录 → 本人工单 → 接单 → 进度 + 图片 → 完工。
5. 退出与重新登录；错误账号、断网、Session 过期和状态冲突提示。
6. 截图检查 375/390 宽度下无横向滚动、底部安全区不遮挡按钮。

## 11 风险与恢复方式

- 认证不兼容：PoC 失败即停，不用弱化安全的临时方案；保留 Web 演示入口。
- 新依赖/构建污染：`apps/miniapp` 独立 workspace；失败可还原新增目录和根锁文件，不影响 Web。
- 双端逻辑漂移：只复用 API 类型和纯业务规则，不复制服务端状态判断；验收以服务端响应为准。
- 附件部分成功：先创建对象后上传时保留唯一对象 ID，重试只上传附件。
- 轮询耗电/泄漏：页面隐藏/卸载时停表，终态前最终加载，失败不误停。
- 视频参考侵权/错配：只借鉴布局语言，不复制品牌、素材、账号或未确认功能。

## 12 进度

### 2026-10-21 全库递归门禁与 Java/Python 安全修复（本地验证完成）

用户明确授权按顺序完成递归漏扫修复、Java/Python 漏洞核实与分批升级、对应回归和完整递归复扫。复用本计划及既有安全要求，不新增业务功能、接口、状态机或权限规则；Spring Boot 保持 4.1.x / Java 17，Python 保持 3.13，优先兼容补丁及原有父依赖范围。七份已有文件修改全部保留；不扩展或续期 ADR-017，不提交/推送，录屏继续延期。

- [x] 阶段 S1：递归/native 参数、OSV 明确提取错误的失败阻断、无未接受问题文案及 CI 回归接线完成；6 项 Node 行为回归通过，包含真实子进程零退出的提取错误阻断，红绿证据已保存。真实递归门禁已对未修复漏洞返回 1；一次 deps.dev RPC EOF 造成 Maven 回退直依赖的现象已记录，后续采用 native 并对提取错误失败阻断，不能把该次缩水到 6 项的输出当作漏洞减少。
- [x] 阶段 S2：结合有效依赖树、官方公告与父约束核实 6 条 Critical，已完成 Python 信任库/传递依赖与 Java BOM/必要组件升级；MinIO 8.6.0 补齐同版 OkHttp JVM 5.1.0 实现，SDK/XML 回归及 Python 130 项通过。未新增接受项；有效版本与具体证据沿用本节方案及 `temp/P013-recursive-security-20261021/`。
- [x] 阶段 S3：受影响回归、本工作区完整 Java 1142/1142、生产 JAR 真实 PDF 解析、递归/native OSV + Gitleaks、含五个未跟踪文件的差量密钥扫描均通过；独立技术 Review Blocking/Major/Minor=0。失败历史与验证限制保留，五项例外未清零，不能据此正式发布或归档 P013。

验证与恢复：沿用现有业务测试，不削弱断言；锁文件/依赖声明逐批保留前后快照，异常时只恢复本批改动。Java 广泛依赖变更须运行 `mvnw verify`（含既有隔离 Testcontainers）；Python 运行锁一致性、ruff/mypy/pytest。只有测试实际需要时使用缓存的 PostgreSQL/MinIO 镜像建立隔离容器，不操作已有业务服务/数据。新日志与验证摘要统一放 `temp/P013-recursive-security-20261021/`。

本轮方案与就绪核对：Maven 有效运行树已确认原 Tomcat 11.0.22、Spring MVC 7.0.8、Jackson 2.21.4/3.1.4、MinIO 8.5.17、Log4j 2.25.4、PostgreSQL 42.7.11。官方最新同线 Boot 4.1.1 管理 Spring 7.0.9、Log4j 2.25.5、PostgreSQL 42.7.13，但 Tomcat 11.0.24、Jackson 2.21.5/3.1.5 仍未覆盖全部修复；采用 Boot 4.1.1，并仅补 Tomcat 11.0.25、Jackson 两套 BOM 2.21.7/3.1.7，以及 MinIO 8.6.0。Python 在既有父依赖范围内精确更新 certifi 2026.10.19、langgraph-sdk 0.4.4、urllib3 2.8.0，保持 Python 3.13 和 LangGraph 主包不变。版本元数据与公告在 `upstream/`；无新的业务/安全接受决定。已核对当前未启用容器 DIGEST、FORM 或 Spring SSE/XSLT 视图，但仍按 SCA 修复，不豁免；certifi 确实用于出站 HTTPS，旧 CA 信任断言已复现失败。实施授权来自本轮用户请求，最终需独立技术 Review 与完整递归复扫。

#### 2026-10-22 验证补丁迁入与完整门禁（本地验证完成，按授权本地提交）

用户已明确授权在本第三工作区保留既有安全升级，迁入独立验证副本中已完成红绿回归、完整 Java 回归及独立技术 Review 的解析恢复修复和两处日期夹具修正。复用 System Design §11.3 的保守恢复要求及上海自然日规则，不增加业务权限、公开 API、Migration 或依赖：活 owner 保留；Linux parser 用严格原生 v2 身份和完整命令校验后才终止；旧格式或身份不确定时保留材料。日期夹具仅两行改用上海自然日，原断言保留。范围与就绪事实沿用已有核查和本轮授权，无新增待决业务语义。

迁入前保存现有差异/索引/哈希；迁入的七个 Java 文件须与已验证来源逐字节一致，索引文档在既有安全记录上精确合并。原 ParserProcessTest、POM/锁、MinIO 回归和 ADR-017 例外不因迁入而改动。目标验证使用本工作区 Boot 4.1.1 等升级后依赖，在固定 JDK 17.0.18+8 / Maven 3.9.9 的 Linux 原生目录中先跑解析恢复/知识导入/MinIO 定向，再完整 `mvn verify`；随后运行现有递归/native 安全门禁及含未跟踪文件的差量密钥扫描。不得移用独立副本的 1140 项通过作为本工作区结果，也不为时钟偏差调整生产语义、系统时钟或测试容差。

唯一执行记录沿用 `temp/P013-recursive-security-20261021/java/report.md`，迁入清单和新日志同目录保留，原失败记录不覆盖。本工作区最终完整 `mvn -o -B -ntp verify` 已 exit 0、1142 tests / 0 failures / 0 errors / 0 skipped（90 suites，25:03），包含 JAR 3.5.1 与 Boot 4.1.1 打包；定向 34/34、失败类隔离复跑 68/68、门禁回归 6/6 及实际递归/native OSV + Gitleaks 均通过。639 个 Java 文件及 POM/锁/扫描输入与容器消费快照匹配，原有依赖/门禁/MinIO/ADR 修改未被覆盖。生产 JAR 真实 PDF 解析入口已 exit 0，文本和 v2 五行身份均验证；未提交差异密钥扫描无泄漏，独立技术与证据 Review Blocking/Major/Minor=0（含文档 Minor 已关闭）。仅回收本轮精确标记的容器，236 个测试容器无残留；主仓库冲突/索引/原改动与保护清单相同，Vite 15174 直连 HTTP 200，未占回 15173。

首轮完整 1142 项曾有 62 个 JDBC 连接错误；未改代码/环境的隔离复跑及下一轮完整测试均通过，不据此声称已证明唯一基础设施根因。下一轮测试虽 1142/1142，但离线打包缓存缺失导致 Maven exit 1；已按实际 JAR 3.5.1 目标补齐缓存并完成打包，再取得上述最终不筛选测试的完整 verify exit 0。各轮 XML、退出码和收尾 Surefire/连接池 ERROR 日志均保留，不用测试绿灯覆盖生命周期失败。第三工作区外的 M5 冲突不处理，录屏继续延期，五项例外及 2026-10-31 到期日不变；未运行新的远端 CI，不提交/推送，不归档 P013 或正式发布。

**2026-10-22 最新本地提交授权**：用户已确认按五笔建议提交递归门禁、依赖升级、解析恢复、日期夹具和最终文档。该授权替代此前本任务的“不提交”约束，仅允许本地 Commit；每笔须先核对显式文件范围、暂存差异及文件字节，不纳入 `temp/` 等临时材料。三份共享进度文档在第五笔同步此授权；源码及依赖不变，复用组合末态的有效验证，不声称每个中间提交均独立通过完整门禁。实际 SHA 与逐笔暂存审计保存在原任务本地报告；不 Push、PR、Merge，不处理 M5 冲突，不扩大或续期 ADR-017，录屏继续延期，P013 不归档。

#### 2026-10-22 PR #73 远端 CI 随访（最小补丁与验证）

用户随后授权推送五笔提交并创建草稿 [PR #73](https://github.com/LiBin-2580/property-agent/pull/73)，再自主处理 CI/Review、必要修复与本轮自检，允许提交推送更新 PR，无需重复确认。该新授权替代此前本任务仅本地提交的限制；仍不合并、不处理 M5 冲突、不扩大或续期 ADR-017，正式录屏继续延期。

原远端 head `b872c085` 的安全 Job `119460775888` 中门禁 6/6、三清单递归提取均成功，但新增命中 `@vitest/mocker 4.1.11` 的 [GHSA-qxg6-89mg-rqv8](https://github.com/vitest-dev/vitest/security/advisories/GHSA-qxg6-89mg-rqv8) 与 [GHSA-xp26-3454-mjgp](https://github.com/vitest-dev/vitest/security/advisories/GHSA-xp26-3454-mjgp)，均为 Medium；官方 4.x 修复版为 4.1.12。此轮为真实依赖漏洞，不是提取失败或仅测试负向输出。原统一验证 Job `119460776423` 随后失败：Java 1142 项 / 0 failures / 1 error，唯一错误为 MinIO 官方镜像拉取 404；并非 SDK 断言失败，Python 阶段尚未执行。原失败记录保留，不能写成原 CI 已通过。

Vitest 补丁仅改 Web/小程序两个 pin 和根锁中 Vitest 与七个精确耦合 `@vitest/*` 项；官方精确 npm 元数据、完整 `npm ci`、`npm ls` 与前后结构比较通过，其他条目（含 chai 6.2.2、tinyrainbow 3.1.1）不漂移。Web 类型/Lint/构建及 52 文件 / 360 项测试通过（16 项既有 Lint warnings）；小程序类型/构建通过，38 passed / 4 项既有凭据集成 skipped；六项门禁回归通过。递归/native OSV 2.5.0 实际提取 JS 790 / Java 23 / Python 57 个包，既有例外过滤后无未接受问题，Gitleaks 8.30.1 扫描 505 个历史提交通过；根 manifest、DCloud/Vite、生产源码、Java/Python 依赖和例外配置不变。

MinIO 镜像问题归类为外部测试基础设施失效：官方 Quay 同版本无 manifest、历史官方二进制入口 410，第三方镜像身份未获证实，均不据此改用未知镜像或跳过测试。CI 和 [本地共享脚本](../../../scripts/build-minio-test-image.sh) 改从已验证签名 tag 对应的官方源码 commit `07c3a429bfed433e49018cb0f78a52145d4bedeb` 构建测试专用镜像。源码归档 SHA-256 固定 `8819e3e7817e46b7b3798f8f200ead208562e571563c2e040352378031abe9f2`，Go 固定 1.24.2，沿用模块校验并禁止自动改 toolchain/module；不覆盖原官方缓存镜像、不替换生产部署。真实脚本已构建 linux/amd64 scratch 镜像；Linux JDK 17.0.18 / Maven 3.9.9 的 `mvn -o -B -ntp -Dtest=MinioSdkIntegrationTest,MinioXmlSecurityTest test` exit 0，2/2、0 failures/errors/skipped（26.107s），覆盖真实对象创建/上传/读取/元数据/列表/删除及 XML 安全回归。SDK 测试仅换镜像引用，原断言不变；本地准备操作见 README。

合成安全回归限定临时文件与 loopback 随机端口，不占用 15173/15174、不读取真实秘密。旧版 mock URL 执行 canary 的断言 exit 1，新版同一用例 exit 0，URL 保持为数据、canary 未执行；反斜杠泄露在本项目 Windows + Vite 7.3.7 组合下未复现，不伪写双漏洞行为均有红灯。独立差量技术 Review Blocking/Major/Minor=0，不能替代项目成员审批；Jev 未配置，未称其批准。新日志、XML、归档哈希和 Review 沿用 `temp/P013-recursive-security-20261021/pr73-vitest-followup-20261022/`，不加入提交。此前 1142 项本地完整回归是原镜像/输入基线；当前镜像定向已通过，最新 head 的完整统一 CI、递归复扫和成员 Review 以 [PR #73](https://github.com/LiBin-2580/property-agent/pull/73) 最新检查为准，跟进结果及自检写入原本地报告和 PR，不将旧 head 的结果套用到新 head。

### 2026-10-21 授权安全补丁

- 用户授权在本 worktree 连续完成最小补丁、锁定工具安装、受影响回归和安全扫描；不提交/推送，不扩大或续期 ADR-017 例外，正式录屏继续延期。复用 ADR 当前依赖范围与补丁方案，适用就绪事实明确，无新增业务、权限、API 或状态机语义。
- 锁文件仅三条 entry 的 version/resolved/integrity 发生变化：follow-redirects 1.16.0 → 1.16.1、根 Vite 7.3.6 → 7.3.7、h5 嵌套 Vite 6.4.3 → 6.4.4；官方 registry 元数据、父范围与前后结构比较通过。小程序 Vite 5.2.8、DCloud cohort 和其他条目不变；全新 `npm ci` exit 0。
- 小程序 typecheck/test/build 均 exit 0（38 passed / 4 项既有真实凭据集成 skipped）；Web typecheck/lint/test/build 均 exit 0（360/360、Lint 0 error / 16 warnings）。真实双 loopback HTTP 对照确认 follow-redirects 旧版两种敏感头跨源泄露可复现、新版不泄露，6 项断言通过；只用合成数据，临时服务器已关闭。
- OSV-Scanner 2.5.0 与 gitleaks 8.30.1 已从官方 Release 安装至本机独立版本目录，SHA-256 与发布摘要一致。`npm run verify:security` exit 0：根 JS 锁文件提取 790 个包，在五项既有例外下无未接受问题；gitleaks 扫描 500 个提交无泄漏。该脚本本次默认未递归扫描其他目录，不把根锁文件结果称作所有生态全量扫描。
- 补丁后原始 npm audit 仍 exit 1（22 high / 5 moderate，含传递依赖聚合）；follow-redirects 已无命中，Vite 命中只剩小程序 5.2.8，对应既有精确包例外。不能把配置接受后的 OSV 成功解释为依赖无漏洞。例外文件内容与补丁前、HEAD 完全一致，到期仍为 2026-10-31。
- 补充 `osv-scanner scan --recursive --config osv-scanner.toml .` 已完成并 exit 1：递归提取 root lock 790 包、uv.lock 57 包及 pom.xml 22 包，Maven/PyPI 共 12 个包报告 33 条漏洞（6 Critical / 15 High / 12 Medium）。Java/Python 依赖文件与 HEAD 无 diff；本轮不扩大修复范围或加例外，需另行核对实际依赖、可达性与兼容修复，再递归复扫。不能因现有根目录脚本通过而宣称全库安全通过。
- 独立 Agent 技术 Review 已完成：三个锁条目补丁 Blocking/Major/Minor 均为 0，并单独确认上述递归失败与作用范围；首个审查通道因配额中断未计为完成。审查报告为 `temp/P013-security-patch-20261021/independent-review.txt`，不替代另一名项目成员批准。Gitleaks 对当前未提交差异另扫通过。
- 锁前快照、registry/工具校验信息、回归、HTTP 对照及扫描日志位于 `temp/P013-security-patch-20261021/`。本轮不关闭计划或准备合并；Java/Python 业务代码未变，未重跑其全量测试，正式录屏和真实凭据集成不以本次自动化代替。

### 2026-10-21 接手与安全复核（补丁前基线）

- GitHub REST 与本地提交祖先检查确认 [PR #51](https://github.com/LiBin-2580/property-agent/pull/51) 已于 2026-10-04 11:28:21（Asia/Shanghai）合入 main，merge `1c94432a7b6aca8466a8dc1e6b39f5ee83f97edc`；其 head `b860c3d` 的[统一验证与安全扫描](https://github.com/LiBin-2580/property-agent/actions/runs/37129450196) 均为 `completed/success`。原 Review 补证与 ADR 激活已完成，无需重新等待。
- 最新 main 已包含 PR #53 的安全修复和 ADR-017 Active v1.1.2；本轮仅补复核事实，不改变既有批准范围。五项例外的实时升级约束与新增未接受问题见 [ADR-017 升级复核](../../decisions/ADR-017-dcloud-build-security-exceptions.md#2026-10-21-升级复核)。到期日仍为 2026-10-31，不自动续期。
- 当前锁文件全新安装首次因 registry `ECONNRESET` 失败；用 `npm ci --no-audit --no-fund --prefer-offline --fetch-retries=2 --fetch-timeout=30000` 重试成功（807 个包）。`test:miniapp` 为 38 passed / 4 skipped（真实凭据集成），`typecheck:miniapp` 与 `build:miniapp` 均 exit 0；未执行微信人工录屏，也未提供真实凭据运行被跳过的集成用例。
- `npm audit --json --package-lock-only` exit 1（23 high、5 moderate，含传递依赖聚合，不能解读为 28 个独立漏洞），发现既有例外以外的补丁候选；`npm run verify:security` 因本机缺少锁定版 OSV-Scanner/gitleaks 而 exit 1，尚未进入扫描。没有新增漏洞接受或安全门禁通过结论。
- 本地命令输出、PR 元数据、上游 registry 摘要与 audit JSON 保存在 `temp/P013-security-20261021/`。本次只核对升级路径；补丁候选未安装或完成兼容性验证。后续实施补丁时按 ADR 所列验证顺序推进。
- 正式录屏继续延期，七段 MP4 与元数据仍 Pending；P012-6b 和 P013 归档均不勾选。不重复实施已完成的 Review 补证，不恢复其他活动计划。

### 2026-10-03 最终审批登记

2026-10-03 20:39 CST，李彬在 [PR #50 评论](https://github.com/LiBin-2580/property-agent/pull/50#issuecomment-5969251546) 明确确认“review通过，同意合并”；覆盖 head `cebbedf`（含 ADR-017 v1.1.0），PR 已由李彬合入 main（`1d85043`）。两个 CI check 均成功，见 [CI run 37107176423](https://github.com/LiBin-2580/property-agent/actions/runs/37107176423)。
当时 ADR-017 登记为 Active v1.1.1；后续安全修订见 ADR 当前版本。正式微信录屏继续延期，P012-6b/P013 未关闭。

### 2026-10-03 braces 新安全公告

- PR #50 的 `npm run verify` 成功，`verify:security` 在 OSV 阶段因 `braces@3.0.3 / GHSA-vfj7-8cjw-p6xm` 失败；公告 CVSS 8.7，当前无修复版本。该依赖由 DCloud CLI 的 chokidar/fast-glob 构建链传递引入，不是本 PR 文档变更新增。
- 提议在 `osv-scanner.toml` 使用 `IgnoredVulns` 仅接受确切 GHSA ID 至 2026-10-31，不对 `braces` 的未来其他漏洞整体放行；正式发布前必须清零。处置证据见 [braces 安全 Review 记录](../../../evidence/P013-braces-security-review-20261003.md)。
- 该风险未包含在 PR #49 对 ADR-017 v1.0.0 的批准范围内，因此 ADR-017 v1.1.0 重新进入 `Review`。李彬确认且远端安全门禁成功前，PR #50 不合并，P013 继续保持 `Active`。
- 第二次远端扫描确认 braces 确切 GHSA 例外生效，OSV 输出 `No issues found`；随后 gitleaks 报告 1 条未定位命中。为避免盲目加 allowlist，安全命令保留 `--redact` 并增加 `--verbose`，下一轮仅输出脱敏后的规则、文件和提交定位；查明前门禁继续阻塞。
- 第三次远端扫描将 gitleaks 命中定位为其他分支 P016 集成测试中的固定 `Idempotency-Key`；脱敏核对确认不是凭据。使用提交 + 文件 + 规则 + 行号的精确 fingerprint 排除该历史误报，不修改 P016、不放宽整个文件或规则；等待下一轮 CI 验证。

### 2026-10-03 Review 与 ADR-017 收口

- PR #49 head `751b65b` 的 `npm run verify` 与 `verify:security` 均为 `completed/success`；PR 于 2026-10-02 由李彬合入 `main`，merge commit `8358a092f67f6906504b350810197e5e8b5049db`。
- 2026-10-03，李彬在 PR #49 Conversation 明确评论“Review 通过，同意 ADR-017 转为 Active”。该普通评论作为可定位成员审批证据登记，不伪写为 GitHub formal `APPROVED` review；Review 补证完成，ADR-017 转为 `Active`。
- 正式微信录屏仍按用户决定延期，七段 MP4 与文件名、路径、时长、日期、对应提交和证据索引均未提供；P012-6b 保持未完成，P013 保持 `Active`。

### 2026-10-01 录屏延期决定

- 用户确认将 P012-6b 正式微信录屏延期，暂不设虚构完成日期；延期不阻塞代码、安全修复和 PR #49 的 Review/合入，但继续阻塞 P012-6b 勾选及 P013 归档。
- 延期期间保留七段录屏清单、构建提交和 MP4 登记模板；恢复时使用最新干净 `main` 构建并重新登记实际提交，不使用旧构建或截图替代。
- Review 补证和 ADR-017 本地演示风险边界仍按各自条件推进；录屏延期不改变三张既有验收工单的保护要求。

### 2026-09-27 P012-6 当前复核

- P012-6a、P012-6c1、P012-6c2a、P012-6c2b 已完成；PR #43 已由 `bccdce5` 合入 `main`，远端 `npm run verify` 与 `verify:security` check 均成功。
- P012-6b 仍未完成：在已检查的仓库、登记 worktree 和相关本地工作区未找到正式微信 MP4，尚未收到可登记的视频；不能据此断言其他成员未录制。
- GitHub REST API 对 PR #43 的 formal reviews 查询返回 0 条 review、0 条 `APPROVED`、0 个 requested reviewer。计划与后续交接中“李彬 Review 通过”的项目记录保留，但当前缺少可独立复核的审批记录，需维护者确认。
- 微信开发者工具已安装，但本次接手没有可用的桌面点击/录屏工具通道；自动化端口也未形成可复验的平台 UI 证据。这是能力限制，不是已收到的权限拒绝。不得用 Web 回退、静态截图或伪造数据替代。
- 当前结论：PR #50 已由李彬 Review 并合入，两个 CI 成功，ADR-017 已激活。七段正式微信 MP4 及元数据/索引仍缺失，P012-6b 未完成，P013 保持 Active。恢复录屏后通过适用最终门禁再评估归档；全部漏洞例外仍按到期日/正式发布门禁清理。

### 2026-09-21 收工 / 下一次接续

今天的代码、自动/人工验收和截图作为已保存基线保留；等待李彬今晚提供前端修改计划，用户倾向 2026-09-22 核对后再实施。当前不继续改功能，正式录屏暂缓，PR #43 保持 Draft 且不合并。新计划内容尚未收到，不提前扩大范围；原"今日交接"记录（runbooks/P012-handoff-20260921.md）已于 2026-11-19 删除，需要时从 Git 历史找回。录屏手册暂作参考，待前端稳定后再由李彬录制。

### 2026-09-21 P012-6 交付检查执行范围

- WIP=1：仅推进 P012-6，保护 P012-5 原有修改与两张人工验收工单，不重置演示库。
- 先复现 Nginx 大图上传限制；若合法 10 MiB 图片被代理拦截，按 System Design §11 限制对齐原则，仅调整 API 入口请求体上限，保留 Java 的单文件/数量/权限校验。使用新建独立样本，验证合法上传、超限与无副作用。
- 检查原移动 Web 的 Chrome/Edge 375/390 宽度登录、只读列表/详情和退出，不模拟 API 成功；本机内置浏览器初始化报 `Importing module node:process is not allowed`，改用仓库 Playwright 真实浏览器验收，不访问内置浏览器调试通道。
- 更新已过时的小程序 README、录屏步骤与证据索引；正式微信录屏不得用 Web 回退录屏或静态截图合成代替。
- 复用未变生产代码已通过的最终门禁；新增配置/测试先跑直接关联的验证，发现跨模块影响再扩大。不把同一代理自查写成另一成员独立 Review；PR 的核心变更审批由李彬完成，未经审批不合并。

### 2026-09-21 拒单/冲突与最终 Review 范围

- 验证真实页面处理函数的拒单返回、409 刷新、重复提交保护与附件失败重试；按失败回归修复发现的问题。
- 用隔离 Testcontainers 数据验证拒单回待派单、原维修人员失去访问权、旧版本/错误状态不产生副作用；用真实 HTTP multipart 验证 10 MiB 边界及超限错误映射。
- 最终代码运行小程序、Web、OpenAPI/Client 和完整 Java 门禁。Python 未变更，按 §7 P012-6 的受影响范围不重复运行无关 Python 全量。
- 尝试微信 CLI 自动化；平台连接不可用时记录环境限制，页面行为测试与 API 测试不得标成微信人工截图证据。

- [x] 2026-09-20：从最新 `origin/main` 创建 `feat/owner-repair-miniapp` 独立 worktree。
- [x] 2026-09-20：完成本地参考视频拆帧与前后半段范围识别。
- [x] 2026-09-20：审计现有业主/维修 Web、认证边界和 Active 文档冲突。
- [x] 2026-09-20：创建 F001、ADR-016 与 P012 Review 草案。
- [x] 2026-09-20：确认 uni-app + Vue 3 + TypeScript、本地账号登录和原 Web 回退边界，关闭 BLK-P012-001。
- [x] 2026-09-20：F001/ADR-016 转 Active，完成稳定文档传播与编码就绪复核，关闭 BLK-P012-002。
- [x] P012-1a：最小工程、Cookie/CSRF transport、单元测试、真实 Java API 集成与 mp-weixin 构建。
- [x] 2026-09-20：P012-1b 微信开发者工具完成业主/维修登录、Session 和 CSRF 退出，归档 6 张证据并关闭 BLK-P012-003。
- [x] P012-2a：正式登录页、业主/维修身份状态与守卫、统一样式/状态组件、分区底部导航、真实 API 首页摘要和占位业务入口。
- [x] 2026-09-20：P012-2b 微信开发者工具检查两种身份首页、导航和退出；用户确认其余页面正常，业主退出入口与微信胶囊重叠问题已下移修复并重新构建。
- [x] P012-3a：业主账单列表/筛选/分页/详情，报修列表/创建/图片上传/详情/时间线/取消/反馈代码与自动门禁。
- [x] 2026-09-20：P012-3b 微信开发者工具完成账单、报修创建/附件/详情和取消申请复验；后端取消契约漂移与空时间线已修复，用户确认通过。
- [x] P012-4a：对话列表/分页、新建诉求、详情消息、发送、处理状态、终态最终刷新、引用依据和转人工提示代码与自动门禁。
- [x] P012-4b1：微信开发者工具验证普通回答、引用依据与终态停轮询。
- [x] P012-4b2：微信开发者工具验证低置信度转人工。
- [x] P012-5a：维修工单列表/筛选/分页、详情、接单、拒单、进度、附件、完工与冲突刷新代码和自动门禁。
- [x] P012-5b1：微信开发者工具验证待接单 → 接单 → 处理进度 + 图片 → 完工图片 + 提交完工，最终为待验收；2026-09-21 14:22 截图与后台状态已核对归档。
- [x] P012-5b2a：拒单/旧版本/错误状态的隔离集成、真实 API 和实际页面处理逻辑通过；拒单原因保留，原维修人员失去访问权，冲突请求无副作用。
- [x] P012-5b2b-1：微信用户实际点击验证版本冲突；旧版本拒单 409、明确提示、关闭表单并刷新，后台仍待接单且无拒单副作用，2026-09-21 截图归档。
- [x] P012-5b2b-2：2026-09-21 微信用户正常拒单后返回列表；后台核对工单待派单/版本 3、原因保留、分配解除，原维修账号全部列表无此工单且详情返回 404。人工截图与 API 证据已归档；不是自动化工具通过声明。
- [x] 2026-09-21：P012-5 自 Review 修复表单过期、重复提交、附件重试、列表竞态和上传并发容量问题；最终 Java 740/740、小程序 39 项 + 独立真实写入抽查 1 项、Web 和契约检查通过。
- [x] P012-6a：复用当前生产代码最终回归；修复 Nginx 默认体积限制并通过真实代理上传/超限/CSRF/数量边界测试，Chrome/Edge 375/390 回退 8/8 通过，README 与录屏手册已更新。
- [ ] P012-6b：李彬录制正式微信主链路，补 MP4/时长/日期/提交与脱敏索引（2026-09-21 用户确认由李彬负责）。
- [x] P012-6c1：提交 `d05d237` 已推送至 `feat/owner-repair-miniapp`，创建 [草稿 PR #43](https://github.com/LiBin-2580/property-agent/pull/43)，未合并 main。
- [x] P012-6c2a（2026-09-22 当时状态）：验证 Vitest 4.1.11 的类型、36 项普通测试和 mp-weixin 构建；后发现 Vitest 4.1.11 与 vite-plugin-uni 组合在 npm 全新解析（npm 11.9/11.19 均复现）下会丢失 express/cac 依赖链，为保证当时 CI 从零可复现，回退 Vitest 3.2.7 并为 mocker 漏洞补充限时 OSV 豁免；2026-10-01 的重新验证与最终升级见 P012-6c2c1。
- [x] P012-6c2c（2026-09-22 当时状态）：根 `package.json` overrides 将可修复的 10 组高危传递依赖提升到修复版本（`@babel/core`、`@intlify/*`、`adm-zip`、`ws`、`express`、`jpeg-js`、`path-to-regexp`、`postcss`、`postcss-selector-parser`、`body-parser` 链），`npm audit` 13 high → 1 high；当时 OSV 豁免清单仅保留 Vite 5.2.8、esbuild、phin、Vitest 3.2.7，后续 Vitest 两项已由 P012-6c2c1 退出。
- [x] P012-6c2b：项目记录李彬 Review ADR-017/PR #43 通过，远端 CI（verify + verify:security）全绿；PR #43 于 2026-09-22 合入 main（merge commit `bccdce5`）。2026-09-27 GitHub formal reviews 查询未找到 review/approval 记录，审批证据待维护者确认。
- [x] P012-6c2b-review-evidence（2026-10-03）：李彬在 PR #49 Conversation 对 head `751b65b` 明确给出“Review 通过”的结论；评审人、日期、覆盖提交、范围、结论和来源已登记至 [Review 补证记录](../../../evidence/P012-6c2b-review-evidence-20260927.md)。该证据为普通 PR 评论，不伪写为 GitHub formal `APPROVED` review。
- [x] P012-6c2c1-vitest-exit（2026-10-01）：独立空依赖 worktree 中将 miniapp Vitest 升级到 4.1.11，`npm ci`、小程序三项门禁和完整 `npm run verify` 通过，移除 Vitest/@vitest/mocker 两条 OSV 例外；证据见 `evidence/P012-6c2c-vitest-security-exit-20261001.md`。
- [x] P012-6c2c-security-review（2026-10-03）：李彬在 PR #49 Conversation 同意 ADR-017 转为 `Active`，本地演示风险边界完成 Review。Vite 5.2.8、esbuild 0.20.2、phin 2.9.3 三条剩余例外仍必须在 2026-10-31 或任何正式发布前清空；若上游仍无兼容版本，必须由新的 Active 决策明确接续处置，不能静默续期。
- [x] P012-6c2c2-braces-review（2026-10-03）：李彬确认 PR #50 并合入，head `cebbedf` 两个 CI 成功，ADR-017 已激活；审批和门禁来源见 [安全处置证据](../../../evidence/P013-braces-security-review-20261003.md)。

## 13 发现与意外

- Active 上游文档明确把小程序列为 V1 范围外，不能直接把聊天需求当作已经生效的稳定需求。
- 现有浏览器 HTTP 层直接读取 `document.cookie`；小程序必须提供 transport/Cookie/CSRF 适配，不能直接复制页面请求代码。
- 视频后半段主要是管理后台，与李彬“管理端后续再加”的分工一致，不能纳入曾旭辉的小程序首期。
- 参考视频的若干功能在当前项目没有服务端事实；首期只迁移已有能力。
- 2026-10-01 的历史复核确认 DCloud 当时仍锁定旧 Vite/esbuild/Jimp，Vitest 4.1.11 全新安装成功并退出两条例外；当时剩余三项包级例外。随后新增的精确 GHSA 例外及 2026-10-21 升级复核统一维护在 ADR-017，不能把“三项”历史快照当作当前清单。
- 微信开发者工具 Stable v2.01.2510280 能导入构建产物，但当前机器 CLI automation/service port 启动超时；真实 Java API 同语义 transport 集成测试 2/2 已通过，平台 UI 仍需人工点击完成最终认证证据。
- CLI automation/service port 失败不影响手工平台 UAT；人工在同一 DevTools 版本验证两种 Principal 的登录、Session 和 CSRF 退出全部成功。
- uni-app 原生 tabBar 不能按 Principal 动态切换两套菜单；P012-2 使用受身份约束的自定义底部导航，业主 4 项、维修 3 项，导航模型通过纯函数测试隔离。
- `uni.chooseMedia` 官方类型在当前 DCloud 版本声明为 callback API，不能依赖 Promise 返回；P012-3 使用显式 callback→Promise 适配。多图按同一 `files` 字段逐张上传，任一失败保留已创建工单并显示部分成功提示。
- P012-3 人工走查发现 OpenAPI 已声明 `requestCancelWorkOrder`，但 Java `OwnerWorkOrderController` 未实现端点，且 `canCancel` 始终错误返回 false。失败集成测试先复现后，补齐业主取消申请端点、绑定授权、状态/版本校验、时间线和 `canCancel` 计算；完整工单集成测试 21/21 通过。
- P012-4 不能复用浏览器 `document.visibilityState`；小程序轮询改用 `onShow/onHide/onUnload` 生命周期。每个 tick 先拉详情再判断终态，加载失败继续轮询，避免复现 IMP-007 漏掉最后一条 Agent 回复。
- P012-4 首次微信运行在详情页因 `Array.prototype.at()` 不受当前基础库稳定支持而中断渲染；改用兼容下标 helper，并增加空/非空数组回归。构建产物静态检查确认 `.at(` 为零。
- P012-4 微信热编译或 Java 重启后可以出现前端内存身份仍存在、Cookie jar 已丢失的失配。原守卫直接信任内存身份，且对话列表在认证失败时跳过 `finally`，会永久停在 loading。修复后每次页面守卫都向服务端复核 Session，列表认证失败也会正常收口 loading 并回到登录页。
- P012-4 低置信度转人工的后端事实是 `WAITING_STAFF + AGENT_ACTIVE + RESULT`，而不一定保持 `WAITING_HUMAN`。原小程序只按 processingState 显示横幅，导致 WorkItem 已创建、Agent Run 已成功时仍缺少明确的转人工说明。现增加组合状态映射并覆盖终态回归。
- P012-5 实施时发现 OpenAPI/Web 已声明维修端附件上传，但 Java `RepairWorkOrderController` 缺失 `/repair/work-orders/{id}/attachments` 路由。先用集成测试复现本人上传 404，再补齐路由与“必须分配给当前维修人员”的服务层校验；最终 Review 对齐该上传契约：本人 201、同租户取消分配后 403/FORBIDDEN 且不新增附件、跨租户/不存在对象 404。
- `getRepairWorkOrder` 对非本人工单的实现与安全测试使用 404 隐藏资源存在性；2026-09-22 已按实现校准契约：`getRepairWorkOrder` 的 403 改为 404，`accept/reject/progress/complete` 补充 404（工单不存在或非分配给本人），`attachments` 补充 404（工单不存在）并保留 403（工单存在但非本人）。OpenAPI v1.1.9，生成 Client 同步，契约与实现一致。
- P012-6 复现代理上传 2 MiB 返回 413；Nginx `/api/` 增加 91m 请求体上限后同一探针返回 201，10 MiB、超限、缺 CSRF、9 张容量真实链路验证通过。Java 文件/权限限制未放宽。
- P012-5 首次微信人工走查的接单与“处理中”界面通过，但选图后上传失败。取证确认微信压缩后文件约 3.8 MiB，业务契约允许 10 MiB，但 Spring 默认 multipart 单文件上限仅 1 MiB，请求在控制器前被拒并误报 500。现已将 HTTP 层调整为单文件 10MB/请求 91MB，业务层仍强制 10 MiB、9 张、MIME 和文件头校验，并将容器超限正确映射为 `400 INVALID_FILE`。微信生成的同一张 3.8 MiB JPG 真实上传已返回 201。

## 14 决策日志

- 2026-09-20：小程序采用增量应用思路，保留原 Web 作为回退，不在首期替换管理端。
- 2026-09-20：推荐 uni-app + Vue 3 + TypeScript，但在 ADR-016 Active 前不安装依赖。
- 2026-09-20：认证 PoC 为硬前置；失败时重新评审认证架构，不关闭 CSRF、不临时发长期 JWT。
- 2026-09-20：参考视频只定义视觉和信息层级，不自动扩展业务需求。
- 2026-09-20：确认采用 uni-app + Vue 3 + TypeScript、本地账号登录并保留原 Web；P012-1 可开始，批量页面仍等待认证 PoC。

## 15 结果与复盘

P012-1 已完成可构建的 uni-app 最小工程、内存 Cookie jar、`uni.request` transport、CSRF、Problem Details、业主/维修认证 API 和验证页面。Cookie/HTTP 单元测试 6/6、真实 Java API 认证集成测试 2/2、`vue-tsc` 与 mp-weixin 构建通过；微信开发者工具人工 UAT 两种身份全部通过并归档 6 张截图。`BLK-P012-003` 已关闭，P012-2 可开始。

P012-2 自动部分已完成：正式登录页、身份状态/守卫、统一 token 与页面状态组件、自定义底部导航、业主真实首页摘要、维修真实工单概览和后续业务入口骨架。小程序测试增至 11 项，类型与 mp-weixin 构建通过；微信开发者工具人工视觉与导航检查 Pending。

P012-2 人工检查完成：两种身份首页与分区导航工作正常；唯一发现的业主“退出登录”占用微信胶囊安全区问题已改为欢迎语下方独立按钮。P012-2 完成，进入 P012-3。

P012-3 自动部分已完成：账单列表/状态筛选/分页/详情和字段级敏感信息展示；报修列表/分页、创建、最多 9 张图片、详情时间线、取消申请与满意/未解决反馈。小程序回归增至 15 项，类型与 mp-weixin 构建通过；微信开发者工具完整业务走查 Pending。

P012-3 人工复验完成：账单与报修主链路通过；首次取消申请暴露的 Java 契约漂移已修复并经 WorkOrderIntegrationTest 21/21 与微信开发者工具复验通过。P012-3 完成，进入 P012-4。

P012-4 已完成：普通回答、引用依据、终态最终刷新、低置信度转人工及明确横幅均已通过微信开发者工具复验。

P012-5 人工 UAT 已通过并收口：维修首页最近任务直达详情，列表/详情、接单、进度与处理图片、完工图片和提交完工均已在微信开发者工具验证。`WO-20260301-001` 于 2026-09-21 14:22 进入 `PENDING_INSPECTION`，后台版本为 `3`、附件 4 张（2 张诊断上传、2 张微信上传），证据见 `evidence/P012-miniapp-evidence.md`。独立工单 `WO-20260921-000008` 的微信人工版本冲突于 16:31 通过，正常拒单与返回列表于 16:35 通过；只读 API 核对待派单、原因留存及原维修权限撤销。P012-6 尚未完成。

最终验证：小程序普通测试 36 项 + 真实认证/查询 3 项同轮通过；单独启用写入型验收，真实拒单/冲突 1/1 通过。类型、微信构建、Web 类型/Lint/测试/构建、OpenAPI/Client 无漂移均通过。Java 工单专项 27/27、最终 `mvnw.cmd verify` 740/740（0 failure/error/skip）通过，真实 HTTP 已验证 10 MiB 成功、超出 1 字节 400/INVALID_FILE 且无新增存储。自 Review 记录见 `evidence/P012-5-final-review-20260921.md`；另一位评审者的独立 Review 及 P012-6 交付检查不由本次自查替代。

## 16 修订记录

- 2026-09-20：创建 Review v0.1.0，冻结首期范围、参考视频映射、六个实施里程碑和三个 Blocking。
- 2026-09-20：确认技术与范围，F001/ADR-016/P012 转 Active v1.0.0；关闭 BLK-P012-001/002，保留认证 PoC 门禁 BLK-P012-003。
- 2026-09-20：v1.0.1 完成 P012-1 代码、单元/真实 API 集成验证和微信构建；记录 DCloud 上游依赖风险与开发者工具自动化端口阻塞，等待人工平台 UAT 关闭 BLK-P012-003。
- 2026-09-20：v1.1.0 完成 P012-1 微信开发者工具人工 UAT，关闭 BLK-P012-003；编码就绪结论更新为 Ready。
- 2026-09-20：v1.2.0 完成 P012-2 自动实现与 11 项回归，等待微信开发者工具人工检查首页、导航和退出。
- 2026-09-20：v1.2.1 完成 P012-2 人工检查与安全区修复，P012-2 收口。
- 2026-09-20：v1.3.0 完成 P012-3 自动实现与 15 项回归，等待微信开发者工具业务走查。
- 2026-09-20：v1.3.1 修复 P012-3 走查发现的业主取消申请后端契约漂移；WorkOrderIntegrationTest 21/21 通过，等待重启 Java 后复验。
- 2026-09-20：v1.4.0 完成 P012-3 人工复验并收口，进入 P012-4 物业对话。
- 2026-09-20：v1.5.0 完成 P012-4 自动实现与 18 项回归，等待真实 Agent Runtime 人工走查。
- 2026-09-20：v1.5.1 修复微信详情页 `.at()` 兼容性空白，测试增至 19 项，构建产物无 `.at(`。
- 2026-09-20：v1.5.2 修复热编译/服务重启后失效 Session 仍被内存身份信任，以及对话列表认证失败时 loading 不收口；小程序 21 项测试、真实认证 2/2、类型和构建通过，待开发者工具复验。
- 2026-09-20：v1.5.3 微信开发者工具已验证普通回答、引用依据和终态最终刷新，截图已归档；低置信度转人工 Pending。
- 2026-09-20：v1.5.4 转人工真实链路已确认 WorkItem/Agent Run/对话状态正常；修复 `RESULT` 终态下小程序漏显转人工横幅，22 项测试、类型与构建通过，待重新编译复验。
- 2026-09-20：v1.6.0 微信开发者工具复验转人工横幅通过，P012-4 完成；P012-5 维修工单待继续。
- 2026-09-21：v1.7.0 完成 P012-5 维修工单代码、小程序自动门禁和真实只读 API 集成；用红绿回归补齐 Java 维修附件路由与本人分配校验，等待微信人工 UAT。
- 2026-09-21：v1.7.1 完整 Java 门禁 734/734 通过；通过正式派单 API 准备 `WO-20260301-001` 待接单样本，等待微信人工主链路。
- 2026-09-21：v1.7.2 微信人工走查接单通过；首次进度图片上传因临时文件 MIME 被拒，改为上传前归一图片并等待重新编译复验。
- 2026-09-21：v1.7.3 更正附件根因为 Spring 默认 1 MiB multipart 上限；将 HTTP 上限与 10 MiB/9 张业务契约对齐，超限改为 `400 INVALID_FILE`，3.8 MiB 真实上传返回 201，等待微信复验。
- 2026-09-21：v1.7.4 微信进度/图片/完工主链路通过，截图与后台待验收状态已归档；保留拒单/冲突人工抽查及最终版本回归，校准 multipart 修复前后测试结果的适用范围。
- 2026-09-21：v1.7.5 拒单/冲突隔离测试、真实 API 和页面逻辑通过，自 Review 修复重试/竞态/并发上传问题；最终 Java 740 项与前端/契约门禁通过。微信服务端口超时，拒单/冲突平台人工证据仍 Pending。
- 2026-09-21：v1.7.6 用户开启服务端口后确认 CLI/自动化连接成功；记录游客模式下元素/导航/截图接口失败及独立验收样本，平台抽查仍 Pending，未修改 AppID 或扩大生产代码范围。
- 2026-09-21：v1.7.7 用户实际点击的版本冲突抽查通过，归档 409/提示/刷新截图并只读核对无错误拒单副作用；剩余正常拒单人工复验。
- 2026-09-21：v1.8.0 正常拒单、返回列表、原因留存与原维修人员权限撤销通过人工截图和真实 API 核对，P012-5 收口；保留 P012-6 交付检查、独立 Review、录屏及 PR。
- 2026-09-21：v1.9.0 P012-6 代理上传修复与 Chrome/Edge 回退 8/8 通过，运行/录屏手册和交付证据就绪；用户指定李彬录屏，正式录像与成员审批/PR/CI 继续 Pending，安全依赖风险未隐藏。
- 2026-09-21：v1.9.1 完成提交推送及草稿 PR #43；录屏交接已明确给李彬，正式录屏/独立审批/CI 仍待收口。
- 2026-09-21：v1.9.2 用户调整安排：等待李彬前端计划，原则上明天再改，暂缓录屏；保存今日基线并补可恢复交接，未改功能代码。
- 2026-09-22：v1.9.3 合并 main 的可信智能运营规范并将本计划 canonical 编号顺延为 P013；完成安全门禁根因和兼容升级实验，因官方 peer 不兼容已回退，等待负责人安全决策。
- 2026-09-22：v1.10.0 实际升级 Vitest 4.1.11，创建 ADR-017 Review 和精确限时 OSV 例外；本地 OSV/gitleaks 安全命令通过，等待远端 CI 与李彬审批。
- 2026-09-22：v1.10.1 依赖安全收口——根 package.json overrides 提升 DCloud 构建链 9 组高危传递依赖（@babel/core、@intlify/*、adm-zip、ws、express、jpeg-js、path-to-regexp、postcss、postcss-selector-parser），npm audit 13 high → 1 high，OSV 豁免清单元余条目同步裁剪；修复 vitest.config.ts 中文路径 alias（114 Vitest 4 不再需要 loupe/tinyspy）；维修工单契约校准为非本人/不存在统一 404 并同步 Client（OpenAPI v1.1.9）。Web 119/119、小程序 36 项、类型/Lint/构建/契约全绿。
- 2026-09-22：v1.10.2 合并收口——Vitest 4.1.11 因 npm 全新解析丢 express/cac 依赖链（npm 11.9/11.19 均复现）回退 3.2.7 并补充 mocker OSV 豁免；远端 CI 全绿；李彬 Review 通过，PR #43 合入 main（`bccdce5`）。
- 2026-10-01：v1.10.4 交付复核——补齐七段 MP4 元数据模板和 Review 补证模板，明确本机搜索边界、历史/当前状态和 P012/P014 边界；P012-6b、Review 补证及 ADR-017 安全例外退出仍 Pending。
- 2026-10-01：v1.10.5 Vitest 安全退出——npm 11.12.1 空依赖安装成功，Vitest 4.1.11、小程序三项门禁及完整统一门禁通过；删除 Vitest/@vitest/mocker 例外，剩余 Vite/esbuild/phin 三项由 DCloud/Jimp 锁定。P013 本地演示归档要求 ADR-017 Review 通过；例外清零继续按到期日/正式发布门禁执行。
- 2026-10-01：v1.10.6 用户确认延期正式录屏；代码与安全收口继续推进，P012-6b 和 P013 归档保持 Pending，待人工录屏窗口恢复。
- 2026-10-03：v1.10.7 Review/决策收口——PR #49 已由李彬合入且两个 CI check 成功；李彬在 PR Conversation 明确确认 Review 通过并同意 ADR-017 转 `Active`。Review 补证与安全 Review 完成，仅正式微信 MP4/元数据继续阻塞 P012-6b 和 P013 归档。
- 2026-10-03：v1.10.8 新公告处置——PR #50 的统一验证成功，安全扫描因无修复版本的 `braces` 高危公告正确阻塞；新增确切 GHSA ID、限时至 2026-10-31 的提议例外，ADR-017 v1.1.0 重新进入 Review，等待 CI 和李彬确认。
- 2026-10-03：v1.10.9 密钥扫描定位——远端确认 braces 确切例外生效且 OSV 无未接受问题；gitleaks 报告 1 条命中但默认日志未定位，安全命令保留 100% 脱敏并启用 verbose，等待下一轮 CI 给出规则、文件和提交后再处置。
- 2026-10-03：v1.10.10 gitleaks 精确处置——命中确认为 P016 集成测试固定幂等键误报；新增单一 fingerprint，不忽略文件/规则/字符串模式，等待远端安全门禁复核。
- 2026-10-21：v1.10.12 基于最新 main 复核 PR #51 已合并及双 CI 成功、ADR-017 当前批准状态和五项例外升级路径；记录小程序 38 passed / 4 skipped、类型与构建通过，以及 audit 新发现和本机安全工具缺失。正式录屏仍延期，不关闭 P012-6b 或归档 P013；未修改依赖或接受新风险。
- 2026-10-21：v1.10.13 按用户明确授权实施三个最小安全补丁，验证全新安装、Web/小程序回归、真实 HTTP 漏洞前后对照和锁定版安全扫描；例外文件与全部期限不变。保留补丁前复核作为历史基线，正式录屏仍延期，不提交或推送。
