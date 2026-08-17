# 任务级 Spec: P003-M2-3 importjob 模块与 Excel 导入
> 状态：已完成 | 2026-08-17

## 来源
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 `P003-M2-3`、§3.1（importjob 范围与最小 Outbox/Worker）、§13 决策 1/2
- 步骤：P003-M2-3 importjob 模块与 Excel 导入（Migration V7 + POI/MinIO + 最小 Outbox/Worker + 导入向导页）

## 目标
完成 M2 第三步：导入批次数据模型（Migration V7 + RLS + 幂等表）、最小 Outbox/Worker 任务领取骨架（workflow 模块）、7 个导入 API（模板下载/上传/批次/错误/错误报告/重校验/确认）、POI 模板与流式校验、MinIO 原文件存取、前端 `PAGE-ADM-004` 导入向导。落地 `FR-ADM-007/008/009`、`STATE-IMP-001` 全部转换、`AC-001`、`TEST-IMP-001/002`、`TEST-SM-001`、`TEST-CON-003`（幂等键三态）、Worker 租约集成测试。**不含**业主账号写接口与业主登录（M2-4）、跨 Tenant 负向收口（M2-5）、定时调度框架（M5，本步骤只做任务表 + 租约领取 + at-least-once 执行）。

## 假设（需确认）
1. **模板列结构（契约未定义，建议方案）**：单 Sheet「台账导入」，一行 = 一个房屋及其归属楼栋、联系人、账号与责任人标记，列：`楼栋名称*`、`楼栋编码`、`房屋编号*`、`面积*`、`备注`、`联系人姓名*`、`手机号*`、`主要缴费责任人(Y/N)`（* = 必填）。模板版本号 `v1`（ImportBatchResponse.templateVersion，Migration 存 VARCHAR(16)，后续加列升 v2 由校验引擎按版本路由）。房屋/账号重复（Community/Tenant 内）记为错误（计入 conflicts）；"无归属楼栋" = 楼栋名称为空。**upsert 是导入入口特有的业务规则**：与契约 `createBuilding` 端点对重复返回 409 的行为是两个独立入口，校验引擎必须显式区分处理，不得改变契约端点行为。
   - **楼栋匹配规则（名称精确匹配）**：按 Community 内楼栋名称精确匹配；编码仅在名称匹配后作为**更新字段**，不作为独立匹配键。场景 A：库有「1号楼」编码 B01，导入「1号楼」编码空 → 匹配成功，编码不更新；场景 B：库有「1号楼」编码 B01，导入「1号楼」编码 B02 → 匹配成功，编码更新为 B02；场景 C：导入名称空、仅编码 B01 → 匹配失败，报错（名称必填且为唯一匹配键）。
   - **FAILED 为终态（已确认）**：confirmImport 事务失败进入 FAILED 后**不提供重试入口**，用户须重新上传生成新批次（STATE-IMP-001 无 FAILED → VALIDATING 转换）；前端 ConfirmStep 区分 CONFIRMED 与 FAILED 两种结果，FAILED 提示"导入失败，请重新上传"。
2. **导入会创建业主账号**：M2-3 的 confirmImport 单事务写入 building/property_unit/owner_contact/owner_account/binding（P003 §1 第 2 条"业主账号由物业人员创建或导入生成"）；owner_account.password_hash 用随机生成的占位密码（Argon2id，不可直接登录），M2-4 提供 resetOwnerPassword 后可用；模板不含密码列。**owner_account 写入必须经 `identity.api` 命名空间（决策 7 推广）**：importjob 不得直接操作 identity 模块内部表/仓库，通过 identity.api 暴露的账号创建服务完成，实施时先确认 identity.api 暴露面再定具体接口。
   - **手机号粒度区分（联系人 vs 账号）**：owner_contact 手机号同一 Tenant 内可出现在不同行（同一联系人关联多房屋，owner_contact_unit 多对多，合法，不报错）；owner_account 手机号是登录标识、Tenant 内唯一——同一手机号多行且标记为 Y 时是**同一账号绑定多房屋（合法）**，只创建一个 owner_account 并生成多条绑定；**"重复账号"错误仅指**：导入的手机号在数据库已存在 owner_account（且非本次导入创建）。
3. **importjob 跨模块依赖（决策 7 推广）**：importjob 校验需要查台账与账号，新增 `property/api/` 命名空间（`@NamedInterface("api")`，`PropertyLedgerQueryService` + 只读 record，暴露楼栋按名称/编码、房屋按编号、联系人按手机号查询），importjob 只依赖 `property.api`、`identity.api`（已有）、`workflow.api`；property 内部实现与表不暴露。**这是对 M2-2 已交付代码的扩展**（新增接口与实现类，不改既有行为）。
4. **任务表放 workflow 模块**：`workflow_task`（id/tenant_id/community_id/type/payload JSONB/payload_version/business_key/status/attempts/lease_until/last_error/correlation_id/completed_at/审计字段），状态最小集 `PENDING → RUNNING → SUCCEEDED | FAILED`（RETRY_WAIT/CANCELLED 及指数退避留 M5，登记为发现）；Dispatcher 用固定频率轮询（`@Scheduled` fixedDelay 或启动线程，实现时择一），`FOR UPDATE SKIP LOCKED` 领取、租约过期重领（at-least-once）。**workflow.api 语义必须注释清楚**（System Design §5.2 规则 3 描述 workflow 为"单事务跨模块动作"，而本步骤是"异步任务执行"，两者职责不同）：TaskEnqueueService/TaskHandler 的 JavaDoc 明确标注"异步任务执行骨架，非事务编排"，避免后续模块（M5 定时调度、催缴扫描）误解 workflow 职责边界。**SUCCEEDED/FAILED 时写 completed_at** 便于监控排查。
5. **幂等表通用设计（System Design §9.1）**：新增通用幂等表（key + tenant_id + request_hash + response JSONB + status + expires_at），confirmImport 使用；同 Key 同载荷重放返回首次结果并置 `Idempotency-Replayed: true`；同 Key 不同载荷 409 `IDEMPOTENCY_CONFLICT`；处理中返回执行状态（`TASK_IN_PROGRESS`）。**幂等键建议携带业务范围**：前端生成 `confirm:{batchId}` 形式（避免 FAILED 后换新批次重试时同 Key 不同载荷 409 阻塞——失败批次不会重试，键绑定 batchId 天然隔离）；expires_at 默认 24 小时（与审批过期对齐）。
6. **uploadImport 校验边界**：扩展名 `.xlsx` + 文件头（ZIP `PK` 魔数 0x504B0304）+ ≤10 MiB 为**硬校验**，不满足 400 `INVALID_FILE`；MIME（application/vnd.openxmlformats-officedocument.spreadsheetml.sheet）为**软校验**（浏览器/客户端 MIME 可能不准，仅记录不拒绝）；原文件进 MinIO 私有 bucket（Key 服务端生成：`tenant/{tenantId}/imports/{uuid}.xlsx`，原文件名仅元数据）。
7. **confirmImport 语义**：仅 `READY`、仅 ROLE-001、携带 Idempotency-Key 与批次 version（乐观锁，409 `VERSION_CONFLICT`，契约未要求 If-Match 但属合理防御性增强，防止 READY 被并发修改后误确认）；**同步事务**（契约响应 200 非 202，与 uploadImport 的异步 202 不同，不走任务表）；单事务整批写入，任一失败整个批次 `FAILED` 且无部分数据；成功 `CONFIRMED` 记录 confirmedAt。
8. **前端**：路由 `/admin/imports`（ROLE-001，菜单「台账导入」）；上传后每 2 秒轮询（System Design §12）；二次确认前生成 `crypto.randomUUID()` 作 Idempotency-Key；错误报告下载走 blob；通用页面状态全覆盖（Product Design §6）。
9. **错误报告**：`downloadImportErrorReport` 用 POI 生成 xlsx（行号/字段/错误码/消息/修复建议列），与校验结果一致，不覆盖历史报告（FR-ADM-009）。
10. **新增依赖版本（决策 1 已批准，实施时锁定并记录）**：Apache POI `poi-ooxml` 5.4.x（XSSF SAX 流式解析，10 MiB 内存约束）、MinIO Java SDK 8.5.x（带 OkHttp 传递依赖，留意与 Boot 4.1 冲突）；实施前先做依赖解析 Spike，失败则记录组合并请求决策。

用户确认假设后才能继续。

## 文件清单
（按子任务分组，每组 ≤5 个文件）

### 子任务 A：Migration V7
- [ ] 创建：`apps/server/src/main/resources/db/migration/V7__import_batch.sql` - import_batch + import_error + workflow_task + idempotency 表 + RLS Policy + 索引

### 子任务 B：workflow 最小骨架（决策 2）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/workflow/domain/WorkflowTask.java` - 任务 DO（status/attempts/lease_until/version）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/workflow/repository/{WorkflowTaskRepository,WorkflowTaskRepositoryImpl,WorkflowTaskMapper}.java` - SKIP LOCKED 领取 + 租约过期重领 + 完成任务
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/workflow/application/WorkflowTaskApplicationService.java` + `api/` 命名空间（@NamedInterface("api")：TaskEnqueueService + TaskHandler 接口 + TaskResult record）- importjob 经此登记任务与实现处理回调
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/workflow/WorkerDispatcher.java` - 固定频率轮询领取并执行

### 子任务 B2：property.api 命名空间（假设 3）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/property/api/{package-info.java,PropertyLedgerQueryService.java,PropertyLedgerBriefs.java}` - 楼栋按名称/编码、房屋按编号、联系人按手机号的租户内查询（importjob 校验用）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/property/application/PropertyLedgerApplicationService.java` - 实现 PropertyLedgerQueryService（仅新增只读方法，不改既有行为）

### 子任务 B3：identity.api 写入暴露面（假设 2 连带）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/identity/api/OwnerAccountQueryService.java` + 新增 `OwnerAccountWriteService`（@NamedInterface("api")） - 供 importjob confirmImport 创建 owner_account（随机占位密码，Argon2id），先确认暴露面再定接口；不暴露内部表/仓库

### 子任务 C：importjob 领域与 DTO
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/importjob/domain/{ImportBatch,ImportError}.java` - 批次 DO（status/version/summary JSONB）+ 错误 DO
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/importjob/repository/{ImportJobRepository,ImportJobRepositoryImpl,ImportBatchMapper,ImportErrorMapper}.java` - 租户内查询（selectList 规避发现 1）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/importjob/dto/ImportBatchResponse.java` + 转换器 - 契约字段（含 taskId/summary/confirmedAt）

### 子任务 D：校验引擎与 POI
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/importjob/application/ImportValidationService.java` - 流式解析 + 逐行校验（模板版本/必填/手机号/楼栋归属/重复房屋/重复账号/现有冲突）+ 错误结构化 + summary 计算（校验不改台账）
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/importjob/application/ImportConfirmService.java` - 单事务整批写入（假设 2/7）+ 幂等键处理
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/importjob/application/ImportFileService.java` - MinIO 存取（私有 bucket、服务端 Key）+ 模板生成（POI）+ 错误报告生成（POI）+ 上传校验（扩展名/文件头/MIME/大小）

### 子任务 E：Controller 与安全配置
- [ ] 创建：`apps/server/src/main/java/com/propertyagent/server/importjob/controller/ImportController.java` - 7 个端点协议适配（template GET / imports POST+Location / batch GET / errors GET / errors/report GET / revalidate POST / confirm POST）
- [ ] 修改：`apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java` - 导入路由门禁：`/api/v1/imports/**` 读写均 ROLE-001（getImportBatch/listImportErrors 例外：ROLE-001/002/003）

### 子任务 F：前端 PAGE-ADM-004
- [ ] 创建：`apps/web/src/admin/imports/ImportWizardPage.vue` + `components/{UploadStep,ErrorReportStep,ConfirmStep}.vue` - 下载模板 → 上传 → 2 秒轮询 → 行级错误（阻塞禁用确认）→ 摘要 → 二次确认（幂等键）→ 成功页
- [ ] 修改：`apps/web/src/router/index.ts` - `/admin/imports` 路由（ROLE-001）
- [ ] 修改：`apps/web/src/layouts/AdminLayout.vue` - 菜单加「台账导入」（ROLE-001）

### 子任务 G：测试
- [ ] 创建：`apps/server/src/test/java/com/propertyagent/server/importjob/ImportIntegrationTest.java` - TEST-IMP-001（合法整批导入）/002（阻塞错误不写部分数据、重复项标出）、TEST-SM-001（全部转换 + 负向：非经理确认 403、非 READY 确认 409、FAILED 无部分数据）、TEST-CON-003（幂等键三态）、Worker 租约（SKIP LOCKED 单领取、崩溃重领、at-least-once）
- [ ] 修改：`apps/server/src/test/java/com/propertyagent/server/db/MigrationTest.java` - V7 断言（表存在、RLS、幂等表唯一键；TEST-MIG-001/003/004 扩展）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Spring Boot | 4.1.0 | ADR-008 / P002（已有） |
| MyBatis-Plus | 3.5.17 | ADR-011（已有） |
| **Apache POI (poi-ooxml)** | **5.4.x（实施时锁定，先 Spike）** | P003 决策 1（已批准） |
| **MinIO Java SDK** | **8.5.x（实施时锁定，先 Spike，注意 OkHttp 传递依赖）** | P003 决策 1（已批准） |
| Testcontainers PostgreSQL | 2.0.5（BOM） | P002 已确认 |
| Vue 3 / Element Plus | 3.5.41 / 2.14.4 | ADR-007 / P002（已有） |

## 关键配置
- 角色门禁（7 个端点全量映射，契约 x-roles）：
  - `GET /imports/template`（downloadImportTemplate）= ROLE-001
  - `POST /imports`（uploadImport）= ROLE-001
  - `GET /imports/{id}`（getImportBatch）= ROLE-001/002/003
  - `GET /imports/{id}/errors`（listImportErrors）= ROLE-001/002/003
  - `GET /imports/{id}/errors/report`（downloadImportErrorReport）= ROLE-001
  - `POST /imports/{id}/revalidate`（revalidateImport）= ROLE-001
  - `POST /imports/{id}/confirm`（confirmImport）= ROLE-001
- 上传限制：`.xlsx`、PK 文件头、≤10 MiB 硬校验；MIME 软校验（System Design §11.1，与前端/Nginx 同一限制）
- 对象存储：私有 bucket，Key `tenant/{tenantId}/imports/{uuid}.xlsx`，原文件名仅元数据（System Design §11.1）
- 幂等：confirmImport 用通用幂等表（假设 5）；响应头 `Idempotency-Replayed: true`
- 任务：workflow_task 最小状态集（假设 4），租约默认 30 秒（可配），领取 `FOR UPDATE SKIP LOCKED`
- 轮询：前端 2 秒（System Design §12）
- 审计：写操作（上传/重校验/确认）结构化日志 + created_by/audit 字段（编码约定 §2.4/§2.5）

## 执行步骤

### 步骤 1：Migration V7（子任务 A）
**目的**：建立导入批次、错误、任务与幂等四张表，纳入 RLS。
**操作**：
1. `import_batch`：id、tenant_id/community_id、file_name、template_version VARCHAR(16)、status（UPLOADED/VALIDATING/INVALID/READY/CONFIRMED/FAILED）、object_key、total_rows/valid_rows/error_count INTEGER、summary JSONB（created/updated/conflicts）、created_by UUID、version BIGINT DEFAULT 0、created_at/confirmed_at；索引 (tenant_id, created_at)
2. `import_error`：id、batch_id FK、row_no INTEGER、field VARCHAR(64)、error_code VARCHAR(64)、message VARCHAR(512)、suggestion VARCHAR(512)、created_at；索引 (batch_id, row_no)
3. `workflow_task`：id、tenant_id/community_id、type VARCHAR(64)、payload JSONB、payload_version、business_key（批次 id）、status（PENDING/RUNNING/SUCCEEDED/FAILED）、attempts、lease_until TIMESTAMPTZ、last_error、correlation_id、completed_at TIMESTAMPTZ、审计字段；索引 (status, lease_until)
4. `idempotency_record`：key VARCHAR(128) PK、tenant_id、request_hash VARCHAR(64)、response JSONB、status、created_at/expires_at（默认 24 小时）；唯一 (tenant_id, key)
5. 全部表 ENABLE + FORCE RLS（参照 V4 写法）；**每张表的 RLS Policy 单独一个 SQL 块书写**（4 张表 4 个块，方便 review 与调试）；MigrationTest 扩展 V7 断言。

**验证**：
- [ ] TEST-MIG-001：空库升级含 V7 成功（断言迁移数 7）
- [ ] TEST-MIG-004：application_role 对四张新表 RLS 生效（无上下文 0 行、跨租户 0 行）
- [ ] 幂等表唯一约束断言

**预期结果**：V7 空库迁移成功，RLS 生效，约束正确。

### 步骤 2：workflow 最小骨架（子任务 B，决策 2）
**目的**：任务登记、租约领取、Dispatcher 执行（at-least-once）。
**操作**：
1. WorkflowTask DO + Mapper + Repository：`claimPending(limit)` 用 `FOR UPDATE SKIP LOCKED` 领取 PENDING 与租约过期 RUNNING；`complete`/`fail` 更新状态与 attempts。
2. `WorkflowTaskApplicationService` + `api/` 命名空间：`TaskEnqueueService.enqueue(type, payload, businessKey)` 登记任务；`TaskHandler` 接口 + `TaskResult` record（importjob 实现 handler）。
3. `WorkerDispatcher`：固定频率轮询领取并执行 handler；执行失败 attempts+1 并 FAILED（最小集，无退避）；**领取任务后先从 task.tenant_id/community_id 重建 RLS 租户上下文（set_config('app.tenant_id', ...)）再执行 handler**——Worker 无 HTTP Session，必须手动注入（P003 发现 1 连带：GUC 未设置时 RLS 空串强转崩溃，必须保证上下文存在）；成功/失败写 completed_at；写审计日志。
4. Modulith：workflow 对外只暴露 `workflow.api` 命名空间。

**验证**：
- [ ] Worker 租约集成测试：两线程并发领取同批任务仅一个成功；RUNNING 租约过期可重领；失败任务 FAILED 且 last_error 记录
- [ ] RLS 上下文重建断言：Dispatcher 领取后未设租户上下文时查询 0 行（防空串 GUC 崩溃），设 task.tenant_id 后可见本租户数据
- [ ] Modulith 结构验证通过

**预期结果**：任务骨架可领取、可执行、崩溃可重领。

### 步骤 3：importjob 领域/仓库/DTO（子任务 C）
**目的**：批次与错误的数据访问与契约类型。
**操作**：
1. ImportBatch/ImportError DO + Mapper + Repository（selectList 规避发现 1；显式租户条件）。
2. ImportBatchResponse DTO 与契约一致（id/fileName/templateVersion/status/totalRows/validRows/errorCount/summary/taskId/createdAt/confirmedAt）。
3. Controller 依赖的请求校验（Bean Validation）。

**验证**：
- [ ] 编译通过；TEST-CON-001/002 不回归（契约类型与生成 Client 一致）

**预期结果**：数据访问层就绪。

### 步骤 4：property.api 命名空间（子任务 B2，假设 3）
**目的**：importjob 校验所需的台账只读查询。
**操作**：
1. `property/api/` 包：`PropertyLedgerQueryService`（findBuildingByNameOrCode / findUnitByCode / findContactByPhone，租户内）+ brief records + `@NamedInterface("api")`。
2. `PropertyLedgerApplicationService` 实现该接口（只新增只读方法，不改既有行为与事务边界）。
3. importjob 只依赖 `property.api`/`identity.api`/`workflow.api`。

**验证**：
- [ ] Modulith verify 通过（property 暴露面正确，importjob 无越界引用）
- [ ] M2-2 既有测试不回归

**预期结果**：跨模块只读边界落地。

### 步骤 5：POI 模板、校验引擎与文件服务（子任务 D）
**目的**：模板生成、流式解析校验、MinIO 存取、错误报告。
**操作**：
1. `downloadImportTemplate`：POI 生成单 Sheet 模板（假设 1 列头 + 模板版本号 v1 单元格），200 xlsx + Content-Disposition。
2. `ImportFileService`：上传校验（扩展名/文件头 PK/MIME/≤10 MiB → 400 INVALID_FILE）；put/get MinIO 私有 bucket（服务端 Key）；错误报告 xlsx 生成。
3. `ImportValidationService`：XSSF SAX 流式解析（SXSSF/XSSFReader 事件模型，内存受控）；逐行校验（模板版本、必填、手机号格式、楼栋归属、重复房屋 Community 内、重复账号 Tenant 内、现有冲突）；错误写 import_error；summary 计算；**校验阶段不修改台账**；校验完成置 INVALID（有阻塞错误）或 READY（全通过）。
   - 字段级校验规则：面积必须为正数、最多 2 位小数、不超过 NUMERIC(10,2) 上限（0.01 ~ 99999999.99），非法值记 `INVALID_AREA`；`主要缴费责任人` 列 Y/N 大小写不敏感，空值视为 N，其他值记 `INVALID_FORMAT`；手机号按契约规则校验，非法记 `INVALID_PHONE`。
   - **重复错误区分来源**：Excel 内部重复（同文件两行相同房屋编号）与现有数据重复（数据库已有同编号）使用不同 message（"Excel 内重复，见第 N 行" vs "与现有房屋重复"），错误码可共用（DUPLICATE_UNIT/DUPLICATE_ACCOUNT）但 message 必须可区分，便于用户定位。
   - **"现有冲突"定义**：同 Community 内已有相同房屋编号（且非本次导入创建）视为冲突；校验阶段只提示，不静默覆盖（FR-ADM-009）。
4. 校验作为 workflow_task handler 执行（importjob 实现 TaskHandler），uploadImport/revalidateImport 只登记任务并返回 202。
5. **错误报告生成用 SXSSF 流式写入**（与解析侧一致，万行级错误报告内存受控）。

**验证**：
- [ ] 10 MiB 上限与流式解析单测；模板往返（生成→解析）一致
- [ ] 校验规则单测：必填缺失/非法手机号/无楼栋/重复房屋/重复账号各错误码正确

**预期结果**：校验引擎正确、内存受控。

### 步骤 6：Controller 与安全配置（子任务 E）
**目的**：7 个端点协议适配与角色门禁。
**操作**：
1. `uploadImport`：202 + Location 头（`/api/v1/imports/{id}`）+ ImportBatchResponse（含 taskId）；`revalidateImport`：INVALID → VALIDATING 202 **+ Location 头（与 uploadImport 一致）** / 非 INVALID 409 STATE_CONFLICT。
2. `getImportBatch`/`listImportErrors`（分页）/`downloadImportErrorReport`：按契约实现。
3. `confirmImport`：仅 READY + ROLE-001 + Idempotency-Key + If-Match version（409 VERSION_CONFLICT）；幂等表三态（假设 5）；单事务整批写入 → CONFIRMED，失败 → FAILED 无部分数据。
4. **confirmImport 写入顺序（外键依赖）**：building → property_unit（FK building_id）→ owner_contact → owner_account（经 identity.api 创建）→ owner_contact_unit（FK contact_id/unit_id）→ property_owner_binding（FK unit_id/owner_account_id）；同一手机号多行 Y 只创建一个 owner_account、生成多条绑定（假设 2 粒度规则）。
5. SecurityConfig 路由门禁（关键配置节）。
6. 写操作结构化日志（编码约定 §2.4/§2.5）。

**验证**：
- [ ] 手工冒烟：上传合法 xlsx → 202 → 轮询至 READY → 确认 → CONFIRMED 且台账可见；上传含错文件 → INVALID → 错误报告可下载；重复确认返回首次结果 + Idempotency-Replayed
- [ ] ROLE-002 调 confirmImport 403；ROLE-002 可查批次与错误列表

**预期结果**：导入全链路 API 可用。

### 步骤 7：前端 PAGE-ADM-004（子任务 F）
**目的**：导入向导页（FLOW-002 全链路）。
**操作**：
1. UploadStep：下载模板（blob）→ 选择文件上传（client.uploadImport，含类型/大小前端校验 + **按钮 loading 防抖**，防止双击重复上传生成两个批次）→ 202 后进入轮询。
2. 轮询：每 2 秒 getImportBatch，VALIDATING 中显示进度，INVALID/READY 停止；错误数 >0 显示 ErrorReportStep（行级表格：行号/字段/错误/建议 + 下载报告按钮 + 阻塞错误禁用确认 + **"重新上传"入口（换文件走新批次）与"重新校验"入口（revalidateImport 同批次）并存**）。
3. ConfirmStep：summary 摘要（新增/更新/冲突）→ 二次确认对话框（生成 `confirm:{batchId}` 形式 Idempotency-Key，假设 5）→ **结果页区分 CONFIRMED 与 FAILED**：成功显示批次号 + 审计入口；失败提示"导入失败，请重新上传"（FAILED 为终态，假设 1）。
4. 通用页面状态全覆盖（Product Design §6：加载/空/校验失败/系统失败/状态冲突等）；错误提示走 `shared/api/errors.ts`（编码约定 §3.4）；样式 token 取值；走 api-client 类型。
5. 路由 `/admin/imports`（ROLE-001）+ AdminLayout 菜单。

**验证**：
- [ ] vue-tsc/ESLint/build 全绿
- [ ] 手工：下载模板 → 填数上传 → 轮询 → 错误报告 → 修正重校验 → 确认 → 成功页；连后端全链路

**预期结果**：PAGE-ADM-004 交付。

### 步骤 8：测试与验证收口（子任务 G）
**目的**：导入集成测试全绿，整体验证。
**操作**：
1. ImportIntegrationTest（Testcontainers + MockMvc + MinIO mock（Testcontainers MinIO 或本地 compose））：
   - TEST-IMP-001：合法模板整批导入 → READY → 确认 → CONFIRMED，台账数据完整（楼栋/房屋/联系人/账号/绑定/责任人唯一）
   - TEST-IMP-002：含阻塞错误（重复房屋/重复账号/无楼栋/非法手机号）→ INVALID，无任何部分数据写入，错误逐行可查
   - TEST-SM-001：UPLOADED→VALIDATING→READY→CONFIRMED 全链路；负向：非经理确认 403、非 READY 确认 409、确认时并发版本冲突 409、失败批次 FAILED 无部分数据
   - TEST-CON-003：幂等键三态（同 Key 同载荷重放返首次结果 + Idempotency-Replayed: true；同 Key 不同载荷 409 IDEMPOTENCY_CONFLICT；处理中 TASK_IN_PROGRESS）
   - Worker 租约：并发领取唯一、租约过期重领、at-least-once 幂等
2. 全量验证：`npm run verify` 全绿（含 MigrationTest V7、Modulith、TEST-CON-001/002、前端 4 项）。
3. 手工冒烟按 P003 §6 M2-3 第 6 条执行。

**验证**：
- [ ] ImportIntegrationTest 全绿
- [ ] `npm run verify` 全绿
- [ ] 手工冒烟通过

**预期结果**：自动化测试 + 手工冒烟全部通过，可进入证据记录。

## 验收标准
- [ ] `FR-ADM-007`：模板下载/上传/字段识别/逐行校验/预览/错误报告全链路
- [ ] `FR-ADM-008`：阻塞错误不写入部分数据；修正重校验后才可整批确认
- [ ] `FR-ADM-009`：重复房屋/重复账号/无归属楼栋/非法手机号/缺必填逐行明确标出，不静默覆盖
- [ ] `STATE-IMP-001` 全部转换 + 负向（TEST-SM-001）；**FAILED 为终态，无重试入口，用户重新上传**；幂等键三态（TEST-CON-003，键含 `confirm:{batchId}` 隔离跨批次）
- [ ] Worker 租约集成测试（SKIP LOCKED、过期重领、at-least-once）
- [ ] Migration V7 通过 TEST-MIG-001/003/004；RLS 覆盖新表（每表独立 Policy 块）
- [ ] 模板往返测试通过（生成 → 解析 → 校验全通过，TEST-IMP-001 前置）
- [ ] 契约 7 个操作实现且 TEST-CON-001/002 不回归
- [ ] `npm run verify` 全绿
- [ ] 新依赖仅 POI + MinIO SDK（决策 1 已批准，版本锁定记录）；未修改 `docs/06-api-contract.yaml` 与 `infra/**`

## 测试标准
- [ ] 验证命令：`npm run verify`（含 Java mvnw verify、TEST-CON-001/002、前端 4 项、Python 23）
- [ ] 单元/集成测试：ImportIntegrationTest（TEST-IMP-001/002、TEST-SM-001、TEST-CON-003、Worker 租约）、MigrationTest 扩展（TEST-MIG-001/003/004）
- [ ] **模板往返测试**：downloadImportTemplate 生成模板 → 填入合法数据 → uploadImport → 校验全通过 → READY（生成与解析一致性，TEST-IMP-001 前置）
- [ ] 手动验证：下载模板 → 合法导入整批确认；含错导入错误报告与部分数据为零；幂等重放；ROLE-002 负向

## 边界
### Always do（必须做）
- Controller 只做协议适配；事务与领域规则在 ApplicationService（编码约定 §2.2）
- 入参 DTO 带 Bean Validation；出参 DTO 与契约字段一致；密码类字段永不返回
- 业务异常统一 BusinessException + RFC 9457 + code；不泄露堆栈/SQL
- SQL 显式携带租户条件（编码约定 §2.6）；查询禁 selectOne（P003 发现 1）
- 校验不占长事务（System Design §8.2）；Worker 副作用全部带幂等键
- 原文件 Key 服务端生成，MinIO 私有 bucket 不允许公开读（System Design §11.1）
- 上传/校验/确认等写操作记录结构化日志；不在日志记录密码、Session、密钥
- 前端唯一 HTTP 层走 api-client；样式 token 取值；组件 scoped；错误提示走 errors.ts 映射
- 使用 api-client 生成类型，不手写重复契约类型

### Ask first（需要确认）
- 假设 1~10 全部（用户确认后执行）
- 契约与 Active 文档冲突时（P003 §8 变更传播）：停止扩大修改，先更新权威文档并请项目负责人确认
- POI/MinIO 依赖 Spike 失败时：记录组合并请求决策，不擅自更换技术栈

### Never do（禁止做）
- 不实现业主账号写接口与业主登录（M2-4）、跨 Tenant 负向收口（M2-5）、定时调度框架（M5）、Agent 相关
- 不修改 `docs/06-api-contract.yaml`、`infra/**`、无关 Active 文档
- 不新增决策 1 以外的生产依赖
- 不把 RLS 关掉或用超管绕过（TEST-MIG-004 语义是硬约束）
- 不在日志中记录密码、Session、密钥（NFR-SEC-002/003）
- 测试未通过不写证据、不更新团队文档、不提交

## 参考文档
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 M2-3、§3.1、§12 发现 1、§13 决策 1/2/7
- System Design：`docs/05-system-design.md` §9.1（幂等键）、§10（Outbox/任务租约/at-least-once）、§11（文件与 Excel 导入限制）、§12（202 轮询/Problem Details）
- API Contract：`docs/06-api-contract.yaml` tag `imports`（7 个操作 + ImportBatchResponse/ImportErrorItem/ImportErrorPage/ImportBatchStatus/ImportBatchSummary schema + IdempotencyKeyParam）
- Domain Model：`docs/04-domain-model.md` ENTITY-IMP-001、STATE-IMP-001、§7 幂等并发审计
- Product Design：`docs/03-product-design.md` PAGE-ADM-004、FLOW-002、§6 通用页面状态
- PRD：`docs/02-v1-prd.md` FR-ADM-007/008/009、AC-001、BR-021
- Quality Spec：`docs/08-quality-spec.md` TEST-IMP-001/002、TEST-SM-001、TEST-CON-003、TEST-MIG-001/003/004、§3.2 DoD
- 决策：ADR-010（Outbox）、ADR-011（MyBatis-Plus）、ADR-012（单机拓扑/服务端 Session）
- 编码约定：`docs/coding-conventions.md` §2（Java 分层/命名/异常/数据审计/MyBatis-Plus）、§3（前端 API/目录/组件/状态/样式）（编码任务必填）
- 视觉基线：`docs/design-system.md` §3（token 色彩/间距/圆角/字号）、§4（EP 主题映射）、§5（按钮/卡片/表单样式）（前端任务必填；token 一律从 tokens.css 取值）
- 现有代码：`apps/server/src/main/java/com/propertyagent/server/{identity,property,workflow,config,shared}/**`（M2-1/M2-2 分层范式、发现 1 规避、决策 7 命名空间）、`apps/server/src/test/.../db/MigrationTest.java`、`apps/web/src/{router/index.ts,layouts/AdminLayout.vue,shared/api/errors.ts,admin/community/**}`（M2-2 前端范式）