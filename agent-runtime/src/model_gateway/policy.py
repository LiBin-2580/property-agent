"""Model Gateway 重试、限流、熔断和配额策略（纯 Python，可单测）。

审查修订第 5 条：限流/熔断使用纯 Python 实现，不引入外部中间件。
"""

from __future__ import annotations

import time
from dataclasses import dataclass, field
from enum import StrEnum
from threading import Lock

from model_gateway.schemas import ErrorCategory, ModelGatewayErrorResponse, RunQuota

# ==================== 重试策略 ====================


_RETRYABLE_STATUS_CODES = {429, 500, 502, 503, 504}
_RETRYABLE_CATEGORIES = {
    ErrorCategory.TIMEOUT,
    ErrorCategory.RATE_LIMITED,
    ErrorCategory.PROVIDER_ERROR,
}


def is_retryable(status_code: int | None = None, category: ErrorCategory | None = None) -> bool:
    """判断是否可重试（仅无副作用请求，Agent Spec §5.1）。"""
    if status_code is not None and status_code in _RETRYABLE_STATUS_CODES:
        return True
    if category is not None and category in _RETRYABLE_CATEGORIES:
        return True
    return False


# ==================== 限流（Token Bucket） ====================


@dataclass
class TokenBucket:
    """实例级令牌桶限流（审查修订第 5 条：纯 Python）。"""

    capacity: int = 10
    refill_rate: float = 10.0  # tokens per second
    _tokens: float = field(default=0.0, init=False)
    _last_refill: float = field(default=0.0, init=False)
    _lock: Lock = field(default_factory=Lock, init=False, repr=False, compare=False)

    def __post_init__(self) -> None:
        self._tokens = float(self.capacity)
        self._last_refill = time.monotonic()

    def acquire(self, *, reserve: int = 0) -> bool:
        """Acquire one token while preserving the requested shared capacity."""
        with self._lock:
            now = time.monotonic()
            elapsed = now - self._last_refill
            self._tokens = min(self.capacity, self._tokens + elapsed * self.refill_rate)
            self._last_refill = now
            if self._tokens < 1.0 + reserve:
                return False
            self._tokens -= 1.0
            return True


# ==================== 熔断状态机 ====================


class CircuitState(StrEnum):
    CLOSED = "CLOSED"
    OPEN = "OPEN"
    HALF_OPEN = "HALF_OPEN"


@dataclass
class CircuitBreaker:
    """实例级熔断状态机（closed/open/half-open）。

    审查修订第 5 条：纯 Python 实现，状态只在当前实例内存中维护。
    """

    failure_threshold: int = 5
    recovery_timeout: float = 30.0
    half_open_max_calls: int = 1
    _state: CircuitState = field(default=CircuitState.CLOSED, init=False)
    _failure_count: int = field(default=0, init=False)
    _last_failure_time: float = field(default=0.0, init=False)
    _half_open_calls: int = field(default=0, init=False)

    @property
    def closed(self) -> bool:
        """Observe circuit health without promoting it to a recovery probe."""
        return self._state == CircuitState.CLOSED

    @property
    def state(self) -> CircuitState:
        if self._state == CircuitState.OPEN:
            if time.monotonic() - self._last_failure_time >= self.recovery_timeout:
                self._state = CircuitState.HALF_OPEN
                self._half_open_calls = 0
        return self._state

    def allow_request(self) -> bool:
        """是否允许请求通过。"""
        current = self.state
        if current == CircuitState.CLOSED:
            return True
        if current == CircuitState.HALF_OPEN:
            if self._half_open_calls < self.half_open_max_calls:
                self._half_open_calls += 1
                return True
            return False
        return False

    def record_success(self) -> None:
        """记录成功，重置熔断器。"""
        self._failure_count = 0
        self._state = CircuitState.CLOSED

    def record_failure(self) -> None:
        """记录失败，可能触发熔断。"""
        self._failure_count += 1
        self._last_failure_time = time.monotonic()
        if self._failure_count >= self.failure_threshold:
            self._state = CircuitState.OPEN


# ==================== Run 配额检查 ====================


@dataclass
class RunQuotaTracker:
    """单 Run 资源配额跟踪器（审查修订第 8 条：RuntimeService 负责 enforcement）。

    Model Gateway 只负责单次请求校验；跨节点累计由 RuntimeService 通过此跟踪器管理。
    """

    quota: RunQuota = field(default_factory=RunQuota)
    _input_tokens_used: int = field(default=0, init=False)
    _output_tokens_used: int = field(default=0, init=False)
    _model_calls: int = field(default=0, init=False)
    _start_time: float = field(default=0.0, init=False)

    def start(self) -> None:
        """标记 Run 开始。"""
        self._start_time = time.monotonic()

    @property
    def model_calls(self) -> int:
        return self._model_calls

    @property
    def input_tokens_used(self) -> int:
        return self._input_tokens_used

    def check_before_call(self) -> ModelGatewayErrorResponse | None:
        """模型调用前检查配额，超限返回错误。"""
        if self._model_calls >= self.quota.model_call_limit:
            return ModelGatewayErrorResponse(
                category=ErrorCategory.QUOTA_EXCEEDED,
                message=f"模型调用次数超限（{self.quota.model_call_limit}）",
                retryable=False,
            )
        if self._start_time > 0:
            elapsed = time.monotonic() - self._start_time
            if elapsed > self.quota.timeout_seconds:
                return ModelGatewayErrorResponse(
                    category=ErrorCategory.QUOTA_EXCEEDED,
                    message=f"Run 总时限超限（{self.quota.timeout_seconds}s）",
                    retryable=False,
                )
        return None

    def check_input_tokens(self, tokens: int) -> ModelGatewayErrorResponse | None:
        """检查输入 Token 预算。"""
        if self._input_tokens_used + tokens > self.quota.input_token_limit:
            return ModelGatewayErrorResponse(
                category=ErrorCategory.QUOTA_EXCEEDED,
                message=f"输入 Token 超限（{self.quota.input_token_limit}）",
                retryable=False,
            )
        return None

    def record_call(self, input_tokens: int, output_tokens: int) -> None:
        """记录一次模型调用的消耗。"""
        self._model_calls += 1
        self._input_tokens_used += input_tokens
        self._output_tokens_used += output_tokens
        if self._output_tokens_used > self.quota.output_token_limit:
            pass  # 输出超限在 Schema 校验层处理
