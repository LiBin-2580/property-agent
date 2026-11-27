"""Java Tool API 异步 HTTP 客户端（步骤 3）。

审查修订第 3 条：tool_client 不自动重试 SERVICE_UNAVAILABLE，
只返回结构化错误；Runtime/Orchestrator 作为唯一重试决策层。
"""

from __future__ import annotations

import json
from typing import Any

import httpx

from service_auth.signing import sign_headers
from tool_client.errors import ToolClientError, ToolErrorCode, map_http_error


class ToolClient:
    """Java Agent Tool API 异步 HTTP 封装。

    - 共享 httpx.AsyncClient（lifespan 注入）
    - serviceAuth 签名（body hash 与实际发送字节一致）
    - X-Agent-Run-Id 追踪
    - 5 秒超时
    - 错误映射为稳定 ToolClientError
    """

    def __init__(
        self,
        client: httpx.AsyncClient,
        *,
        base_url: str,
        service_id: str,
        secret: str,
        timeout: float = 5.0,
    ) -> None:
        self._client = client
        self._base_url = base_url.rstrip("/")
        self._service_id = service_id
        self._secret = secret
        self._timeout = timeout

    async def call(
        self,
        method: str,
        path: str,
        body: dict[str, Any] | None = None,
        *,
        agent_run_id: str = "",
        idempotency_key: str | None = None,
    ) -> dict[str, Any]:
        """调用 Java Tool API，返回响应 JSON。

        Args:
            method: HTTP 方法（GET/POST）
            path: 请求路径（如 /internal/agent-tools/query-context）
            body: 请求体（可空）
            agent_run_id: Agent Run ID（X-Agent-Run-Id）
            idempotency_key: 幂等键（写工具必填）

        Returns:
            响应 JSON

        Raises:
            ToolClientError: 调用失败的结构化错误
        """
        url = self._base_url + path
        body_bytes = json.dumps(body, ensure_ascii=False).encode("utf-8") if body else b""

        # serviceAuth 签名（body hash 必须与实际发送字节一致）
        auth_headers = sign_headers(
            method=method.upper(),
            path=path,
            body=body_bytes,
            service_id=self._service_id,
            secret=self._secret,
        )

        headers: dict[str, str] = {
            **auth_headers,
            "Content-Type": "application/json",
            "X-Agent-Run-Id": agent_run_id,
        }
        if idempotency_key:
            headers["Idempotency-Key"] = idempotency_key

        try:
            if method.upper() == "GET":
                response = await self._client.get(url, headers=headers, timeout=self._timeout)
            else:
                response = await self._client.post(
                    url, content=body_bytes, headers=headers, timeout=self._timeout
                )
        except httpx.TimeoutException as exc:
            raise ToolClientError(
                ToolErrorCode.SERVICE_UNAVAILABLE,
                "Java Tool API 请求超时",
                status_code=408,
                retryable=True,
            ) from exc
        except httpx.TransportError as exc:
            raise ToolClientError(
                ToolErrorCode.SERVICE_UNAVAILABLE,
                f"Java Tool API 网络错误：{exc}",
                retryable=True,
            ) from exc

        if response.status_code == 200 or response.status_code == 201:
            try:
                result: dict[str, Any] = response.json()
                return result
            except Exception as exc:
                raise ToolClientError(
                    ToolErrorCode.UNKNOWN,
                    f"响应 JSON 解析失败：{exc}",
                    status_code=response.status_code,
                ) from exc

        # 错误映射（ProblemDetail 的稳定 code 优先于 detail 文案）
        detail = ""
        problem_code: str | None = None
        try:
            error_body = response.json()
            if isinstance(error_body, dict):
                detail = str(error_body.get("detail", "") or error_body.get("message", "") or "")
                raw_code = error_body.get("code")
                problem_code = raw_code if isinstance(raw_code, str) else None
        except Exception:
            detail = response.text[:200]

        raise map_http_error(response.status_code, detail, problem_code)
