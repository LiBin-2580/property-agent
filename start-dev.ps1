<#
start-dev.ps1 - 物业 Agent 本地开发环境一键脚本（开发用，非生产）

用法:
  .\start-dev.ps1            启动或确认就绪：已健康时跳过重启，只补齐容器与缺失服务
  .\start-dev.ps1 -Restart   强制重启 Java API 与 Agent Runtime
  .\start-dev.ps1 -Stop      停止两个后端服务进程（Docker 容器保留，数据不丢）
  .\start-dev.ps1 -Status    查看当前服务状态

说明:
  - 环境变量默认值取自 .env.example；若根目录存在 .env，则以其覆盖（.env 不入库）。
  - Model Gateway 默认使用 DeepSeek，已注入的模型配置优先于 .env。
  - Java 使用 $env:JAVA_HOME（不存在时探测常见安装路径），Agent Runtime 使用 uv。
  - 启动日志写入 %TEMP%\property-agent-dev\。
#>
param(
    [switch]$Stop,
    [switch]$Status,
    [switch]$Restart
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
if (-not $env:JAVA_TOOL_API_BASE_URL) { $env:JAVA_TOOL_API_BASE_URL = "http://127.0.0.1:8080" }
# MinIO 默认凭证与 infra/compose 的 MINIO_ROOT_USER/PASSWORD 一致（本地占位）
$env:MINIO_ACCESS_KEY = "minioadmin"
$env:MINIO_SECRET_KEY = "minioadmin"

# 模型网关地址、模型名称和密钥只从本地 .env / 进程环境读取，不在脚本里写默认值。
$modelGatewayKeys = @("DEEPSEEK_API_KEY", "MODEL_GATEWAY_API_KEY", "MODEL_GATEWAY_BASE_URL", "MODEL_GATEWAY_MODEL")
$envFile = Join-Path $Root ".env"
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$' -and $_ -notmatch '^\s*#') {
            $name = $matches[1]
            $envPath = "Env:$name"
            if (($modelGatewayKeys -notcontains $name) -or (-not (Test-Path -LiteralPath $envPath))) {
                Set-Item -LiteralPath $envPath -Value ($matches[2].Trim().Trim('"'))
            }
        }
    }
}
foreach ($name in @("MODEL_GATEWAY_BASE_URL", "MODEL_GATEWAY_MODEL")) {
    if (-not [Environment]::GetEnvironmentVariable($name)) {
        throw "缺少 $name：请在本地 .env 中配置（不要提交）。"
    }
}
if (-not $env:DEEPSEEK_API_KEY -and -not $env:MODEL_GATEWAY_API_KEY) {
    throw "缺少模型密钥：请在本地 .env 中配置 DEEPSEEK_API_KEY 或 MODEL_GATEWAY_API_KEY（不要提交）。"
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

function Test-ServiceHealth([string]$Uri, [string]$ExpectedStatus) {
    try {
        $response = Invoke-WebRequest -Uri $Uri -UseBasicParsing -TimeoutSec 5
        if ($response.StatusCode -ne 200) { return $false }
        $content = $response.Content
        if ($content -is [byte[]]) { $content = [Text.Encoding]::UTF8.GetString($content) }
        $payload = $content | ConvertFrom-Json
        return $payload.status -ceq $ExpectedStatus
    } catch { return $false }
}

# 读取 /readyz，无论 200 还是 503 都返回状态码和 JSON，便于报告模型失败码。
function Get-RuntimeReadiness {
    try {
        if (-not $script:ReadyClient) {
            Add-Type -AssemblyName System.Net.Http -ErrorAction SilentlyContinue | Out-Null
            $script:ReadyClient = New-Object System.Net.Http.HttpClient
            $script:ReadyClient.Timeout = [TimeSpan]::FromSeconds(2)
        }
        $uri = "http://127.0.0.1:$env:AGENT_RUNTIME_PORT/readyz"
        $response = $script:ReadyClient.GetAsync($uri).GetAwaiter().GetResult()
        try {
            $content = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
            $payload = $null
            try { $payload = $content | ConvertFrom-Json } catch { }
            return [pscustomobject]@{ StatusCode = [int]$response.StatusCode; Body = $payload }
        } finally {
            $response.Dispose()
        }
    } catch {
        return [pscustomobject]@{ StatusCode = 0; Body = $null }
    }
}

function Get-RuntimeFailureCode($Readiness) {
    if ($Readiness.Body -and $Readiness.Body.model -and $Readiness.Body.model.failureCode) {
        return $Readiness.Body.model.failureCode
    }
    if ($Readiness.StatusCode -eq 0) { return "RUNTIME_UNREACHABLE" }
    return "RUNTIME_NOT_READY"
}

function Assert-ServicesReady([bool]$RuntimeReady, [bool]$JavaReady) {
    if (-not ($RuntimeReady -and $JavaReady)) {
        throw "后端未就绪，请检查服务错误日志。"
    }
}

function Invoke-WithoutModelCredentials([scriptblock]$Action) {
    $removedModelCredentials = @{}
    try {
        foreach ($name in @("DEEPSEEK_API_KEY", "MODEL_GATEWAY_API_KEY", "P017_DEPLOYMENT_PROOF_KEY")) {
            $envPath = "Env:$name"
            if (Test-Path -LiteralPath $envPath) {
                $removedModelCredentials[$name] = (Get-Item -LiteralPath $envPath).Value
                Remove-Item -LiteralPath $envPath
            }
        }
        & $Action
    } finally {
        foreach ($name in $removedModelCredentials.Keys) {
            Set-Item -LiteralPath "Env:$name" -Value $removedModelCredentials[$name]
        }
    }
}

function Show-Status {
    $pg    = Test-PortOpen $env:POSTGRES_PORT
    $java  = Test-ServiceHealth "http://127.0.0.1:$env:SERVER_PORT/actuator/health" "UP"
    $py    = Test-ServiceHealth "http://127.0.0.1:$env:AGENT_RUNTIME_PORT/healthz" "ok"
    $ready = Get-RuntimeReadiness
    $model = if ($ready.StatusCode -eq 200) { "OK" } elseif ($ready.StatusCode -eq 0) { "DOWN" } else { "DEGRADED ($(Get-RuntimeFailureCode $ready))" }
    Write-Host "=== 服务状态 ==="
    Write-Host ("PostgreSQL  {0}:5432   {1}" -f $env:POSTGRES_HOST, $(if ($pg) { "UP" } else { "DOWN" }))
    Write-Host ("Java API    :{0}        {1}" -f $env:SERVER_PORT, $(if ($java) { "UP" } else { "DOWN" }))
    Write-Host ("AgentRuntime:{0}        {1}" -f $env:AGENT_RUNTIME_PORT, $(if ($py) { "UP" } else { "DOWN" }))
    Write-Host ("Model config:{0}        {1}" -f $env:AGENT_RUNTIME_PORT, $model)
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

$phaseTimer = [System.Diagnostics.Stopwatch]::StartNew()

# 1. Docker 基础设施
Write-Host "==> 检查 Docker 基础设施（compose: $ComposeDir）" -ForegroundColor Cyan
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw "未找到 docker 命令，请先安装并启动 Docker Desktop。" }
Invoke-WithoutModelCredentials {
    & docker compose -f (Join-Path $ComposeDir "docker-compose.yml") up -d --pull never
    if ($LASTEXITCODE -ne 0) { throw "docker compose up 失败，请检查 Docker 是否已启动。" }
}
Write-Host ("  基础设施检查完成（{0:N1}s）" -f $phaseTimer.Elapsed.TotalSeconds) -ForegroundColor DarkGray

# 2. 等待 PostgreSQL
Write-Host "==> 等待 PostgreSQL 就绪（$env:POSTGRES_HOST:$env:POSTGRES_PORT）" -ForegroundColor Cyan
$deadline = (Get-Date).AddSeconds(90)
while (-not (Test-PortOpen $env:POSTGRES_PORT)) {
    if ((Get-Date) -gt $deadline) { throw "PostgreSQL 90 秒内未就绪，请检查 docker compose ps。" }
    Start-Sleep -Seconds 3
}
Write-Host ("  PostgreSQL 已就绪（累计 {0:N1}s）" -f $phaseTimer.Elapsed.TotalSeconds) -ForegroundColor DarkGray

# 2.5 已健康时跳过重启：避免每次重复 Maven 编译与服务重启
if (-not $Restart) {
    $pyOk = Test-ServiceHealth "http://127.0.0.1:$env:AGENT_RUNTIME_PORT/healthz" "ok"
    $javaOk = Test-ServiceHealth "http://127.0.0.1:$env:SERVER_PORT/actuator/health" "UP"
    $ready = Get-RuntimeReadiness
    if ($pyOk -and $javaOk -and $ready.StatusCode -eq 200) {
        Show-Status
        Write-Host ("服务已健康，跳过重启（{0:N1}s）。需要强制重启请执行 .\start-dev.ps1 -Restart" -f $phaseTimer.Elapsed.TotalSeconds) -ForegroundColor Green
        exit 0
    }
}

# 3. 启动 Agent Runtime（Python）
Write-Host "==> 启动 Agent Runtime（端口 $env:AGENT_RUNTIME_PORT）" -ForegroundColor Cyan
Stop-PortProcess ($env:AGENT_RUNTIME_PORT) "Agent Runtime"
$pyLog = Join-Path $LogDir "agent-runtime.log"
if (-not (Test-Path $RuntimePython)) { throw "Agent Runtime 虚拟环境不存在：$RuntimePython" }
Push-Location (Join-Path $RuntimeDir "src")
try {
    Invoke-WithoutModelCredentials {
        & $RuntimePython -m checkpoints.bootstrap
        if ($LASTEXITCODE -ne 0) { throw "Checkpoint 初始化失败，后端未启动。" }
    }
} finally { Pop-Location }
# 运行子进程继承环境前剥离业务库和迁移凭据；父进程恢复供 Java 使用。
$runtimeKeys = @(
    "AGENT_RUNTIME_DATABASE_URL", "AGENT_RUNTIME_PORT",
    "P017_MODEL_CATALOG_PATH", "P017_UNIFIED_GATEWAY_ENABLED", "P017_DISPATCH_ADVICE_ENABLED", "P017_GATEWAY_RELEASE", "P017_DEPLOYMENT_PROOF_KEY",
    "REPAIR_VISION_ENABLED",
    "SERVICE_AUTH_KEY_ACTIVE", "SERVICE_AUTH_KEY_PREVIOUS", "JAVA_TOOL_API_BASE_URL"
) + $modelGatewayKeys
$projectKeys = @()
if (Test-Path $envFile) {
    $projectKeys = Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=') { $matches[1] }
    }
}
$removedEnvironment = @{}
try {
    foreach ($entry in @(Get-ChildItem Env:)) {
        if (($entry.Name -match '^(POSTGRES_|PG|MINIO_|AGENT_RUNTIME_MIGRATION_)') -or
            (($projectKeys -contains $entry.Name) -and ($runtimeKeys -notcontains $entry.Name))) {
            $removedEnvironment[$entry.Name] = $entry.Value
            Remove-Item -LiteralPath ("Env:" + $entry.Name)
        }
    }
    $runtimeProc = Start-Process -FilePath $RuntimePython -ArgumentList "-m","uvicorn","main:app","--app-dir","src","--port",$env:AGENT_RUNTIME_PORT `
        -WorkingDirectory $RuntimeDir -RedirectStandardOutput $pyLog -RedirectStandardError "$pyLog.err" -WindowStyle Hidden -PassThru
} finally {
    foreach ($key in $removedEnvironment.Keys) {
        Set-Item -LiteralPath ("Env:" + $key) -Value $removedEnvironment[$key]
    }
}
Write-Host "  日志: $pyLog"
Write-Host ("  Runtime 已拉起（累计 {0:N1}s）" -f $phaseTimer.Elapsed.TotalSeconds) -ForegroundColor DarkGray

# 4. 启动 Java API
Write-Host "==> 启动 Java API（端口 $env:SERVER_PORT）" -ForegroundColor Cyan
Resolve-JavaHome
Write-Host "  JAVA_HOME=$env:JAVA_HOME"
Stop-PortProcess ($env:SERVER_PORT) "Java API"
$javaLog = Join-Path $LogDir "server.log"
$javaProc = Invoke-WithoutModelCredentials {
    Start-Process -FilePath "cmd.exe" -ArgumentList "/c","mvnw.cmd -Dmaven.test.skip=true spring-boot:run" `
        -WorkingDirectory $ServerDir -RedirectStandardOutput $javaLog -RedirectStandardError "$javaLog.err" -WindowStyle Hidden -PassThru
}
Write-Host "  Java 正在编译并启动（改代码后首次可能 30-60 秒），日志: $javaLog"

# 5. 健康检查轮询
Write-Host "==> 等待服务健康检查（首次编译或改代码后可能需要 30-60 秒）" -ForegroundColor Cyan
$deadline = (Get-Date).AddSeconds(150)
$lastProgress = Get-Date
$pyOk = $javaOk = $false
$ready = $null
while ((Get-Date) -lt $deadline) {
    $pyOk = Test-ServiceHealth "http://127.0.0.1:$env:AGENT_RUNTIME_PORT/healthz" "ok"
    $javaOk = Test-ServiceHealth "http://127.0.0.1:$env:SERVER_PORT/actuator/health" "UP"
    $ready = Get-RuntimeReadiness
    if ($pyOk -and $javaOk -and $ready.StatusCode -eq 200) { break }

    # 子进程已退出且未就绪时立即失败，不再空等满 150 秒
    if (($runtimeProc -and $runtimeProc.HasExited -and -not $pyOk) -or
        ($javaProc -and $javaProc.HasExited -and -not $javaOk)) { break }

    if (((Get-Date) - $lastProgress).TotalSeconds -ge 10) {
        $pending = @()
        if (-not $pyOk) { $pending += "Agent Runtime" }
        if (-not $javaOk) { $pending += "Java API" }
        if ($ready.StatusCode -ne 200) { $pending += "模型配置" }
        $progressLine = Get-Content $javaLog -Tail 1 -ErrorAction SilentlyContinue
        $suffix = if ($progressLine) { "；Java 日志：$progressLine" } else { "" }
        Write-Host ("  等待中（{0:N0}s）：{1} 未就绪{2}" -f $phaseTimer.Elapsed.TotalSeconds, ($pending -join "、"), $suffix) -ForegroundColor DarkGray
        $lastProgress = Get-Date
    }
    Start-Sleep -Seconds 2
}
Write-Host ("  健康检查完成（累计 {0:N1}s）" -f $phaseTimer.Elapsed.TotalSeconds) -ForegroundColor DarkGray

Show-Status
$pyOk = Test-ServiceHealth "http://127.0.0.1:$env:AGENT_RUNTIME_PORT/healthz" "ok"
$javaOk = Test-ServiceHealth "http://127.0.0.1:$env:SERVER_PORT/actuator/health" "UP"
$ready = Get-RuntimeReadiness
if (-not ($pyOk -and $javaOk -and $ready.StatusCode -eq 200)) {
    foreach ($log in @($pyLog, "$pyLog.err", $javaLog, "$javaLog.err")) {
        if ((Test-Path $log) -and ((Get-Item $log).Length -gt 0)) {
            Write-Host "  --- $log（最后 5 行）---" -ForegroundColor Yellow
            Get-Content $log -Tail 5 -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "  $_" -ForegroundColor DarkGray }
        }
    }
}
Assert-ServicesReady $pyOk $javaOk
if ($ready.StatusCode -ne 200) {
    throw "模型配置不可用（$(Get-RuntimeFailureCode $ready)）。请检查本地 .env 与 Runtime 日志 $LogDir\agent-runtime.log(.err)。"
}
Write-Host "全部就绪。停止: .\start-dev.ps1 -Stop | 状态: .\start-dev.ps1 -Status" -ForegroundColor Cyan
