"""单 Run 模型配额执行层（P018 Spec §6.3）。

`RunQuotaTracker` 是纯计量器；本模块把它接到 `StructuredGateway` 前，
使超限在模型调用之前 fail closed，由客服节点降级为转人工，
而不是发出超预算请求或产生不受控的调用次数。

输入预算的预检使用与 Java Wiki 目录预算一致的字符近似（2 字符 ≈ 1 token）；
真实消耗仍以供应商返回的 usage 为准，避免估算偏差被当作审计事实。
"""

from __future__ import annotations

from model_gateway.client import ModelGatewayError, StructuredGateway
from model_gateway.policy import RunQuotaTracker
from model_gateway.schemas import (
    ChatCompletionResponse,
    ErrorCategory,
    RunQuota,
    StructuredRequest,
)

# 客服在线配额：意图 + wiki_navigate + compose_answer（两级目录时多一次导航）。
CUSTOMER_SERVICE_QUOTA = RunQuota(model_call_limit=4, input_token_limit=16000)
# 维修/追缴在线配额（P018 Phase 3 Q10）：单步轻量 Wiki 导航 + 主决策 + 最多 1 次无副作用重试。
INTERNAL_AGENT_QUOTA = RunQuota(model_call_limit=4, input_token_limit=12000)
DEFAULT_QUOTA = RunQuota()

_CHARS_PER_TOKEN = 2


def run_quota_for(agent_type: str) -> RunQuota:
    """按 Agent 类型返回单 Run 配额；未单独配置的 Agent 保持默认值。"""
    if agent_type == "CUSTOMER_SERVICE":
        return CUSTOMER_SERVICE_QUOTA.model_copy()
    if agent_type in ("WORK_ORDER", "COLLECTION"):
        return INTERNAL_AGENT_QUOTA.model_copy()
    return DEFAULT_QUOTA.model_copy()


def estimate_input_tokens(request: StructuredRequest) -> int:
    """确定性输入 token 近似值（向上取整，至少 1）。"""
    characters = sum(len(message.content) for message in request.messages)
    return max(1, -(-characters // _CHARS_PER_TOKEN))


class QuotaEnforcingGateway:
    """在每次结构化调用前后执行 Run 配额门禁。"""

    def __init__(self, inner: StructuredGateway, tracker: RunQuotaTracker) -> None:
        self._inner = inner
        self._tracker = tracker

    @property
    def repair_vision_enabled(self) -> bool:
        return getattr(self._inner, "repair_vision_enabled", False) is True

    @property
    def tracker(self) -> RunQuotaTracker:
        return self._tracker

    def has_remaining_budget(self, *, min_calls: int, min_input_tokens: int) -> bool:
        """检查是否同时满足最低剩余调用次数与最低剩余输入 Token 安全垫。"""
        remaining_calls = self._tracker.quota.model_call_limit - self._tracker.model_calls
        remaining_tokens = (
            self._tracker.quota.input_token_limit - self._tracker.input_tokens_used
        )
        return remaining_calls >= min_calls and remaining_tokens >= min_input_tokens

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
        max_retries: int | None = None,
        attempt_timeout: float | None = None,
    ) -> ChatCompletionResponse:
        exceeded = self._tracker.check_before_call() or self._tracker.check_input_tokens(
            estimate_input_tokens(request)
        )
        if exceeded is not None:
            raise ModelGatewayError(
                ErrorCategory.QUOTA_EXCEEDED, exceeded.message, retryable=False,
            )
        response = await self._inner.chat_structured(
            request,
            agent_run_id=agent_run_id,
            max_retries=max_retries,
            attempt_timeout=attempt_timeout,
        )
        self._tracker.record_call(
            response.usage.prompt_tokens, response.usage.completion_tokens,
        )
        return response
