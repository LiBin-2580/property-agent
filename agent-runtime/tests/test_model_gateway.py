"""Model Gateway 异步客户端测试（mock 网关连通、超时、重试、DTO 解析）。"""

import json
import logging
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
    "model": "deepseek-flash",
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
    assert request.url.host == "api.deepseek.com"
    assert request.url.path.endswith("/chat/completions")
    assert request.headers["Authorization"] == "Bearer test-key"
    payload = json.loads(request.content)
    assert payload["model"] == "deepseek-flash"
    assert payload["thinking"] == {"type": "disabled"}
    return httpx.Response(200, json=_MOCK_RESPONSE)


@pytest.mark.asyncio
async def test_chat_structured_hits_mock_gateway() -> None:
    async with httpx.AsyncClient(transport=httpx.MockTransport(_ok_handler)) as client:
        gw = ModelGatewayClient(client=client, api_key="test-key")
        resp = await gw.chat_structured(_request(), agent_run_id="test-run")
        assert "物业客服" in resp.content
        assert resp.finish_reason == "stop"
        assert resp.usage.prompt_tokens == 12
        assert resp.usage.completion_tokens == 8
        assert resp.id == "chatcmpl-mock-1"


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("reason", "logged_reason"),
    [("stop", "stop"), ("synthetic-untrusted-finish-detail", None)],
)
async def test_observation_only_logs_known_finish_reasons(
    reason: str, logged_reason: str | None, caplog: pytest.LogCaptureFixture,
) -> None:
    caplog.set_level(logging.INFO, logger="model_gateway.observability")

    def reply(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={
            **_MOCK_RESPONSE,
            "choices": [{"message": {"content": "{}"}, "finish_reason": reason}],
        })

    async with httpx.AsyncClient(transport=httpx.MockTransport(reply)) as client:
        response = await ModelGatewayClient(client, api_key="synthetic-key").chat_structured(
            _request(),
        )

    assert response.finish_reason == reason
    observation = next(r for r in caplog.records if r.name == "model_gateway.observability")
    assert observation.finish_reason == logged_reason


@pytest.mark.asyncio
@pytest.mark.parametrize("api_key", [None, "", " \t"])
async def test_missing_key_fails_before_sending_http_request(api_key: str | None) -> None:
    def unexpected_request(_: httpx.Request) -> httpx.Response:
        pytest.fail("A request without a model gateway key must not reach the transport")

    async with httpx.AsyncClient(transport=httpx.MockTransport(unexpected_request)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.deepseek.com",
            api_key=api_key,
        )
        with pytest.raises(ModelGatewayError) as exc_info:
            await gw.chat_structured(_request())

    assert exc_info.value.category == ErrorCategory.AUTHENTICATION
    assert not exc_info.value.retryable


@pytest.mark.asyncio
@pytest.mark.parametrize("status", [401, 422])
async def test_upstream_error_records_status_without_response_body(status: int) -> None:
    def reject(_: httpx.Request) -> httpx.Response:
        return httpx.Response(status, json={"error": {"message": "synthetic-upstream-detail"}})

    async with httpx.AsyncClient(transport=httpx.MockTransport(reject)) as client:
        gateway = ModelGatewayClient(client=client, api_key="test-key")
        with pytest.raises(ModelGatewayError) as failure:
            await gateway.chat_structured(_request())

    assert failure.value.category == ErrorCategory.PROVIDER_ERROR
    assert not failure.value.retryable
    assert str(failure.value) == f"model_http_status_{status}"
    assert failure.value.status_code == status


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("exception_type", "category"),
    [
        (httpx.ConnectError, ErrorCategory.PROVIDER_ERROR),
        (httpx.ReadTimeout, ErrorCategory.TIMEOUT),
    ],
)
async def test_transport_failure_hides_untrusted_error_detail(
    exception_type: type[httpx.TransportError], category: ErrorCategory,
) -> None:
    def reject(request: httpx.Request) -> httpx.Response:
        raise exception_type("synthetic-transport-detail", request=request)

    async with httpx.AsyncClient(transport=httpx.MockTransport(reject)) as client:
        gateway = ModelGatewayClient(client=client, api_key="test-key")
        with pytest.raises(ModelGatewayError) as failure:
            await gateway.chat_structured(_request(), max_retries=0)

    assert failure.value.category == category
    assert failure.value.retryable
    assert "synthetic-transport-detail" not in str(failure.value)
    assert failure.value.__cause__ is None
    assert failure.value.__suppress_context__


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
                model="deepseek-flash",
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
            base_url="https://api.deepseek.com/v1",
            api_key="test-key",
            model="deepseek-flash",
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
            base_url="https://api.deepseek.com/v1",
            api_key="test-key",
            model="deepseek-flash",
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
            base_url="https://api.deepseek.com/v1",
            api_key="test-key",
            model="deepseek-flash",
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
            base_url="https://api.deepseek.com/v1",
            api_key="test-key",
            model="deepseek-flash",
        )
        with pytest.raises(ModelGatewayError) as exc_info:
            await gw.chat_structured(_request(), agent_run_id="test-run")
        assert exc_info.value.category == ErrorCategory.INVALID_MODEL_OUTPUT


@pytest.mark.asyncio
async def test_rate_limit_rejects_when_bucket_empty() -> None:
    async with httpx.AsyncClient(transport=httpx.MockTransport(_ok_handler)) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="https://api.deepseek.com/v1",
            api_key="test-key",
            model="deepseek-flash",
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
            base_url="https://api.deepseek.com/v1",
            api_key="test-key",
            model="deepseek-flash",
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
