"""Model Gateway 脱敏结构化观测事件（Agent Spec §5.5）。

所有观测事件不含密钥、完整 Prompt 或敏感业务正文。
"""

from __future__ import annotations

import logging
from collections.abc import Callable, Iterator
from contextlib import contextmanager
from contextvars import ContextVar
from typing import Any

from model_gateway.schemas import ModelCallObservation

logger = logging.getLogger("model_gateway.observability")
_LOGGABLE_FINISH_REASONS = frozenset({
    "stop", "length", "content_filter", "tool_calls", "insufficient_system_resource", "aborted",
})
_call_observer: ContextVar[Callable[[ModelCallObservation], None] | None] = ContextVar(
    "model_call_observer", default=None
)


@contextmanager
def capture_model_calls(observer: Callable[[ModelCallObservation], None]) -> Iterator[None]:
    """Observe only the physical attempts made by the current task."""
    token = _call_observer.set(observer)
    try:
        yield
    finally:
        _call_observer.reset(token)


def emit_call_observation(obs: ModelCallObservation) -> None:
    """输出模型调用观测事件（结构化日志，不含敏感正文）。

    审查修订第 7 条：观测事件必须脱敏，不记录 Prompt 正文或密钥。
    """
    if (observer := _call_observer.get()) is not None:
        observer(obs)
    fields: dict[str, Any] = {
        "event": "model_call",
        "agent_run_id": obs.agent_run_id,
        "model": obs.model,
        "prompt_version": obs.prompt_version,
        "schema_version": obs.schema_version,
        "prompt_tokens": obs.prompt_tokens,
        "completion_tokens": obs.completion_tokens,
        "latency_ms": obs.latency_ms,
        "finish_reason": (
            obs.finish_reason if obs.finish_reason in _LOGGABLE_FINISH_REASONS else None
        ),
        "attempt": obs.attempt,
    }
    if obs.error_category:
        fields["error_category"] = obs.error_category.value
    if obs.model_config_revision is not None:
        fields["model_config_revision"] = obs.model_config_revision
    logger.info("model_call_observation", extra=fields)
