---
title: P016 B03 10.c 导入模板映射预检实施计划
plan_id: P016-B03-10C
status: Active
version: 0.2.0
owner: 李彬
reviewers:
  - 曾旭辉
created_at: 2026-10-03
last_updated: 2026-10-04
scope:
  - B03 Phase 3：10.c Spec/规则 Review 与 Coding Readiness 准备
  - B03 Phase 4 条件工作：固定 V1 模板的服务端映射预检与正式上传重复校验
out_of_scope:
  - 任意列映射、模板猜测、编辑列映射、其他模板版本
  - 创建 ImportBatch/WorkflowTask/ImportError、对象存储留存、台账写入或 AuditEvent
  - 04.b/05.b/18/19.b 与新增数据库结构
entry_gate: 10.b Phase 2 完成并经负责人验收；按 P016 放行 10.c Phase 3 Coding Readiness；负责人另行明确授权进入 Phase 4 编码
---

# P016 B03 10.c 导入模板映射预检实施计划

## 1. 目标与最终结果

ROLE-001 选中 Excel 文件后，管理端先调用 Java 服务端预检 V1 固定模板。仅当 `v1` 版本格及 8 个精确列头/顺序匹配时，页面才允许调用正式上传；正式上传服务端在对象存储和创建批次/任务前再次校验同一结构。预检只回传固定列的匹配状态，不回传用户原始表头或数据行，也不留下业务或文件副作用。

本计划跨 B03 Phase 3 规则 Review 和 Phase 4 条件实施，但阶段不能跳跃：10.b Phase 2 未经负责人验收，10.c 不进入 Phase 3；Phase 3 未放行，Phase 4 不编码。

## 2. 当前工作区状态

- 相关 Active 文档：PRD v1.1.21、Product Design v1.1.23、Domain Model v1.1.10、System Design v1.1.18、OpenAPI v1.1.29、Quality v1.4.27、Traceability v1.1.26；文件生命周期决定见 ADR-020。
- OpenAPI 已定义 `POST /api/v1/imports/mapping-preview`、固定 8 列响应和稳定问题码；Client operation 已由提交 `613e4d2` 按 OpenAPI 1.1.28 生成，当前 1.1.29 更新了处理说明。
- 当前 `ImportFileService.validateUpload` 只检查扩展名、大小和 PK 文件头；`ImportApplicationService.upload` 随后即写对象存储并创建批次/任务。现有 SAX parser 读取 I1 版本格，不核对八个列头并忽略 I1 后的列。
- `ImportWizardPage.vue` 有映射占位；`UploadStep.vue` 当前选择文件后直接上传。
- 发现 `application.yml` 配置最大文件大小但未配置 multipart threshold。Spring Boot 官方 `MultipartProperties` 文档说明 threshold 默认 0，文件超过阈值会写到磁盘；未指定 location 时使用临时目录（[Spring Boot 4.1 MultipartProperties](https://docs.spring.io/spring-boot/4.1-SNAPSHOT/api/java/org/springframework/boot/servlet/autoconfigure/MultipartProperties.html)）。此发现触发了原有文档冲突；负责人已批准 ADR-020，Active System Design/OpenAPI 已更新为请求期临时缓冲并清理，现无语义冲突。
- 负责人于 2026-10-04 批准本 Child Spec、方案和 ADR-020；内容无 Blocking，但 P016 正式 Phase 3 Coding Readiness 需待 10.b Phase 2 验收后开展。未获得编码授权。本轮 OpenAPI lint 通过（70 条 warning），未运行测试或构建。

## 3. 工作范围与明确不包含内容

**包括：**

- 由 Active OpenAPI 生成 `previewImportMapping` Client。
- 实现固定模板结构验证；预检和正式上传共同调用；正式上传拒绝不支持模板必须发生在对象存储写入和 ImportBatch/WorkflowTask 创建之前。
- 在 Import Wizard 中先预检、再允许上传；替换文件或请求乱序时清空旧结果且不让旧响应覆盖新文件状态。
- TEST-IMP-003 覆盖模板边界、角色、无副作用和请求结束后的临时文件处理。

**不包括：**

- 任意 Excel 字段映射、别名、猜列、模板编辑、其他导入类型或版本。
- 预检阶段的持久化文件/批次/任务/错误/审计，及任何台账写入。
- 修改 Domain 状态机、成功导入后的逐行校验/预览/确认流程、Migration。

## 4. 权威来源

- `tasks/P016-B03-10c-import-field-mapping-preview.md`：模板列、错误、状态和副作用。
- `docs/02-v1-prd.md`：FR-ADM-007、AC-046。
- `docs/03-product-design.md`：PAGE-ADM-004、FLOW-002。
- `docs/04-domain-model.md`：STATE-IMP-001；不得改变既有上传/校验/确认状态机。
- `docs/05-system-design.md`：§11.1/§11.2 文件大小、解析和存储边界；ADR-020 定义请求期容器临时文件与清理。
- `docs/06-api-contract.yaml`：`previewImportMapping`、`ImportMappingPreviewResponse`、`uploadImport`。
- `docs/08-quality-spec.md`：TEST-IMP-003。
- `docs/traceability-matrix.md`：FR-ADM-007 / AC-046 追踪行。
- `docs/plans/active/P016-admin-api-implementation-roadmap.md`：B03 串行 Phase 顺序。
- 当前实现核对：`ImportController.java`、`ImportApplicationService.java`、`ImportFileService.java`、`ImportValidationService.java`、`ImportBatch.java`、`SecurityConfig.java`、`application.yml`、`ImportWizardPage.vue`、`UploadStep.vue`、`ImportIntegrationTest.java`、`GlobalExceptionHandler.java`。

## 5. 目标文件与模块

实施前再次核对主线状态。预计修改：

- `docs/06-api-contract.yaml`：当前已给出 10 MiB、200 unsupported/400 invalid 与固定 8 列契约；若需改变处理语义，先 Review 并传播，不在实现里偏离。
- `packages/api-client/src/generated/types.gen.ts`、`sdk.gen.ts`、`index.ts`：生成器产物，不手改。
- `apps/server/src/main/java/com/propertyagent/server/importjob/controller/ImportController.java`。
- `apps/server/src/main/java/com/propertyagent/server/importjob/application/ImportApplicationService.java`。
- `apps/server/src/main/java/com/propertyagent/server/importjob/application/ImportFileService.java`：复用扩展名/尺寸/签名检查时不得把文件名写入日志。
- 新增 `apps/server/src/main/java/com/propertyagent/server/importjob/application/ImportTemplateValidator.java`：固定表头/I1 检查，不解析或保留数据行；由预检和正式上传共用。
- 新增 `apps/server/src/main/java/com/propertyagent/server/importjob/dto/ImportMappingPreviewResponse.java`、`ImportMappingPreviewColumn.java`。
- `apps/server/src/main/java/com/propertyagent/server/config/SecurityConfig.java`：预检路由限 ROLE-001，测试匿名及 ROLE-002/003/004 为 401/403。
- `apps/server/src/main/resources/application.yml`：仅在负责人选择的文件临时存储方案确需配置变更时修改；不得为了预检而全局提高内存 threshold 影响 9 文件/91 MiB 附件请求。
- `apps/server/src/test/java/com/propertyagent/server/importjob/ImportIntegrationTest.java`、`apps/server/src/test/java/com/propertyagent/server/security/SecurityIsolationIntegrationTest.java`。
- `apps/web/src/admin/imports/ImportWizardPage.vue`、`apps/web/src/admin/imports/components/UploadStep.vue`。
- 新增 `apps/web/src/__tests__/import-mapping-preview.spec.ts`。
- 本计划、10.c Child Spec、P016 Roadmap 与 `docs/CURRENT.md`。

不增加 Migration、Object Storage 配置或生产依赖。

## 6. 关键实现约束

- 文件必须为非空 `.xlsx`、PK 头有效且不超过 10 MiB；MIME 是软校验，不作为唯一文件类型证明。
- 固定版本 `v1`；表头严格匹配 `ImportFileService.TEMPLATE_HEADERS` 的 8 列与顺序；I1 单元格为版本；超出 H 列的额外表头不允许。响应只含预期列和匹配布尔值，不回显原始表头。
- 精确模板返回 HTTP 200、`supported=true`、8 列匹配、无 issues；可解析但结构不支持返回 HTTP 200、`supported=false` 与契约问题码；格式/大小/PK/解析失败为 HTTP 400 `INVALID_FILE`。
- 预检与正式上传必须调用同一个结构验证组件，避免两份规则漂移。正式上传结构校验必须发生在 `storeOriginal`、ImportBatch insert 和 WorkflowTask enqueue 之前；不支持文件不能留下任何一个副作用。
- 仅 ROLE-001 能调用。预检不查询 Tenant/Community 业务数据，不创建批次、任务、错误、AuditEvent，不调用对象存储，不写日志中的文件名/原始表头/单元格/姓名/手机号/请求体。
- **临时文件约束：** 按 ADR-020 允许容器在受保护、非持久化临时目录缓冲请求；成功/失败响应结束后须无残留。不得将目录挂到持久卷或全局提高 multipart threshold；不满足清理要求时停止实现并重审。
- 预检结果与具体 File 对象绑定；替换文件立即清除支持状态；请求序号/取消策略防止旧响应覆盖新文件。`supported=false` 时正式上传不可触发。
- 对拒绝响应、异常和日志均不得带出工作表行、原始表头或文件名；使用通用错误详情。

## 7. 里程碑与实施顺序

### M0：产品、Phase 与 Coding Readiness 门禁

- [x] 负责人于 2026-10-04 批准 ADR-020 的请求期容器临时缓冲语义，PRD/System Design/OpenAPI/Quality 已同步。
- [x] 负责人通过本 Child Spec 与 ExecPlan 的设计方案 Review；正式 Phase 3 Coding Readiness 仍依 P016 等待 10.b Phase 2 完成并验收。
- [ ] Phase 2 验收后正式完成 Phase 3 Coding Readiness；Phase 4 开工仍须负责人另行明确编码授权。

### M1：核对并同步生成 Client

- 现有 Client 已含两个 operation（提交 `613e4d2`，基于 OpenAPI 1.1.28）；授权实施后基于 1.1.29 执行根目录 `npm run generate:client`，核对固定 8 列、问题码和 multipart request 类型/注释。
- 连续生成并比较受影响文件 SHA-256；不得手改 `packages/api-client/src/generated/`。

### M2：服务端固定模板验证

- 新建 `ImportTemplateValidator`，读取模板版本格及表头结构，不读/保留用户数据行；对异常 ZIP/解析错误映射为稳定 `INVALID_FILE`，确保没有敏感日志。
- 新增 `POST /api/v1/imports/mapping-preview`；ROLE-001 以外统一 403，匿名 401。
- 在正式 `ImportApplicationService.upload` 现有基础文件验证之后、`storeOriginal` 之前运行共享结构检查；不支持时返回契约规定的 `UNSUPPORTED_TEMPLATE`，且 Object Storage/DB/Task 均无变化。
- 按 ADR-020 验证成功/失败响应结束后的请求期临时文件清理；不更改现有多图片请求的全局内存预算。

### M3：前端预检门禁

- 调整 `UploadStep.vue` 先向父页报告选中文件，由 `ImportWizardPage.vue` 控制 preview → upload 顺序。
- 显示模板预检列状态与问题提示；仅 `supported=true` 才能上传；文件变更即失效旧结果；busy 时阻止重复预检/上传。
- 保留现有正式上传后批次轮询、错误报告和确认流程；新增 `import-mapping-preview.spec.ts`。

### M4：TEST-IMP-003 与收尾

- 后端覆盖表头正例、列缺失/重排/改名/重复/额外列含 I1 后列、版本格、格式损坏、10 MiB 边界、角色、正式上传绕过前端与零副作用。
- 文件处理专项证明日志无敏感值、对象存储无对象、DB 无 Batch/Task/Error/Audit 写入，且成功/失败响应结束后均没有容器临时文件残留。
- Web 覆盖 loading/valid/unsupported/invalid、文件替换、乱序响应、错误/权限拒绝及禁止绕过上传。
- 执行 OpenAPI lint、Client 确定性、Web 定向测试/typecheck/lint/build、Java 定向测试及根目录 `npm run verify`。本准备阶段不执行任何测试。
- 负责人完成隔离环境功能/视觉验收后更新当前计划、Child Spec、Roadmap 与 CURRENT。Phase 4 收口后仍不实施 Deferred 导出。

## 8. 编码或实施就绪门禁

- 内容 Blocking：无。请求期 Multipart 临时文件策略已由 ADR-020 确认并传播到 Active 文档。
- P016 顺序 Blocking：须等 10.b Phase 2 完成并获负责人验收，才能正式开展 Phase 3 Coding Readiness；Phase 4 实施仍需单独明确编码授权。
- 本轮提前完成 Spec/Plan 内容 Review，不代表跳过 P016 Phase 3 门槛，也不代表编码授权。
- Active 文档版本一致；固定模板列、状态、错误、权限、副作用及 TEST-IMP-003 均无冲突。
- 服务端拒绝不支持模板必须保证对象存储、ImportBatch、WorkflowTask 均零新增；客户端校验不能替代服务端门禁。

## 9. 变更传播规则

- 文件临时存储决定已记录于 ADR-020，并已传播到 PRD、System Design（§11.2）、OpenAPI 和 Quality；实现必须与其一致。
- 若问题码/列 Schema/权限变化，先更新 OpenAPI 并重新生成 Client；Quality/Traceability 沿用 TEST-IMP-003，只有正式新增验收范围时才补充现有映射。
- 不新增数据库字段、状态或 Migration；如实现发现无法按无持久化语义达成，停止并重新评审。
- Phase 进度变化时同步本计划、10.c Spec、P016 Roadmap、CURRENT；用户可见交付后再写 CHANGELOG。

## 10. 验证与人工验收方案

- 契约/Client：`npm run check:openapi`、`npm run generate:client`、生成结果重复 SHA-256、`npm run check:client`。
- 后端：在 `apps/server` 用 `./mvnw`（Windows `./mvnw.cmd`）定向跑 `ImportIntegrationTest` 与 `SecurityIsolationIntegrationTest`；最后 `npm run verify`。
- 前端：`npm run test:web -- src/__tests__/import-mapping-preview.spec.ts`、`npm run typecheck:web`、`npm run lint:web`、`npm run build:web`。
- 不支持模板及非法文件从 HTTP 状态、问题码和 UI 提示都符合契约；正式上传直接绕过前端时仍在创建批次之前拒绝。
- 人工以虚构隔离文件验证精确模板→预检成功→正式上传→既有行校验流程；再换成错误模板确认上传按钮禁用且不产生批次/对象；检查大小上限、错误状态和替换文件行为。
- 只有真实运行并记录退出码/结果后，才能标记自动门禁通过。

## 11. 风险与恢复方式

- **临时缓冲清理与容量：** 允许使用容器非持久目录，但需用文件生命周期验证成功/失败清理，且保持单文件/请求现有限额；不得增加全局 threshold 或将 temp 目录挂到持久卷。
- **上传先存后验：** 当前顺序会先存对象、再创建批次；新增结构检查必须置于对象存储操作之前，并有副作用断言。
- **模板解析绕过：** 现有 SAX parser 丢弃 I1 后列。单测明确含 J 列及更远列；正式上传与预检共享验证逻辑。
- **敏感值日志：** 现有上传 MIME 软校验日志包含原文件名；新预检路径不得调用会暴露文件名的日志分支，必要时收紧该日志并测试。
- **回退：** 无 Migration。前端按功能门控撤下预检调用；后端若回滚，必须同时回滚已启用的 UI 调用和 OpenAPI Client，禁止让页面继续依赖缺失 operation。

## 12. 进度

- [x] 2026-10-03：静态核对契约、SecurityConfig、导入服务、SAX 解析、页面、上传组件和 multipart 配置；未运行测试。
- [x] 2026-10-04：负责人批准 ADR-020 的 Multipart 临时文件语义，PRD/System Design/OpenAPI/Quality 已传播。
- [x] 2026-10-04：负责人批准 Child Spec 与 ExecPlan 设计方案；正式 Phase 3 Coding Readiness 等待 Phase 2 验收。
- [ ] 10.b Phase 2 完成并验收；10.c Phase 3 门槛放行。
- [ ] 负责人另行明确授权 Phase 4 编码。
- [ ] M1–M4 实施、验证及负责人验收。

## 13. 发现与意外

- Active OpenAPI 已描述正式上传前要校验八个表头和版本，但当前 `ImportApplicationService.upload` 只做扩展名/大小/PK 检查便写对象存储并创建批次；实现计划必须补这条服务端防绕过门禁。
- `ImportValidationService` SAX handler 只保存 A:I；J 列及之后会被忽略，不能把当前 parser 当成“精确 8 列”验证器。
- `application.yml` 最大 multipart request 为 91 MiB，未设置 threshold；Spring Boot 默认 threshold 为 0，且默认中间目录为系统临时目录。ADR-020 已批准预检使用请求期非持久临时缓冲，要求请求结束后清理，不得提高全局 threshold。
- 当前 MIME 异常日志包含原始文件名；新预检路径不得产生该日志泄露。

## 14. 决策日志

- 2026-10-03：确认只支持固定 V1 模板，并要求预检/正式上传使用同一结构验证，正式上传检查必须在任何持久副作用前完成。依据：FR-ADM-007、AC-046、Active OpenAPI。
- 2026-10-03：Multipart 文件处理策略尚未确定。建议 A：允许容器管理的请求期临时文件，响应结束自动清理，并相应修订 System Design/OpenAPI；优点是不全局改变多附件内存上限，代价是批准并验证临时文件生命周期。建议 B：坚持严格内存处理，但必须先给出 endpoint-safe 实现与并发内存预算；禁止直接把全局 threshold 提到 10 MiB。
- 2026-10-04：负责人选择并批准方案 A；新增 ADR-020，PRD/System Design/OpenAPI/Quality 与本 Child Spec 同步为请求期容器临时缓冲，结束即清理；不改变全局 multipart 阈值。
- 2026-10-04：负责人批准本 Child Spec/ExecPlan 设计方案；正式 Phase 3 Coding Readiness 仍受 10.b Phase 2 验收顺序门槛约束，未授权编码。

## 15. 结果与复盘

尚未实施。已批准请求期临时缓冲语义，明确 Active 文档和验证标准。真实上传顺序与表头解析缺口仍保留在实施计划；10.b Phase 2 验收后再正式完成本项 Phase 3 Coding Readiness。

## 16. 修订记录

- 2026-10-03：建立 Review 状态 ExecPlan；因 multipart 阈值与 Active System Design 语义待裁定，明确保持 Not Ready。
- 2026-10-04：负责人批准方案 A 与设计方案 Review；ADR-020 及 Active 文档传播完成；计划转 Active v0.2.0，Coding Readiness 仍等 10.b Phase 2 验收。
