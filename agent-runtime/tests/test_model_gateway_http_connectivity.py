"""Model Gateway 真实 HTTP 连通验证（P002-M1-6，验证级别 mock）。

与 test_model_gateway.py（进程内 httpx.MockTransport）互补：本文件用本地
真实 TCP HTTPServer 模拟 OpenAI-compatible /chat/completions，验证
ModelGatewayClient 走真实网络栈的 HTTP 连通、鉴权头与 DTO 解析。

验证级别：mock 网关占位（Quality Spec 假设 1）；真实 MiMo 密钥联调延后 M4。
"""

import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import httpx
import pytest

from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.schemas import (
    ErrorCategory,
    ModelMessage,
    ResponseFormat,
    StructuredRequest,
)

_MOCK_RESPONSE = {
    "id": "chatcmpl-http-mock-1",
    "model": "mimo-v2.5",
    "choices": [
        {
            "message": {
                "role": "assistant",
                "content": '{"reply": "您好，物业费线上缴纳相关问题可以帮您查询。"}',
            },
            "finish_reason": "stop",
        }
    ],
    "usage": {"prompt_tokens": 10, "completion_tokens": 14},
}


class _MockMiMoHandler(BaseHTTPRequestHandler):
    """模拟 OpenAI-compatible Chat Completions 端点（POST /v1/chat/completions）。"""

    auth_header: str = "Bearer test-key"
    protocol_version = "HTTP/1.1"

    def _close_after(self, status: int) -> None:
        self.send_response(status)
        self.send_header("Connection", "close")
        self.end_headers()

    def do_POST(self) -> None:
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if not self.path.endswith("/chat/completions"):
            self._close_after(404)
            return
        if self.headers.get("Authorization") != self.auth_header:
            self._close_after(401)
            self.wfile.write(b'{"error":"unauthorized"}')
            return
        if b"messages" not in body:
            self._close_after(400)
            return

        payload = json.dumps(_MOCK_RESPONSE, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, format: str, *args: object) -> None:
        pass


class _Server:
    """起停本地 mock 服务，暴露 base_url。"""

    def __enter__(self) -> str:
        self._server = HTTPServer(("127.0.0.1", 0), _MockMiMoHandler)
        self._thread = threading.Thread(target=self._server.serve_forever, daemon=True)
        self._thread.start()
        port = self._server.server_address[1]
        return f"http://127.0.0.1:{port}/v1"

    def __exit__(self, *exc: object) -> None:
        self._server.shutdown()
        self._thread.join(timeout=5)
        self._server.server_close()


def _request() -> StructuredRequest:
    return StructuredRequest(
        messages=[ModelMessage(role="user", content="物业费怎么交？")],
        response_format=ResponseFormat(type="json_object"),
    )


@pytest.mark.asyncio
async def test_real_http_connectivity_to_mock_gateway() -> None:
    """真实 HTTP 回环连通：成功路径返回正确 DTO。"""
    with _Server() as base_url:
        async with httpx.AsyncClient() as client:
            gw = ModelGatewayClient(
                client=client,
                base_url=base_url,
                api_key="test-key",
                model="mimo-v2.5",
            )
            resp = await gw.chat_structured(_request(), agent_run_id="test-run")

    assert resp.id == "chatcmpl-http-mock-1"
    assert resp.model == "mimo-v2.5"
    assert "物业费" in resp.content
    assert resp.finish_reason == "stop"
    assert resp.usage.prompt_tokens == 10
    assert resp.usage.completion_tokens == 14


@pytest.mark.asyncio
async def test_real_http_connectivity_rejects_bad_key() -> None:
    """真实 HTTP 回环连通：错误密钥返回 401 并抛 ModelGatewayError。"""
    with _Server() as base_url:
        async with httpx.AsyncClient() as client:
            gw = ModelGatewayClient(
                client=client,
                base_url=base_url,
                api_key="wrong-key",
                model="mimo-v2.5",
            )
            with pytest.raises(ModelGatewayError) as exc_info:
                await gw.chat_structured(_request(), agent_run_id="test-run")
            assert exc_info.value.category == ErrorCategory.PROVIDER_ERROR
