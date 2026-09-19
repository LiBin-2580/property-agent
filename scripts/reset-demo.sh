#!/bin/bash
# =====================================================================
# 重置演示环境脚本
# 用途：清空现有数据，插入演示种子数据
# 创建日期：2026-09-16
# =====================================================================

set -e

echo "=== 重置演示环境 ==="

# 颜色定义
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

# 检查 Docker 是否运行
echo -e "${YELLOW}检查 Docker 服务...${NC}"
if ! docker info > /dev/null 2>&1; then
    echo -e "${RED}错误：Docker 未运行，请先启动 Docker${NC}"
    exit 1
fi

# 检查 PostgreSQL 是否运行
echo -e "${YELLOW}检查 PostgreSQL 服务...${NC}"
if ! docker ps | grep -q "property-agent-db"; then
    echo -e "${YELLOW}PostgreSQL 未运行，正在启动...${NC}"
    cd infra/compose
    docker compose up -d
    cd ../..
    sleep 10
fi

# 等待 PostgreSQL 就绪
echo -e "${YELLOW}等待 PostgreSQL 就绪...${NC}"
for i in {1..30}; do
    if PGPASSWORD=mig_placeholder_2026 psql -h 127.0.0.1 -U migration_role -d property_app -c "SELECT 1" > /dev/null 2>&1; then
        echo -e "${GREEN}PostgreSQL 已就绪${NC}"
        break
    fi
    if [ $i -eq 30 ]; then
        echo -e "${RED}错误：PostgreSQL 启动超时${NC}"
        exit 1
    fi
    sleep 2
done

# 停止 Java 后端（如果正在运行）
echo -e "${YELLOW}停止 Java 后端...${NC}"
# 查找并停止 Spring Boot 进程
if pgrep -f "spring-boot:run" > /dev/null; then
    pkill -f "spring-boot:run"
    sleep 5
    echo -e "${GREEN}Java 后端已停止${NC}"
else
    echo -e "${GREEN}Java 后端未运行${NC}"
fi

# 执行种子数据脚本
echo -e "${YELLOW}执行演示种子数据脚本...${NC}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -f "$SCRIPT_DIR/seed-demo.sql" ]; then
    PGPASSWORD=mig_placeholder_2026 psql -h 127.0.0.1 -U migration_role -d property_app -f "$SCRIPT_DIR/seed-demo.sql"
    echo -e "${GREEN}演示种子数据插入完成${NC}"
else
    echo -e "${RED}错误：找不到种子数据脚本 $SCRIPT_DIR/seed-demo.sql${NC}"
    exit 1
fi

# 重启 Java 后端
echo -e "${YELLOW}重启 Java 后端...${NC}"
cd apps/server
nohup ./mvnw spring-boot:run > ../../logs/server.log 2>&1 &
cd ../..

# 等待 Java 后端启动
echo -e "${YELLOW}等待 Java 后端启动...${NC}"
for i in {1..60}; do
    if curl -s http://localhost:8080/actuator/health | grep -q "UP"; then
        echo -e "${GREEN}Java 后端已启动${NC}"
        break
    fi
    if [ $i -eq 60 ]; then
        echo -e "${RED}错误：Java 后端启动超时${NC}"
        echo -e "${YELLOW}请查看日志：tail -f logs/server.log${NC}"
        exit 1
    fi
    sleep 3
done

# 启动前端（如果未运行）
echo -e "${YELLOW}检查前端服务...${NC}"
if ! pgrep -f "vite" > /dev/null; then
    echo -e "${YELLOW}启动前端服务...${NC}"
    cd apps/web
    nohup npm run dev > ../../logs/web.log 2>&1 &
    cd ../..
    sleep 5
    echo -e "${GREEN}前端服务已启动${NC}"
else
    echo -e "${GREEN}前端服务已运行${NC}"
fi

# 验证数据
echo -e "${YELLOW}验证演示数据...${NC}"
OWNER_COUNT=$(PGPASSWORD=mig_placeholder_2026 psql -h 127.0.0.1 -U migration_role -d property_app -t -c "SELECT COUNT(*) FROM owner_account")
BILL_COUNT=$(PGPASSWORD=mig_placeholder_2026 psql -h 127.0.0.1 -U migration_role -d property_app -t -c "SELECT COUNT(*) FROM bill")
WORK_ORDER_COUNT=$(PGPASSWORD=mig_placeholder_2026 psql -h 127.0.0.1 -U migration_role -d property_app -t -c "SELECT COUNT(*) FROM work_order")

echo -e "${GREEN}演示数据验证：${NC}"
echo -e "  - 业主账号：${OWNER_COUNT} 个"
echo -e "  - 账单：${BILL_COUNT} 条"
echo -e "  - 工单：${WORK_ORDER_COUNT} 条"

echo ""
echo -e "${GREEN}=== 演示环境重置完成 ===${NC}"
echo ""
echo -e "${YELLOW}演示账号：${NC}"
echo -e "  - 经理：seed-admin / Admin@2026"
echo -e "  - 客服：demo-cs / Demo@2026"
echo -e "  - 财务：demo-finance / Demo@2026"
echo -e "  - 维修：demo-repair / Demo@2026"
echo -e "  - 业主：13900001111 / Owner@2026"
echo ""
echo -e "${YELLOW}访问地址：${NC}"
echo -e "  - 管理端：http://localhost:5173/login"
echo -e "  - 业主端：http://localhost:5173/owner/login"
echo -e "  - 维修端：http://localhost:5173/login"
echo ""
echo -e "${YELLOW}日志文件：${NC}"
echo -e "  - 后端日志：tail -f logs/server.log"
echo -e "  - 前端日志：tail -f logs/web.log"
