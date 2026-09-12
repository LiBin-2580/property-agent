<#
start-dev.ps1 - 物业 Agent 本地开发环境一键脚本（开发用，非生产）

用法:
  .\start-dev.ps1            启动：PostgreSQL/MinIO/Nginx 容器 + Java API + Agent Runtime，等待健康
  .\start-dev.ps1 -Stop      停止两个后端服务进程（Docker 容器保留，数据不丢）
  .\start-dev.ps1 -Status    查看当前服务状态

说明:
  - 环境变量默认值取自 .env.example；若根目录存在 .env，则以其覆盖（.env 不入库）。
  - Java 使用 $env:JAVA_HOME（不存在时探测常见安装路径），Agent Runtime 使用 uv。
  - 启动日志写入 %TEMP%\property-agent-dev\。
#>
param(
    [switch]$Stop,
    [switch]$Status
)
$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $Root

$ComposeDir = Join-Path $Root "infra\compose"
$ServerDir  = Join-Path $Root "apps\server"
$RuntimeDir = Join-Path $Root "agent-runtime"
$RuntimePython = Join-Path $RuntimeDir ".venv\Scripts\python.exe"
$LogDir     = Join-Path $env:TEMP "property-agent-dev"
New-Item -ItemType Directory -Path $LogDir -Force | Out-Null

# JDK 17 NIO 在部分 Windows 机器上无法以用户 8.3 TEMP 路径创建 loopback pipe，
# Tomcat 会报 "Unable to establish loopback connection"。子进程统一使用已验证的
# 短路径；日志仍保留在上方原用户 TEMP 目录，便于沿用既有排障位置。
$JavaTempDir = Join-Path $env:SystemDrive "Temp"
New-Item -ItemType Directory -Path $JavaTempDir -Force | Out-Null
$env:TEMP = $JavaTempDir
$env:TMP = $JavaTempDir

# ---- 默认环境变量（与 .env.example 一致）----
$env:POSTGRES_HOST = "127.0.0.1"
$env:POSTGRES_PORT = "5432"
$env:POSTGRES_APP_USER = "application_role"
$env:POSTGRES_APP_PASSWORD = "app_placeholder_2026"
$env:POSTGRES_MIGRATION_USER = "migration_role"
$env:POSTGRES_MIGRATION_PASSWORD = "mig_placeholder_2026"
$env:SERVICE_AUTH_KEY_ACTIVE = "dev-placeholder-key"
$env:SERVICE_AUTH_KEY_PREVIOUS = ""
$env:SERVER_PORT = "8080"
$env:AGENT_RUNTIME_PORT = "8081"
$env:AGENT_RUNTIME_DATABASE_URL = "postgresql://agent_role:agent_placeholder_2026@127.0.0.1:5432/agent_runtime"
$env:AGENT_RUNTIME_MIGRATION_DATABASE_URL = "postgresql://migration_role:mig_placeholder_2026@127.0.0.1:5432/agent_runtime"
$env:AGENT_RUNTIME_DATABASE_ROLE = "agent_role"
if (-not $env:MODEL_GATEWAY_BASE_URL) { $env:MODEL_GATEWAY_BASE_URL = "https://token-plan-cn.xiaomimimo.com/v1" }
if (-not $env:MODEL_GATEWAY_MODEL) { $env:MODEL_GATEWAY_MODEL = "mimo-v2.5" }
if (-not $env:JAVA_TOOL_API_BASE_URL) { $env:JAVA_TOOL_API_BASE_URL = "http://127.0.0.1:8080" }
# MinIO 默认凭证与 infra/compose 的 MINIO_ROOT_USER/PASSWORD 一致（本地占位）
$env:MINIO_ACCESS_KEY = "minioadmin"
$env:MINIO_SECRET_KEY = "minioadmin"

# 加载 .env（若存在）覆盖默认值
$envFile = Join-Path $Root ".env"
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$' -and $_ -notmatch '^\s*#') {
            Set-Item -Path ("Env:" + $matches[1]) -Value ($matches[2].Trim().Trim('"'))
        }
    }
}

# ---- 探测 JDK 17（JAVA_HOME 无效或不是 17 时）----
function Test-Java17Home([string]$Path) {
    if ([string]::IsNullOrWhiteSpace($Path)) { return $false }
    $javaExe = Join-Path $Path "bin\java.exe"
    $releaseFile = Join-Path $Path "release"
    if (-not (Test-Path $javaExe) -or -not (Test-Path $releaseFile)) { return $false }
    return (Get-Content -Raw $releaseFile) -match 'JAVA_VERSION="17\.'
}

function Resolve-JavaHome {
    if (Test-Java17Home -Path $env:JAVA_HOME) { return }
    $candidates = @(
        "D:\JAVA\JDK_17",
        "C:\Program Files\Java",
        "C:\Program Files\Eclipse Adoptium",
        "C:\Program Files\Microsoft"
    )
    foreach ($c in $candidates) {
        if (Test-Path $c) {
            $jdk = Get-ChildItem $c -Directory -ErrorAction SilentlyContinue |
                Where-Object { Test-Java17Home -Path $_.FullName } |
                Select-Object -First 1
            if ($jdk) { $env:JAVA_HOME = $jdk.FullName; return }
        }
    }
    throw "未找到 JDK 17：请设置 JAVA_HOME 指向 JDK 17 安装目录后重试。"
}

# ---- 小工具函数 ----
function Test-PortOpen([int]$Port) {
    try {
        $client = New-Object System.Net.Sockets.TcpClient
        $async = $client.BeginConnect("127.0.0.1", $Port, $null, $null)
        $ok = $async.AsyncWaitHandle.WaitOne(1500)
        if ($ok) { $client.EndConnect($async) }
        $client.Close()
        return $ok
    } catch { return $false }
}

function Stop-PortProcess([int]$Port, [string]$Label) {
    $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    if ($conn) {
        $procId = $conn.OwningProcess | Select-Object -Unique
        foreach ($p in $procId) {
            Stop-Process -Id $p -Force -ErrorAction SilentlyContinue
            Write-Host "[$Label] 已停止进程 PID=$p（端口 $Port）" -ForegroundColor Yellow
        }
    } else {
        Write-Host "[$Label] 端口 $Port 无监听进程" -ForegroundColor DarkGray
    }
}

function Show-Status {
    $pg    = Test-PortOpen $env:POSTGRES_PORT
    $java  = Test-PortOpen $env:SERVER_PORT
    $py    = Test-PortOpen $env:AGENT_RUNTIME_PORT
    Write-Host "=== 服务状态 ==="
    Write-Host ("PostgreSQL  {0}:5432   {1}" -f $env:POSTGRES_HOST, $(if ($pg) { "UP" } else { "DOWN" }))
    Write-Host ("Java API    :{0}        {1}" -f $env:SERVER_PORT, $(if ($java) { "UP" } else { "DOWN" }))
    Write-Host ("AgentRuntime:{0}        {1}" -f $env:AGENT_RUNTIME_PORT, $(if ($py) { "UP" } else { "DOWN" }))
}

# ---- 主流程 ----
if ($Stop) {
    Stop-PortProcess ($env:SERVER_PORT) "Java API"
    Stop-PortProcess ($env:AGENT_RUNTIME_PORT) "Agent Runtime"
    Write-Host "后端服务已停止（Docker 容器未动，执行 .\start-dev.ps1 可再次拉起）。"
    exit 0
}
if ($Status) {
    Show-Status
    exit 0
}

# 1. Docker 基础设施
Write-Host "==> 检查 Docker 基础设施（compose: $ComposeDir）" -ForegroundColor Cyan
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw "未找到 docker 命令，请先安装并启动 Docker Desktop。" }
& docker compose -f (Join-Path $ComposeDir "docker-compose.yml") up -d --pull never
if ($LASTEXITCODE -ne 0) { throw "docker compose up 失败，请检查 Docker 是否已启动。" }

# 2. 等待 PostgreSQL
Write-Host "==> 等待 PostgreSQL 就绪（$env:POSTGRES_HOST:$env:POSTGRES_PORT）" -ForegroundColor Cyan
$deadline = (Get-Date).AddSeconds(90)
while (-not (Test-PortOpen $env:POSTGRES_PORT)) {
    if ((Get-Date) -gt $deadline) { throw "PostgreSQL 90 秒内未就绪，请检查 docker compose ps。" }
    Start-Sleep -Seconds 3
}

# 3. 启动 Agent Runtime（Python）
Write-Host "==> 启动 Agent Runtime（端口 $env:AGENT_RUNTIME_PORT）" -ForegroundColor Cyan
Stop-PortProcess ($env:AGENT_RUNTIME_PORT) "Agent Runtime"
$pyLog = Join-Path $LogDir "agent-runtime.log"
if (-not (Test-Path $RuntimePython)) { throw "Agent Runtime 虚拟环境不存在：$RuntimePython" }
Start-Process -FilePath $RuntimePython -ArgumentList "-m","uvicorn","main:app","--app-dir","src","--port",$env:AGENT_RUNTIME_PORT `
    -WorkingDirectory $RuntimeDir -RedirectStandardOutput $pyLog -RedirectStandardError "$pyLog.err" -WindowStyle Hidden | Out-Null
Write-Host "  日志: $pyLog"

# 4. 启动 Java API
Write-Host "==> 启动 Java API（端口 $env:SERVER_PORT）" -ForegroundColor Cyan
Resolve-JavaHome
Write-Host "  JAVA_HOME=$env:JAVA_HOME"
Stop-PortProcess ($env:SERVER_PORT) "Java API"
$javaLog = Join-Path $LogDir "server.log"
Start-Process -FilePath "cmd.exe" -ArgumentList "/c","mvnw.cmd spring-boot:run" `
    -WorkingDirectory $ServerDir -RedirectStandardOutput $javaLog -RedirectStandardError "$javaLog.err" -WindowStyle Hidden | Out-Null
Write-Host "  日志: $javaLog"

# 5. 健康检查轮询
Write-Host "==> 等待服务健康检查" -ForegroundColor Cyan
$deadline = (Get-Date).AddSeconds(150)
$pyOk = $javaOk = $false
while ((Get-Date) -lt $deadline) {
    if (-not $pyOk)   { $pyOk   = Test-PortOpen $env:AGENT_RUNTIME_PORT }
    if (-not $javaOk) { $javaOk = Test-PortOpen $env:SERVER_PORT }
    if ($pyOk -and $javaOk) { break }
    Start-Sleep -Seconds 5
}

Show-Status
if ($pyOk) {
    $h = try { (Invoke-WebRequest -Uri "http://127.0.0.1:$env:AGENT_RUNTIME_PORT/healthz" -UseBasicParsing -TimeoutSec 5).Content } catch { "未响应" }
    Write-Host "Agent Runtime /healthz: $h" -ForegroundColor Green
} else {
    Write-Host "Agent Runtime 未就绪，请查看日志: $pyLog.err" -ForegroundColor Red
}
if ($javaOk) {
    $h = try { (Invoke-WebRequest -Uri "http://127.0.0.1:$env:SERVER_PORT/actuator/health" -UseBasicParsing -TimeoutSec 5).Content } catch { "未响应" }
    Write-Host "Java API /actuator/health: $h" -ForegroundColor Green
} else {
    Write-Host "Java API 未就绪，请查看日志: $javaLog" -ForegroundColor Red
}
if (-not ($pyOk -and $javaOk)) { exit 1 }
Write-Host "`n全部就绪。停止: .\start-dev.ps1 -Stop | 状态: .\start-dev.ps1 -Status" -ForegroundColor Cyan
