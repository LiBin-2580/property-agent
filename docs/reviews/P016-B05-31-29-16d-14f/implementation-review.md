# B05 Phase 7～9 连续实施独立差量 Review（31 / 15.c+29 / 16.d / 14.f）

状态：**已完成并全部处置**（2026-11-15）。审查对象为四项连续实施的未提交真实 diff（26 修改 + 21 新增文件），对照 Active PRD（FR-BILL-016/017、FR-COL-016）、Domain（STATE-BILL-IMP-001/STATE-BILL-ADJ-001、ENTITY-COL-004/006/007）与 OpenAPI v1.1.61。

## 首轮发现（Blocking 1 / Major 4 / Minor 12）与处置

| # | 级别 | 位置与问题 | 处置 |
|---|---|---|---|
| 1 | Blocking | 31 导入：`errorCount` 按"错误条"计数而 `total_rows` 按行计数，一行多错误触发 V35 `CHECK (total_rows = valid_rows + error_count)` → 上传 500 | errorCount 语义改为错误行数（distinct rowNo）；补多错误行验证（`collectsFieldLevelErrors` 单元用例行 2 双错误与集成 INVALID 路径现按行语义断言） |
| 2 | Major | 31/16.d：`charge_standard` 同名同费型无现行唯一约束，REPEATABLE_READ 快照复核挡不住并发插入 | V35 增加 `uq_charge_standard_current_name_fee`（WHERE status='ACTIVE' AND effective_to IS NULL）；`createChargeStandard` 与导入确认将 DuplicateKeyException 映射为 409 `STATE_CONFLICT`/`CHARGE_STANDARD_CONFLICT`；契约补 create 409 |
| 3 | Major | 16.d：payloadJson 手工拼接，standardName 含引号/反斜杠时 JSON 损坏 → 申请 500 | 改用 ObjectMapper 序列化 Map；新增 `createAdjustment_quotedName_payloadEscaped` 集成用例（名称含引号 → 201 + 审批创建） |
| 4 | Major | 16.d：缺"生效日期与原标准生效区间"校验——旧行被反向延长或新行违反 V16 CHECK → 执行期 500 且审批卡 PENDING | createAdjustment 增加 `effectiveFrom > standard.effectiveFrom` 与 `effectiveFrom ≤ standard.effectiveTo` 校验（400 INVALID_EFFECTIVE_FROM） |
| 5 | Major | 16.d：同标准多 PENDING 申请 SELECT-then-INSERT TOCTOU | V37 增加 `uq_charge_standard_adjustment_pending`（tenant+standard WHERE status='PENDING'）+ DuplicateKeyException → 409 |
| m1 | Minor | 31：审计失败路径 markFailed(REQUIRES_NEW) 与外层批次行锁自死锁 | 审计 append 移至行写入与批次更新之前（同事务、审计先行） |
| m2 | Minor | 31：requestHash 用 If-Match 原始串，W/"1" 等变体误报幂等冲突 | parseVersion 规范化后参与 hash |
| m3 | Minor | 31：FAILED 批次被写 confirmed_at | markImportBatchFailed 不再写 confirmed_at |
| m4 | Minor | 31：数据行列数超表头静默丢弃 | 增加 INVALID_COLUMN_COUNT 行错误（契约枚举同步）；缺省尾列（effectiveTo 可选）补空处理——此项同时修复了"模板省略 effectiveTo 的合法 5 列行被整体拒绝"的问题 |
| m5 | Minor | 15.c/29：isEnabled 隐式依赖调用方 RLS 上下文 | isEnabled 内部显式 configureScope（is_local，调用方事务内） |
| m6 | Minor | 15.c/29：审计 fromState 恒 SYSTEM_DEFAULT | 按实际来源（CUSTOM→CUSTOM）记录 |
| m7 | Minor | 15.c/29：CollectionStrategyNode 原生 boolean 缺键静默 false | 改 @NotNull Boolean + 服务端 null 校验 400 |
| m8 | Minor | 16.d：终态监听抹掉 approval_id 且忽略行数 | 新增 markAdjustmentRejected（不动 approval_id）+ 0 行 warn 日志 |
| m9 | Minor | 16.d：审计 targetType 语义错位 | 改 "charge_standard_adjustment" |
| m10 | Minor | 14.f：幂等创建重放详情 summary 为 null | 保留（幂等快照语义，实时查询以 getDetail 为准），已在注释说明 |
| m11 | Minor | 14.f：通知会话方向并列时间戳取序 | 保留（任意但确定，按 id 降序） |
| m12 | Minor | 契约：ChargeStandardImportRow 缺 rowNo | 契约补 rowNo 并再生成 Client |
| m13 | Minor | 前端：调价同价判断用字符串比较 | 改数值比较 |
| m14 | Minor | 视觉：ChargeStandardPage 策略说明硬编码 #f5f7fa 违反 Design System 静态契约 | 改用 var(--color-surface)（visual-design-system.spec 3 用例恢复通过） |

## 复审

修复后重建（clean 级重编译）并复跑受影响测试：TEST-BILL-31 11/11、解析器单元 10/10、TEST-COL-29 5/5、TEST-BILL-16D 9/9（含新增引号名称/越界日期/重复现行标准 3 用例）、TEST-COL-14F 2/2、TEST-WEB 增量 4 套 20/20。Blocking/Major=0，其余 Minor 全部随手收口。

过程备注：修复期间曾出现"修改后测试结果不变"的假象，排查为 Windows 下 Maven 增量编译未拾取变更（clean 级删除 target/classes 与 test-classes 后重编译恢复正常），非代码问题。
