"""Agent Runtime FastAPI 应用入口。

服务边界：Python LangGraph Agent Runtime（ADR-003）。
本模块只组装应用与运维端点，业务能力按目录挂载。

审查修订第 8 条：lifespan 管理共享 HTTP/Checkpoint 资源，退出时释放；
路由通过依赖注入获取服务，不在路由内 new 客户端。
"""

from __future__ import annotations

import logging
import os
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

import httpx
from fastapi import Depends, FastAPI
from fastapi.responses import JSONResponse

from checkpoints.config import CheckpointConfig
from checkpoints.saver import CheckpointManager
from env_loader import load_project_env
from model_gateway.client import ModelGatewayClient
from runtime.routes import router as runtime_router
from runtime.service import RuntimeService
from runtime.staff_assistant import router as staff_assistant_router
from service_auth.dependencies import require_service_auth
from service_auth.verifier import ServiceAuthVerifier
from tool_client.client import ToolClient
from tool_client.registry import ToolRegistry
from tool_client.tools import ToolExecutor

# IDE 直跑只加载 Runtime 专属 .env 白名单；不加载项目根迁移配置。
# 必须在读取任何环境变量之前执行。
load_project_env()

APP_VERSION = "0.2.0"
SERVICE_ID = "agent-runtime"

logger = logging.getLogger("main")


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
    """应用生命周期：创建/释放共享资源。

    审查修订第 8 条：不在路由内手动 new 客户端。
    """
    # HTTP 客户端（复用连接池）
    proxy_url = os.environ.get("HTTPS_PROXY") or os.environ.get("https_proxy")
    mounts = {"https://": httpx.AsyncHTTPTransport(proxy=proxy_url)} if proxy_url else None
    # Local Java Tool API calls must not inherit a machine-wide proxy (for
    # example Clash on 127.0.0.1:7890).  HTTPX reads Windows proxy settings
    # when trust_env=True even if HTTPS_PROXY is unset, which turns the local
    # service call into a proxy 502.  An explicitly supplied HTTPS proxy is
    # mounted below for the model gateway; disabling trust_env keeps it off
    # local HTTP calls and prevents accidental system-proxy inheritance.
    http_client = httpx.AsyncClient(
        timeout=httpx.Timeout(30.0, connect=5.0),
        mounts=mounts,
        trust_env=False,
    )

    # Model Gateway
    model_gateway = ModelGatewayClient(
        client=http_client,
        base_url=os.environ.get("MODEL_GATEWAY_BASE_URL", "http://localhost:8000"),
        api_key=os.environ.get("MODEL_GATEWAY_API_KEY", "dev-placeholder"),
        model=os.environ.get("MODEL_GATEWAY_MODEL", "mimo-v2.5"),
    )

    # Tool Client
    tool_client = ToolClient(
        http_client,
        base_url=os.environ.get("JAVA_TOOL_API_BASE_URL", "http://localhost:8080"),
        service_id=SERVICE_ID,
        secret=os.environ.get("SERVICE_AUTH_KEY_ACTIVE", "dev-placeholder-key"),
    )
    tool_registry = ToolRegistry()
    tool_executor = ToolExecutor(tool_client, tool_registry)

    # Checkpoint Manager
    checkpoint_config = CheckpointConfig(
        dsn=os.environ.get("AGENT_RUNTIME_DATABASE_URL", ""),
        enabled=bool(os.environ.get("AGENT_RUNTIME_DATABASE_URL")),
    )
    checkpoint_manager = CheckpointManager(checkpoint_config)
    if checkpoint_config.enabled:
        try:
            checkpoint_manager.setup()
            logger.info("checkpoint_setup_success")
        except Exception:
            logger.warning("checkpoint_setup_failed", exc_info=True)

    # Runtime Service
    # 必须注入 model_gateway / tool_executor，否则 _execute_run 依赖检查跳过（M8 链路修复）。
    runtime_service = RuntimeService(
        checkpoint_manager,
        model_gateway=model_gateway,
        tool_executor=tool_executor,
    )

    # 存入 app.state 供路由 Depends 注入
    app.state.model_gateway = model_gateway
    app.state.tool_client = tool_client
    app.state.tool_registry = tool_registry
    app.state.checkpoint_manager = checkpoint_manager
    app.state.runtime_service = runtime_service

    logger.info("lifespan_started version=%s", APP_VERSION)
    try:
        yield
    finally:
        await http_client.aclose()
        checkpoint_manager.close()
        logger.info("lifespan_stopped")


def create_app(auth_verifier: ServiceAuthVerifier | None = None) -> FastAPI:
    """创建 Agent Runtime 应用（工厂，便于测试注入与后续模块挂载）。"""
    verifier = auth_verifier or ServiceAuthVerifier(
        active_secret=os.environ.get("SERVICE_AUTH_KEY_ACTIVE", "dev-placeholder-key"),
        previous_secret=os.environ.get("SERVICE_AUTH_KEY_PREVIOUS"),
    )

    app = FastAPI(
        title="Property Agent Runtime",
        version=APP_VERSION,
        docs_url="/docs",
        redoc_url=None,
        lifespan=lifespan,
    )

    @app.get("/livez", tags=["ops"])
    def livez() -> dict[str, str]:
        """Process liveness only."""
        return {"service": SERVICE_ID, "version": APP_VERSION, "status": "ok"}

    @app.get("/healthz", tags=["ops"])
    def healthz() -> JSONResponse:
        """Readiness: uninitialized or inaccessible Checkpoint storage is unavailable."""
        manager = getattr(app.state, "checkpoint_manager", None)
        ready = manager is not None and manager.is_ready()
        return JSONResponse(
            status_code=200 if ready else 503,
            content={"service": SERVICE_ID, "version": APP_VERSION,
                     "status": "ok" if ready else "unavailable"},
        )

    @app.get(
        "/internal/healthz",
        tags=["internal"],
        dependencies=[Depends(require_service_auth(verifier))],
    )
    def internal_healthz() -> dict[str, str]:
        """内部服务认证验证端点（serviceAuth，ADR-013）。"""
        return {"service": SERVICE_ID, "status": "ok"}

    # 所有 Runtime 端点先验签，再进入存储就绪与业务校验；共用 Nonce 去重。
    app.include_router(runtime_router, dependencies=[Depends(require_service_auth(verifier))])
    app.include_router(
        staff_assistant_router, dependencies=[Depends(require_service_auth(verifier))],
    )

    return app


app = create_app()


if __name__ == "__main__":
    """IDE 直接运行 main.py 时的入口（端口取自 AGENT_RUNTIME_PORT，默认 8081）。

    与 start-dev.ps1（uv run uvicorn --port $env:AGENT_RUNTIME_PORT）行为一致；
    避免 IDE 运行配置写死端口（如 8000）导致 Java 投递不到。
    """
    import uvicorn

    uvicorn.run(
        "main:app",
        host="127.0.0.1",
        port=int(os.environ.get("AGENT_RUNTIME_PORT", "8081")),
    )
