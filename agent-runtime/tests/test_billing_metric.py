import json

import httpx
import pytest

from agents.staffassistant.billing_metric import (
    PUBLIC_QUESTIONS,
    MetricBasis,
    classify_public_billing_question,
)
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.contracts import ModelBinding
from model_gateway.gateway import ModelGateway


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "answer,valid",
    [
        ('{"basis":"CLARIFY"}', True),
        ('{"basis":"CLARIFY","basis":"BILL_PERIOD"}', False),
        ('{"basis":"CLARIFY","amount":100}', False),
        ('{"basis":"SOME_OTHER_ACTION"}', False),
    ],
)
async def test_public_question_uses_closed_response_and_no_business_data(answer, valid):
    seen = []

    def provider(request):
        wire = json.loads(request.content)
        seen.append(wire)
        assert wire["messages"][1] == {"role": "user", "content": PUBLIC_QUESTIONS["q01"]}
        assert "tools" not in wire
        return httpx.Response(
            200,
            json={
                "choices": [{"finish_reason": "stop", "message": {"content": answer}}],
                "usage": {"prompt_tokens": 17, "completion_tokens": 5},
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as client:
        binding = ModelBinding(model_id="deepseek-flash", config_revision=1)
        gateway = ModelGateway(
            ModelGatewayClient(client=client, api_key="test-fixture"), ModelCatalog.load()
        )
        if valid:
            result = await classify_public_billing_question(gateway, binding, "q01")
            assert (result.basis, result.prompt_tokens, result.completion_tokens) == (
                MetricBasis.CLARIFY,
                17,
                5,
            )
        else:
            with pytest.raises(ModelGatewayError):
                await classify_public_billing_question(gateway, binding, "q01")
        with pytest.raises(KeyError):
            await classify_public_billing_question(
                gateway, binding, "an arbitrary personal question"
            )
    assert len(seen) == 1
