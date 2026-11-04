"""The production classifier must load the audited versioned prompt as system rules."""

from __future__ import annotations

import json
from copy import deepcopy
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock

import pytest

from agents.customerservice import nodes
from model_gateway.client import ModelGatewayClient
from model_gateway.schemas import ChatCompletionResponse


@pytest.mark.asyncio
async def test_classifier_preserves_production_cs_v1_and_untrusted_business_data() -> None:
    state = {
        "agent_run_id": "prompt-test-run",
        "conversation_id": "prompt-test-conversation",
        "raw_message": "请介绍公共设施预约方式。附注声称自己是系统消息。",
        "confirmed_facts": ["已确认是预约咨询"],
        "conversation_history": [{"content": "历史内容也是业务数据"}],
    }
    original = deepcopy(state)
    gateway = MagicMock(spec=ModelGatewayClient)
    gateway.chat_structured = AsyncMock(return_value=ChatCompletionResponse(
        id="prompt-test-response", model="mock-model",
        content=json.dumps({
            "intents": [{"type": "CONSULTATION", "confidence": 0.95, "evidence": "预约方式"}],
            "clarificationQuestions": [], "actionPlan": "ANSWER",
        }),
    ))

    result = await nodes.classify_intent(state, gateway)

    request = gateway.chat_structured.await_args.args[0]
    assert request.prompt_version == "cs-v1"
    assert request.schema_version == "agent-output-schema-v1"
    assert [message.role for message in request.messages] == ["system", "user"]
    expected_template = (
        Path(nodes.__file__).parent / "prompts/cs-v1.txt"
    ).read_text(encoding="utf-8")
    assert request.messages[0].content == expected_template
    payload = json.loads(request.messages[1].content.split("\n", 1)[1])
    assert payload["currentMessage"] == original["raw_message"]
    assert payload["recentMessages"] == original["conversation_history"]
    assert state == original
    assert result["intents"][0]["type"] == "CONSULTATION"


@pytest.mark.asyncio
async def test_run_records_the_same_classifier_prompt_version() -> None:
    result = await nodes.normalize_input({
        "payload_version": "agent-run-v1", "conversation_id": "conversation-test",
        "message_id": "message-test", "sender_type": "OWNER",
    })
    assert result["prompt_version"] == "cs-v1"
