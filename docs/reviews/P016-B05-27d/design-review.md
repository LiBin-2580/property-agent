# P016 B05 Phase 6 27.d 独立 Spec Review

日期：2026-10-18。范围：`tasks/P016-B05-27d-batch-reminders.md` 首次六维审查；结论依据真实既有调用链及用户已确认的两组产品决定。该报告是独立 Agent 技术审查，不替代负责人验收、Coding Readiness 或实施授权。

## 1. 假设合理性：✅

显式任务选择、ROLE-003、最高已到期节点、OWNER_WEB 确定性模板以及 D30 仅草稿/L2，均有本轮负责人决定。FR-COL-002/003/006/007/009、STATE-COL-001、INV-004/010 的节点防重、争议暂停、财务权限和审批不变量保留；不存在新增产品决策阻塞。消息 ID 仅证明站内消息创建，不能表述为送达。

## 2. 逻辑缝隙：❌ Major DR-01

**位置**：Spec「最小技术设计」逐项事务与锁内资格段（首次快照第 18 行）。仅房屋锁加普通读取，不能与并发缴清/取消串行。

**依据**：`BillingApplicationService.registerPayment` 通过 `BillingRepository.findBillsForUpdate` 锁账单；`BillingEventListener.onBillPaid/onBillCancelled` 在 BEFORE_COMMIT 更新任务，不获取 `CollectionUnitLockService`。`CollectionTaskRepositoryImpl.completeByBillId/cancelByBillId` 使用 wrapper 更新，未按旧实体版本检查。批量读取欠费后，缴清事务仍可能先提交；批量随后创建消息，甚至用旧任务实体更新覆盖终态。

**必要修订**：为本轮逐项处理通过 billing.api 提供锁定账单事实能力，在读取最终资格/写消息前持有账单行锁至事务提交；明确账单→房屋→任务的锁序，项行锁可置于账单前，但不得先锁任务再等账单。锁内重读任务、账单与争议。不得 collection 直查 billing 内部表代替公开 API。补 PostgreSQL 并发缴清/取消与批量处理测试，以可控 barrier 验证无终态覆盖和已缴清后新消息。此项为技术修订，不需负责人重新决策。

## 3. 文件清单完整性：⚠️ Minor DR-02

Spec 已列数据库、API/Client、前后端与相关测试，但「安全消息关联」和「查询已有审批」需落实到公开跨模块端口，不能由 collection 直查其他模块表。

- `ConversationContextQueryService` 增补按 tenant/community/owner/unit 精确查最新对话。既有 `CollectionNotificationAdapter` 忽略 unit，`findLatestConversationIdByOwner` 仅按 tenant/owner 查询；本轮必须避免其他房屋对话承接本房屋催缴。无匹配对话返回无会话失败。
- `ApprovalRequestService` 增补只读 pending 查询，返回 id/targetVersion/expiresAt，过滤同双域、同任务、COLLECTION_LETTER_SEND、PENDING、未过期且版本匹配。现有端口没有此能力。
- 列明 billing.api 锁定事实能力及必要实现/测试；V21 已有 collection_task 双域唯一索引，可供新项表 FK 引用，不需重建现有索引。新表 parent、creator 及结果关联如设 FK，也须双域一致。

## 4. 执行顺序：⚠️ Minor DR-03

文档事实→OpenAPI→Client→Migration/实现→测试→Review 顺序成立。TaskHandler 放 collection 内，依赖 workflow.api，沿用 daily_scan 方向，不产生新增反向模块环。

D30 需把「核查版本语义」落为具体步骤：新草稿分支在同事务先推进任务并取得新版本，再创建审批；异常必须整项回滚。`CollectionTask` 使用 @Version，既有扫描先创建审批再 update(task) 会使新审批版本过期。已有有效草稿审批分支不再次推进版本。复用命令时修复该窄范围顺序并回归扫描，不能仅在批量入口绕过问题。

## 5. 验收可测试性：✅，补充 DR-01 定向覆盖

幂等同键/异载荷、未知对象原子拒绝、最高节点固定、暂停/结清/终态跳过、跨批/扫描并发、审计回滚、无会话失败、中断 PENDING 恢复、只重试符合条件失败项、RLS/FK 及 Vue 真实交互均可自动化验证。补 D30 创建后实际批准成功测试，避免只断言“有 PENDING 审批”；覆盖已有过期/版本不匹配审批不复活。Mock API Vue E2E 不代表真实渠道送达。

## 6. 风险识别：⚠️ Minor DR-04

批/项持久化、同事务站内消息、独立项提交与工作流租约恢复方向可行；批 COMPLETED 仅表示无 PENDING，部分失败不能称为全部发送成功。新批 retry 固定 stage 且不复制 SENT/AWAITING_APPROVAL/SKIPPED，节点唯一约束保留最终防重。最终失败置 INTERRUPTED 及审计原子性应按 Spec 验证。

审批发起人必须忠实反映来源：既有 `createLetterDraftAndApprove` 固定 SYSTEM_REQUESTER_ID/“系统定时任务”；若直接用于人工批次，会丢失人工发起事实。最小做法是保留扫描的旧入口，增加可携带 STAFF 与 batch.created_by 的调用参数；Worker 没有交互用户上下文，不能以当前空 operatorId 代替持久化发起人。审计须串联 batch/item/task 与真实发起人，系统执行者可单独记录。

## 结论

**首次结论：修改后可执行。Blocking 0，Major 1（DR-01），Minor 3（DR-02/03/04）。** 无需新增产品审批或完整重审；Planner 补入上述技术修订后，只做差量核对即可。Active 文档传播与 OpenAPI 尚在主任务同步中，不据此新增负责人决策阻塞。实施测试未运行，不预记 PASS。

## 同日差量复审

已重新读取 Spec 新增「独立设计审查修订（编码前必做）」实际内容：

- **DR-01 已关闭**：明确 billing.api 锁定端口、bill→房屋→重读顺序、禁止旧 task 覆盖终态，以及 PostgreSQL barrier 并发缴清/取消测试。既有只获取房屋锁的路径不增加反向账单等待。
- **DR-02 已关闭**：明确公开精确对话与 pending 审批端口、双域/房屋/有效版本条件，不允许 collection 跨模块直查。
- **DR-03 已关闭**：明确先推进版本再建审批、失败整体回滚、复用草稿不更新版本。
- **DR-04 已关闭**：Spec 明确 STAFF 与批次持久化 created_by、公共命令显式来源重载、扫描 SYSTEM 旧签名，以及防止复用路径把 reminderId 当成 approvalId。独立 Code Review 仍须核验真实实现和相关断言。
- 已核对 PRD 新增 27.d/AC-055、Domain 新增批次不变量，以及 OpenAPI 与生成 Client 的 submit/list/get/retry 四个 operation 的实际存在。本审查未执行契约 lint，不将实现方 lint 报告记为独立验证。

**差量结论：设计 Review PASS，DR-01/02/03/04 全部关闭，未关闭 Blocking/Major 为 0。** 可按本次授权完成 Coding Readiness 并继续编码；该 PASS 不代表代码和测试已完成。

## Coding Readiness（Planner，2026-10-18）

结论：**Coding Ready**。负责人已确认受众/频控及渠道/审批两组产品决定，实施授权覆盖本轮设计、编码、自动化和Review；main基线4341ce0包含27.c和Phase 5关闭，独立分支无他人未提交修改。Active PRD（FR-COL-012～014/AC-055）、Domain、页面、System Design、Quality与Traceability已传播；OpenAPI v1.1.56四个operation和生成Client已完成，Redocly有效（64项既有warning），V33已登记且源码最大版本为V32。双域/ROLE-003、节点与审批状态、账单→房屋锁、同事务站内消息、失败恢复/审计、Migration兼容及真实PostgreSQL/页面测试安排明确；独立Spec Review差量PASS，无关键业务/安全未决项。后端与前端Worker按不重叠文件边界实施；测试、完整门禁和独立Code Review尚待执行，未预记通过。
