# 任务级 Spec: P003-M2-2 前端技术债务修复（M2-2 Review 5 项）
> 状态：已完成 | 2026-08-16

## 来源
- ExecPlan：`docs/plans/active/P003-m2-identity-and-ledger.md` §14 M2-2 Review 结论（2026-08-16 登记 5 个前端技术债务，不阻塞 M2-3，本次统一处理）
- 步骤：M2-2 Review 遗留修复

## 目标
解决 M2-2 Review 登记的 5 个前端问题：① 路由 meta.roles 缺 ROLE-003（Bug）；② PAGE-ADM-002 非树形维护（偏差）；③ 错误提示硬编码未走错误码映射（不合规，编码约定 3.4）；④ ROLE-003 编辑权限过大（偏差）；⑤ 绑定历史缺责任人变更时间线视图（偏差）。**仅改前端展示层，不动后端、不修改契约、不加依赖。**

## 假设（需确认）
1. **#1 路由修复以 Product Design 页面目录为准**：PAGE-ADM-003 = ROLE-001/002/003（03-product-design.md:73），`/admin/owner-contacts` 路由 meta.roles 加 ROLE-003；AdminLayout 菜单当前全部写死显示（M2-1 遗留，违反 FLOW-001 第 4 步"首页仅显示授权导航"），本次一并按路由角色过滤菜单（账号管理仅 ROLE-001、小区台账 ROLE-001/002、业主联系人 ROLE-001/002/003）。
2. **#4 按 Review 收紧前端入口**：契约 `updateOwnerContact` x-roles 允许 ROLE-003（06-api-contract.yaml:584），但前端按"财务只读"裁剪——ROLE-003 进入页面仅查看列表/绑定，不显示新建/编辑入口；**后端契约能力保留不动**（M2 范围不改契约），此裁剪与 M2-2 假设 10"ROLE-003 仅可调 list 类接口"的页面意图一致。
3. **#2 树形维护落地为"楼栋-房屋树"**：el-tree 懒加载——楼栋为父节点（显示名称/编码/房屋数），展开时按 buildingId 拉取该楼栋房屋（≤100 户/栋，契约 limit 上限 100）；keyword 搜索时循环分页拉满命中房屋（小区 ≤500 户，≤5 次请求）按楼栋分组挂树；保留"新建房屋"（ROLE-001），去掉分页与楼栋筛选下拉（树承载浏览）。
4. **#3 错误码映射**：api-client `throwOnError: true` 时非 2xx 直接抛解析后的 ProblemDetails JSON（client.gen.ts:198 已核实），新建 `shared/api/errors.ts` 提供 `errorMessage(err, fallback)`：按 `code` 映射中文文案（VALIDATION_FAILED/UNAUTHENTICATED/FORBIDDEN/NOT_FOUND/VERSION_CONFLICT/STATE_CONFLICT/DUPLICATE_KEY/PRIMARY_PAYER_CONFLICT/INVALID_OLD_PASSWORD/INTERNAL_ERROR，映射不全时回退 detail/fallback）；替换 5 个组件中硬编码的后端错误文案（加载失败类保留业务文案或走映射 fallback，成功提示保留）。
5. **#5 时间线**：BindingPanel 增加"责任人变更时间线"（el-timeline）：过滤 `isPrimaryPayer=true` 的绑定按 effectiveFrom 升序渲染，每条显示 ownerName、生效区间（effectiveFrom → effectiveTo/至今）；与表格共存（表格展示全部绑定）。

## 文件清单
| 文件 | 操作 |
|---|---|
| `apps/web/src/router/index.ts` | 修改：owner-contacts 路由 roles 加 ROLE-003（#1） |
| `apps/web/src/layouts/AdminLayout.vue` | 修改：菜单按角色过滤（#1 连带） |
| `apps/web/src/admin/community/components/UnitSection.vue` | 修改：分页表格 → 楼栋-房屋树（#2） |
| `apps/web/src/shared/api/errors.ts` | 创建：错误码映射 + errorMessage（#3） |
| `apps/web/src/admin/community/CommunityLedgerPage.vue` | 修改：错误提示走 errorMessage（#3） |
| `apps/web/src/admin/community/components/BuildingSection.vue` | 修改：错误提示走 errorMessage（#3） |
| `apps/web/src/admin/community/components/UnitSection.vue` | 修改：错误提示走 errorMessage（#3，与 #2 同一文件） |
| `apps/web/src/admin/owner/components/ContactList.vue` | 修改：canEdit 去掉 ROLE-003 + 错误提示走 errorMessage（#3/#4） |
| `apps/web/src/admin/owner/components/BindingPanel.vue` | 修改：错误提示走 errorMessage + 责任人变更时间线（#3/#5） |

## 关键配置
- 错误码文案映射集中在 `shared/api/errors.ts`，组件禁止散落硬编码（编码约定 §3.4）
- 树形节点操作：房屋节点编辑（ROLE-001）、楼栋节点编辑（沿用 BuildingSection 对话框？——楼栋编辑保留在楼栋区块表格，树节点仅展示；新建房屋按钮保留在树区顶部）
- 样式继续走 tokens.css token；组件 scoped

## 执行步骤
1. #1：router roles + AdminLayout 菜单过滤（useAuthStore().hasAnyRole）。
2. #3：创建 errors.ts（ProblemDetails 提取 + 映射表 + errorMessage）；5 个组件 catch 分支替换 `ElMessage.error('硬编码')` → `ElMessage.error(errorMessage(err, '业务默认文案'))`。
3. #4：ContactList canEdit = ROLE-001/002；canCreate 不变（已 ROLE-001/002）。
4. #2：UnitSection 树化（el-tree lazy 加载房屋、搜索循环拉满分组挂树、保留新建/编辑对话框）。
5. #5：BindingPanel 责任人时间线（computed 过滤排序 + el-timeline 模板）。

## 验证
- [ ] `npm run typecheck`（web）全绿
- [ ] `npm run lint`（web）全绿
- [ ] `npm run verify` 全绿（不回归）
- [ ] 手工：ROLE-003 登录可见"业主联系人"菜单、无编辑入口；树形浏览/搜索房屋正常；错误场景提示来自错误码映射

## 边界
### Always do
- 错误文案集中映射，组件不散落硬编码
- 类型一律来自 api-client；样式取 token
### Never do
- 不动后端、不动 `docs/06-api-contract.yaml`、不加生产依赖
- 不改 ROLE-004 负向与现有角色门禁语义
- 测试未通过不更新文档、不提交

## 参考文档
- Product Design：`docs/03-product-design.md` §4 页面目录（PAGE-ADM-002/003 角色）
- 编码约定：`docs/coding-conventions.md` §3.4（错误提示走错误码映射）
- 契约：`docs/06-api-contract.yaml`（updateOwnerContact x-roles、ProblemDetails code 清单、LimitParam 上限 100）
- 现有代码：`apps/web/src/{router/index.ts,layouts/AdminLayout.vue,admin/community/**,admin/owner/**,shared/api/http.ts}`、`packages/api-client/src/generated/**`