"""Model Gateway 异步客户端（System Design §13.1、Agent Spec §13）。

职责：统一模型出口——异步 HTTP、超时、重试（仅无副作用请求）、
限流/熔断、JSON mode 结构化输出、Schema 校验、观测与响应转内部 DTO。

审查修订第 8 条：配额 enforcement 由 RuntimeService/RunQuotaTracker 负责，
本客户端只负责单次请求的 timeout、max_tokens、usage 解析和错误分类。
"""

from __future__ import annotations

import asyncio
import json
import random
import time
from collections.abc import Callable
from dataclasses import dataclass
from functools import partial
from typing import Protocol

import httpx

from model_gateway.contracts import Completion
from model_gateway.observability import emit_call_observation
from model_gateway.policy import CircuitBreaker, CircuitState, TokenBucket
from model_gateway.schemas import (
    ChatCompletionResponse,
    ErrorCategory,
    ModelCallObservation,
    StructuredRequest,
    UsageInfo,
)
from model_gateway.settings import ModelGatewaySettings, validated_endpoint

_DEFAULT_TIMEOUT_SECONDS = 15.0  # Agent Spec §5.1：单次请求超时 15 秒
CURATION_HTTP_TIMEOUT_SECONDS = 60.0  # P018 §6.3：策展单次 HTTP 上限
_MAX_RETRIES = 1  # Agent Spec §5.1：仅无副作用请求重试 1 次
_JITTER_RANGE = (0.1, 0.3)
_CHAT_COMPLETIONS_PATH = "/chat/completions"


def _reported_usage(value: object) -> int | None:
    return value if type(value) is int and 0 <= value <= 2147483647 else None


def _completion_metrics(raw: object) -> tuple[int | None, int | None, str | None]:
    """Extract provider-reported metrics even if its answer failed domain decoding."""
    if not isinstance(raw, dict):
        return None, None, None
    usage = raw.get("usage")
    choices = raw.get("choices")
    reason = None
    if isinstance(choices, list) and len(choices) == 1 and isinstance(choices[0], dict):
        candidate = choices[0].get("finish_reason")
        if type(candidate) is str and candidate in (
            "stop", "length", "content_filter", "tool_calls",
        ):
            reason = candidate
    if not isinstance(usage, dict):
        return None, None, reason
    return (
        _reported_usage(usage.get("prompt_tokens")),
        _reported_usage(usage.get("completion_tokens")),
        reason,
    )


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


class StructuredGateway(Protocol):
    """Compatible business-graph surface during rollout and rollback."""

    @property
    def repair_vision_enabled(self) -> bool: ...

    async def chat_structured(
        self, request: StructuredRequest, *, agent_run_id: str = "",
        max_retries: int | None = None, attempt_timeout: float | None = None,
    ) -> ChatCompletionResponse: ...


@dataclass(frozen=True, slots=True)
class CurationPolicy:
    """P018 策展独立故障域：自己的令牌桶与熔断器，绝不共享在线策略。"""

    bucket: TokenBucket
    circuit: CircuitBreaker


class ModelGatewayClient:
    """封装 OpenAI-compatible Chat Completions 的异步稳定客户端。

    审查修订第 5 条：限流/熔断使用纯 Python 实现（policy.py）。
    """

    def __init__(
        self,
        client: httpx.AsyncClient,
        *,
        base_url: str | None = None,
        api_key: str | None = None,
        model: str | None = None,
        timeout: float = _DEFAULT_TIMEOUT_SECONDS,
        max_retries: int = _MAX_RETRIES,
        rate_limit_capacity: int = 10,
        rate_limit_refill: float = 10.0,
        curation_rate_limit_capacity: int = 2,
        curation_rate_limit_refill: float = 1.0,
        circuit_failure_threshold: int = 5,
        circuit_recovery_timeout: float = 30.0,
        repair_vision_enabled: bool = False,
    ) -> None:
        resolved_base_url = base_url
        resolved_model = model
        if resolved_base_url is None or resolved_model is None:
            settings = ModelGatewaySettings.from_env()
            resolved_base_url = resolved_base_url or settings.base_url
            resolved_model = resolved_model or settings.model
        validated_endpoint(resolved_base_url, resolved_model)
        self._client = client
        self._base_url = resolved_base_url.rstrip("/")
        self._api_key = api_key.strip() if api_key else None
        self._model = resolved_model
        self._repair_vision_enabled = (
            repair_vision_enabled is True and resolved_model == "deepseek-flash"
        )
        self._timeout = timeout
        self._max_retries = max_retries

        self._new_circuit = partial(
            CircuitBreaker,
            failure_threshold=circuit_failure_threshold,
            recovery_timeout=circuit_recovery_timeout,
        )
        self._business_policy = (
            TokenBucket(capacity=rate_limit_capacity, refill_rate=rate_limit_refill),
            self._new_circuit(),
        )
        self._assistant_bucket = TokenBucket(
            capacity=rate_limit_capacity, refill_rate=rate_limit_refill,
        )
        # P018 策展故障域：与 _business_policy、_assistant_bucket 完全隔离。
        self._curation_bucket = TokenBucket(
            capacity=curation_rate_limit_capacity, refill_rate=curation_rate_limit_refill,
        )
        self._curation_circuit = self._new_circuit()

    def new_assistant_model_policy(self) -> tuple[TokenBucket, CircuitBreaker]:
        """Each configured staff model gets its own circuit and shares the staff rate limit."""
        return self._assistant_bucket, self._new_circuit()

    @property
    def deployed_model(self) -> str:
        return self._model

    @property
    def business_policy(self) -> tuple[TokenBucket, CircuitBreaker]:
        return self._business_policy

    @property
    def curation_policy(self) -> CurationPolicy:
        return CurationPolicy(self._curation_bucket, self._curation_circuit)

    @property
    def repair_vision_enabled(self) -> bool:
        return self._repair_vision_enabled

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
        max_retries: int | None = None,
        attempt_timeout: float | None = None,
    ) -> ChatCompletionResponse:
        """执行一次结构化对话补全（JSON mode + Schema 校验）。

        重试仅在无副作用请求时允许；调用方可用 max_retries 缩小实例默认值，
        但不能扩大实例级上限。每次重试记录 attempt 和分类。
        attempt_timeout 覆盖单次尝试的墙钟上限（P018 wiki_navigate 固定 8s），
        输入不合法时不发起 HTTP 请求。
        """
        if attempt_timeout is not None and attempt_timeout <= 0:
            raise ValueError("attempt_timeout 必须大于 0")
        return await self.send_prepared(
            self._structured_payload(request),
            lambda raw: parse_structured_response(raw, request),
            model_id=self._model, model_config_revision=None, agent_run_id=agent_run_id,
            policy=self._business_policy,
            prompt_version=request.prompt_version, schema_version=request.schema_version,
            max_retries=max_retries, attempt_timeout=attempt_timeout,
        )

    async def chat_curation(
        self,
        request: StructuredRequest,
        *,
        max_retries: int = 0,
        http_timeout: float = CURATION_HTTP_TIMEOUT_SECONDS,
    ) -> ChatCompletionResponse:
        """P018 策展通道：独立令牌桶/熔断与受策略约束的 60s HTTP 超时。"""
        return await self.send_prepared(
            self._structured_payload(request),
            lambda raw: parse_structured_response(raw, request),
            model_id=self._model, model_config_revision=None, agent_run_id="",
            policy=self.curation_policy,
            prompt_version=request.prompt_version, schema_version=request.schema_version,
            max_retries=max_retries, http_timeout=http_timeout,
        )

    def _structured_payload(self, request: StructuredRequest) -> bytes:
        payload = request.model_dump(exclude_none=True)
        if request.images:
            if not self.repair_vision_enabled:
                raise ModelGatewayError(
                    ErrorCategory.INVALID_REQUEST, "Repair vision is not enabled",
                )
            parts: list[dict[str, object]] = [
                {"type": "text", "text": request.messages[-1].content},
            ]
            parts.extend(
                {"type": "image_url", "image_url": {
                    "url": f"data:{image.media_type};base64,{image.base64_data}", "detail": "low",
                }}
                for image in request.images
            )
            payload["messages"][-1] = {"role": "user", "content": parts}
        payload["model"] = self._model
        payload["thinking"] = {"type": "disabled"}
        return json.dumps(payload, ensure_ascii=False, allow_nan=False).encode()

    async def send_prepared[T: (Completion, ChatCompletionResponse)](
        self, content: bytes, parse: Callable[[object], T], *,
        model_id: str, model_config_revision: int | None, agent_run_id: str,
        policy: tuple[TokenBucket, CircuitBreaker] | CurationPolicy,
        prompt_version: str = "", schema_version: str = "", max_retries: int | None = 0,
        reserved_capacity: int = 0, attempt_timeout: float | None = None,
        http_timeout: float | None = None,
    ) -> T:
        """Send already serialized bytes. The transport never substitutes a model."""
        if max_retries is not None and max_retries < 0:
            raise ValueError("max_retries 不能小于 0")
        if not self._api_key:
            raise ModelGatewayError(ErrorCategory.AUTHENTICATION, "未配置模型网关 API 密钥")
        retry_limit = self._max_retries if max_retries is None else min(
            self._max_retries, max_retries
        )
        if isinstance(policy, CurationPolicy):
            bucket, circuit = policy.bucket, policy.circuit
            http_timeout_ceiling = CURATION_HTTP_TIMEOUT_SECONDS
        else:
            bucket, circuit = policy
            http_timeout_ceiling = _DEFAULT_TIMEOUT_SECONDS
        if http_timeout is not None and not 0 < http_timeout <= http_timeout_ceiling:
            raise ValueError("http_timeout 超出当前模型策略允许上限")
        if reserved_capacity and circuit.state == CircuitState.OPEN:
            raise ModelGatewayError(
                ErrorCategory.CIRCUIT_OPEN, "模型熔断器打开", retryable=True,
            )
        # 限流检查
        admitted = (
            bucket.acquire(reserve=reserved_capacity) if reserved_capacity else bucket.acquire()
        )
        if not admitted:
            raise ModelGatewayError(
                ErrorCategory.RATE_LIMITED,
                "模型请求限流",
                retryable=True,
            )

        # 熔断检查
        if not circuit.allow_request():
            raise ModelGatewayError(
                ErrorCategory.CIRCUIT_OPEN,
                "模型熔断器打开",
                retryable=True,
            )

        attempt = 0
        last_error: ModelGatewayError | None = None
        while attempt <= retry_limit:
            attempt += 1
            start_time = time.monotonic()
            result: T | None = None
            raw: object = None
            error_category = None
            try:
                async with asyncio.timeout(attempt_timeout):
                    raw = (
                        await self._post(content)
                        if http_timeout is None
                        else await self._post(content, http_timeout=http_timeout)
                    )
                result = parse(raw)
                circuit.record_success()
                return result
            except (ModelGatewayError, TimeoutError) as exc:
                last_error = (
                    exc if isinstance(exc, ModelGatewayError)
                    else ModelGatewayError(ErrorCategory.TIMEOUT, "辅助模型请求超时")
                )
                error_category = last_error.category
                circuit.record_failure()
                if not last_error.retryable or attempt > retry_limit:
                    break
            finally:
                input_tokens: int | None
                output_tokens: int | None
                finish_reason: str | None
                if isinstance(result, ChatCompletionResponse):
                    input_tokens = result.usage.prompt_tokens
                    output_tokens = result.usage.completion_tokens
                    finish_reason = result.finish_reason
                elif isinstance(result, Completion):
                    input_tokens = _reported_usage(result.usage.prompt_tokens)
                    output_tokens = _reported_usage(result.usage.completion_tokens)
                    finish_reason = result.finish_reason
                elif result is None and model_config_revision is None:
                    input_tokens = output_tokens = 0
                    finish_reason = None
                else:
                    input_tokens, output_tokens, finish_reason = _completion_metrics(raw)
                emit_call_observation(
                    ModelCallObservation(
                        agent_run_id=agent_run_id,
                        model=model_id,
                        model_config_revision=model_config_revision,
                        prompt_version=prompt_version,
                        schema_version=schema_version,
                        latency_ms=int((time.monotonic() - start_time) * 1000),
                        error_category=error_category,
                        prompt_tokens=input_tokens,
                        completion_tokens=output_tokens,
                        finish_reason=finish_reason,
                        attempt=attempt,
                        started_monotonic=start_time,
                    )
                )
            await _async_jitter()

        assert last_error is not None
        raise last_error

    async def _post(self, content: bytes, *, http_timeout: float | None = None) -> object:
        timeout = self._timeout if http_timeout is None else http_timeout
        try:
            response = await self._client.post(
                self._base_url + _CHAT_COMPLETIONS_PATH,
                content=content,
                headers={"Authorization": f"Bearer {self._api_key}",
                         "Content-Type": "application/json"},
                timeout=timeout,
                follow_redirects=False,
            )
        except httpx.TimeoutException:
            raise ModelGatewayError(
                ErrorCategory.TIMEOUT,
                f"模型请求超时（{timeout}s）",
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
            return response.json()
        except (ValueError, RecursionError):
            raise ModelGatewayError(
                ErrorCategory.INVALID_MODEL_OUTPUT, "供应商响应不是有效 JSON",
            ) from None


def parse_structured_response(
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
