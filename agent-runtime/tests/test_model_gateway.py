"""Model Gateway 异步客户端测试（mock 网关连通、超时、重试、DTO 解析）。"""

import base64
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

import httpx
import pytest
from pydantic import ValidationError

from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.schemas import (
    MAX_INLINE_IMAGE_BYTES,
    ErrorCategory,
    InlineImage,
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

_PNG_BASE64 = (
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aNlkAAAAASUVORK5CYII="
)


def _request() -> StructuredRequest:
    return StructuredRequest(
        messages=[ModelMessage(role="user", content="请问物业费怎么交？")],
        response_format=ResponseFormat(type="json_object"),
    )


def _vision_request() -> StructuredRequest:
    return StructuredRequest(
        messages=[ModelMessage(role="user", content="根据合成图片分类，返回 JSON。")],
        images=(InlineImage(media_type="image/png", base64_data=_PNG_BASE64),),
    )


def _ok_handler(request: httpx.Request) -> httpx.Response:
    assert request.url.path.endswith("/chat/completions")
    assert request.headers["Authorization"] == "Bearer test-key"
    payload = json.loads(request.content)
    assert payload["thinking"] == {"type": "disabled"}
    assert payload["messages"] == [{"role": "user", "content": "请问物业费怎么交？"}]
    assert "images" not in payload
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
async def test_repair_vision_uses_the_bound_gateway_and_inline_user_content() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        assert str(request.url) == "https://gateway.example/v1/chat/completions"
        assert request.headers["Authorization"] == "Bearer test-key"
        payload = json.loads(request.content)
        assert payload["model"] == "deepseek-flash"
        assert payload["response_format"] == {"type": "json_object"}
        assert payload["messages"] == [{
            "role": "user",
            "content": [
                {"type": "text", "text": "根据合成图片分类，返回 JSON。"},
                {
                    "type": "image_url",
                    "image_url": {"url": f"data:image/png;base64,{_PNG_BASE64}", "detail": "low"},
                },
            ],
        }]
        assert "images" not in payload
        return httpx.Response(200, json=_MOCK_RESPONSE)

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        gateway = ModelGatewayClient(
            client, base_url="https://gateway.example/v1", api_key="test-key",
            model="deepseek-flash", repair_vision_enabled=True,
        )
        assert gateway.repair_vision_enabled
        request = _vision_request()
        assert "images" not in request.model_dump()
        assert _PNG_BASE64 not in repr(request)
        result = await gateway.chat_structured(request)
        assert "物业客服" in result.content


@pytest.mark.parametrize("enabled,model", [(False, "deepseek-flash"), (True, "deepseek-v4-pro")])
@pytest.mark.asyncio
async def test_images_are_rejected_before_network_without_capability(
    enabled: bool, model: str,
) -> None:
    def handler(_: httpx.Request) -> httpx.Response:
        pytest.fail("Image request must be rejected before outbound HTTP")

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        gateway = ModelGatewayClient(
            client, base_url="https://gateway.example/v1", api_key="test-key",
            model=model, repair_vision_enabled=enabled,
        )
        assert not gateway.repair_vision_enabled
        with pytest.raises(ModelGatewayError) as error:
            await gateway.chat_structured(_vision_request())
        assert error.value.category == ErrorCategory.INVALID_REQUEST


@pytest.mark.parametrize("status", [200, 307, 400])
@pytest.mark.asyncio
async def test_image_request_errors_hide_provider_body_and_do_not_follow_redirects(
    status: int, caplog: pytest.LogCaptureFixture,
) -> None:
    calls = []

    def handler(request: httpx.Request) -> httpx.Response:
        calls.append(str(request.url))
        return httpx.Response(
            status, text="upstream-request-echo " + request.content.decode(),
            headers={"Location": "https://redirect.example/chat/completions"},
        )

    async with httpx.AsyncClient(
        transport=httpx.MockTransport(handler), follow_redirects=True,
    ) as client:
        gateway = ModelGatewayClient(
            client, base_url="https://gateway.example/v1", api_key="test-key",
            model="deepseek-flash", repair_vision_enabled=True,
        )
        with pytest.raises(ModelGatewayError) as error:
            await gateway.chat_structured(_vision_request())
    assert calls == ["https://gateway.example/v1/chat/completions"]
    assert _PNG_BASE64 not in str(error.value)
    assert "upstream-request-echo" not in str(error.value)
    assert _PNG_BASE64 not in caplog.text


@pytest.mark.parametrize(
    "data",
    [
        "https://untrusted.example/photo.png",
        f"data:image/png;base64,{_PNG_BASE64}",
        base64.b64encode(b"plain text").decode("ascii"),
        base64.b64encode(bytes(MAX_INLINE_IMAGE_BYTES + 1)).decode("ascii"),
    ],
    ids=["remote-url", "data-url", "non-image", "oversize"],
)
def test_inline_image_validates_encoding_signature_and_size(data: str) -> None:
    with pytest.raises(ValidationError) as error:
        InlineImage(media_type="image/png", base64_data=data)
    assert data not in str(error.value)


def test_inline_image_rejects_type_mismatch_and_incompatible_messages() -> None:
    with pytest.raises(ValidationError, match="signature"):
        InlineImage(media_type="image/jpeg", base64_data=_PNG_BASE64)
    image = InlineImage(media_type="image/png", base64_data=_PNG_BASE64)
    with pytest.raises(ValidationError, match="one user message"):
        StructuredRequest(messages=[ModelMessage(role="system", content="test")], images=(image,))
    with pytest.raises(ValidationError, match="at most 2"):
        StructuredRequest(
            messages=[ModelMessage(role="user", content="test")], images=(image, image, image),
        )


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
