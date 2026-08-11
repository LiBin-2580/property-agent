"""Model Gateway 最小客户端测试（mock 网关连通、超时、重试、DTO 解析）。"""

import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

import httpx
import pytest

from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.schemas import ChatCompletionRequest, ModelMessage

_MOCK_RESPONSE = {
    "id": "chatcmpl-mock-1",
    "model": "mimo-v2.5",
    "choices": [
        {
            "message": {"role": "assistant", "content": "你好，这里是物业客服"},
            "finish_reason": "stop",
        }
    ],
    "usage": {"prompt_tokens": 12, "completion_tokens": 8},
}


def _request() -> ChatCompletionRequest:
    return ChatCompletionRequest(
        messages=[ModelMessage(role="user", content="请问物业费怎么交？")]
    )


def _ok_handler(request: httpx.Request) -> httpx.Response:
    assert request.url.path.endswith("/chat/completions")
    assert request.headers["Authorization"] == "Bearer test-key"
    assert "messages" in request.read().decode()
    return httpx.Response(200, json=_MOCK_RESPONSE)


def test_chat_hits_mock_gateway_and_parses_dto() -> None:
    client = ModelGatewayClient(
        base_url="https://api.xiaomimimo.com/v1",
        api_key="test-key",
        model="mimo-v2.5",
        transport=httpx.MockTransport(_ok_handler),
    )
    resp = client.chat(_request())
    assert resp.content == "你好，这里是物业客服"
    assert resp.finish_reason == "stop"
    assert resp.usage.prompt_tokens == 12
    assert resp.usage.completion_tokens == 8
    assert resp.id == "chatcmpl-mock-1"


def test_timeout_raises_model_gateway_error() -> None:
    class _SlowServer(BaseHTTPRequestHandler):
        def do_POST(self) -> None:  # noqa: N802（http.server 协议方法名）
            time.sleep(0.5)
            self.send_response(200)
            self.end_headers()

        def log_message(self, format: str, *args: object) -> None:  # noqa: A002（基类签名）
            pass

    server = HTTPServer(("127.0.0.1", 0), _SlowServer)
    port = server.server_address[1]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        client = ModelGatewayClient(
            base_url=f"http://127.0.0.1:{port}/v1",
            api_key="test-key",
            model="mimo-v2.5",
            timeout=0.05,
        )
        with pytest.raises(ModelGatewayError, match="超时"):
            client.chat(_request())
    finally:
        server.shutdown()
        thread.join(timeout=5)


def test_retry_on_retryable_status_then_succeeds() -> None:
    calls: list[int] = []

    def flaky_handler(request: httpx.Request) -> httpx.Response:
        calls.append(1)
        if len(calls) < 3:
            return httpx.Response(503, text="unavailable")
        return httpx.Response(200, json=_MOCK_RESPONSE)

    client = ModelGatewayClient(
        base_url="https://api.xiaomimimo.com/v1",
        api_key="test-key",
        model="mimo-v2.5",
        max_retries=2,
        transport=httpx.MockTransport(flaky_handler),
    )
    resp = client.chat(_request())
    assert resp.content == "你好，这里是物业客服"
    assert len(calls) == 3


def test_retries_exhausted_raises() -> None:
    def always_fail(_: httpx.Request) -> httpx.Response:
        return httpx.Response(503, text="unavailable")

    client = ModelGatewayClient(
        base_url="https://api.xiaomimimo.com/v1",
        api_key="test-key",
        model="mimo-v2.5",
        max_retries=1,
        transport=httpx.MockTransport(always_fail),
    )
    with pytest.raises(ModelGatewayError, match="可重试状态码"):
        client.chat(_request())


def test_malformed_response_raises() -> None:
    def bad_handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"choices": []})

    client = ModelGatewayClient(
        base_url="https://api.xiaomimimo.com/v1",
        api_key="test-key",
        model="mimo-v2.5",
        transport=httpx.MockTransport(bad_handler),
    )
    with pytest.raises(ModelGatewayError, match="格式非法"):
        client.chat(_request())
