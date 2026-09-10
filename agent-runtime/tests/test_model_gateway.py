"""Model Gateway 异步客户端测试（mock 网关连通、超时、重试、DTO 解析）。"""

import json
import threading
import time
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
    "id": "chatcmpl-mock-1",
    "model": "mimo-v2.5",
    "choices": [
        {
            "message": {
                "role": "assistant",
                "content": '{"reply": "你好，这里是物业客服"}',
            },
            "finish_reason": "stop",
        }
    ],
    "usage": {"prompt_tokens": 12, "completion_tokens": 8},
}


def _request() -> StructuredRequest:
    return StructuredRequest(
        messages=[ModelMessage(role="user", content="请问物业费怎么交？")],
        response_format=ResponseFormat(type="json_object"),
    )


def _ok_handler(request: httpx.Request) -> httpx.Response:
    assert request.url.path.endswith("/chat/completions")
    assert request.headers["Authorization"] == "Bearer test-key"
    assert json.loads(request.content)["thinking"] == {"type": "disabled"}
    return httpx.Response(200, json=_MOCK_RESPONSE)


@pytest.mark.asyncio
async def test_chat_structured_hits_mock_gateway() -> None:
    async with httpx.AsyncClient(transport=httpx.MockTransport(_ok_handler)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.xiaomimimo.com/v1",
            api_key="test-key",
            model="mimo-v2.5",
        )
        resp = await gw.chat_structured(_request(), agent_run_id="test-run")
        assert "物业客服" in resp.content
        assert resp.finish_reason == "stop"
        assert resp.usage.prompt_tokens == 12
        assert resp.usage.completion_tokens == 8
        assert resp.id == "chatcmpl-mock-1"


@pytest.mark.asyncio
async def test_timeout_raises_model_gateway_error() -> None:
    class _SlowServer(BaseHTTPRequestHandler):
        def do_POST(self) -> None:
            time.sleep(0.5)
            self.send_response(200)
            self.end_headers()

        def log_message(self, format: str, *args: object) -> None:
            pass

    server = HTTPServer(("127.0.0.1", 0), _SlowServer)
    port = server.server_address[1]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        async with httpx.AsyncClient() as client:
            gw = ModelGatewayClient(
                client=client,
                base_url=f"http://127.0.0.1:{port}/v1",
                api_key="test-key",
                model="mimo-v2.5",
                timeout=0.05,
            )
            with pytest.raises(ModelGatewayError) as exc_info:
                await gw.chat_structured(_request(), agent_run_id="test-run")
            assert exc_info.value.category == ErrorCategory.TIMEOUT
    finally:
        server.shutdown()
        thread.join(timeout=5)


@pytest.mark.asyncio
async def test_retry_on_retryable_status_then_succeeds() -> None:
    calls: list[int] = []

    def flaky_handler(request: httpx.Request) -> httpx.Response:
        calls.append(1)
        if len(calls) < 3:
            return httpx.Response(503, text="unavailable")
        return httpx.Response(200, json=_MOCK_RESPONSE)

    async with httpx.AsyncClient(transport=httpx.MockTransport(flaky_handler)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.xiaomimimo.com/v1",
            api_key="test-key",
            model="mimo-v2.5",
            max_retries=2,
        )
        resp = await gw.chat_structured(_request(), agent_run_id="test-run")
        assert "物业客服" in resp.content
    assert len(calls) == 3


@pytest.mark.asyncio
async def test_per_call_retry_override_zero_does_not_retry() -> None:
    calls: list[int] = []

    def unavailable_handler(_: httpx.Request) -> httpx.Response:
        calls.append(1)
        return httpx.Response(503, text="unavailable")

    async with httpx.AsyncClient(transport=httpx.MockTransport(unavailable_handler)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.xiaomimimo.com/v1",
            api_key="test-key",
            model="mimo-v2.5",
            max_retries=2,
        )
        with pytest.raises(ModelGatewayError):
            await gw.chat_structured(
                _request(), agent_run_id="answer-after-tool", max_retries=0
            )

    assert len(calls) == 1


@pytest.mark.asyncio
async def test_retries_exhausted_raises() -> None:
    def always_fail(_: httpx.Request) -> httpx.Response:
        return httpx.Response(503, text="unavailable")

    async with httpx.AsyncClient(transport=httpx.MockTransport(always_fail)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.xiaomimimo.com/v1",
            api_key="test-key",
            model="mimo-v2.5",
            max_retries=1,
        )
        with pytest.raises(ModelGatewayError) as exc_info:
            await gw.chat_structured(_request(), agent_run_id="test-run")
        assert exc_info.value.category == ErrorCategory.PROVIDER_ERROR


@pytest.mark.asyncio
async def test_malformed_response_raises() -> None:
    def bad_handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"choices": []})

    async with httpx.AsyncClient(transport=httpx.MockTransport(bad_handler)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.xiaomimimo.com/v1",
            api_key="test-key",
            model="mimo-v2.5",
        )
        with pytest.raises(ModelGatewayError) as exc_info:
            await gw.chat_structured(_request(), agent_run_id="test-run")
        assert exc_info.value.category == ErrorCategory.INVALID_MODEL_OUTPUT


@pytest.mark.asyncio
async def test_rate_limit_rejects_when_bucket_empty() -> None:
    async with httpx.AsyncClient(transport=httpx.MockTransport(_ok_handler)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.xiaomimimo.com/v1",
            api_key="test-key",
            model="mimo-v2.5",
            rate_limit_capacity=1,
            rate_limit_refill=0.001,  # 几乎不补充
        )
        # 第一次成功
        await gw.chat_structured(_request(), agent_run_id="test-run")
        # 第二次应被限流
        with pytest.raises(ModelGatewayError) as exc_info:
            await gw.chat_structured(_request(), agent_run_id="test-run")
        assert exc_info.value.category == ErrorCategory.RATE_LIMITED


@pytest.mark.asyncio
async def test_circuit_breaker_opens_after_failures() -> None:
    def fail_handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(500, text="error")

    async with httpx.AsyncClient(transport=httpx.MockTransport(fail_handler)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.xiaomimimo.com/v1",
            api_key="test-key",
            model="mimo-v2.5",
            max_retries=0,
            circuit_failure_threshold=2,
        )
        # 两次失败触发熔断
        for _ in range(2):
            with pytest.raises(ModelGatewayError):
                await gw.chat_structured(_request(), agent_run_id="test-run")
        # 第三次应被熔断拒绝
        with pytest.raises(ModelGatewayError) as exc_info:
            await gw.chat_structured(_request(), agent_run_id="test-run")
        assert exc_info.value.category == ErrorCategory.CIRCUIT_OPEN
