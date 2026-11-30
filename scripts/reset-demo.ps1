<#
本地 Windows 演示环境重置。破坏性操作：仅允许对固定 property_app/agent_runtime 演示库执行。
使用：$env:DEMO_RESET_CONFIRM='YES'; .\scripts\reset-demo.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$SeedSql = Join-Path $Root 'scripts\seed-demo.sql'
$ExtraSeedSql = Join-Path $Root 'scripts\seed-demo-extra.sql'
$DbContainer = 'property-agent-db'
$MigrationPassword = if ($env:POSTGRES_MIGRATION_PASSWORD) { $env:POSTGRES_MIGRATION_PASSWORD } else { 'mig_placeholder_2026' }

if ($env:DEMO_RESET_CONFIRM -cne 'YES') {
    throw '拒绝重置：请显式设置 DEMO_RESET_CONFIRM=YES，并确认当前是可销毁的本地演示库。'
}
if (-not (Test-Path -LiteralPath $SeedSql)) { throw "找不到演示种子脚本：$SeedSql" }
if (-not (Test-Path -LiteralPath $ExtraSeedSql)) { throw "找不到演示增量种子脚本：$ExtraSeedSql" }

Set-Location $Root
& (Join-Path $Root 'start-dev.ps1') -Stop
# start-dev.ps1 只管理两个后端；重置期间也必须停止 Web，防止页面继续发起写请求。
$webListeners = Get-NetTCPConnection -LocalPort 5173 -State Listen -ErrorAction SilentlyContinue
foreach ($processId in @($webListeners.OwningProcess | Select-Object -Unique)) {
    if ($processId) { Stop-Process -Id $processId -Force -ErrorAction SilentlyContinue }
}
docker compose -f infra/compose/docker-compose.yml up -d --pull never
if ($LASTEXITCODE -ne 0) { throw 'Docker Compose 启动失败' }

$ready = $false
for ($i = 0; $i -lt 30; $i++) {
    docker exec $DbContainer pg_isready -U migration_role -d property_app *> $null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    Start-Sleep -Seconds 2
}
if (-not $ready) { throw 'PostgreSQL 启动超时' }

docker cp $SeedSql "${DbContainer}:/tmp/property-agent-seed-demo.sql"
if ($LASTEXITCODE -ne 0) { throw '复制演示 SQL 失败' }
docker cp $ExtraSeedSql "${DbContainer}:/tmp/property-agent-seed-demo-extra.sql"
if ($LASTEXITCODE -ne 0) { throw '复制演示增量 SQL 失败' }
docker exec -e "PGPASSWORD=$MigrationPassword" $DbContainer psql -U migration_role -d property_app `
    -v ON_ERROR_STOP=1 --single-transaction -f /tmp/property-agent-seed-demo.sql -f /tmp/property-agent-seed-demo-extra.sql
if ($LASTEXITCODE -ne 0) { throw '演示数据事务失败，数据库已回滚' }

$checkpointSql = @"
DO `$`$
DECLARE tables_to_clear text;
BEGIN
  SELECT string_agg(format('%I', tablename), ', ') INTO tables_to_clear
    FROM pg_tables
   WHERE schemaname = 'public'
     AND tablename IN ('checkpoints', 'checkpoint_blobs', 'checkpoint_writes');
  IF tables_to_clear IS NOT NULL THEN
    EXECUTE 'TRUNCATE TABLE ' || tables_to_clear || ' CASCADE';
  END IF;
END `$`$;
"@
docker exec -e "PGPASSWORD=$MigrationPassword" $DbContainer psql -U migration_role -d agent_runtime `
    -v ON_ERROR_STOP=1 -c $checkpointSql
if ($LASTEXITCODE -ne 0) { throw 'Checkpoint 清理失败' }

& (Join-Path $Root 'start-dev.ps1')

function Test-Port([int]$Port, [string]$HostName = '127.0.0.1') {
    try {
        $client = [Net.Sockets.TcpClient]::new()
        $task = $client.ConnectAsync($HostName, $Port)
        $ok = $task.Wait(1000) -and $client.Connected
        $client.Dispose()
        return $ok
    } catch { return $false }
}

if (-not (Test-Port 5173 'localhost')) {
    $logDir = Join-Path $env:TEMP 'property-agent-dev'
    New-Item -ItemType Directory -Path $logDir -Force | Out-Null
    Start-Process -FilePath 'npm.cmd' -ArgumentList 'run','dev:web' -WorkingDirectory $Root `
        -RedirectStandardOutput (Join-Path $logDir 'web.log') `
        -RedirectStandardError (Join-Path $logDir 'web-error.log') -WindowStyle Hidden
    for ($i = 0; $i -lt 30 -and -not (Test-Port 5173 'localhost'); $i++) { Start-Sleep -Seconds 2 }
}
if (-not (Test-Port 5173 'localhost')) { throw 'Web 启动超时' }

$counts = docker exec -e "PGPASSWORD=$MigrationPassword" $DbContainer psql -U migration_role -d property_app -Atc `
    "SELECT (SELECT count(*) FROM owner_account)||','||(SELECT count(*) FROM bill)||','||(SELECT count(*) FROM work_order)"
if ($LASTEXITCODE -ne 0) { throw '演示数据验证失败' }
Write-Host "演示环境重置完成：owner_account,bill,work_order=$counts" -ForegroundColor Green
Write-Host '账号信息见 docs/demo-accounts.md；脚本不在终端输出密码。'
