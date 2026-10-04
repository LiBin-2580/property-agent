# 任务级 Child Spec：P016-B02-C06 业主账号编辑
> 状态：已完成 | 2026-10-02

## 目标、范围与关联

- **父 Batch / Phase / Candidate：** [P016-B02 身份、账号与运营审计](P016-B02-identity-and-operations-audit.md) / Phase 4 第二项（W3）/ P014-API-06.b、FR-ADM-006、ENTITY-IDN-002、INV-015。
- **目标：** 将已获批的手机号编辑规则接入管理端，并确保租户范围、并发冲突、Session 撤销和脱敏审计语义一致。
- **当前事实（2026-10-02 复核）：** OpenAPI `PUT /owner-accounts/{ownerAccountId}` 和 Backend 实现存在；管理端页面未接线。现有实现仅更新 `phone`（登录标识），成功换号会撤销旧手机号对应 Session；PUT 由 ROLE-001/002 访问，OpenAPI 旧描述错误地写成显示信息和初始密码，现已按批准规则校准。请求 DTO 无 version/If-Match 字段，后端乐观更新冲突返回 409 `VERSION_CONFLICT`。更新路径此前没有 OwnerAccount AuditEvent。INV-015 规定一个 OwnerContact 最多一个 OwnerAccount（含停用），本任务不得更改联系人或绑定。
- **Out of Scope：** 更换关联联系人、重绑微信、解绑房屋/主要缴费责任人关系、删除/重建账号、修改账号状态/密码、添加角色、引入 If-Match 或新增数据库实体/迁移。

## 已批准业务与安全语义

| 项目 | 已批准规则 |
|---|---|
| Actor / 权限 | ROLE-001/002 可编辑；其他内部角色返回 403。Tenant/Community 从可信服务端上下文取得，跨租户/社区目标遵循既有隐藏规则返回 404。 |
| 字段与绑定 | 仅 `phone`；手机号符合现有格式且在 Tenant 内唯一。不得修改联系人、房屋绑定、主要缴费责任人关系、状态、密码或微信身份。INV-015 保持不变；现有 ACTIVE/停用账号可编辑，且编辑不改变状态。 |
| 并发 / HTTP | 保留后端乐观更新，冲突返回 409 `VERSION_CONFLICT`；手机号重复返回 409 `DUPLICATE_KEY`。不新增客户端版本字段或 `If-Match`。 |
| Session | 实际手机号变化撤销旧手机号 principal 的全部 Session；使用能参与调用方事务的持久化删除。新手机号按正常流程登录。同值提交不撤销 Session。 |
| AuditEvent | 实际手机号变化恰好追加一条 `IDENTITY/SUCCESS/OWNER_ACCOUNT_UPDATED`，actor 为操作的内部账号，objectType=`owner_account`，objectId 为目标账号；context 仅记录字段名 `phone`，不得记录手机号新旧值、完整请求体或 Session 信息。 |
| 事务 | 账号更新、旧 Session 撤销和成功审计同事务提交。AuditEvent 写入或 Session 撤销失败，账号手机号和 Session 删除均回滚，不留下成功事件。同值提交不新增审计。普通校验失败和 409 冲突不新增成功审计。 |
| Database / Agent | 复用现有字段和 AuditEvent，无新增实体/Migration；不涉及 Agent 写操作。 |

## 交付顺序与实现范围

1. Active 事实已传播：PRD FR-ADM-006/BR-029/AC-041 → PAGE-ADM-005 → Domain Model → System Design → OpenAPI → Quality Spec → Traceability Matrix。
2. 契约校准 `updateOwnerAccount` 描述、角色和错误响应；生成 Client 沿用现有 `OwnerAccountUpdateRequest`，不增加请求字段。
3. Backend 补 `OWNER_ACCOUNT_UPDATED` 成功审计，并保证账号写入、旧手机号 Session 删除和审计在一个数据库事务中。复用现有 `InternalSessionManager.revokeAllAtomically` 事务内持久化删除，避免 Spring Session Repository 的独立事务提交。
4. Web 在 `OwnerAccountsPage.vue` 接通手机号表单，仅 ROLE-001/002 可见；覆盖校验、提交中、成功、重复手机号、版本冲突和一般失败反馈。
5. 按 TEST-IDN-006 实施 Java 集成/事务故障测试和 Web 页面测试，完成 OpenAPI lint、Client 检查、Java/Web 相关门禁，再进行人工验收。

## 影响文件与验收

- **API/Client：** `docs/06-api-contract.yaml`、既有 `OwnerAccountUpdateRequest` 生成类型；无需新增参数或 operation。
- **Backend：** `apps/server/src/main/java/com/propertyagent/server/identity/application/OwnerAccountApplicationService.java`、复用的 `apps/server/src/main/java/com/propertyagent/server/identity/session/InternalSessionManager.java` 事务内撤销方法、`apps/server/src/main/java/com/propertyagent/server/operations/api/AuditEventService.java`、`OperationsEvent.java`；主要集成覆盖 `apps/server/src/test/java/com/propertyagent/server/identity/OwnerPortalIntegrationTest.java`，并扩展 `OwnerAccountApplicationServiceTest.java`。
- **Frontend：** `apps/web/src/admin/owner/OwnerAccountsPage.vue`；新增 `apps/web/src/__tests__/owner-account-edit.spec.ts`；不得手写绕过生成 Client 的请求。
- **数据：** 无 Schema/Migration 变化；Tenant 内 phone 唯一约束和 INV-015 必须保持。
- **可观察验收：** 以 ROLE-001/002 提交有效新手机号后列表显示新值、旧 Session 失效且恰有一条脱敏审计；同值提交没有 Session/审计副作用。无权角色为 403，跨 Tenant/Community 目标为 404；非法手机号 400，重复手机号及并发冲突分别为 409 `DUPLICATE_KEY` / `VERSION_CONFLICT`，并发失败不覆盖成功值。审计或 Session 删除故障时账号值与 Session 状态回滚。页面仅编辑手机号，加载、重复提交禁用、成功、冲突和失败均有明确反馈。

## 契约、验证与放行

- **Gap Ready：是。Design Ready：是。Coding Readiness：Ready。** 产品规则已由负责人批准，相关 Active 文档与追踪均已同步，Spec Review 无阻断项。
- **实施状态：代码完成，自动门禁通过；等待负责人功能/视觉验收。** 已覆盖 ROLE-001/002、角色拒绝、非法/重复手机号、实际变更与同值提交、旧 Session 撤销、脱敏审计、乐观冲突以及 Session/Audit 写入失败回滚。未做负责人现场验收，不关闭 C06 或 B02。

## 参考文档

- `docs/02-v1-prd.md`：FR-ADM-006、BR-029、AC-041。
- `docs/03-product-design.md`：PAGE-ADM-005。
- `docs/04-domain-model.md`：ENTITY-IDN-002、ENTITY-OPS-002、INV-015、§7。
- `docs/05-system-design.md`：§6.1、§6.2、§7。
- `docs/06-api-contract.yaml`：`updateOwnerAccount`、`OwnerAccountUpdateRequest`。
- `docs/08-quality-spec.md`：TEST-IDN-006。
- `docs/traceability-matrix.md`：FR-ADM-006。

## Spec Review（2026-10-02）

| 维度 | 评级 | 审查结论 |
|---|---|---|
| 假设合理性 | ✅ | 已批准规则与 FR-ADM-006/BR-029、INV-015、现有 API/服务端行为一致；没有把审计新增套用于未批准动作。 |
| 逻辑缝隙 | ✅ | 覆盖实际变更/同值、重复手机号、并发冲突、旧 Session 撤销和审计/Session 故障回滚；不改变账号状态和绑定。 |
| 文件清单 | ✅ | 列出 OwnerAccount 应用服务、事务内 Session 管理、Operations AuditEvent API、OwnerPortal 集成测试、管理页及新前端测试；无 Schema 变更。 |
| 执行顺序 | ✅ | Active 文档 → OpenAPI/Client → Backend → Frontend → 自动化与人工验收，符合项目契约传播顺序。 |
| 验收可测试性 | ✅ | AC-041 / TEST-IDN-006 给出角色、HTTP 错误码、并发、审计、Session 和页面可观察结果。 |
| 风险识别 | ✅ | 明确手机号敏感值不入 AuditEvent，Session 删除必须加入调用方事务，避免审计故障后出现账号/session 部分提交。 |

**实施前 Spec Review 结论（2026-10-02）：Ready。** 未发现 Blocking 或必须修改项；当时 C06 Coding Readiness 为 Ready。实施前的结论不替代下方最终差异 Review 和自动门禁结果。

## 实施结果与最终 Review（2026-10-02）

- Backend 仅在手机号实际变化且乐观更新成功后，事务内撤销旧手机号 Session 并追加 `IDENTITY/SUCCESS/OWNER_ACCOUNT_UPDATED`；审计 context 只含 `fields=[phone]`。同值提交无写入副作用；手机号不进入操作日志或审计 context。
- Web 管理页只提交手机号，ROLE-001/002 才显示编辑入口；联系人只读，具备手机号校验、重复提交保护、成功提示和服务端失败反馈。
- 最终差异 Review：实现遵循批准字段/角色/INV-015/409/事务边界；Session 与 Audit 故障测试确认账号和旧 Session 回滚；未发现阻断项。无 Migration、Schema、依赖或新 API。
- 自动门禁：根目录 `npm run verify` 全部通过；Java 782/782、Python 130/130、Web 33 个文件 197/197；miniapp typecheck/build 通过，36 项通过、4 项按既有环境条件跳过；OpenAPI 校验通过（70 条 lint warning）；Client 生成确定性、Web typecheck/lint/build 和 Client check 均通过。定向 Java C06 集成/服务测试 25/25 通过。
- 负责人于 2026-10-02 确认 C06 功能/视觉验收通过。按负责人验收结论关闭 C06；不据此关闭 B02。

**Review 与验收结论：** 实现与自动门禁通过，最终 Review 无阻断项；负责人功能/视觉验收已通过（2026-10-02），C06 已完成。Phase 5 C09 仍受自身产品规则阻塞。
