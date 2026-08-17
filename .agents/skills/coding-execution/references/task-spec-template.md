# 任务级 Spec 模板

使用此模板为每个 ExecPlan 步骤创建任务级 spec。

## 文件路由

- 保存位置：`tasks/[ExecPlan]-[步骤]-[简述].md`
- 示例：`tasks/P002-M1-2-spring-boot.md`
- 不上交 GitHub（已在 .gitignore 中排除）

## 模板

```markdown
# 任务级 Spec: [步骤名称]

## 来源
- ExecPlan：`docs/plans/active/[ExecPlan].md` §[章节]
- 步骤：[步骤编号和名称]

## 目标
[这步要完成什么，引用 ExecPlan 的步骤描述]

## 假设
1. [假设1]
2. [假设2]
3. [假设3]

用户确认假设后才能继续。

## 文件清单
- [ ] 创建：`path/to/file1.java` - [简要说明]
- [ ] 创建：`path/to/file2.vue` - [简要说明]
- [ ] 修改：`path/to/existing-file.md` - [修改内容]

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| Spring Boot | 4.1.2 | ADR-xxx |
| MyBatis-Plus | 3.5.5 | ADR-xxx |
| PostgreSQL | 18.x | ADR-009 |

## 关键配置
- 数据库连接：[配置项]
- 端口号：[端口]
- 其他不能自由发挥的配置：[说明]

## 执行步骤

### 步骤 1：[步骤名称]
**目的**：[这步要做什么]

**操作**：
1. [具体操作1]
2. [具体操作2]
3. [具体操作3]

**验证**：
- [ ] [验证条件1]
- [ ] [验证条件2]

**预期结果**：[完成后应该看到什么]

### 步骤 2：[步骤名称]
**目的**：[这步要做什么]

**操作**：
1. [具体操作1]
2. [具体操作2]
3. [具体操作3]

**验证**：
- [ ] [验证条件1]
- [ ] [验证条件2]

**预期结果**：[完成后应该看到什么]

### 步骤 3：[步骤名称]
**目的**：[这步要做什么]

**操作**：
1. [具体操作1]
2. [具体操作2]
3. [具体操作3]

**验证**：
- [ ] [验证条件1]
- [ ] [验证条件2]

**预期结果**：[完成后应该看到什么]

[根据需要添加更多步骤...]

## 验收标准
- [ ] [验收条件1]
- [ ] [验收条件2]
- [ ] [验收条件3]

## 测试标准
- [ ] 验证命令：`[命令]`
- [ ] 单元测试：`[命令]`
- [ ] 集成测试：`[命令]`
- [ ] 手动验证：[步骤]

## 边界
### Always do（必须做）
- [必须做的事1]
- [必须做的事2]

### Ask first（需要确认）
- [需要确认的事1]
- [需要确认的事2]

### Never do（禁止做）
- [禁止做的事1]
- [禁止做的事2]

## 参考文档
- ExecPlan：`docs/plans/active/[ExecPlan].md` §[章节]
- System Design：`docs/05-system-design.md` §[章节]
- API Contract：`docs/06-api-contract.yaml` [operationId]
- Domain Model：`docs/04-domain-model.md` §[章节]
- 编码约定：`docs/coding-conventions.md` §[章节]（编码任务必填）
- 视觉基线：`docs/design-system.md` §[章节]（前端任务必填；token 一律从 tokens.css 取值）
```

## 使用说明

1. 从 ExecPlan 领取要执行的步骤
2. 将步骤拆分成可执行的小任务（每个任务不超过 5 个文件）
3. 复制此模板到 `tasks/[ExecPlan]-[步骤]-[简述].md`
4. 填写所有必填项，特别是**执行步骤**要详细写清楚
5. 列出假设并等待用户确认
6. 用户确认后才能开始执行

## 执行步骤编写指南

每个步骤应该包含：

1. **目的**：这步要做什么，用一句话说清楚
2. **操作**：具体要执行的操作，按顺序列出
3. **验证**：怎么证明这步做完了，列出验证条件
4. **预期结果**：完成后应该看到什么，让用户知道对不对

示例：

```markdown
### 步骤 1：创建 Spring Boot 项目骨架
**目的**：初始化 Spring Boot 项目，配置基础依赖

**操作**：
1. 在 `apps/server/` 目录下创建 `pom.xml`
2. 添加 Spring Boot 4.1.2 父 POM
3. 添加 spring-boot-starter-web 依赖
4. 添加 spring-boot-starter-data-jpa 依赖
5. 添加 PostgreSQL 驱动依赖
6. 创建 `src/main/java/com/property/server/` 目录结构
7. 创建主应用类 `PropertyServerApplication.java`

**验证**：
- [ ] `pom.xml` 文件存在且格式正确
- [ ] 依赖版本与 ADR-xxx 一致
- [ ] 目录结构符合 System Design §3.1

**预期结果**：运行 `mvn clean compile` 成功，无编译错误
```
