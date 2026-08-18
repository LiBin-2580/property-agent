# 任务级 Spec: P003-M2-5a PAGE-ADM-005 业主账号管理页
> 状态：已完成 | 2026-08-18

## 来源
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 `P003-M2-5a PAGE-ADM-005 业主账号管理页`
- 文档驱动：PRD `FR-ADM-006`（v1.0.1）、Product Design `PAGE-ADM-005`（v1.0.1）、Delivery Plan M2（v1.0.1）、追踪矩阵 FR-ADM-006 行（v1.0.2），均已 Active/Ready 并提交（commit `a5b10c3`）

## 目标

新增管理端业主账号管理页（PAGE-ADM-005），提供业主账号列表（分页 + 手机号/姓名关键词搜索）、创建（选联系人 + 手机号 + 初始密码）、重置密码、停用/启用，全部复用现有契约 API 与错误码映射，不改后端、契约、Migration 与生成 Client。

## 假设（用户确认后才能继续）

1. **路由与菜单**：路由路径 `/admin/owner-accounts`，name `admin-owner-accounts`，`meta.roles: ['ROLE-001', 'ROLE-002']`；AdminLayout 菜单新增"业主账号"，显示条件 `hasAnyRole(['ROLE-001','ROLE-002'])`，位置在"业主联系人"之后（与 Product Design §3.1"业主与房屋"导航分组一致）。
2. **页面组件位置**：`apps/web/src/admin/owner/OwnerAccountsPage.vue`（与 OwnerContactPage 同业务域），页面私有组件不留独立目录（本页单文件即可，无需拆 components/）。
3. **列表列**：联系人（contactName）、手机号（phone）、绑定房屋（units?.length，为 0 显示"未绑定"，>0 显示数量并可 hover 展开查看房屋列表 el-popover：unitName + 主要缴费责任人标记）、状态（ACTIVE=正常/绿 tag、DISABLED=停用/灰 tag）、操作列；不展示 id 等内部字段。
4. **搜索交互**：keyword 输入框（回车/点击搜索触发），与分页共用 `query` 状态；`offset = (page-1) * limit`、`limit = 20`，分页切换与搜索共用 `load()`，参照 AccountList.vue 模式。
5. **创建对话框**：
   - 联系人选择用 `listOwnerContacts` 远程搜索下拉（keyword 姓名/手机号，选项显示"姓名（手机号）"，limit=20）
   - **选中联系人后自动带入联系人手机号到手机号字段，允许修改**（需校验 `^1[3-9]\d{9}$`；联系人无手机号时留空手动填）
   - **联系人唯一账号校验（决策 8，项目负责人 2026-08-18 确认，分层落地）**：
     - 前端防呆：选中联系人后调用 `listOwnerAccounts({ query: { keyword: 联系人手机号, limit: 20 } })`，若结果存在 `contactId` 相同的账号 → 阻塞提交并提示"该联系人已存在业主账号（手机号 xxx），不能重复创建"
     - **后端应用层校验（方案 B，本次一并落地）**：`createOwnerAccount` 增加 `findByContactId` 校验，已有账号返回 409 `DUPLICATE_KEY`（detail"该联系人已有业主账号"，复用现有错误码，不改契约/Client）；兜底并发与绕过场景
     - 数据库唯一索引 + 契约错误码升级（`CONTACT_ACCOUNT_EXISTS`）+ 导入路径对齐：归 P003-M2-5 第 6 步
   - 初始密码输入 ≥8 位（契约 minLength 8），提交 `createOwnerAccount({ body: { contactId, phone, password } })`
   - **创建成功后：关闭对话框 + 刷新列表 + `ElMessage.success('业主账号创建成功')`**；409 DUPLICATE_KEY 走 `errorMessage` 映射
6. **操作按钮权限**：重置密码/停用/启用按钮仅 `auth.hasAnyRole(['ROLE-001'])` 时渲染（契约 x-roles 粒度；ROLE-002 进入页面只见列表/搜索/创建）；服务端 403 兜底。
7. **操作交互**（复用 AccountList.vue 模式）：重置密码 = `ElMessageBox.prompt` 输入新密码（≥8 位校验）；停用 = `ElMessageBox.confirm`（警告"停用后该业主将立即退出登录"）；**启用 = `ElMessageBox.confirm`（提示"启用后业主可重新登录"，与停用对称）**；成功后 `ElMessage.success` 并刷新列表。所有错误经 `errorMessage(err, fallback)` 映射，禁止组件内硬编码错误文案。

## 文件清单
- [ ] 创建：`apps/web/src/admin/owner/OwnerAccountsPage.vue` - 业主账号管理页（列表/搜索/创建/重置/停用/启用）
- [ ] 修改：`apps/web/src/router/index.ts` - 新增 `admin-owner-accounts` 路由（meta.roles ROLE-001/002）
- [ ] 修改：`apps/web/src/layouts/AdminLayout.vue` - 菜单新增"业主账号"项（v-if ROLE-001/002）
- [ ] 修改：`apps/server/.../identity/repository/OwnerAccountRepository.java` - 新增 `findByContactId` 接口方法
- [ ] 修改：`apps/server/.../identity/repository/OwnerAccountRepositoryImpl.java` - 实现 `findByContactId`（参照 findByPhone）
- [ ] 修改：`apps/server/.../identity/application/OwnerAccountApplicationService.java` - `createOwnerAccount` 增加联系人唯一账号校验（409 DUPLICATE_KEY）
- [ ] 修改：`apps/server/src/test/.../OwnerPortalIntegrationTest.java` - 补负例：同一联系人二次创建 → 409

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| @property-agent/api-client | 现有生成产物 | 契约 v1.0.1，不改不重新生成 |
| Vue / Element Plus / vue-router / pinia | 现有 | ADR-007，无新增依赖 |

## 关键配置
- 无新配置、无新依赖、无 Migration、无契约变更。

## 执行步骤

### 步骤 1：后端联系人唯一账号校验（方案 B）
**目的**：createOwnerAccount 应用层拒绝"同一联系人已有账号"，兜底并发与绕过场景

**操作**：
1. `OwnerAccountRepository` 新增：`Optional<OwnerAccount> findByContactId(UUID tenantId, UUID contactId);`
2. `OwnerAccountRepositoryImpl` 实现：`selectList` + eq tenantId/contactId + LIMIT 1（参照 findByPhone，遵守发现 1：禁用 selectOne）
3. `OwnerAccountApplicationService.createOwnerAccount`：phone 校验后增加 `findByContactId(...).isPresent() → BusinessException("DUPLICATE_KEY", CONFLICT, "该联系人已有业主账号")`
4. `OwnerPortalIntegrationTest`：`createOwnerAccountValidatesAndCreatesLoginableAccount` 内补负例（用已创建账号的 CONTACT_3_ID 再提交新手机号 → 409）

**验证**：
- [ ] `mvnw test` 对应测试类通过（owner 相关全绿）
- [ ] 既有测试不回归（phone 重复 409、404、成功 201 保持）

**预期结果**：同一联系人二次创建返回 409 DUPLICATE_KEY

### 步骤 2：创建 OwnerAccountsPage.vue
**目的**：实现 PAGE-ADM-005 全部页面能力

**操作**：
1. 参照 `apps/web/src/admin/accounts/AccountList.vue` 结构（reactive query + load() + el-table + el-pagination + el-dialog）
2. 状态：`loading/items/total/query{keyword,offset,limit}/page/dialogVisible/form{contactId,phone,password}/submitting`
3. 列表：`listOwnerAccounts({ query: { keyword, offset, limit } })`，渲染 contactName/phone/绑定房屋（0 显示"未绑定"，>0 数量 + el-popover 展开 units 列表）/status tag
4. 联系人下拉：打开创建对话框时 `listOwnerContacts({ query: { keyword: '', limit: 20 } })` 加载；输入触发远程搜索（防抖或回车触发）
5. 创建：选中联系人自动带入手机号（可改）；`listOwnerAccounts(keyword=联系人手机号)` 防呆校验 contactId 重复 → 阻塞提示；`createOwnerAccount` 提交，表单校验（手机号正则、密码 ≥8 位）
6. 重置：`resetOwnerPassword({ path: { ownerAccountId }, body: { newPassword } })`
7. 停用/启用：`disableOwnerAccount` / `enableOwnerAccount`，按 status 渲染"停用"或"启用"按钮（均带 confirm，参照 AccountList）
8. 按钮级权限：`auth.hasAnyRole(['ROLE-001'])` 控制重置/停用/启用渲染
9. 所有 catch 走 `errorMessage(err, fallback)`；样式 token 从 `var(--spacing-*)` 取（design-system）

**验证**：
- [ ] `npm run typecheck` 通过（严格 TS）
- [ ] `npm run lint` 通过

**预期结果**：页面可列出/搜索/创建/重置/停用/启用业主账号

### 步骤 3：路由与菜单接线
**目的**：注册页面入口并按角色可见

**操作**：
1. `router/index.ts`：`/admin` children 追加 `{ path: 'owner-accounts', name: 'admin-owner-accounts', component: () => import('@/admin/owner/OwnerAccountsPage.vue'), meta: { roles: ['ROLE-001', 'ROLE-002'] } }`
2. `AdminLayout.vue`：新增 `const showOwnerAccounts = auth.hasAnyRole(['ROLE-001', 'ROLE-002'])`，菜单"业主联系人"后加 `<el-menu-item v-if="showOwnerAccounts" index="/admin/owner-accounts">业主账号</el-menu-item>`

**验证**：
- [ ] 路由守卫：ROLE-003 访问 `/admin/owner-accounts` 跳转 `/forbidden`
- [ ] 菜单：ROLE-001/002 可见"业主账号"，ROLE-003 不可见

**预期结果**：登录后可经菜单进入业主账号管理页

## 验收标准
- [ ] ROLE-001 登录：菜单可见"业主账号"，进入页面可列表/搜索/创建/重置密码/停用/启用
- [ ] ROLE-002 登录：页面可列表/搜索/创建；**不显示**重置/停用/启用按钮
- [ ] ROLE-003 登录：菜单不可见，直接访问 `/admin/owner-accounts` 跳转无权限页
- [ ] 创建：选联系人（自动带入手机号）+ 密码（≥8 位）成功创建并刷新列表；**选中已有账号的联系人 → 阻塞并提示"该联系人已存在业主账号"**；重复手机号提示 DUPLICATE_KEY 映射文案；非法手机号表单校验拦截
- [ ] 重置密码：输入新密码（≥8 位）成功；停用后业主登录被拒（手工冒烟，服务端已实现）
- [ ] 停用/启用：均有 confirm 确认；状态 tag 与按钮随 status 正确切换
- [ ] 分页 + 关键词搜索正确（跨页搜索从第一页开始）；绑定房屋 0 显示"未绑定"，>0 可展开查看房屋列表

## 测试标准
- [ ] `npm run verify` 全绿（前端 typecheck/lint/test/build + TEST-CON-001/002 + Java（含新增 409 负例）+ Python）
- [ ] 前端测试：现有测试套件不回归（无新增单测，页面为展示层，验收以冒烟为准）
- [ ] 后端集成测试：`OwnerPortalIntegrationTest` 新增负例（同联系人二次创建 → 409）通过，全类 17/17
- [ ] 手工冒烟：ROLE-001 全功能；ROLE-002 按钮隐藏；ROLE-003 无入口；停用后业主登录被拒；已有账号联系人创建被阻塞
- [ ] `npm run check:client` 保持通过（生成产物未变）

## 边界
### Always do（必须做）
- 错误提示统一走 `shared/api/errors.ts` 的 `errorMessage`，禁止硬编码中文错误文案
- 样式 token 一律从 `var(--spacing-*)` / tokens.css 取值（design-system）
- 页面类型一律来自 api-client 导出（OwnerAccountResponse 等），不内联定义
- 完成后更新 P003 §11 进度、CURRENT.md、CHANGELOG.md（用户可见变化）

### Ask first（需要确认）
- 页面是否需要"编辑手机号"入口（updateOwnerAccount）——本 spec 不含，契约能力保留
- 是否需要绑定房屋详情入口（跳转 PAGE-ADM-003）——本 spec 只显示数量

### Never do（禁止做）
- 不改 `docs/06-api-contract.yaml`、不重新生成 api-client 产物、不新增依赖、不改 Migration（唯一索引归 M2-5 第 6 步）
- 后端改动仅限方案 B 三个文件（Repository/Impl/ApplicationService）+ 测试；不改其他模块、不改导入路径（ImportConfirmService 归 M2-5 第 6 步对齐）
- 不提交 `tasks/`（.gitignore 已排除；归档按 tasks/README.md 流程）

## 参考文档
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §6 P003-M2-5a
- API Contract：`docs/06-api-contract.yaml` listOwnerAccounts/createOwnerAccount/resetOwnerPassword/disableOwnerAccount/enableOwnerAccount/listOwnerContacts
- 编码约定：`docs/coding-conventions.md` §3（错误映射）、§4（组件与状态）
- 视觉基线：`docs/design-system.md`（token 取值规则）
- 参照实现：`apps/web/src/admin/accounts/AccountList.vue`（列表/创建/重置/停用交互模式）、`apps/web/src/admin/owner/components/ContactList.vue`