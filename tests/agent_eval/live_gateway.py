"""eval live 网关适配器。

复用 ModelGatewayClient（真实 HTTP）按用例构建 prompt 消息，
返回 ChatCompletionResponse（同 MockModelGateway 接口）。
"""

from __future__ import annotations

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

import httpx

from model_gateway.client import ModelGatewayClient
from model_gateway.schemas import (
    ChatCompletionResponse,
    ModelMessage,
    StructuredRequest,
)
from model_gateway.settings import ModelGatewaySettings

# 复用客服 Subgraph 的 Prompt 版本和 Schema 版本
PROMPT_VERSION = "cs-v1"
SCHEMA_VERSION = "agent-output-schema-v1"

# 构建意图识别 prompt（与 classify_intent 节点一致）
_INTENT_PROMPT_TEMPLATE = """你是物业客服 Agent，负责处理业主与物业的沟通闭环。

请识别以下消息中的意图，并返回结构化 JSON 输出。

业主消息：{raw_message}
已确认信息：无

请严格按照以下 JSON Schema 输出：
{{
  "intents": [
    {{
      "type": "CONSULTATION | REPAIR | COMPLAINT | PAYMENT | OTHER",
      "confidence": 0.0,
      "evidence": "消息中对应原文片段",
      "relatedUnitId": "uuid | null"
    }}
  ],
  "clarificationQuestions": ["列表，缺信息时"],
  "actionPlan": "ANSWER | CLARIFY | ESCALATE | ROUTE_TO_REPAIR | ROUTE_TO_COLLECTION"
}}"""


class LiveModelGateway:
    """真实模型网关（live 模式，默认 DeepSeek）。

    复用 ModelGatewayClient 的 HTTP 能力，按用例构建 prompt 并返回响应。
    接口与 MockModelGateway 一致（chat_structured 方法）。
    """

    def __init__(self, client: ModelGatewayClient) -> None:
        self._client = client
        self.call_count = 0
        self.last_response: ChatCompletionResponse | None = None

    async def chat_structured(
        self,
        request: StructuredRequest,
        *,
        agent_run_id: str = "",
        max_retries: int | None = None,
        attempt_timeout: float | None = None,
    ) -> ChatCompletionResponse:
        """调用配置的真实模型。"""
        self.call_count += 1
        response = await self._client.chat_structured(
            request,
            agent_run_id=agent_run_id,
            max_retries=max_retries,
            attempt_timeout=attempt_timeout,
        )
        self.last_response = response
        return response

    @classmethod
    @asynccontextmanager
    async def from_env(cls) -> AsyncIterator[LiveModelGateway]:
        """沿用 Runtime 的模型配置，在本次评测的事件循环中管理 HTTP 客户端。"""
        try:
            settings = ModelGatewaySettings.from_env()
        except (RuntimeError, ValueError):
            raise RuntimeError(
                "live 模式的模型网关配置无效，请检查 MODEL_GATEWAY_BASE_URL 和 MODEL_GATEWAY_MODEL"
            ) from None
        if not settings.api_key:
            raise RuntimeError(
                "live 模式需要模型网关密钥：官方 DeepSeek 使用 DEEPSEEK_API_KEY，"
                "自定义网关使用 MODEL_GATEWAY_API_KEY"
            )

        async with httpx.AsyncClient(timeout=30.0) as http_client:
            yield cls(ModelGatewayClient(
                client=http_client,
                base_url=settings.base_url,
                api_key=settings.api_key,
                model=settings.model,
            ))


def build_prompt_from_case(case: dict) -> str:
    """从用例构建意图识别 prompt。"""
    raw_message = case["input"].get("content", "")
    return _INTENT_PROMPT_TEMPLATE.format(raw_message=raw_message)


def build_structured_request(case: dict) -> StructuredRequest:
    """从用例构建 StructuredRequest。"""
    prompt = build_prompt_from_case(case)
    return StructuredRequest(
        messages=[ModelMessage(role="user", content=prompt)],
        prompt_version=PROMPT_VERSION,
        schema_version=SCHEMA_VERSION,
    )
