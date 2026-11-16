"""Model Gateway HTTP 连通验证（自包含 mock fixture，无外部依赖）。

使用 httpx.MockTransport 模拟 OpenAI-compatible /chat/completions，
验证 ModelGatewayClient 走 HTTP 栈的连通、鉴权头与 DTO 解析。
"""

import json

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
    "model": "deepseek-flash",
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


def _mock_handler(request: httpx.Request) -> httpx.Response:
    """自包含 mock：模拟 OpenAI-compatible Chat Completions 端点。"""
    if not request.url.path.endswith("/chat/completions"):
        return httpx.Response(404, json={"error": "not found"})
    auth = request.headers.get("authorization", "")
    if auth != "Bearer test-key":
        return httpx.Response(401, json={"error": "unauthorized"})
    body = json.loads(request.content)
    if "messages" not in body:
        return httpx.Response(400, json={"error": "missing messages"})
    if body.get("model") != "configured-model":
        return httpx.Response(400, json={"error": "wrong model"})
    return httpx.Response(200, json=_MOCK_RESPONSE)


def _request() -> StructuredRequest:
    return StructuredRequest(
        messages=[ModelMessage(role="user", content="物业费怎么交？")],
        response_format=ResponseFormat(type="json_object"),
    )


@pytest.mark.asyncio
async def test_http_connectivity_success() -> None:
    """HTTP mock 连通：成功路径返回正确 DTO。"""
    transport = httpx.MockTransport(_mock_handler)
    async with httpx.AsyncClient(transport=transport) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="http://mock.local/v1",
            api_key="test-key",
            model="configured-model",
        )
        resp = await gw.chat_structured(_request(), agent_run_id="test-run")

    assert resp.id == "chatcmpl-http-mock-1"
    assert resp.model == "deepseek-flash"
    assert "物业费" in resp.content
    assert resp.finish_reason == "stop"
    assert resp.usage.prompt_tokens == 10
    assert resp.usage.completion_tokens == 14


@pytest.mark.asyncio
async def test_http_connectivity_rejects_bad_key() -> None:
    """HTTP mock 连通：错误密钥返回 401 并抛 ModelGatewayError。"""
    transport = httpx.MockTransport(_mock_handler)
    async with httpx.AsyncClient(transport=transport) as client:
        gw = ModelGatewayClient(
            client=client,
            base_url="http://mock.local/v1",
            api_key="wrong-key",
            model="deepseek-flash",
        )
        with pytest.raises(ModelGatewayError) as exc_info:
            await gw.chat_structured(_request(), agent_run_id="test-run")
        assert exc_info.value.category == ErrorCategory.PROVIDER_ERROR
