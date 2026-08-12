#!/usr/bin/env bash
# 本地环境一键启动：docker compose up -d + 健康检查等待（90 秒超时）
# 与 scripts/start-local.ps1 行为一致；CI/服务器与 Windows 双入口。
set -euo pipefail

COMPOSE_FILE="infra/compose/docker-compose.yml"
TIMEOUT_SECONDS=90
INTERVAL_SECONDS=5

if ! docker compose version >/dev/null 2>&1; then
  echo "错误：未找到 'docker compose'（v2 插件）。请安装 Docker Desktop 或 Docker Engine v2 插件后重试。" >&2
  exit 1
fi

if ! docker info >/dev/null 2>&1; then
  echo "错误：Docker daemon 未运行。请先启动 Docker Desktop。" >&2
  exit 1
fi

echo "==> 启动本地环境（postgres / minio / nginx）..."
docker compose -f "$COMPOSE_FILE" up -d

echo "==> 等待服务健康（超时 ${TIMEOUT_SECONDS} 秒）..."
elapsed=0
while [ "$elapsed" -lt "$TIMEOUT_SECONDS" ]; do
  unhealthy=0
  for svc in db minio nginx; do
    state=$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}unknown{{end}}' "$(docker compose -f "$COMPOSE_FILE" ps -q "$svc" 2>/dev/null)" 2>/dev/null || echo "unknown")
    if [ "$state" != "healthy" ]; then
      unhealthy=1
    fi
  done
  if [ "$unhealthy" -eq 0 ]; then
    echo "==> 全部服务健康。"
    docker compose -f "$COMPOSE_FILE" ps
    exit 0
  fi
  sleep "$INTERVAL_SECONDS"
  elapsed=$((elapsed + INTERVAL_SECONDS))
done

echo "错误：${TIMEOUT_SECONDS} 秒内服务未全部健康。请检查 docker compose -f ${COMPOSE_FILE} ps 与日志。" >&2
docker compose -f "$COMPOSE_FILE" ps
exit 1
