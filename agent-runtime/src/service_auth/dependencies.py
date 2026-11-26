"""serviceAuth FastAPI 依赖（认证失败统一 401 UNAUTHENTICATED + 安全审计）。

ADR-013 第 4 条：认证失败统一 401 code=UNAUTHENTICATED 并写安全审计
（NFR-SEC-002）；不泄露内部细节。M1 审计为结构化日志，落库在后续里程碑。
"""

from __future__ import annotations

import logging
from collections.abc import Awaitable, Callable

from fastapi import HTTPException, Request, status

from service_auth.verifier import ServiceAuthError, ServiceAuthVerifier

_AUDIT_LOGGER = logging.getLogger("security.audit")

# 契约（ADR-013 / API Contract securitySchemes.serviceAuth）：认证失败统一
# 401 code=UNAUTHENTICATED，不泄露内部细节。
UNAUTHENTICATED_BODY = {"code": "UNAUTHENTICATED"}


def require_service_auth(
    verifier: ServiceAuthVerifier,
) -> Callable[[Request], Awaitable[None]]:
    """构造受保护端点的依赖函数：验签失败抛 401，成功原样返回。"""

    async def _check(request: Request) -> None:
        body = await request.body()
        headers = {k: v for k, v in request.headers.items()}
        try:
            request.state.verified_service_request = verifier.verify(
                method=request.method,
                path=request.url.path,
                body=body,
                headers=headers,
            )
        except ServiceAuthError as exc:
            # 审计只记分类原因与服务标识，不记密钥、Nonce、签名与 Body。
            _AUDIT_LOGGER.warning(
                "service_auth_rejected service=%s reason=%s path=%s",
                headers.get("x-service-id", "unknown"),
                exc.reason,
                request.url.path,
            )
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail=UNAUTHENTICATED_BODY,
            ) from exc

    return _check
