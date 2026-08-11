"""Model Gateway 最小客户端（System Design §13.1、Agent Spec §13）。

职责：统一模型出口——超时、重试（仅无副作用请求）、观测与响应转内部 DTO。
M1 只实现非流式 Chat Completions；限流/熔断/结构化输出在 M4 扩展。
"""

from __future__ import annotations

import random
import time
from typing import Any

import httpx

from model_gateway.schemas import (
    ChatCompletionRequest,
    ChatCompletionResponse,
    UsageInfo,
)

_DEFAULT_TIMEOUT_SECONDS = 15.0  # Agent Spec §13：单次请求超时 15 秒（已确认）
_MAX_RETRIES = 1  # Agent Spec §13：仅无副作用请求重试 1 次，带抖动
_JITTER_RANGE = (0.1, 0.3)
_CHAT_COMPLETIONS_PATH = "/chat/completions"
_RETRYABLE_STATUS_CODES = {429, 500, 502, 503, 504}


class ModelGatewayError(RuntimeError):
    """模型调用失败（超时、网络或供应商错误）。"""


class ModelGatewayClient:
    """封装 OpenAI-compatible Chat Completions 的稳定客户端。"""

    def __init__(
        self,
        base_url: str,
        api_key: str,
        model: str,
        *,
        timeout: float = _DEFAULT_TIMEOUT_SECONDS,
        max_retries: int = _MAX_RETRIES,
        transport: httpx.BaseTransport | None = None,
    ) -> None:
        self._base_url = base_url.rstrip("/")
        self._api_key = api_key
        self._model = model
        self._timeout = timeout
        self._max_retries = max_retries
        self._transport = transport

    def chat(
        self,
        request: ChatCompletionRequest,
        *,
        retries: int | None = None,
    ) -> ChatCompletionResponse:
        """执行一次非流式对话补全；失败抛 ModelGatewayError。

        重试仅在请求未产生任何副作用时允许（Agent Spec §13）：chat completion
        为只读请求，可重试；若未来扩展有副作用的调用，须另设不可重试通道。
        """
        max_retries = self._max_retries if retries is None else retries
        attempt = 0
        last_error: ModelGatewayError | None = None
        while attempt <= max_retries:
            try:
                return self._chat_once(request)
            except ModelGatewayError as exc:
                last_error = exc
                if attempt >= max_retries:
                    break
                time.sleep(random.uniform(*_JITTER_RANGE))
                attempt += 1
        assert last_error is not None
        raise last_error

    def _chat_once(self, request: ChatCompletionRequest) -> ChatCompletionResponse:
        payload = request.model_dump()
        try:
            response = self._client.post(
                self._base_url + _CHAT_COMPLETIONS_PATH,
                json=payload,
                headers={"Authorization": f"Bearer {self._api_key}"},
            )
        except httpx.TimeoutException as exc:
            raise ModelGatewayError(f"模型请求超时（{self._timeout}s）") from exc
        except httpx.TransportError as exc:
            raise ModelGatewayError(f"模型网络错误：{exc}") from exc

        if response.status_code in _RETRYABLE_STATUS_CODES:
            raise ModelGatewayError(
                f"模型返回可重试状态码 {response.status_code}"
            )
        if response.status_code != 200:
            raise ModelGatewayError(
                f"模型返回非预期状态码 {response.status_code}"
            )
        return _parse_chat_response(response.json())

    @property
    def _client(self) -> httpx.Client:
        """按需创建连接（transport 注入用于测试 mock 网关）。"""
        return httpx.Client(timeout=self._timeout, transport=self._transport)


def _parse_chat_response(raw: dict[str, Any]) -> ChatCompletionResponse:
    """把供应商 JSON 解析为内部稳定 DTO；格式异常抛 ModelGatewayError。"""
    try:
        choices = raw["choices"]
        assert isinstance(choices, list) and choices, "choices 缺失或为空"
        first = choices[0]
        assert isinstance(first, dict)
        message = first.get("message")
        assert isinstance(message, dict)
        content = message.get("content") or ""
        assert isinstance(content, str)
        finish_reason_raw = first.get("finish_reason")
        finish_reason = finish_reason_raw if isinstance(finish_reason_raw, str) else None

        usage_raw = raw.get("usage")
        prompt_tokens = 0
        completion_tokens = 0
        if isinstance(usage_raw, dict):
            prompt_tokens = usage_raw.get("prompt_tokens", 0)
            completion_tokens = usage_raw.get("completion_tokens", 0)
            if not isinstance(prompt_tokens, int) or not isinstance(completion_tokens, int):
                raise TypeError("usage token 字段类型非法")
        return ChatCompletionResponse(
            id=str(raw.get("id", "")),
            model=str(raw.get("model", "")),
            content=content,
            finish_reason=finish_reason,
            usage=UsageInfo(prompt_tokens=prompt_tokens, completion_tokens=completion_tokens),
        )
    except (KeyError, TypeError, AssertionError) as exc:
        raise ModelGatewayError(f"供应商响应格式非法：{exc}") from exc
