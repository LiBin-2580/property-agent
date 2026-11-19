"""Model Gateway 异步客户端（System Design §13.1、Agent Spec §13）。

职责：统一模型出口——异步 HTTP、超时、重试（仅无副作用请求）、
限流/熔断、JSON mode 结构化输出、Schema 校验、观测与响应转内部 DTO。

审查修订第 8 条：配额 enforcement 由 RuntimeService/RunQuotaTracker 负责，
本客户端只负责单次请求的 timeout、max_tokens、usage 解析和错误分类。
"""

from __future__ import annotations

import json
import random
import time

import httpx

from model_gateway.observability import emit_call_observation
from model_gateway.policy import CircuitBreaker, TokenBucket
from model_gateway.schemas import (
    DEFAULT_MODEL,
    ChatCompletionResponse,
    ErrorCategory,
    ModelCallObservation,
    StructuredRequest,
    UsageInfo,
)
from model_gateway.settings import DEFAULT_BASE_URL, validated_endpoint

_DEFAULT_TIMEOUT_SECONDS = 15.0  # Agent Spec §5.1：单次请求超时 15 秒
_MAX_RETRIES = 1  # Agent Spec §5.1：仅无副作用请求重试 1 次
_JITTER_RANGE = (0.1, 0.3)
_CHAT_COMPLETIONS_PATH = "/chat/completions"


class ModelGatewayError(RuntimeError):
    """模型调用失败（超时、网络或供应商错误）。"""

    def __init__(
        self,
        category: ErrorCategory,
        message: str,
        *,
        retryable: bool = False,
        status_code: int | None = None,
    ) -> None:
        super().__init__(message)
        self.category = category
        self.retryable = retryable
        self.status_code = status_code


class ModelGatewayClient:
    """封装 OpenAI-compatible Chat Completions 的异步稳定客户端。

    审查修订第 5 条：限流/熔断使用纯 Python 实现（policy.py）。
    """

    def __init__(
        self,
        client: httpx.AsyncClient,
        *,
        base_url: str = DEFAULT_BASE_URL,
        api_key: str | None = None,
        model: str = DEFAULT_MODEL,
        timeout: float = _DEFAULT_TIMEOUT_SECONDS,
        max_retries: int = _MAX_RETRIES,
        rate_limit_capacity: int = 10,
        rate_limit_refill: float = 10.0,
        circuit_failure_threshold: int = 5,
        circuit_recovery_timeout: float = 30.0,
    ) -> None:
        validated_endpoint(base_url, model)
        self._client = client
        self._base_url = base_url.rstrip("/")
        self._api_key = api_key.strip() if api_key else None
        self._model = model
        self._timeout = timeout
        self._max_retries = max_retries
        self._bucket = TokenBucket(
            capacity=rate_limit_capacity,
            refill_rate=rate_limit_refill,
        )
        self._circuit = CircuitBreaker(
            failure_threshold=circuit_failure_threshold,
            recovery_timeout=circuit_recovery_timeout,
        )

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
        max_retries: int | None = None,
    ) -> ChatCompletionResponse:
        """执行一次结构化对话补全（JSON mode + Schema 校验）。

        重试仅在无副作用请求时允许；调用方可用 max_retries 缩小实例默认值，
        但不能扩大实例级上限。每次重试记录 attempt 和分类。
        """
        if max_retries is not None and max_retries < 0:
            raise ValueError("max_retries 不能小于 0")
        if not self._api_key:
            raise ModelGatewayError(ErrorCategory.AUTHENTICATION, "未配置模型网关 API 密钥")
        retry_limit = self._max_retries if max_retries is None else min(
            self._max_retries, max_retries
        )
        # 限流检查
        if not self._bucket.acquire():
            raise ModelGatewayError(
                ErrorCategory.RATE_LIMITED,
                "模型请求限流",
                retryable=True,
            )

        # 熔断检查
        if not self._circuit.allow_request():
            raise ModelGatewayError(
                ErrorCategory.CIRCUIT_OPEN,
                "模型熔断器打开",
                retryable=True,
            )

        attempt = 0
        last_error: ModelGatewayError | None = None
        start_time = time.monotonic()

        while attempt <= retry_limit:
            attempt += 1
            try:
                result = await self._chat_once(request, agent_run_id, attempt)
                self._circuit.record_success()
                latency_ms = int((time.monotonic() - start_time) * 1000)
                emit_call_observation(
                    ModelCallObservation(
                        agent_run_id=agent_run_id,
                        model=self._model,
                        prompt_version=request.prompt_version,
                        schema_version=request.schema_version,
                        prompt_tokens=result.usage.prompt_tokens,
                        completion_tokens=result.usage.completion_tokens,
                        latency_ms=latency_ms,
                        finish_reason=result.finish_reason,
                        attempt=attempt,
                    )
                )
                return result
            except ModelGatewayError as exc:
                last_error = exc
                self._circuit.record_failure()
                latency_ms = int((time.monotonic() - start_time) * 1000)
                emit_call_observation(
                    ModelCallObservation(
                        agent_run_id=agent_run_id,
                        model=self._model,
                        prompt_version=request.prompt_version,
                        schema_version=request.schema_version,
                        latency_ms=latency_ms,
                        error_category=exc.category,
                        attempt=attempt,
                    )
                )
                if not exc.retryable or attempt > retry_limit:
                    break
                await _async_jitter()

        assert last_error is not None
        raise last_error

    async def _chat_once(
        self,
        request: StructuredRequest,
        agent_run_id: str,
        attempt: int,
    ) -> ChatCompletionResponse:
        """单次模型请求。"""
        payload = request.model_dump(exclude_none=True)
        # Provider/model selection is an environment concern. Call sites build a
        # provider-neutral StructuredRequest whose schema default must not
        # override the configured gateway model.
        payload["model"] = self._model
        # Structured classifications and short replies use the non-thinking mode
        # to stay within the existing 15-second request budget.
        payload["thinking"] = {"type": "disabled"}
        # 确保 response_format 存在
        if "response_format" not in payload:
            payload["response_format"] = {"type": "json_object"}

        try:
            response = await self._client.post(
                self._base_url + _CHAT_COMPLETIONS_PATH,
                json=payload,
                headers={"Authorization": f"Bearer {self._api_key}"},
                timeout=self._timeout,
                follow_redirects=False,
            )
        except httpx.TimeoutException:
            raise ModelGatewayError(
                ErrorCategory.TIMEOUT,
                f"模型请求超时（{self._timeout}s）",
                retryable=True,
            ) from None
        except httpx.TransportError as exc:
            raise ModelGatewayError(
                ErrorCategory.PROVIDER_ERROR,
                f"model_transport_error:{type(exc).__name__}",
                retryable=True,
            ) from None

        if response.status_code == 429:
            raise ModelGatewayError(
                ErrorCategory.RATE_LIMITED,
                "模型返回 429 限流",
                retryable=True,
                status_code=response.status_code,
            )
        if response.status_code in {500, 502, 503, 504}:
            raise ModelGatewayError(
                ErrorCategory.PROVIDER_ERROR,
                f"模型返回 {response.status_code}",
                retryable=True,
                status_code=response.status_code,
            )
        if response.status_code != 200:
            raise ModelGatewayError(
                ErrorCategory.PROVIDER_ERROR,
                f"model_http_status_{response.status_code}",
                retryable=False,
                status_code=response.status_code,
            )

        try:
            raw = response.json()
        except (ValueError, RecursionError):
            raise ModelGatewayError(
                ErrorCategory.INVALID_MODEL_OUTPUT, "供应商响应不是有效 JSON",
            ) from None
        return _parse_and_validate(raw, request)


def _parse_and_validate(
    raw: object,
    request: StructuredRequest,
) -> ChatCompletionResponse:
    """解析供应商响应 + JSON Schema 校验（Agent Spec §3.3）。"""
    try:
        if not isinstance(raw, dict):
            raise ValueError("响应必须是 JSON 对象")
        choices = raw.get("choices")
        if not isinstance(choices, list) or not choices:
            raise ValueError("choices 缺失或为空")
        first = choices[0]
        if not isinstance(first, dict):
            raise ValueError("choices[0] 非对象")
        message = first.get("message")
        if not isinstance(message, dict):
            raise ValueError("message 缺失")
        content = message.get("content") or ""
        if not isinstance(content, str):
            raise ValueError("content 非字符串")

        # JSON mode：解析并校验 JSON
        if request.response_format.type == "json_object":
            try:
                json.loads(content)
            except (json.JSONDecodeError, RecursionError):
                raise ModelGatewayError(
                    ErrorCategory.INVALID_MODEL_OUTPUT, "模型输出非法 JSON",
                ) from None
            # TODO: M4-4b 用具体 Schema 校验 parsed；M4-4a 只验证 JSON 可解析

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
            usage=UsageInfo(
                prompt_tokens=prompt_tokens,
                completion_tokens=completion_tokens,
            ),
        )
    except (KeyError, TypeError, ValueError, RecursionError):
        raise ModelGatewayError(ErrorCategory.INVALID_MODEL_OUTPUT, "供应商响应格式非法") from None


async def _async_jitter() -> None:
    """异步抖动退避。"""
    import asyncio

    await asyncio.sleep(random.uniform(*_JITTER_RANGE))
