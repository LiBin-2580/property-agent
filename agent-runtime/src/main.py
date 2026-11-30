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
from datetime import UTC, datetime

import httpx
from fastapi import Depends, FastAPI, Request
from fastapi.responses import JSONResponse

from agents.staffassistant.dispatch_advice import build_dispatch_advice
from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.contracts import SUMMARY_OUTPUT_TOKENS
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.pricing import PRICE_ENV, TokenPrice, token_prices
from agents.staffassistant.queryloop.state import Run as QueryRun
from checkpoints.config import CheckpointConfig
from checkpoints.saver import CheckpointManager
from env_loader import load_project_env
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, StructuredGateway
from model_gateway.contracts import ModelBinding
from model_gateway.deployment import (
    DeploymentChanged,
    DeploymentUnavailable,
    build_profiles,
    deployment_key,
)
from model_gateway.gateway import ModelGateway
from model_gateway.readiness import (
    CATALOG_UNAVAILABLE,
    INVALID_MODEL_CONFIGURATION,
    MISSING_BASE_URL,
    MISSING_MODEL,
    ModelReadiness,
    ReadinessModel,
    build_model_readiness,
)
from model_gateway.settings import ModelGatewaySettings
from runtime.knowledge_curation import router as knowledge_curation_router
from runtime.knowledge_sandbox import router as knowledge_sandbox_router
from runtime.routes import router as runtime_router
from runtime.service import RuntimeService
from runtime.staff_dispatch_advice import router as staff_advice_router
from runtime.staff_model_check import router as staff_check_router
from runtime.staff_query_loop import LoopRegistry, LoopUnavailable, checked_profile
from runtime.staff_query_loop import router as staff_query_loop_router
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
    # Resolve model configuration without hiding the process from /livez or
    # /readyz.  Missing or invalid deployment settings are reported by /readyz
    # instead of aborting the whole Runtime; no supplier call is made here.
    configured_base_url = os.environ.get("MODEL_GATEWAY_BASE_URL", "").strip()
    configured_model = os.environ.get("MODEL_GATEWAY_MODEL", "").strip()
    settings_failure: str | None = None
    if not configured_base_url:
        settings_failure = MISSING_BASE_URL
    elif not configured_model:
        settings_failure = MISSING_MODEL
    model_settings: ModelGatewaySettings | None = None
    if settings_failure is None:
        try:
            model_settings = ModelGatewaySettings.from_env()
        except ValueError:
            settings_failure = INVALID_MODEL_CONFIGURATION
            logger.error("model_gateway_configuration_invalid")

    # HTTP 客户端（复用连接池）
    proxy_url = os.environ.get("HTTPS_PROXY") or os.environ.get("https_proxy")
    https_proxy = httpx.Proxy(proxy_url) if proxy_url else None
    mounts = {"https://": httpx.AsyncHTTPTransport(proxy=https_proxy)} if https_proxy else None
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
    legacy_gateway: ModelGatewayClient | None = None
    model_gateway: StructuredGateway | None = None
    if model_settings is not None:
        legacy_gateway = ModelGatewayClient(
            client=http_client,
            base_url=model_settings.base_url,
            api_key=model_settings.api_key,
            model=model_settings.model,
            repair_vision_enabled=(
                os.environ.get("REPAIR_VISION_ENABLED", "").strip().lower() == "true"
            ),
        )
        model_gateway = legacy_gateway
    staff_gateway: ModelGateway | None = None
    usage_prices: dict[str, TokenPrice] = {}
    catalog: ModelCatalog | None = None
    catalog_failure: str | None = None
    app.state.staff_deployments = {}
    unified_gateway_enabled = (
        os.environ.get("P017_UNIFIED_GATEWAY_ENABLED", "true").strip().lower() == "true"
    )
    if unified_gateway_enabled:
        try:
            catalog = ModelCatalog.load()
        except (OSError, ValueError):
            catalog_failure = CATALOG_UNAVAILABLE
            logger.error("staff_assistant_model_catalog_unavailable")
        else:
            if legacy_gateway is not None:
                try:
                    staff_gateway = ModelGateway(legacy_gateway, catalog)
                    model_gateway = staff_gateway
                except (OSError, ValueError):
                    catalog_failure = CATALOG_UNAVAILABLE
                    logger.error("staff_assistant_model_gateway_unavailable")
            try:
                usage_prices = token_prices(
                    os.environ.get(PRICE_ENV, ""), {entry.modelId for entry in catalog.models}
                )
            except (ValueError, ArithmeticError, RecursionError):
                logger.warning("staff_chat_token_estimate_configuration_unavailable")
            if model_settings is not None:
                try:
                    app.state.staff_deployments = build_profiles(
                        model_settings, catalog, app.state.staff_deployment_key, https_proxy
                    )
                except (OSError, ValueError):
                    app.state.staff_deployments = {}
                    logger.error("staff_assistant_deployment_identity_unavailable")
    key_configured = (
        model_settings.api_key is not None if model_settings is not None
        else bool(
            os.environ.get("DEEPSEEK_API_KEY", "").strip()
            or os.environ.get("MODEL_GATEWAY_API_KEY", "").strip()
        )
    )
    app.state.model_readiness = build_model_readiness(
        settings=model_settings,
        configured_model=configured_model or None,
        settings_failure=settings_failure,
        catalog=catalog,
        catalog_failure=catalog_failure,
        unified_gateway_enabled=unified_gateway_enabled,
        deployment_key_configured=app.state.staff_deployment_key is not None,
        key_configured=key_configured,
        profiles=app.state.staff_deployments,
    )
    app.state.staff_gateway = staff_gateway
    advice_enabled = (
        os.environ.get("P017_DISPATCH_ADVICE_ENABLED", "false").strip().lower() == "true"
    )
    app.state.staff_dispatch_advice_enabled = advice_enabled
    app.state.staff_dispatch_advice = (
        build_dispatch_advice(staff_gateway) if staff_gateway and advice_enabled else None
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

    app.state.staff_query_loop = None
    if staff_gateway is not None:
        try:
            tool_catalog = ToolCatalog.load()
        except (OSError, ValueError):
            logger.error("staff_query_tool_catalog_unavailable")
        else:
            query_tools = ToolClient(http_client,
                base_url=os.environ.get("JAVA_TOOL_API_BASE_URL", "http://localhost:8080"),
                service_id=SERVICE_ID, secret=os.environ.get("SERVICE_AUTH_KEY_ACTIVE", ""),
                timeout=8.0)

            def check_run(run: QueryRun) -> None:
                try:
                    checked_profile(
                        app, run.request.modelId, run.profile, native_tools=run.request.nativeTools
                    )
                except LoopUnavailable as exc:
                    raise DeploymentUnavailable from exc

            def check_summary(run: QueryRun, binding: ModelBinding) -> None:
                fingerprint = (
                    run.profile if binding == run.request.binding
                    else run.request.summaryDeploymentFingerprint
                )
                if fingerprint is None:
                    raise DeploymentUnavailable
                try:
                    checked_profile(
                        app, binding.model_id, fingerprint, output_tokens=SUMMARY_OUTPUT_TOKENS,
                        require_active=True,
                    )
                except LoopUnavailable as exc:
                    raise DeploymentUnavailable from exc

            app.state.staff_query_loop = LoopRegistry(
                tool_catalog,
                build_query_loop_graph(
                    staff_gateway, query_tools, check_run, check_summary, prices=usage_prices
                ),
                lambda body: checked_profile(
                    app, body.modelId, body.deploymentFingerprint, native_tools=body.nativeTools
                ),
            )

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
    # P018 策展端点需要直接访问独立故障域与 per-call http_timeout 的客户端。
    app.state.model_gateway_client = legacy_gateway
    app.state.tool_client = tool_client
    app.state.tool_registry = tool_registry
    app.state.checkpoint_manager = checkpoint_manager
    app.state.runtime_service = runtime_service

    logger.info("lifespan_started version=%s", APP_VERSION)
    try:
        yield
    finally:
        if app.state.staff_query_loop is not None:
            await app.state.staff_query_loop.close()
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
    app.state.service_auth_verifier = verifier
    service_secret = os.environ.get("SERVICE_AUTH_KEY_ACTIVE", "").strip()
    previous_secret = os.environ.get("SERVICE_AUTH_KEY_PREVIOUS", "").strip()
    app.state.staff_deployment_key = deployment_key(
        os.environ.get("SERVICE_AUTH_KEY_ACTIVE", ""), previous_secret
    )
    app.state.staff_service_auth_configured = auth_verifier is not None or bool(
        service_secret and "dev-placeholder-key" not in (service_secret, previous_secret)
    )

    @app.exception_handler(DeploymentUnavailable)
    async def missing_deployment(_request: Request, _exc: DeploymentUnavailable) -> JSONResponse:
        return JSONResponse({"code": "MODEL_UNAVAILABLE"}, status_code=503)

    @app.exception_handler(DeploymentChanged)
    async def changed_deployment(_request: Request, _exc: DeploymentChanged) -> JSONResponse:
        return JSONResponse({"code": "DEPLOYMENT_CHANGED"}, status_code=409)

    @app.get("/livez", tags=["ops"])
    def livez() -> dict[str, str]:
        """Process liveness only."""
        return {"service": SERVICE_ID, "version": APP_VERSION, "status": "ok"}

    @app.get("/healthz", tags=["ops"])
    def healthz() -> JSONResponse:
        """Checkpoint storage readiness only (kept for existing callers)."""
        manager = getattr(app.state, "checkpoint_manager", None)
        ready = manager is not None and manager.is_ready()
        return JSONResponse(
            status_code=200 if ready else 503,
            content={"service": SERVICE_ID, "version": APP_VERSION,
                     "status": "ok" if ready else "unavailable"},
        )

    @app.get("/readyz", tags=["ops"])
    def readyz() -> JSONResponse:
        """Full readiness: Checkpoint storage plus local model configuration."""
        manager = getattr(app.state, "checkpoint_manager", None)
        checkpoint_ready = manager is not None and manager.is_ready()
        readiness = getattr(app.state, "model_readiness", None)
        if readiness is None:
            readiness = ModelReadiness(
                status="degraded",
                model=ReadinessModel(failureCode="READINESS_UNAVAILABLE"),
                checkedAt=datetime.now(UTC),
            )
        ready = checkpoint_ready and readiness.status == "ok"
        content = {
            "service": SERVICE_ID,
            "version": APP_VERSION,
            **readiness.model_dump(mode="json"),
            "status": "ok" if ready else "degraded",
            "checkpoint": "ok" if checkpoint_ready else "unavailable",
        }
        return JSONResponse(status_code=200 if ready else 503, content=content)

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
        knowledge_curation_router, dependencies=[Depends(require_service_auth(verifier))]
    )
    app.include_router(
        knowledge_sandbox_router, dependencies=[Depends(require_service_auth(verifier))]
    )
    app.include_router(staff_check_router, dependencies=[Depends(require_service_auth(verifier))])
    app.include_router(staff_advice_router, dependencies=[Depends(require_service_auth(verifier))])
    app.include_router(
        staff_query_loop_router, dependencies=[Depends(require_service_auth(verifier))]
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
