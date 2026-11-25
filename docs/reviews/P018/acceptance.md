# P018 维修图文分类与技能派单验收

功能提交为 `41680c3`。从 `codex/p018-repair-vision-skills` 分支检出包含本说明的版本，即可同时获得代码和[合成门锁图](fixtures/door-latch.png)。

## 新建本地演示库和测试账号

以下命令适用于 Windows。先启动 Docker Desktop，准备 JDK 17、Node.js 22（至少 22.12）和 uv。使用独立、可清空的本地演示库。项目脚本默认使用固定容器名和端口。若本机正在使用同名数据库容器或 8080、8081、5173 等端口，请改在干净的测试环境运行。

在仓库根目录将 `.env.example` 复制为 `.env`，配置以下四项。API Key 使用自己的 DeepSeek 密钥，只留在本机。

```dotenv
MODEL_GATEWAY_BASE_URL=https://api.deepseek.com
MODEL_GATEWAY_MODEL=deepseek-flash
MODEL_GATEWAY_API_KEY=填入自己的密钥
REPAIR_VISION_ENABLED=true
```

首次准备 Docker 镜像、安装依赖并启动服务。在空库上，启动脚本会初始化 Checkpoint 并应用 Flyway 迁移。

```powershell
docker compose -f infra/compose/docker-compose.yml pull db minio nginx
npm ci
.\start-dev.ps1
```

确认数据库确实是可清空的本地演示库后，再执行以下命令。脚本会清空演示业务数据和 Runtime 检查点，写入业主、经理、维修员及业主绑定的房屋，并启动应用。

```powershell
$env:DEMO_RESET_CONFIRM = 'YES'
.\scripts\reset-demo.ps1
Remove-Item Env:DEMO_RESET_CONFIRM
```

打开 `http://localhost:5173`。三种账号的登录信息见[演示账号说明](../../demo-accounts.md)中的「场景 2：报修流程演示」。经理和维修员用管理端登录入口 `/login`，业主用 `/owner/login`。切换角色时先退出，或为每种身份使用独立的浏览器会话。

## 浏览器验收

1. **配置维修员。** 经理进入「账号管理」，在 `demo-repair` 所在行点「维修技能」。把主专长设为「门锁门禁」，切到「在岗」，设定大于当前在手工单数的上限（例如 5），保存。确保演示小区只有这名维修员满足本次匹配条件。
2. **创建并上传。** 业主进入「我的报修 → 新建报修」，选自己的绑定房屋，分类留空，问题描述填写「入户门日常报修，现场情况见附件」。上传[配套合成门锁图](fixtures/door-latch.png)，提交并记下工单号。打开业主工单详情，确认附件列表里有该图片。
3. **核对图文分类。** 经理在「工单管理」打开同一工单。等待分类及派单记录出现，必要时刷新。预期分类为 `LOCK_HARDWARE`，风险为普通，推荐理由为「根据可见故障线索生成分类建议」。故障信息写在图片里，保持问题描述不变，便于区分图文分类与文字兜底。
4. **核对技能派单。** 同一工单应进入「待接单」，指派对象为 `demo-repair`，时间线显示一次自动派单。维修员登录后在待接单列表核对同一个工单号。

本机隔离环境实测中，分类置信度为 0.92，只有一条派单记录。验收时置信度可有波动，自动派单仍须达到 0.85 并满足技能、角色和负荷门禁。若工单进入人工审批，记下工单号、分类、置信度、推荐理由及维修员的在岗和负荷状态，便于定位。
