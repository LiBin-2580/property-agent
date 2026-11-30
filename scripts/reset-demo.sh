#!/usr/bin/env bash
# 本地演示环境重置。破坏性操作：仅允许对固定 property_app/agent_runtime 演示库执行。

set -Eeuo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SEED_SQL="$ROOT_DIR/scripts/seed-demo.sql"
EXTRA_SEED_SQL="$ROOT_DIR/scripts/seed-demo-extra.sql"
LOG_DIR="$ROOT_DIR/logs"
DB_CONTAINER="property-agent-db"
MIGRATION_PASSWORD="${POSTGRES_MIGRATION_PASSWORD:-mig_placeholder_2026}"
RUNTIME_PYTHON="$ROOT_DIR/agent-runtime/.venv/bin/python"

cd "$ROOT_DIR"

if [[ "${DEMO_RESET_CONFIRM:-}" != "YES" ]]; then
  echo "拒绝重置：请显式设置 DEMO_RESET_CONFIRM=YES，并确认当前是可销毁的本地演示库。" >&2
  exit 2
fi
if [[ ! -f "$SEED_SQL" ]]; then
  echo "找不到演示种子脚本：$SEED_SQL" >&2
  exit 1
fi
if [[ ! -f "$EXTRA_SEED_SQL" ]]; then
  echo "找不到演示增量种子脚本：$EXTRA_SEED_SQL" >&2
  exit 1
fi
if [[ ! -x "$RUNTIME_PYTHON" ]]; then
  echo "Agent Runtime 虚拟环境不存在：$RUNTIME_PYTHON" >&2
  exit 1
fi

mkdir -p "$LOG_DIR"

if ! docker info >/dev/null 2>&1; then
  echo "Docker 未运行。" >&2
  exit 1
fi

docker compose -f infra/compose/docker-compose.yml up -d --pull never
for _ in {1..30}; do
  if docker exec "$DB_CONTAINER" pg_isready -U migration_role -d property_app >/dev/null 2>&1; then
    break
  fi
  sleep 2
done
if ! docker exec "$DB_CONTAINER" pg_isready -U migration_role -d property_app >/dev/null 2>&1; then
  echo "PostgreSQL 启动超时。" >&2
  exit 1
fi

# 数据重置前按监听端口停止本项目三项服务，避免误杀其他 Java/Vite 项目。
stop_port() {
  local port="$1"
  if command -v lsof >/dev/null 2>&1; then
    local pids
    pids="$(lsof -tiTCP:"$port" -sTCP:LISTEN || true)"
    [[ -z "$pids" ]] || kill $pids
  elif command -v fuser >/dev/null 2>&1; then
    fuser -k "${port}/tcp" >/dev/null 2>&1 || true
  else
    echo "无法安全停止端口 $port：需要 lsof 或 fuser。" >&2
    exit 1
  fi
}
for port in 8080 8081 5173; do stop_port "$port"; done

docker cp "$SEED_SQL" "$DB_CONTAINER:/tmp/property-agent-seed-demo.sql"
docker cp "$EXTRA_SEED_SQL" "$DB_CONTAINER:/tmp/property-agent-seed-demo-extra.sql"
docker exec -e PGPASSWORD="$MIGRATION_PASSWORD" "$DB_CONTAINER" \
  psql -U migration_role -d property_app -v ON_ERROR_STOP=1 --single-transaction \
  -f /tmp/property-agent-seed-demo.sql -f /tmp/property-agent-seed-demo-extra.sql

# Checkpoint 只保存编排进度；演示重置时清理业务 Run 对应的旧 Checkpoint，但保留迁移表。
docker exec -i -e PGPASSWORD="$MIGRATION_PASSWORD" "$DB_CONTAINER" \
  psql -U migration_role -d agent_runtime -v ON_ERROR_STOP=1 <<'SQL'
DO $$
DECLARE
  tables_to_clear text;
BEGIN
  SELECT string_agg(format('%I', tablename), ', ')
    INTO tables_to_clear
    FROM pg_tables
   WHERE schemaname = 'public'
     AND tablename IN ('checkpoints', 'checkpoint_blobs', 'checkpoint_writes');
  IF tables_to_clear IS NOT NULL THEN
    EXECUTE 'TRUNCATE TABLE ' || tables_to_clear || ' CASCADE';
  END IF;
END $$;
SQL

(cd agent-runtime && nohup .venv/bin/python -m uvicorn main:app --app-dir src --port 8081 \
  --log-level info >"$LOG_DIR/agent-runtime.log" 2>&1 &)
(cd apps/server && nohup ./mvnw spring-boot:run >"$LOG_DIR/server.log" 2>&1 &)
(cd apps/web && nohup npm run dev >"$LOG_DIR/web.log" 2>&1 &)

wait_http() {
  local url="$1"
  local expected="$2"
  local label="$3"
  for _ in {1..60}; do
    if curl --fail --silent "$url" | grep -q "$expected"; then
      echo "$label 已就绪"
      return 0
    fi
    sleep 2
  done
  echo "$label 启动超时，请检查 $LOG_DIR。" >&2
  return 1
}

wait_http "http://127.0.0.1:8081/healthz" 'ok' "Agent Runtime"
wait_http "http://127.0.0.1:8080/actuator/health" 'UP' "Java API"
wait_http "http://localhost:5173" '<' "Web"

db_count() {
  docker exec -e PGPASSWORD="$MIGRATION_PASSWORD" "$DB_CONTAINER" \
    psql -U migration_role -d property_app -Atc "SELECT count(*) FROM $1"
}

echo "演示环境重置完成：业主账号=$(db_count owner_account)，账单=$(db_count bill)，工单=$(db_count work_order)。"
echo "账号信息见 docs/demo-accounts.md；脚本不在终端输出密码。"
