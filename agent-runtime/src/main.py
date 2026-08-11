"""Agent Runtime FastAPI 应用入口。

服务边界：Python LangGraph Agent Runtime（ADR-003）。
本模块只组装应用与运维端点，业务能力按目录挂载（orchestrator/agents/model_gateway/tool_client/checkpoints）。
"""

from __future__ import annotations

import os

from fastapi import Depends, FastAPI

from service_auth.dependencies import require_service_auth
from service_auth.verifier import ServiceAuthVerifier

APP_VERSION = "0.1.0"
SERVICE_ID = "agent-runtime"


def create_app(auth_verifier: ServiceAuthVerifier | None = None) -> FastAPI:
    """创建 Agent Runtime 应用（工厂，便于测试注入与后续模块挂载）。

    认证密钥从环境变量注入（SERVICE_AUTH_KEY_ACTIVE 必填、SERVICE_AUTH_KEY_PREVIOUS
    可选），缺省时使用本地开发占位值，生产必须显式配置。
    """
    verifier = auth_verifier or ServiceAuthVerifier(
        active_secret=os.environ.get("SERVICE_AUTH_KEY_ACTIVE", "dev-placeholder-key"),
        previous_secret=os.environ.get("SERVICE_AUTH_KEY_PREVIOUS"),
    )
    app = FastAPI(
        title="Property Agent Runtime",
        version=APP_VERSION,
        docs_url="/docs",
        redoc_url=None,
    )

    @app.get("/healthz", tags=["ops"])
    def healthz() -> dict[str, str]:
        """存活与就绪探针：返回服务标识与版本，供 Nginx/编排系统检查。"""
        return {"service": SERVICE_ID, "version": APP_VERSION, "status": "ok"}

    @app.get(
        "/internal/healthz",
        tags=["internal"],
        dependencies=[Depends(require_service_auth(verifier))],
    )
    def internal_healthz() -> dict[str, str]:
        """内部服务认证验证端点（serviceAuth，ADR-013）：验签通过返回服务标识。"""
        return {"service": SERVICE_ID, "status": "ok"}

    return app


app = create_app()
