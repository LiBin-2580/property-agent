---
title: 变更日志
status: Active
version: 1.22.19
owner: 项目负责人
reviewers:
  - 纵向业务负责人
last_updated: 2026-11-30
last_reviewed: 2026-08-05
source_of_truth_for:
  - 已交付用户可见变化
related_documents:
  - docs/CURRENT.md
---

# 变更日志

本文件记录达到 Definition of Done、已经可以交付给用户的可见变化。未完成计划、内部讨论和仅创建文档骨架不写入功能变更。

格式遵循 Added、Changed、Fixed、Removed、Security 分类。

## Unreleased
### Added

- 业主报修支持上传故障图片并由维修 Agent 图文分类、按维修技能自动派单（P018 维修，V53/V54）：业主建单可附带 JPEG/PNG 故障图片（长边 ≤768、单张 ≤512 KiB，服务端重编码并清除元数据），声明待上传的报修由附件完成或约 2 分钟超时触发分类，同一工单只接受一次就绪决定、补传不重触发，旧客户端与无图报修沿用立即登记；维修 Agent 经统一模型网关以受控故障词与图片做受限图文分类，图片严格按 Run 源工单、租户与小区快照读取，视觉失败最多回退一次纯文本、图文冲突或线索不足降 L2、既有高危保持转人工，图片不进入模型日志；经理可在「账号管理 → 维修技能」配置同小区 ACTIVE 维修员主/辅专长、在岗与负荷上限，Java 在 L1 写入前锁定并实时复核技能、角色、负荷与拒单记录，唯一主专长匹配才自动派单，唯一辅专长、多候选或缺少档案进入 L2；`REPAIR_VISION_ENABLED` 默认关闭，关闭时回退纯文本分类且不外发原始描述。已通过本地 `npm run verify`（Java 1563 项无失败）与 `verify:security`、负责人独立 Review、门锁工单上传 → `LOCK_HARDWARE` 分类 → 唯一派单 → 接单冒烟及 12 个漏水样本回归。

- LLM Wiki 多 Agent 检索扩展与多受众调试沙盒（P018 Phase 3，零 DB Migration）：员工工作对话 `kb.article.search` 升级为检索已发布修订版与章节（SQL 全量直查 + 4,000 字预览、支持 `pageType`、仅返回调用方可见受众与修订版号/章节锚点），工具目录升至 `staff-query-tools-v7`（保留 `V6`～`V1` 历史只读兼容）并向 `ROLE-001/002/003` 开放（严格复用库内活角色与 FORCE RLS），在 `internal_wiki_outbound_enabled=false` 时自动降级仅查对外公开 `OWNER` 知识并显式声明；维修（`AGENT-002`）与追缴（`AGENT-003`）接入共享 3.0 秒软超时单步轻量 Wiki 检索（2 页/4,000 字、`RunQuota(calls=4, input=12000)` 与主决策安全垫、外发关闭静默跳过返 `200 skippedReason`、升级 `wo-v2`/`col-v2` 并修复 `description=""` 与 `disputeId` 历史缺口，维修 L3/L2/8 条件、追缴 D30 确定性模板与 `record-payment-promise` 回执不可破坏且不写 `knowledge_gap`）；管理端「检索调试沙盒」（仅 `ROLE-001`）扩展为 `OWNER / STAFF / REPAIR / COLLECTION` 多受众生产同构演练（`STAFF` 支持 `simulateRole`、非 `OWNER` 强校验内部外发开关，关闭返 `403 EXTERNAL_SEND_DISABLED` 并引导前往开关），同步修正 `internal_wiki_outbound_enabled` 说明文案。已通过 Java 141/141、Python 955/955（`ruff`/`mypy` 0 错）、Web 446/446、真实 `deepseek-flash` 11/11 Live Eval、Level C 双轴独立评审差量复审 PASS 及负责人 2026-11-27 手工视觉验收（`verify:security` 由远端 CI 补跑）。

- 管理端知识库升级为完整 LLM Wiki 工作台（P018 Phase 2，V52）：`/admin/knowledge` 升级为左右分栏工作台（左侧按分类/受众分组的 500 页上限轻量目录树 + 列表视图无损切换，右侧安全结构化 Markdown 阅读器、实时章节目录锚点跳转、双向链接与修订版历史/回滚中心），编辑器新增实时章节切分预览（零新增依赖，与后端共享 Golden 校验 100% 一致，零 `v-html`），`/admin/knowledge/compare` 保持独立无影响；`ROLE-002/003` 严格只读隔离（仅见已授权已发布页及可见对端 `ACTIVE` 链接）。`ROLE-001` 新增：出链/入向反链双向维护、AI 提案链接审批与 `SUPERSEDES`/`PREREQUISITE` 有向防环；修订版历史段落级 Diff 与一键「回滚并发布 / 回滚为草稿」（仅限 `SUPERSEDED`，有活跃草稿 409 阻断）；脱敏知识缺口中心（复发自动重开、`IGNORED` 静默、勾选 1～10 条同受众 `OPEN` 缺口 + 必填经理要点发起 `GAP_TO_FAQ` 或外发关闭时手工转草稿，批准发布同事务自动置 `RESOLVED`）；以及无状态同步「检索调试沙盒」（Phase 2 固定 `OWNER` 视角、物理零业务副作用、PostgreSQL 咨询锁 5 次/分钟与 50 次/日限流 + 脱敏审计、≤25s 预算、走独立策展模型故障域且零改动 P017 部署指纹）。已通过 Java 93/93、Python 全量、Web 445/445、Playwright E2E 2/2、Level C 双轴独立代码评审 PASS 及负责人 2026-11-27 手工视觉验收（`verify:security` 待远端 CI 补跑）。

- 管理端知识库与客服 Agent 完成 LLM Wiki 核心闭环（P018 Phase 1，V49～V51）：知识库升级为不可变内容修订版、确定性章节切分与双域受众隔离（`OWNER/STAFF/REPAIR/COLLECTION`），编辑已发布页只生成工作草稿、线上旧版继续服务，向业主开放或放宽员工角色需经理二次确认并写差量审计，客服/财务仅见服务端授权的已发布页；经理开启小区级外发安全开关后，可粘贴制度文本或上传 PDF/DOCX 触发 AI 分块编译提案，逐页核验引用、PII/动态事实告警后独立批准、微调或退回（绝不自动发布，冲突自动跳过保护人工草稿）；客服 Agent 切换为受控两步式 LLM Wiki 目录导航与 3 层防幻觉门禁（Java `reply-message` TOCTOU 复核 `409` 自动转人工、业主端裁剪内部 `versionId/sectionId`、无匹配/依据不足自动脱敏幂等记入知识缺口并 90 天归档），同时下线旧 `/internal/agent-tools/knowledge-search` 并将 V30 90 天清理单一归口至 `knowledge_source_document`。已完成全量自动化门禁（Java 1544/1544、Python 930/930、Web 438/438、`verify:security`）、Level C 双轴独立 Review（Blocking/Major/Minor=0）、`deepseek-flash` 107 题真实检索评测（Recall@3 `1.000`、Precision@1 `0.957`、无答案识别 `1.000`、回答忠实度 `1.000`）与负责人 2026-11-27 闭环/视觉验收。

- 管理端「AI 助手 → 工作对话」新增五项只读能力：经理与财务可查账单明细、欠费阶段分布与收费标准（含已生效调价历史）；经理可查运营看板聚合指标与今日动态，并检索已发布制度条目的标题/摘要/分类。账单与欠费结果不含业主姓名、房号、单元、付款凭据或操作人；看板指标不可用时如实显示「暂不可用」且不补 0，不展示暂停 Agent 原因或错误原文；制度检索仅返回已发布摘要，不返回正文全文。收款、冲减、取消、调价、停用、导出、知识发布等写动作仍只能由人在对应页面执行。工具目录升至 v6，历史 v4/v5 会话仍可只读回看。

- 管理端「AI 助手 → 模型设置」新增只读运行时模型配置卡片：展示网关主机、当前模型、目录匹配、型号状态、工具能力、最大输出、部署指纹、最近预检时间和密钥是否配置；配置降级时显示稳定失败码和下一步建议，不显示密钥或完整网关地址。Runtime 新增 `/readyz` 本地预检，不调用供应商；启动脚本在模型配置不可用时明确失败。

- 隔离演示小区的财务工作对话可以接着查刚才那批账单的催缴，缺账期时可在聊天里选月份或直接答月份。刷新后按本人登录重新取回原对话。

- 获准小区的员工工作对话使用 DeepSeek 多步选择只读工具，可按未缴账单进一步查询催缴，也支持按收款登记月汇总。页面展示外发说明、工具执行轨迹与结果。

- 财务工作对话中可从每条查询结果点责任人、按原条件选账单，并在既有详情抽屉核对该单金额。

- 管理端「AI 助手 → 工作对话」支持用“帮我看下……”按账期查未缴物业费人数。追问逾期天数时区分“至少”和“超过”，失败后可按原门槛重试；财务明细仅向经理和财务开放。
- 管理端新增已发布制度版本对照和只读回执找回。型号设置公开切换影响范围、绑定状态、分类错误和工具风险；已绑定任务支持显式截止时间内的旧部署排空。
- P017 的日常待派查询改为直接读取本小区资格名单，点击可进入待派过滤页；管理员可以比较公开题表现、检测实际部署是否改变并重新绑定当前型号。
- 管理端新增「AI 助手 → 模型设置」。管理员先验证候选型号的工具调用，再启用成功候选；查看安全失败原因。新增经理／客服的只读派单建议，可从已确认步骤继续，切换前受理的任务全程使用原型号。
- 管理端审批队列可按上海提交日期和风险等级筛选，并对可见匹配项汇总风险分布。详情展示提交与已记录的终态动态。（P016-B06 09.b）
- Agent 运维页展示当前账号可见范围的 Runtime 运行状态、近七个上海自然日的新建趋势和可配置阈值告警。告警在运维页显示。（P016-B06 08.b）
- Agent 失败任务可从来源和重试运行入口查看有权访问的 Runtime 状态及创建、更新、采样时间，分别提示暂无记录与读取不可用。（P016-B06 24.b）
- Agent 控制与审批队列分别提供只读策略与规则说明，供工作人员核对现有操作权限和审批边界。（P016-B06 08.d/25.b/26）
- 管理端工作台支持按当前账号权限导出 CSV 简报。文件包含汇总指标、上海生成时间和可用状态，导出操作记入审计。（FR-OPS-006，P016-B07 17）
- 管理端工作台新增运营概览，展示按可见指标判断的健康状态、事实摘要与上海当日最近 12 条授权业务动态。摘要与动态独立降级，页面支持自动和手动刷新。（FR-OPS-006，P016-B07 01.c）
- 管理端收费标准支持 ROLE-003 通过 CSV 模板批量导入：上传即同步完成全量校验并返回批次报告（校验通过行与逐行错误），确认后整批原子写入，任一行失败全批不落库；单批 ≤500 行、≤2 MiB，批内重复与既有 ACTIVE 同名同费型冲突被拒（不静默改价），生效日期不早于当日且不回算历史账单；确认同事务记录 CHARGE_STANDARDS_IMPORTED 审计并支持幂等重放与 If-Match。（FR-BILL-016，PR 待合并）
- 管理端催缴新增策略配置（15.c/29）：ROLE-003 可配置四个既有催缴节点（1/7/15/30 天）的启用/停用（渠道固定 OWNER_WEB），无配置行按系统默认全节点启用；停用节点在每日扫描中不触达、不推进阶段，人工批量中逐项以"节点停用"跳过；修改即时生效并记 COLLECTION_STRATEGY_UPDATED 审计；ROLE-001 可查看。（FR-COL-016，PR 待合并）
- 管理端收费标准新增调价申请与生效历史（16.d）：ROLE-003 对启用中标准发起调价（新价+生效日期 ≥当日），经既有 L2 审批（仅 ROLE-003，24h 过期）批准后按生效日期原子生效——原标准收口、新标准行继承名称/费类型/周期，追加式历史可查；拒绝/过期零变化，不回滚（反向调整=再申请），历史账单不回算。（FR-BILL-017，PR 待合并）
- 催缴任务详情新增人工沟通概要（14.f）：展示催缴通知专用会话消息总数、最近沟通时间与方向，以及同业主/房屋普通会话在任务窗口内（近 30 天约束）的沟通计数；摘要级展示（计数/时间/方向），不含消息正文，普通会话明确为同期参考非任务专属；无绑定业主的任务不展示该卡。（FR-COL-004，PR 待合并）
- 管理端催缴支持 ROLE-003 将催缴任务数据导出为 CSV：可复用面板状态筛选并按创建日期范围（必填起止、跨度≤31天、结束不晚于当日）与催缴阶段导出，单次上限 10,000 行；列顺序按白名单（任务ID/账单号/费类型/房屋/业主姓名/脱敏手机号/任务状态来源/暂停原因/催缴阶段/未缴金额/账单到期/提醒计数/创建时间），业主手机号脱敏为 `138****0001` 且全文件不可见完整号码，不含催缴函正文；CSV 为 UTF-8 BOM 并对公式字符转义，空结果仅导出表头，行序按创建时间倒序稳定。每次导出记录审计事件 `COLLECTION_TASKS_EXPORTED`（摘要不含任务 UUID 与行内容）；ROLE-001 不显示导出入口。该功能已于 2026-11-15 通过负责人验收（含 ADR-023 扩展与 vite 限时例外确认），完整门禁（TEST-COL-28 29/29、催缴回归 143/143、全量 npm run verify 与 verify:security 通过）与独立差量 Review（Blocking/Major=0）通过，经 PR #76 合并至 main。
- 管理端催缴支持 ROLE-003 批量催缴触达：在催缴任务列表跨页勾选已有任务（保留明确任务 ID，不支持无筛选全选），每任务每批仅处理最高已到期催缴节点（1/7/15/30 天），沿用既有节点防重，不补发、不提前发送；暂停/争议/结清/终态任务逐项跳过并逐项记录结果。渠道仅 OWNER_WEB 站内消息与既有模板：1/7/15 天通知确认后发送，30 天仅创建或复用催缴函草稿并按既有逐任务 L2 审批。批次受房屋事务锁与幂等保护，支持安全恢复与既有人工重试上限。该功能已于 2026-10-19 通过负责人功能/视觉验收，完整门禁（Java 1103/1103、Web 357/357、小程序 38 通过/4 项既有跳过、Python 130/130、迁移至 V33）与独立差量 Review（Blocking/Major=0）通过，经 PR #72 合并至 main。
- 催缴通知新增系统通知专用会话：批量催缴在业主无可用会话时自动创建来源为“催缴通知”的专用会话并发送 SYSTEM 消息，不冒充 Agent、不参与 Agent 自动化；已结案专用会话允许重激活；每日扫描与 Agent 工具保持仅在既有会话内发送（EXISTING_ONLY）；30 天催缴函仅批次审批匹配且收件人为员工时允许自动创建。客服会话列表/详情与业主对话展示会话来源及 SYSTEM 消息。该功能已于 2026-10-19 通过负责人功能/视觉验收，真实 PostgreSQL 批量集成 49/49、全量验证（Java 1131/1131、Web 360/360、迁移至 V34）与两轮独立差量 Review（Blocking/Major=0）通过，经 PR #72 合并至 main。
- 管理端催缴支持 ROLE-003 对已逾期且有未缴余额的账单人工新建催缴任务：可从催缴面板选择可催缴账单，或在欠费清单行内直接创建；任务来源标记为“人工创建”，既有扫描任务为“系统扫描”。同一账单已有有效任务、账单不可催缴或跨域请求会被明确拒绝；存在未关闭争议的房屋新建任务保持暂停，人工创建不解除暂停。创建不发送提醒、不生成草稿、不触发审批，幂等键、房屋事务锁与唯一索引防止重复任务，任务创建与审计同事务提交。该功能已于 2026-10-18 通过负责人功能/视觉验收，经 PR #70 合并至 main。
- 管理端客服可将会话诉求转为带持久来源的工单，并在工单详情中搜索选择当前小区有效维修人员；没有 Agent 推荐时也可人工派单。派单保留现有角色、资格、乐观锁、幂等和 NORMAL/L2/L3 风险门禁，未知结果复用原请求安全重试。候选人员查询仅向 ROLE-001/002 返回当前 Tenant/Community 下的 ID 与名称。


### Added

- 管理端知识库支持 ROLE-001 导入单个 PDF/DOCX（≤10 MiB）并生成 DRAFT，可按 articleId 查看、编辑草稿后由管理员人工发布；Agent 仅检索已发布知识。处理凭据保留 24 小时，私有原件保留 90 天。该功能已在隔离 PostgreSQL V30、MinIO、独立 JAR 与 Agent Runtime 环境完成演示并通过负责人功能/视觉验收；持久演示库 V29 未迁移。可信演示版未集成恶意软件扫描，公开生产上传另行安全评审。

- 管理端客服会话页新增员工新建会话入口：ROLE-001/002 可为当前小区已登记（ACTIVE）业主补录创建客服会话与首条物业诉求（来源：电话/微信/线下/其他，可选关联有效房屋），创建后跳转会话详情；会话以人工接管初态建立（等待物业人员处理、未读=false），同事务记录初始化控制事件与脱敏审计，不触发 Agent。失败保留输入并支持相同请求安全重试，重复请求返回原会话（同键异载荷明确冲突提示），业主/房屋在服务端复核资格。业主端小程序"等待物业人员处理"文案同步中性化（不暗示 Agent 已转交）。该功能已于 2026-10-10 完成全量回归（Java 981/981、Web 287/287、小程序 38 通过、Python 130/130）、浏览器 E2E 5/5、隔离环境真实 HTTP/RLS 与默认 60 秒调度快照清理验证，并通过 M4 独立代码 Review 与负责人功能/视觉验收（PR #56）。

- 管理端知识库列表新增搜索与筛选：ROLE-001/002/003 可按关键词（标题/正文、大小写不敏感、`%`/`_`/反斜杠按字面匹配）、分类精确匹配与状态组合检索知识条目，支持分页与稳定排序；本页分类建议可点击精确筛选（"未分类"占位不可筛选），加载/空/错误/重试四态清晰且搜索失败不显示过期结果；ROLE-001 热门分析区显示"来源引用完整性尚未核实"的不可用说明（排行分析延期，不展示假数据）。该功能已于 2026-10-09 完成全量回归（Java 948/948）、真实 HTTP 链路验证（23/23）、性能实测（P95 ≤ 570ms，门槛 1s）与负责人页面视觉/功能验收。

- 管理端客服会话页统计升级为服务端全量统计：对话总数、待处理、人工接管、已解决、未首响与首响中位数（偶数样本取中间两个值的算术平均）来自完整筛选结果集而非当前页估算；支持按上海日期选择统计日期（跨日首响回填原进线日）、人工暂停（客服 Agent/业主/会话任一范围生效）筛选与会话暂停标记；零样本显示"暂无样本"，Intent 主题单项显示不可用，统计失败显示不可用并可重试、不以 0 伪装。实施、自动验证与性能实测（P95 约 40ms）已完成（2026-10-08）；负责人豁免页面视觉验收，以真实 HTTP 接口验证替代（豁免如实记录）。

- 社区台账页新增最近编辑时间：ROLE-001/002 可查看当前小区台账（小区、楼栋、房屋）最近一次编辑时间，按北京时间显示；手工编辑与导入造成的新增或实际字段修改计入，无变化的重复提交不计入；查询失败显示不可用并可重试。该功能已于 2026-10-07 完成隔离环境验收（真实 HTTP 验证与负责人页面确认）。

- 管理端 Excel 导入向导新增最近导入历史：ROLE-001 可查看最近批次、六状态计数并分页；查询失败可重试，列表不暴露文件名、后台任务 ID 或逐行错误。该功能已于 2026-10-04 完成负责人隔离环境功能/视觉验收。

- 管理端审计查询新增受控 CSV 导出：ROLE-001 可按当前业务筛选与不超过 31 天的时间范围导出最多 10,000 条审计事件；文件只含批准字段并防护表格公式注入，每次导出先提交操作审计，超限或失败不返回部分文件、服务端不留存副本。

- 管理端新增业主站内服务公告批次：ROLE-001 可预览有效受众、确认异步发布并查看逐项结果；业主可在本人账号中查看已入箱公告。批次执行受权限、幂等、限频、租户隔离与审计规则约束，不接入短信、微信、催缴或 Agent。

- 管理端新增批量派单异步处理：一次提交 1–20 张工单，可查看批次进度和逐项结果；失败批次支持安全恢复，自动重试耗尽后可通过既有 Retry 最多人工重试 3 次。批量操作按 Tenant/Community 隔离并记录逐项审计。

- 管理端工单新增最近 7 个上海自然日的创建趋势和当前 SLA 超时/计时事实不完整统计；统计失败单独显示不可用，不影响工单列表。

- 管理端「审计查询」增加最近六个月审计事件趋势和近 30 天疑似异常登录账号数；统计仅供 ROLE-001 查看，不返回账号身份，且不受列表筛选和分页影响。

- 管理端业主账号页增加本周新增统计，按上海自然周统计当前社区新建的 OwnerAccount（含导入创建、停用后仍计入）；仅 ROLE-001/002 可查看汇总，不返回账号明细。

- 管理端内部账号页新增账号变更历史，展示该账号最近的角色、资料、启停和密码相关操作审计；按现有审计 API 查询，只呈现脱敏摘要。

- 管理端业主账号页新增手机号编辑：仅 ROLE-001/002 可操作；号码变更会撤销旧手机号会话并记录脱敏审计，联系人和绑定关系保持不变。

- 业主端与维修端微信小程序首期（P013，PR #43）：新增 `apps/miniapp`，复用现有 Session + CSRF 认证和 API；业主可查看房屋、账单、报修与物业对话并发起报修，维修人员可处理本人分配工单。原业主/维修 Web 保留为回退入口。

### Changed

- 管理端按 15 菜单 HTML 原型局部调整蓝色、228px 导航、64px 顶栏、115px 摘要卡和紧凑面板；账号页角色权限概览改为四列，近期登录及权限变更历史现展示真实审计摘要。

- 管理端 15 菜单进一步按原型重排辅助面板与详情：完善导入向导、工作台主辅栏、台账/联系人/账号/知识库/工单/对话/Agent/审批/催缴/收费/账单/审计布局，以及工单、催缴、账单、审计和客服对话详情。负责人确认本轮视觉验收通过；缺少 API 的趋势、摘要、历史等数据继续显示能力边界，不展示演示数据。筛选、详情及写链路功能复核未单独执行，暴露的能力缺口经 P015/P016 分批实施；P014 计划已于 2026-10-03 归档。

- 管理端七页按原型优化导航当前态、页头、筛选、列表和详情排版；审批队列可在同页查看现有详情，收费与 Agent 的既有枚举以中文显示，原有 API、权限和业务动作保持不变。

- 管理端 15 菜单布局、焦点和表单色彩映射复核完成；修正后的靛蓝焦点、可编辑输入提示色符合当前视觉 Token，未接入的数据和操作维持明确空态或禁用状态。

- 归档 P009-M8（Agent 治理、审计与运营看板）、P010-M10（UAT 问题修复）和 P011-M9（演示环境与 Agent 可观察性改进）至 `docs/plans/completed/`。三个 ExecPlan 已完成代码实现、自动回归和独立 Review，下一次自然到期样本的人工复验、录屏和签字仍 Pending。

### Fixed

- Java 新节点启动时保留共享数据库中的有效登录。登录过期、注销和账号停用仍按现有规则生效。
- 管理端危险语义标签文字调整为满足 WCAG AA 的深红色，浅危险底对比度达到 5.88:1；P013 管理端迁移于 2026-09-25 通过负责人验收。

- 管理端键盘焦点改用品牌靛蓝描边，修正 Element Plus 默认色覆盖设计 Token 的问题；可编辑输入框 placeholder 使用次级文字色，禁用态仍保留禁用文字色。

- 工作台“当前账号待审批”数字现与同账号待审批队列一致，按既有角色可见范围计数，不再暴露无权查看的财务审批数量；审批队列权限与审批操作保持不变。

- Agent 回复最终刷新：业主端与管理端公共轮询改为先加载详情、再按最新 processingState 停止；终态前刷新失败或异常时保留轮询并在下一周期重试，避免后端已有回复但前端永久缺失气泡。

- 维修工单契约校准：非本人或不存在工单统一返回 404，附件接口保留非本人 403；OpenAPI v1.1.9 与生成 Client 同步。

- 维修图片上传补齐本人分配权限检查、单图 10 MiB/最多 9 张限制与明确错误；Nginx multipart 限制调整至 91 MiB。

### Security

- 小程序构建依赖按 ADR-017 登记有到期时间的 OSV 例外，升级可修复的高危传递依赖；剩余 DCloud 锁定依赖例外须于 2026-10-31 或正式发布前清理，不构成正式发布批准。

- 演示环境重置：Bash/PowerShell 入口现在要求显式确认，以单事务和 `ON_ERROR_STOP` 清理完整业务、Agent、审计与 Session 状态，重启并检查 Java、Agent Runtime、Web；终端不再打印演示密码。

- 维修 Agent 可观察性：内部工单详情返回并展示分类、置信度、风险原因、推荐维修人员、推荐理由和分类时间；业主详情不暴露内部决策字段。

- Agent 治理演示体验：暂停对象由原始 UUID 输入改为按既有读取权限加载的业务对象选择；对话列表增加业务状态说明并补 `PAUSED` 防御性显示。

- P011 Review 修复：维修 Agent 的 L2 请求追加 `APPROVAL_REQUESTED` 工单时间线，页面按最新分类/审批/派单/拒单事实展示且业主时间线脱敏，不再把推荐人或旧路径误报为当前 L1/L2；暂停对象增加 20 条分页与业主/对话远程搜索，不再截断第 101 条后的对象。

- 缴费承诺完成审计：真实 Payment 在 `BillPaidEvent` 的事务提交前监听阶段完成跟进 WorkItem 时，改为把 `WORK_ITEM_COMPLETED` 直接写入同一事务，避免嵌套事务事件遗漏；审计写入失败会连同缴费、承诺和 WorkItem 状态整体回滚。

- 客服 Agent 转人工提示：CUSTOMER_SERVICE `create-work-item` 现在可信绑定源对话并执行接管/暂停门禁，WorkItem 与 `OPEN → WAITING_STAFF` 同事务完成；管理端对话详情显示“Agent 已转人工”横幅，错绑/接管拒绝不产生副作用。

- 短中文知识检索：“物业费怎么交/如何支付/缴纳”等缴费动作问法在三元组评分前归一，同时保留至少 3 个三元组、主题锚点一致和唯一领先约束；同主题不同动作、跨主题或并列候选继续转人工。

- P010-13/14 Review follow-up：缴费方式检索增加记录/支付状态子意图证据门禁；客服转人工增加 objectId 与 `L3_CASE/CONVERSATION` 类型白名单，并在最终状态写入复核 `AGENT_ACTIVE`，门禁后并发接管会整体回滚 WorkItem 与幂等记录。

- 缴费承诺到期跟进：每日催缴扫描现在先执行 `RECORDED → DUE` 转换并创建唯一 `COLLECTION` WorkItem；转换失败由 WorkflowTask 重试。到期扫描与缴费通过承诺行锁串行化，缴清后自动将关联待办置为 `DONE` 并写审计，不再留下已缴费但仍待跟进的不一致状态。

- 缴费承诺确认：`record-payment-promise` 先用来源对话的可信房屋约束账单，再在同一 Java ToolPipeline 事务内原子写入承诺与原对话确定性确认消息；确认失败整体回滚，跨房屋/业务拒绝不伪报成功，幂等重放不重复消息。

- 管理端移动布局：767px 以下侧栏默认离屏，新增明确的菜单打开、关闭、遮罩关闭和跳转后自动收起；审计详情抽屉按 `min(560px, 100vw)` 限宽。Chrome/Edge 390×844 与 1440×900 桌面回归通过。

- 缴费承诺 UAT follow-up：客服通过独立 COLLECTION Run 安全交接，不再借用客服身份执行财务工具；交接和承诺写入遵守人工接管/暂停门禁并绑定原始消息；多账单按账单号精确选择，不确定时拒绝写入；服务端拒绝账单-房屋错配、金额超过未缴余额，结构化工具拒绝不再误标 Run 成功。治理表格操作列与审计筛选宽度同步修正。

- M5/M6/M7 跨模块联动修复：恢复审批统一审批行优先锁序，其他审批保持业务对象优先锁序；过期 approve 不再遗留 RUNNING 幂等记录；Collection 与工单两组强制交错均稳定返回业务冲突而非数据库死锁。代码 `1dad1c3`，Java 705/705；第四轮代码复审及 CURRENT 修正后文档复核均 Approved。

- Runtime 二轮修复：就绪检查验证实际 Saver 连接，避免新探针连接掩盖持久化连接断开；修正启动退出码测试假通过并增加空实现变异验证。独立复审已 Approved。

- Runtime 后续边界修复：Checkpoint 初始化独立进程、服务低权限配置白名单、数据库就绪故障 503、启动脚本 HTTP/JSON 门禁（含 Java 字节数组响应）。当前已自动验证，独立复审已 Approved。

- P010 Review follow-up：Checkpoint 改为 `migration_role` 启动期建表/授权、`agent_role` 运行期 DML，恢复双数据库最小权限；业主账号列表按整页批量读取绑定，消除 N+1；内部账号注销失败时保留当前认证并提示重试，避免旧 Session 被路由守卫重新认证。当前完整门禁 Java 693/693、Python 113/113、Web 95/95。
- P010 自动收口：管理端工单详情补齐验收通过/退回链路及权限/冲突保护；业主账号 API 返回真实绑定房屋并验证跨 Tenant 隔离；管理端与维修端补齐退出登录；业主新建工单和知识来源展示完成自动验证；双数据库配置、JDK 17 启动、Docker `--pull never` 与 Redocly Windows 验证流程完成修正。当前完整门禁 Java 692/692、Python 111/111、Web 95/95；人工浏览器 UAT 与录屏仍待完成。
- P010 客服 Agent 稳定性：禁用未显式配置时 HTTPX 对 Windows 系统代理的继承，避免本机 Java Tool API 被代理返回 502；中文整句知识检索回退改为“至少 3 个三元组 + 业务主题锚点 + 唯一最高分”，真实连续两轮客服 UAT 已通过。

### Added

- M7 智能追缴与争议（P008，2026-08-29~31，M7-0~M7-7 已完成）：
  - collection 模块（M7-1）：Migration V21（collection_task/collection_reminder/payment_promise/service_dispute 四表，FORCE RLS）+ V22（种子数据）；collection 模块分层（api/domain/repository/application/controller）；CollectionBillingQueryService 跨模块只读端口。
  - 每日扫描 Worker（M7-2）：collection_daily_scan TaskHandler（Outbox/任务租约复用 workflow 模块）；DAY_1/7/15/30 节点提醒与 DRAFT_LETTER 生成；通知通过 customerservice.api 公开端口写入业主消息。
  - 缴费承诺（M7-3）：record-payment-promise/listPaymentPromises/listOwnerPaymentPromises 工具；状态机 STATE-PROM-001（RECORDED→DUE→FULFILLED/BROKEN/CANCELLED）；到期扫描与 Payment 事件监听。
  - 服务争议（M7-4）：pause-collection-dispute/listServiceDisputes/getServiceDispute 工具；状态机 STATE-DSP-001（OPEN→SERVICE_RESOLVED→RECOVERY_PENDING→CLOSED）；房屋级暂停。
  - 审批执行器（M7-5）：COLLECTION_RESUME/COLLECTION_LETTER_SEND 审批执行器；审批生命周期副作用；M6 后置接线（Bill 取消/缴清事件）。
  - 财务追缴 Agent Subgraph（M7-6）：10 节点 Python 子图；Orchestrator COLLECTION 路由切换；ToolWhitelist M7 工具注册；确定性门禁（法律/诉讼/威胁关键词拦截）。
  - 测试（M7-7）：Java 338/338 全绿（含 45 个 M7 新增：CollectionIntegrationTest 35 + CollectionSecurityIntegrationTest 10）；Python 88/88 全绿（含 13 个 collection eval：门禁 16 + 决策路由 16）；跨 Tenant 安全矩阵覆盖 collection 端点。
  - Phase 3-6b 修复（2026-08-30/31，33 个提交）：修复 CollectionDailyScanServiceImpl 关键缺陷、完成 PaymentPromiseApplicationService、完成 ServiceDisputeApplicationService、修复 CollectionLetterSendExecutor/CollectionResumeExecutor、接线 billing 事件、注册 M7 工具、修复 Python 方法调用与 Agent 路由。

- M5 报修工单闭环与 L2 审批交付（P007，2026-08-26~29）：
  - workorder 模块（M5-1/2/3）：Migration V18（work_order/work_order_assignment/work_order_event/work_order_attachment/work_order_timeout_settings 五表）+ V19（approval_request）+ V20（超时默认值种子）；工单创建/列表/详情/取消/驳回/验收/重开全生命周期；维修端接单/拒单/处理/完工闭环；L1 自动派单 / L2 审批派单 / L3 高风险转人工三分支门禁；业主报修 PAGE-OWN-004、管理端工单列表/详情 PAGE-WO-001/002、维修端 PAGE-WO-003、审批队列 PAGE-AGT-001。
  - approval 模块（M5-4）：L2 审批生命周期（创建/批准/拒绝/退回/撤回/24h 过期/对象变化失效）；WORK_ORDER_ASSIGNMENT 执行器（批准后自动派单）；审批过期定时扫描。
  - 超时提醒（M5-5）：workorder_timeout_scan Handler（接单 30 分钟/预计完成/验收 24 小时三类超时）；WORK_ORDER_TIMEOUT WorkItem 创建与防重复；超时配置 GET/PUT。
  - 维修 Agent 工具端点（M5-6 Java）：query-work-order-context / classify-work-order / auto-assign-work-order / request-approval 四个 agentbridge 工具端点；AgentWorkOrderService @NamedInterface 接口；维修人员候选查询扩展。
  - 维修 Agent 子图（M5-6 Python）：8 节点维修子图（normalize_input → query_context → classify_and_recommend → validate_decision → classify_work_order → 三分支路由 → finalize）；Orchestrator WORK_ORDER 路由接入；tool_client 4 工具扩展。
  - 测试基线：Java 287/287（含 ModulithStructureTest）、前端 65/65、Python ruff/mypy/pytest 67/67 全绿 + 对抗 eval（mock gateway 确定性门禁，TEST-AGENT-003 9 项）。证据 `evidence/P007-M5-8-evidence.md`。

- M4 Agent 运行时底座与客服 Agent 交付（P006，2026-08-22/23）：
  - Agent Run 登记与 Dispatcher（P006-M4-1a/1b）：Migration V12（`agent_run` 表 + `conversation.processing_state` 列）+ V12_1（agent_run 移除 RLS）；AgentRunRegistrationService（幂等登记）；AgentRunDispatcher（SKIP LOCKED + 租约/退避 + 终态只写一次）；RuntimeClient（submitAgentRun/getAgentRun/resumeAgentRun）；ServiceAuthSigner（签名器，算法与 Python signing.py 一致）。
  - Tool API 与 L1/L2/L3 门禁管线（P006-M4-2）：4 个 Agent 工具端点（query-context/knowledge-search/reply-message/create-work-item）；门禁管线组件（ToolSchemaValidator/ToolWhitelist/TenantScopeValidator/StateVersionValidator/ControlGate/RiskGate/IdempotentCommand）；AgentToolGateIntegrationTest 10 用例。
  - AgentControl 与暂停/接管门禁收口（P006-M4-3）：Migration V13（`agent_control` + `work_item` + `failed_task` 三表，FORCE RLS）；AgentControlQueryService（暂停/接管检查，AGENT/OWNER/CONVERSATION 三范围）；operations 最小服务（WorkItemService.createWorkItem、FailedTaskService.register）；AC-008 全链路收口（HUMAN_TAKEOVER/PAUSED 时写工具被门禁拒绝，ToolResult outcome=REJECTED）；TEST-SM-003 完整收口。
  - Model Gateway 完整能力与 tool_client（P006-M4-4a）：结构化输出（JSON mode + Schema 校验）、超时/重试/限流/熔断；4 工具 HTTP 客户端（serviceAuth 签名 + 5 秒超时 + 错误分类）；PostgresSaver Checkpoint 连通验证；Runtime 端点（submitAgentRun/listAgentRuns/getAgentRun/resumeAgentRun）。
  - 客服 Agent Subgraph 与 Orchestrator 顶层图（P006-M4-4b）：CustomerServiceState/OrchestratorState TypedDict 定义；AgentOutputSchemaV1 Schema；cs-v1.txt Prompt 模板；10 个客服节点实现；Orchestrator 顶层图（CUSTOMER_SERVICE 进入客服 Subgraph，WORK_ORDER/COLLECTION M4 阶段转人工）；RuntimeService 异步执行接线。
  - Java reply-message 消息落库（方案 A′）：Message 新增 reply_kind/follow_up_questions/sources 三个可空字段（V13_1）；AgentMessageService @NamedInterface API 接口；MessageSendService.sendAgentReply（统一事务边界）；幂等 Mapper 对齐 (tenant_id, key) 表结构；API Contract 升级 v1.0.4。
  - Checkpoint metadata 重启恢复：RunMetadata TypedDict；CheckpointManager 新增 save_run_metadata/load_run_metadata/list_run_metadata；RuntimeService 支持进程重启后从 Checkpoint 重建进程内缓存。
  - eval 首批与前端 Agent 状态（P006-M4-5）：固定 eval 首批（TEST-AGENT-001 意图识别 23 例 + TEST-AGENT-002 知识库回答 16 例，JSONL 评测集与独立 runner，mock 模式 39/39 全绿，P/R ≥ 0.90/0.90，编造率 0）；管理端/业主端对话详情展示 Agent 处理状态（processingState 五态：处理中/等待人工/已降级/失败/正常，PROCESSING 期间 2 秒轮询，10 秒内可见 NFR-PERF-003）；Agent 消息气泡标识（客服 Agent + 回答/追问类型 + 追问问题列表 + 引用依据折叠展示）；管理端新增「Agent 中心 → 控制与失败任务」菜单与骨架页（PAGE-AGT-002）；契约增量（ConversationDetailResponse 加可选 processingState，API Contract v1.0.4 Review）。
  - MiMo 真实联调与安全收口（P006-M4-6）：真实 MiMo 网关联调一次成功（连通 + eval live 39 用例完成，编造率 0，P/R 如实记录）；安全收口（SecurityIsolation M4 工具端点跨 Tenant 负向 + MigrationTest V11→V13_1 增量升级）；M4 人工验收（黄金脚本前 3 步 + AC-006/007/008 + FR 矩阵核对）；BLK-DEL-003 M4 部分关闭、BLK-SYS-007 部分关闭。**M4 里程碑完成。**
  - 测试基线：Java 211 测试全绿、Python 37 测试全绿 + eval mock 39 用例全绿 + eval live 结果记录、前端 45 测试全绿、Modulith 13 业务模块。

### Fixed

- M6 Review 遗漏修复（P005，2026-08-23/24）：账单列表筛选支持房屋/账期范围参数；收费标准编辑/停用使用 If-Match 乐观锁防止并发覆盖；缴费金额提交保持两位小数精度；主要缴费责任人敏感字段（付款方式/凭据/更正备注）裁剪为服务端按绑定角色控制而非前端隐藏；欠费清单支持按费用类型/房屋/业主/账期/欠费天数筛选；跨 Tenant 安全矩阵验证（15 个测试覆盖收费标准/预览/账单/缴费/调整/取消/欠费/统计/业主账单端点）。
- 无契约 GET 路径返回 500 修复（发现 19，P003-FIX19，2026-08-19）：`GET /api/v1/buildings/{id}`、`/units/{id}`、`/owner-contacts/{id}` 等仅契约 PUT 的端点路径在方法不匹配时统一返回 **405**（含 RFC 9110 `Allow` 头），不再落入 500 兜底；完全无模式的路径保持 404 不变。

### Added

- M6 账单与缴费交付（P005，2026-08-22）：
  - 收费标准：物业费月单价×面积、停车费周期固定金额，支持月/季/年、生效期间、编辑与停用。
  - 账单生成：按费用类型、账期和房屋范围预览，展示计算依据并分类重复账单、缺失面积、缺失标准、无责任人；财务确认后生成正式账单。
  - 线下缴费：支持部分缴费及一笔收款按明确金额分配到多张账单；分配不平或超余额时整笔拒绝。
  - 更正与取消：错误缴费通过冲销/更正轨迹处理，原记录保留；无缴费轨迹的未缴账单可由财务取消。
  - 欠费与统计：欠费清单、账期收缴率和按实际收款日期统计的现金收款金额分开呈现。
  - 页面：管理端收费标准、账单生成、账单与缴费三页；业主端我的账单页及首页/底栏入口。
  - 字段级授权：全部绑定业主可查看金额与状态，仅主要缴费责任人可查看付款方式、凭据和更正备注。
- M3 知识库与客服对话人工闭环交付（P004，2026-08-21）：
  - 知识库发布管理（`FR-CS-001`）：知识条目创建/编辑/发布/停用/列表（Migration V9，`knowledge_article` + `knowledge_article_event` 双表，FORCE RLS）；状态机 STATE-KB-001（DRAFT→PUBLISHED→DISABLED，DISABLED 可重新发布产生新事件）；管理端知识库管理页（`PAGE-KB-001`，状态筛选/分页/创建/编辑/发布/停用）。
  - 对话消息模块（`FR-CS-002/009`）：业主发起对话/发消息/查看历史（业主端 API 4 个）；客服补录消息带渠道标记（channel 枚举：OWNER_WEB/PHONE/WECHAT/OFFLINE/OTHER）；消息不可变（数据库触发器拒绝 UPDATE/DELETE）；状态消息驱动（业主消息→OPEN，客服消息→WAITING_OWNER）；管理端对话列表/详情页（`PAGE-CS-001/002`，三段关键词搜索）。
  - 客服接管与归还（`FR-CS-008`、`AC-008` 框架）：takeover/release 操作（控制状态机 AGENT_ACTIVE↔HUMAN_TAKEOVER）；接管后界面明确显示人工控制状态（横幅）；`ConversationControlQueryService` 接管检查组件（M4 agentbridge 复用）。
  - 客服账单摘要字段级授权（`FR-CS-010`、`AC-031`）：`getCustomerServiceBillSummary` 端点（Migration V11 最小 bill 表，FORCE RLS）；白名单裁剪 13 字段（不含付款方式/凭据/冲销/财务内部备注）；金额 stripTrailingZeros 格式。
  - 业主消息页（`PAGE-OWN-003`）：对话列表（状态标签、最近消息预览）、会话气泡（本人/物业消息左右分列）、发送消息（Idempotency-Key 防重）。
  - 安全隔离与回归收口：M3 三模块越权拒绝路径 security_event 日志补全（14 处）；跨 Tenant 负向测试扩展（8 用例）；Migration 增量升级与回滚演练通过；`npm run verify` 全绿（Java 97 测试、前端 4 项、TEST-CON-001/002/003、Python 23）。
- M3-2 对话消息模块与业主消息页交付（P004-M3-2，2026-08-20）：
  - 对话消息 API 全量落地（`apps/server` customerservice 模块，Migration V10 四表 `conversation`/`message`/`intent`/`conversation_control_event`，FORCE RLS）：业主端发起对话（`POST /api/v1/owner/conversations`，可关联本人绑定房屋）、我的对话列表与详情（`GET` 两接口，含消息时间线）、发送消息（`POST /api/v1/owner/conversations/{id}/messages`）；管理端对话列表/详情（`/api/v1/conversations`，支持房屋/业主姓名/消息内容三段关键词搜索）、客服补录消息（`POST /api/v1/conversations/{id}/messages`，channel 枚举校验）。
  - 消息不可变：数据库触发器拒绝任何 UPDATE/DELETE 消息；状态自动流转：业主新消息使对话回 `OPEN`（含 `WAITING_*`/`RESOLVED` 时），客服消息置 `WAITING_OWNER` 且不打断业主消息的等待语义。
  - 幂等防重：发送消息带 `Idempotency-Key`（24 小时内同会话同内容同发送方重放返回首次结果并附 `Idempotency-Replayed` 头，异载荷 409），前端自动生成 UUID 键；对话带乐观锁版本校验（冲突 409 提示刷新）。
  - 权限隔离：业主仅可见本人对话（非本人对话统一 404/403 不泄露存在性），管理端对话接口按角色门禁（经理/客服 ROLE-001/002）。
  - 业主消息页（`PAGE-OWN-003`）：业主首页"物业服务"卡片进入对话页——对话列表（状态标签、最后消息摘要）、会话详情气泡（本人/物业消息左右分列、时间戳）、发起诉求弹窗（主题 + 内容 + 可选关联房屋）、发送消息（发送中"处理中…"过渡、失败重试）。
- M1 工程底座交付（P002，2026-08-12）：
  - 本地一键启动三服务（PostgreSQL 18.4 双库 + MinIO + Nginx，Docker Compose）与健康检查（`infra/compose`、`start-dev.ps1`、`scripts/start-local.ps1`/`start-local.sh`）。
  - Java 后端骨架（`apps/server`：Spring Boot 4.1.0 + Java 17 + Maven Wrapper 3.9.9 + MyBatis-Plus 3.5.17 + Spring Modulith 13 模块）与 Flyway 基线（三角色、Session 表、Tenant/Community 种子 + `FORCE RLS`）。
  - Web 三端骨架（`apps/web`：Vue 3.5.41 + Vite 7.3.6 + Element Plus，/admin、/repair、/owner 懒加载分区与登录占位页）与 OpenAPI 生成 Client（`packages/api-client`）。
  - Agent Runtime 骨架（`agent-runtime`：Python 3.13.12 + FastAPI + LangGraph 1.2.10 + Model Gateway 最小客户端）与 `serviceAuth` 内部服务认证（HMAC 签名，ADR-013，两端契约测试 TEST-CON-004 通过）。
  - 统一验证命令 `npm run verify` 与 `npm run verify:security`（`scripts/verify.mjs`，P002-M1-5）：一键覆盖前端类型/Lint/构建/测试、OpenAPI 契约校验、生成 Client 一致性、Java 构建与测试、Python ruff/mypy/pytest；安全扫描走 osv-scanner 与 gitleaks。
  - GitHub Actions CI 流水线（`.github/workflows/ci.yml`）：verify 与 security 独立 job，PR 与主干推送自动运行，任一阻塞检查失败阻止合并。
  - 前端单元测试（vitest 4.1.10 + auth-store 测试）。
  - Model Gateway 最小连通验证：真实 HTTP mock 网关测试（验证级别 mock，真实密钥延后 M4）。
- M2-2 property 模块与基础台账交付（P003-M2-2，2026-08-16）：
  - Migration V6：`building`（楼栋，name/code 小区内唯一）、`property_unit`（房屋，房屋编号小区内唯一、面积固定精度）、`owner_contact`（业主联系人，手机号租户内唯一）、`owner_contact_unit`（联系人↔房屋关联）、`property_owner_binding`（绑定关系，同一房屋同时仅一位主要缴费责任人，部分唯一索引）、`owner_account`（业主账号，身份事实）；`community` 表补充地址字段；全部表 FORCE RLS。
  - 台账 API 全量落地（`apps/server` property 模块 15 个 + identity 模块 2 个只读）：小区信息查看/编辑（仅经理）、楼栋/房屋/联系人增改查、绑定业主账号/指定与切换主要缴费责任人/终止绑定（切换自动结束原责任人且历史保留可追溯，重复终止幂等）、业主账号只读列表与详情（供绑定选号）。
  - 权限收口：维修人员访问台账接口一律 403（小区信息只读除外）；房屋/联系人/绑定带乐观锁版本校验。
  - 小区台账页（`PAGE-ADM-002`）：小区信息展示/编辑、楼栋列表/新建/编辑、房屋分页/搜索/新建/编辑。
  - 业主联系人页（`PAGE-ADM-003`）：联系人列表/新建（可关联房屋）/编辑、房屋绑定面板（选择房屋 → 查看有效与历史绑定 → 绑定账号/设为责任人/取消责任人/终止，责任人徽标与生效区间展示）。
  - 种子管理员 `seed-admin`（Migration V5，密码 `Admin@2026` 本地占位）：任何环境初始化后即可登录系统并创建其余账号，解决"无注册功能 + 无账号"的引导死锁。
  - 内部账号认证与账号管理 API 全量落地（`apps/server` identity 模块）：登录/登出/当前用户/改密/管理员重置密码/账号创建/查询/列表/更新/停用/启用，多角色并集授权，登录失败统一提示"账号或密码错误"，停用账号自动撤销全部会话。
  - 真登录页（`PAGE-AUTH-001`，替换占位页）与账号管理页（`PAGE-ADM-001`：列表/创建/角色分配/停用/启用/重置密码）。
  - Migration V4：`internal_account` + `role_assignment`（V1 五角色）与 RLS Policy，账号数据受租户隔离。
  - 安全加固：CSRF 双因子防护（Spring Security `csrf.spa()` + 前端 `XSRF-TOKEN` 回传）；登录上下文仅服务端可信（租户/小区/角色注入查询）。
- M2-3 Excel 台账导入交付（P003-M2-3，2026-08-16）：
  - 导入向导页（`PAGE-ADM-004`）：下载 Excel 模板 → 上传文件（xlsx，≤10 MiB，202 异步受理）→ 校验进度与结果（READY/INVALID + 逐行错误列表，可下载错误报告 xlsx）→ 确认导入（幂等键防重复确认，同批重复确认返回首次结果）。
  - 台账导入 API 全量落地（`apps/server` importjob 模块）：模板下载、上传、校验状态查询、错误分页、错误报告下载、确认导入、批次详情；房屋/联系人/账号/绑定经 `property.api` 命名空间写入（Modulith 边界）。
  - 异步校验 Worker 骨架：任务领取（SKIP LOCKED 租约）、at-least-once 执行（重复校验结果一致）、六类阻塞错误（必填缺失/手机号格式/面积非法/缴费责任人格式/楼栋编码冲突/房屋编号与账号重复）；校验通过前数据不落库，确认后按批次事务写入。
  - Excel 模板带房屋编号唯一性批注（小区内唯一，跨楼栋不得重复，建议 `1-101` 风格），版本单元格 v1 校验。
- M2-2 前端技术债务修复（2026-08-16）：
  - 业主联系人页对财务角色开放：ROLE-003 可进入页面查看联系人与绑定历史（菜单按角色过滤：账号管理仅经理、小区台账经理/客服、业主联系人经理/客服/财务）。
  - 房屋维护升级为"楼栋-房屋树"：楼栋为父节点，展开按需加载该楼栋房屋；关键字搜索跨楼栋命中并按楼栋分组展示。
  - 绑定面板新增"责任人变更时间线"：历届主要缴费责任人按生效时间排列，当前责任人高亮标识。
- M2-4 业主账号与业主端入口交付（P003-M2-4，2026-08-17）：
  - 业主登录体系：业主手机号+密码登录（`/auth/owner/login`，手机号租户内唯一）、登出、当前业主信息（`/auth/owner/me` 返回本人绑定房屋摘要，含主要缴费责任人标识）；登录失败统一提示"手机号或密码错误"（不泄露账号是否存在），连续异常尝试写安全审计。
  - 业主账号全生命周期管理 API（管理端）：创建（校验联系人归属）、修改手机号（自动撤销旧手机号全部会话）、停用/启用（幂等）、重置密码（自动撤销全部会话）；密码 Argon2id 加密存储，永不回传。
  - 权限隔离收口：业主身份无法访问任何管理端接口（返回 403），管理端身份也无法访问业主接口；业主账号写操作按角色门禁（创建/修改仅经理与客服，停用/启用/重置密码仅经理）。
  - 业主登录页（`PAGE-AUTH-002`）：手机号+密码表单、错误码映射文案、双身份互斥提示（同一浏览器已登录管理端时禁止重复登录，避免顶掉对方会话）。
  - 业主首页（`PAGE-OWN-001` 骨架）：本人绑定房屋列表（当前主要缴费责任人标识）、空态提示，账单/消息/报修摘要占位卡片（后续里程碑接线）。

- M2-5a 业主账号管理页交付（P003-M2-5a，2026-08-18）：
  - 业主账号管理页（`PAGE-ADM-005`，管理端"业主账号"菜单，经理/客服可见）：业主账号列表（分页 + 手机号/姓名关键词搜索）、绑定房屋列（0 套显示"未绑定"，多套可悬停展开查看房屋与主要缴费责任人标识）、创建（搜索选择联系人并自动带入手机号、初始密码）、重置密码、停用/启用（均带确认）；重置/停用/启用按钮仅经理角色可见（ROLE-001）。
  - "一个联系人最多一个业主账号"约束（决策 8）前端防呆 + 后端应用层校验：创建时选中已有账号的联系人立即提示并阻止提交；后端 `createOwnerAccount` 拒绝同一联系人二次创建（409 重复数据提示），数据库唯一索引与契约错误码升级在 M2-5 落地。
- M2-5 安全与隔离测试收口交付（P003-M2-5，2026-08-19）：
  - 管理工作台首页（`PAGE-HOME-001`）：登录后按角色显示授权导航分区（账号管理/小区台账/业主联系人/业主账号/台账导入卡片，点击直达）与数据摘要占位卡片（M8 接线）。
  - "一个联系人最多一个业主账号"约束（决策 8）彻底强制：数据库唯一索引兜底并发窗口（`V8`，同租户同联系人仅一个账号，含停用）、契约新增稳定错误码 `CONTACT_ACCOUNT_EXISTS`（"该联系人已存在业主账号"提示，区别于手机号重复的 `DUPLICATE_KEY`）、导入校验与确认路径按 1:1 规则对齐（联系人维度行级错误提示"该联系人已有账号"）。
  - 跨租户隔离负向测试收口：内部账号、业主、导入三入口对其它租户对象统一返回不泄露存在性的响应（404/403 与对象不存在逐字段一致），越权尝试写结构化安全日志（`security_event`，审计表 M8 落地）。

### Changed

- 错误提示统一走错误码映射（新增 `shared/api/errors.ts`，覆盖 16 个契约错误码 → 中文文案，未命中回退服务端提示）：楼栋/房屋/联系人/绑定/小区信息各操作不再硬编码后端错误文案。
- OpenAPI 契约升级 v1.0.2（2026-08-19）：`createOwnerAccount` 409 升级为双码——手机号重复 `DUPLICATE_KEY`（不变）与联系人已有业主账号 `CONTACT_ACCOUNT_EXISTS`（新增，一个联系人最多一个账号，含停用）；ProblemDetails 错误码枚举同步；生成 TypeScript Client 更新。
- 业主联系人编辑入口收紧：财务角色（ROLE-003）仅可查看列表与绑定历史，不再显示新建/编辑入口（后端契约能力保留）。
- OpenAPI 契约升级 v1.0.1：`nullable: true` 改为 OpenAPI 3.1 `type` 数组写法，`POST /reset-password` 补充 4XX 响应，修正 YAML 缩进；生成 TypeScript Client 同步更新。
- README 验证与依赖章节改为引用统一验证命令。
- 浏览器兼容性冻结版本（Chrome/Edge 最新稳定版及上一稳定版，Chromium 151/150 基线）与性能测试工具/数据集基准（Grafana k6）记录到 `docs/08-quality-spec.md`（v1.1.0）。
- Agent Runtime 运行时版本基线统一为 Python 3.13.12（`ADR-004` 同步修订）。

### Fixed

- 登录防爆破限流落地（2026-08-17）：管理端与业主端登录在 10 分钟内连续失败 5 次后返回 429"登录尝试过于频繁，请稍后重试"（契约 `RATE_LIMITED`，此前仅记录审计日志不拦截）。
- 台账导入真实环境联调修复（2026-08-17）：上传后无反应（前端 `http.ts` 的 CSRF 回传与抛错配置从未生效，403 被静默吞掉，现全局生效）；对象存储不可用时明确提示"服务暂不可用"而非误导性文件格式错误；真实数值单元格（面积列）解析 NPE 导致批次停滞已修复；MinIO 本地占位凭据与 Docker Compose 默认对齐（本地开发配置），部署环境仍须注入真实凭证。
- 财务角色（ROLE-003）此前无法进入业主联系人页面（路由角色缺失），已补齐。
- js-yaml 4.2.0 高危漏洞（GHSA-52cp-r559-cp3m、GHSA-5p4m-2wfm-xmqj）：overrides 强制 4.3.1（openapi-ts 传递依赖）。

### Removed

### Security

- gitleaks 密钥扫描接入统一验证：仅本地开发占位与测试假密钥白名单化（`.gitleaks.toml`），真实凭据不入库。

## 完成状态注记

- M3 知识库与客服对话人工闭环里程碑验收完成（2026-08-21）：US-003 人工链路（知识库发布→业主消息→客服补录 channel=OFFLINE→接管归还）完整验证通过；AC-008 接管拒绝框架建立（M4 全链路收口）；AC-031 客服账单摘要字段级授权通过；FR-CS-001/002/008/009/010 矩阵行全部满足；验收证据 `evidence/P004-M3-6-evidence.md`。
- M2 身份与基础台账里程碑验收完成（2026-08-19）：US-001 完整链路（建账号 → 维护台账 → 下载模板 → 导入 → 错误报告 → 整批确认）、US-002 业主登录查看本人房屋、账号停用会话撤销演示、跨 Tenant 越权负向抽查全部通过；`AC-001~005` 与 `AC-028`（绑定与责任人部分）验收记录完成；纵向业务负责人独立复核（含 M1 验收复核）同日完成，无 Blocking；验收证据 `evidence/P003-M2-6-evidence.md`（版本 v1.7.0，无新增功能条目）。
