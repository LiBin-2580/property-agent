# 本地环境一键启动：docker compose up -d + 健康检查等待（90 秒超时）
# 与 scripts/start-local.sh 行为一致；Windows 与 CI/服务器双入口。
$ErrorActionPreference = "Stop"

$ComposeFile = "infra/compose/docker-compose.yml"
$TimeoutSeconds = 90
$IntervalSeconds = 5

try {
    docker compose version | Out-Null
} catch {
    Write-Error "未找到 'docker compose'（v2 插件）。请安装 Docker Desktop 后重试。"
    exit 1
}

try {
    docker info | Out-Null
} catch {
    Write-Error "Docker daemon 未运行。请先启动 Docker Desktop。"
    exit 1
}

Write-Host "==> 启动本地环境（postgres / minio / nginx）..."
docker compose -f $ComposeFile up -d

Write-Host "==> 等待服务健康（超时 ${TimeoutSeconds} 秒）..."
$elapsed = 0
while ($elapsed -lt $TimeoutSeconds) {
    $unhealthy = $false
    foreach ($svc in @("db", "minio", "nginx")) {
        $containerId = (docker compose -f $ComposeFile ps -q $svc) 2>$null
        if (-not $containerId) { $unhealthy = $true; continue }
        $state = (docker inspect --format "{{if .State.Health}}{{.State.Health.Status}}{{else}}unknown{{end}}" $containerId) 2>$null
        if ($state -ne "healthy") { $unhealthy = $true }
    }
    if (-not $unhealthy) {
        Write-Host "==> 全部服务健康。"
        docker compose -f $ComposeFile ps
        exit 0
    }
    Start-Sleep -Seconds $IntervalSeconds
    $elapsed += $IntervalSeconds
}

Write-Error "错误：${TimeoutSeconds} 秒内服务未全部健康。请检查 'docker compose -f $ComposeFile ps' 与日志。"
docker compose -f $ComposeFile ps
exit 1
