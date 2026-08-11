# 任务级 Spec: P002-M1-1 本地环境（Docker Compose）
> 状态：已完成 | 2026-08-10

## 来源
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-1
- 步骤：P002-M1-1 仓库骨架与本地环境（子任务 B：本地环境）

## 目标
编写 `infra/compose`：PostgreSQL 18.x 双库（`property_app` + `agent_runtime`）、MinIO（S3-compatible）、Nginx（同源反代、TLS 占位）；提供一键启动脚本与健康检查。验证：`docker compose up` 后两库可达，健康检查通过。

## 假设
1. 镜像 tag 采用"具体版本锁定"策略：PostgreSQL 用 `postgres:18` 官方镜像系列（执行时确认当前最新 18.x 补丁 tag 并写死）；MinIO 与 Nginx 执行时从 Docker Hub 查询当前 stable 版本并写死具体 tag（MinIO 用 `RELEASE.xxxx-xx-xxTxx-xx-xxZ` 格式，Nginx 用 `nginx:1.x-alpine` 或当时 stable）。禁止使用浮动 `latest` 与未锁定的 `18` 主 tag。锁定的具体版本记录到 `.env.example` 注释与 spec 修订记录。
2. 端口：容器内部端口固定（PostgreSQL 5432、MinIO 9000/9001、Nginx 80），宿主机端口可经 `.env` 覆盖（`POSTGRES_HOST_PORT:-5432`、`MINIO_HOST_PORT:-9000`、`MINIO_CONSOLE_HOST_PORT:-9001`、`NGINX_HOST_PORT:-80`）。Nginx 反代目标是容器服务名（如 `http://server:8080`），不是宿主机端口。
3. local 环境 Nginx 走 HTTP（TLS 占位注释，标注比赛部署的证书挂载路径），比赛部署才启用 HTTPS（ADR-012 只约束公网）。
4. 数据卷采用命名卷（`pg-data`、`minio-data`），`docker compose down` 不删卷。
5. MinIO 不做 bucket 初始化（M2 用），compose 内固定 `--console-address :9001`。
6. 数据库角色（`application_role`/`migration_role`/`agent_role`）与 RLS 属 M1-2 Flyway 基线，本任务不创建。
7. Java API 与 Agent Runtime 服务在 M1-2/M1-4 才创建，本任务 Nginx 配置中 `/api/` 反代目标先注释占位。
8. 一键启动脚本双入口（PowerShell + Bash），内容仅 `docker compose up -d` + 健康检查等待；脚本开头探测 `docker compose version`，失败提示安装 Docker Desktop；健康检查循环加超时（90 秒）与明确报错退出码。
9. 本机可能已占用 5432/80，`.env.example` 中显式注释"冲突时改这里"。

用户确认假设后才能继续。

## 文件清单
- [ ] 创建：`infra/compose/docker-compose.yml` - 三服务编排（postgres/minio/nginx）
- [ ] 创建：`infra/compose/pg-init/01-create-databases.sql` - 创建 `property_app`、`agent_runtime` 两库（含角色？否，见假设 6）
- [ ] 创建：`infra/nginx/nginx.conf` - 同源反代配置（HTTP local + TLS 占位注释）
- [ ] 创建：`scripts/start-local.ps1` - Windows 一键启动脚本
- [ ] 创建：`scripts/start-local.sh` - Bash 一键启动脚本
- [ ] 修改：`.env.example` - 补齐本地环境变量契约（端口、密码、MinIO 凭据）

## 依赖版本
| 依赖 | 版本 | 来源 |
|---|---|---|
| PostgreSQL | 18.x（执行时锁定具体补丁 tag） | ADR-009 |
| MinIO | RELEASE 具体 tag（执行时锁定） | ADR-012（S3-compatible） |
| Nginx | 1.x stable（执行时锁定） | ADR-012 |
| Docker Compose | v2（`docker compose` 插件） | P002 §10 风险表 |

## 关键配置
- `docker-compose.yml` 服务：
  - `db`：`postgres:18.x`，容器内部 `POSTGRES_PORT=5432`，宿主映射 `POSTGRES_HOST_PORT`；挂载 `pg-init/` 到 `/docker-entrypoint-initdb.d/`；命名卷 `pg-data`；healthcheck 用 `pg_isready`
  - `minio`：MinIO 镜像，`MINIO_ROOT_USER/MINIO_ROOT_PASSWORD` 从 `.env` 读取；容器内 `9000`（API）`9001`（console），宿主映射可覆盖；命名卷 `minio-data`；启动命令固定 `--console-address ":9001"`；healthcheck 用 `mc ready local` 或 curl `/minio/health/live`
  - `nginx`：`nginx:1.x-alpine`，宿主映射 `NGINX_HOST_PORT`；挂载 `infra/nginx/nginx.conf`；依赖 db/minio 健康
- `nginx.conf` 要点：
  - `location /` 静态资源根目录（占位，M1-3 接入）
  - `location /api/` 反代 `http://server:8080`（注释占位，M1-2 解除）
  - TLS 443 配置块注释保留，标注证书挂载路径
- `pg-init/01-create-databases.sql`：创建 `property_app` 与 `agent_runtime` 两库，角色创建不在本任务
- `.env.example`：`POSTGRES_HOST_PORT=5432`、`MINIO_HOST_PORT=9000`、`MINIO_CONSOLE_HOST_PORT=9001`、`NGINX_HOST_PORT=80`、`POSTGRES_PASSWORD`、`MINIO_ROOT_USER`、`MINIO_ROOT_PASSWORD`（占位值，真实值不入库）

## 执行步骤

### 步骤 1：编写 docker-compose.yml
**目的**：定义三服务编排

**操作**：
1. 创建 `infra/compose/docker-compose.yml`
2. 定义 `db` 服务（postgres:18 锁定 tag、双库 init、healthcheck、命名卷）
3. 定义 `minio` 服务（S3-compatible、9000/9001、healthcheck、命名卷）
4. 定义 `nginx` 服务（反代、宿主端口可覆盖）
5. 定义命名卷 `pg-data`、`minio-data`

**验证**：
- [ ] `docker compose config` 通过，无 YAML 错误
- [ ] 版本与 ADR 一致（PostgreSQL 18.x）

**预期结果**：配置文件可被 Compose 解析

### 步骤 2：编写数据库初始化脚本
**目的**：启动时创建两个逻辑数据库

**操作**：
1. 创建 `infra/compose/pg-init/01-create-databases.sql`
2. 写入 `CREATE DATABASE property_app;` 与 `CREATE DATABASE agent_runtime;`（含 IF NOT EXISTS 幂等写法或容器 init 天然幂等）

**验证**：
- [ ] 脚本可被 postgres 镜像 init 目录执行

**预期结果**：容器首次启动后两库存在

### 步骤 3：编写 Nginx 配置
**目的**：同源反代与 TLS 占位

**操作**：
1. 创建 `infra/nginx/nginx.conf`
2. `location /` 静态资源（占位）
3. `location /api/` 反代 `http://server:8080`（注释占位）
4. 443 TLS server 块注释保留

**验证**：
- [ ] `nginx -t` 在容器内通过（或本地 docker exec）

**预期结果**：Nginx 配置合法

### 步骤 4：编写一键启动脚本
**目的**：Windows（PowerShell）与 Bash 双入口启动本地环境

**操作**：
1. 创建 `scripts/start-local.ps1` 与 `scripts/start-local.sh`
2. 脚本开头探测 `docker compose version`，失败提示安装 Docker Desktop
3. 执行 `docker compose -f infra/compose/docker-compose.yml up -d`
4. 健康检查循环（90 秒超时）：postgres `pg_isready`、minio `/minio/health/live`、nginx 端口可达
5. 超时明确报错并返回非零退出码

**验证**：
- [ ] PowerShell 脚本无语法错误
- [ ] Bash 脚本无语法错误

**预期结果**：双入口脚本行为一致

### 步骤 5：补充 .env.example
**目的**：定义本地环境变量契约

**操作**：
1. 修改 `.env.example`，补齐端口、密码、MinIO 凭据变量
2. 显式注释"端口冲突时改这里"

**验证**：
- [ ] `.env.example` 与 compose 引用的变量名一致

**预期结果**：开发者可按注释配置本地环境

## 验收标准
- [ ] `docker compose up -d` 后两库可达（`pg_isready` 通过）
- [ ] MinIO 健康检查通过（`/minio/health/live` 200）
- [ ] Nginx 容器健康，`NGINX_HOST_PORT` 可访问
- [ ] `docker compose down` 后命名卷数据保留
- [ ] 脚本超时退出码非零、正常退出码为零
- [ ] `.env.example` 变量与 compose 引用一致，无真实密钥

## 测试标准
- [ ] 验证命令：`docker compose config`
- [ ] 集成验证：`docker compose up -d` 后执行健康检查（TEST-CON 相关最小集，M1-5 统一入口）
- [ ] 手动验证：浏览器访问 Nginx 端口；`psql` 连接两库；MinIO 控制台登录

## 边界
### Always do（必须做）
- 具体镜像 tag 锁定并记录（PostgreSQL 18.x 补丁、MinIO RELEASE、Nginx stable）
- 端口映射全部经 `.env` 可覆盖，容器内部端口固定
- 命名卷持久化数据
- Nginx TLS 以注释占位，local 走 HTTP
- 数据库角色与 RLS 不在此任务（M1-2）

### Ask first（需要确认）
- 镜像 tag 具体版本选择（执行时查 Docker Hub 后需用户确认）
- 宿主端口默认值调整

### Never do（禁止做）
- 不创建数据库角色、RLS Policy、业务表
- 不初始化 MinIO bucket
- 不将真实密码、Token 写入仓库（.env.example 只放占位值）
- 不使用浮动 `latest` tag
- 不创建 `server`/`agent-runtime` 服务定义（M1-2/M1-4）

## 参考文档
- ExecPlan：`docs/plans/active/P002-m1-engineering-foundation.md` §6 P002-M1-1
- System Design：`docs/05-system-design.md` §3.2、§5.1
- ADR-009：PostgreSQL 18 双库与角色
- ADR-012：部署与安全基线（Nginx 唯一公网入口）
- Delivery Plan：`docs/09-delivery-plan.md` M1 节（第 107 行）
