# 验证证据模板

任务完成后，使用此模板记录验证证据。

## 文件路由

- 保存位置：`evidence/[ExecPlan]-[步骤]-evidence.md`
- 示例：`evidence/P002-M1-2-evidence.md`
- 不上交 GitHub（已在 .gitignore 中排除）

## 模板

```markdown
# 验证证据: [步骤名称]

## 来源
- 任务 spec：`tasks/[ExecPlan]-[步骤]-[简述].md`
- ExecPlan：`docs/plans/active/[ExecPlan].md` §[章节]

## 执行摘要
- 步骤：[ExecPlan]-[步骤]
- 完成时间：[时间]
- 状态：✅ 通过 / ❌ 未通过

## 假设确认
- [x] 假设1：已确认
- [x] 假设2：已确认
- [ ] 假设3：未确认（原因：xxx）

## 文件变更
| 操作 | 文件 | 说明 |
|---|---|---|
| 创建 | `path/to/file1.java` | [说明] |
| 创建 | `path/to/file2.vue` | [说明] |
| 修改 | `path/to/existing-file.md` | [说明] |

## Review 检查
- [x] 代码结构符合 spec
- [x] 遵循 Active 文档规则
- [x] 未引入未批准的依赖
- [x] 无明显代码质量问题

## 测试结果

### 验证命令
```bash
$ [命令]
[输出]
```
✅ 通过

### 单元测试
```bash
$ [命令]
[输出]
```
✅ 通过（x/x 通过）

### 集成测试
```bash
$ [命令]
[输出]
```
✅ 通过（x/x 通过）

### 手动验证
- [x] [验证步骤1]
- [x] [验证步骤2]

## 遗留问题
- [问题1]（影响：xxx，处理方式：xxx）
- [问题2]（影响：xxx，处理方式：xxx）

## 团队层文档更新
- [x] ExecPlan 已更新：`docs/plans/active/[ExecPlan].md`
- [x] CURRENT.md 已更新
- [ ] CHANGELOG.md 已更新（仅里程碑完成时）

## Git 提交
- 提交信息：`feat(scope): 简短描述`
- 提交哈希：[hash]
- 注意：tasks/ 和 evidence/ 不提交（已在 .gitignore 中排除）
```

## 使用说明

1. 任务完成后，复制此模板到 `evidence/[ExecPlan]-[步骤]-evidence.md`
2. 记录所有验证结果
3. 测试全部通过后，更新团队层文档
4. 提交时包含团队层文档更新，但不包含 evidence/ 目录
