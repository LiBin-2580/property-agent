"""Per-turn model selection and native tool-call transport, with an isolated provider."""

import asyncio
import json
import logging

import httpx
import pytest

from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError
from model_gateway.contracts import (
    ModelBinding,
)
from model_gateway.gateway import ModelGateway
from model_gateway.schemas import ErrorCategory, ModelMessage, ResponseFormat, StructuredRequest
from model_gateway.staff_templates import ApprovedCompletion

A, B = "deepseek-fixture-a", "deepseek-fixture-b"


@pytest.mark.asyncio
async def test_unapproved_staff_request_cannot_install_a_custom_permission():
    physical = []

    def provider(req):
        physical.append(req.content)
        return httpx.Response(
            200, json={"choices": [{"message": {"content": "ok"}, "finish_reason": "stop"}]}
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as client:
        gateway = ModelGateway(ModelGatewayClient(client, api_key="fixture"), catalog())
        with pytest.raises((TypeError, ModelGatewayError)):
            await gateway.complete(request(), agent_run_id="not-approved", authorize=lambda _: None)
    assert physical == []


def catalog():
    return ModelCatalog.model_validate(
        {
            "defaultModel": A,
            "models": [
                {
                    "modelId": model,
                    "displayName": model,
                    "state": state,
                    "supportsTools": True,
                    "maxOutputTokens": 128,
                }
                for model, state in [(A, "ACTIVE"), (B, "DRAINING")]
            ],
        }
    )


def request(model=A, rev=1, *, candidate=False):
    return ApprovedCompletion(
        ModelBinding(model_id=model, config_revision=rev),
        "CANDIDATE_CHECK" if candidate else "MODEL_CHECK",
    )


def test_catalog_accepts_omitted_legacy_default_only():
    spec = catalog().model_dump()
    spec.pop("defaultModel")
    assert ModelCatalog.model_validate(spec).find(A) is not None
    for legacy_value in [None, "", "deepseek-absent"]:
        with pytest.raises(ValueError):
            ModelCatalog.model_validate({**spec, "defaultModel": legacy_value})


@pytest.mark.asyncio
@pytest.mark.parametrize("allowed_retries,expected_attempts", [(0, 1), (1, 2)])
async def test_business_keeps_caller_retry_budget(allowed_retries, expected_attempts):
    bodies = []

    def provider(req):
        bodies.append(req.content)
        if len(bodies) == 1:
            return httpx.Response(503)
        return httpx.Response(200, json={"choices": [{"message": {"content": "ok"}}]})

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as http:
        gw = ModelGateway(ModelGatewayClient(http, api_key="fixture"), catalog())
        if allowed_retries:
            result = await gw.chat_structured(customer_query(), max_retries=allowed_retries)
            assert result.content == "ok" and result.finish_reason is None
        else:
            with pytest.raises(ModelGatewayError) as failure:
                await gw.chat_structured(customer_query(), max_retries=allowed_retries)
            assert failure.value.status_code == 503
    assert len(bodies) == expected_attempts and len(set(bodies)) == 1


def customer_query():
    return StructuredRequest(
        messages=[ModelMessage(role="user", content="legacy customer service")],
        response_format=ResponseFormat(type="text"),
    )


@pytest.mark.asyncio
async def test_business_uses_unified_adapter_and_keeps_compatibility(monkeypatch):
    calls = []

    def provider(req):
        calls.append(json.loads(req.content))
        return httpx.Response(
            200,
            json={
                "id": "legacy-receipt",
                "model": "provider-alias",
                "choices": [{"message": {"content": "ok"}, "finish_reason": "stop"}],
            },
        )

    async def forbidden(*_, **__):
        pytest.fail("unified business traffic bypassed the protocol adapter")

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        client = ModelGatewayClient(
            transport, api_key="fixture", model="deepseek-ai/deepseek-flash"
        )
        monkeypatch.setattr(client, "chat_structured", forbidden)
        receipt = await ModelGateway(client, catalog()).chat_structured(customer_query())
    assert receipt.id == "legacy-receipt" and receipt.model == "provider-alias"
    assert calls == [
        {
            **customer_query().model_dump(),
            "model": "deepseek-ai/deepseek-flash",
            "thinking": {"type": "disabled"},
        }
    ]


@pytest.mark.asyncio
async def test_text_only_model_validates_this_requests_capabilities():
    config = catalog().model_dump()
    config["models"][0].update(supportsTools=False, maxOutputTokens=16)
    calls = []

    def provider(req):
        calls.append(json.loads(req.content))
        return httpx.Response(
            200, json={"choices": [{"message": {"content": "ok"}, "finish_reason": "stop"}]}
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        gateway = ModelGateway(
            ModelGatewayClient(transport, api_key="test"), ModelCatalog.model_validate(config)
        )
        req = request()
        await gateway.complete(req, agent_run_id="text-only")
        with pytest.raises(ModelGatewayError) as exc:
            await gateway.complete(
                request(candidate=True),
                agent_run_id="needs-tools",
            )
        assert exc.value.category == ErrorCategory.INVALID_REQUEST
    assert len(calls) == 1


@pytest.mark.asyncio
async def test_five_staff_failures_open_only_the_assistant_circuit(caplog):
    caplog.set_level(logging.INFO, logger="model_gateway.observability")
    sent = []

    def provider(req):
        model = json.loads(req.content)["model"]
        sent.append(model)
        if model == A:
            return httpx.Response(500)
        return httpx.Response(
            200,
            json={
                "model": model,
                "choices": [{"message": {"content": "ready"}, "finish_reason": "stop"}],
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as http:
        gateway = ModelGateway(ModelGatewayClient(http, api_key="fixture"), catalog())
        for _ in range(5):
            with pytest.raises(ModelGatewayError) as failure:
                await gateway.complete(request(), agent_run_id="staff")
            assert failure.value.category == ErrorCategory.PROVIDER_ERROR
        with pytest.raises(ModelGatewayError) as opened:
            await gateway.complete(request(), agent_run_id="staff")
        assert opened.value.category == ErrorCategory.CIRCUIT_OPEN
        response = await gateway.chat_structured(customer_query(), agent_run_id="customer")
    assert response.content == "ready"
    assert sent == [A] * 5 + ["deepseek-flash"]
    observations = [r for r in caplog.records if r.msg == "model_call_observation"]
    assert [r.model for r in observations] == sent
    assert [r.model_config_revision for r in observations[:5]] == [1] * 5


@pytest.mark.asyncio
async def test_switched_model_failures_do_not_block_an_admitted_healthy_model():
    sent = []

    def provider(req):
        model = json.loads(req.content)["model"]
        sent.append(model)
        if model == A:
            return httpx.Response(503)
        return httpx.Response(
            200, json={"choices": [{"message": {"content": "ready"}, "finish_reason": "stop"}]}
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as http:
        gateway = ModelGateway(ModelGatewayClient(http, api_key="fixture"), catalog())
        earlier_turn = request(B, 1)
        for _ in range(5):
            with pytest.raises(ModelGatewayError) as failure:
                await gateway.complete(request(A, 2), agent_run_id="new")
            assert failure.value.category == ErrorCategory.PROVIDER_ERROR

        completed = await gateway.complete(earlier_turn, agent_run_id="old")
        assert completed.model_id == B
        assert completed.text == "ready"
        with pytest.raises(ModelGatewayError) as still_open:
            await gateway.complete(request(A, 4), agent_run_id="switched-back")
        assert still_open.value.category == ErrorCategory.CIRCUIT_OPEN
    assert sent == [A] * 5 + [B]


@pytest.mark.asyncio
async def test_concurrent_staff_calls_do_not_spend_the_business_token():
    pending = asyncio.Event()
    release = asyncio.Event()
    sent = []

    async def provider(req):
        model = json.loads(req.content)["model"]
        sent.append(model)
        if model == B:
            pending.set()
            await asyncio.wait_for(release.wait(), 3)
        return httpx.Response(
            200,
            json={
                "model": model,
                "choices": [{"message": {"content": "ready"}, "finish_reason": "stop"}],
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as http:
        transport = ModelGatewayClient(
            http,
            api_key="fixture",
            rate_limit_capacity=1,
            rate_limit_refill=0,
        )
        gateway = ModelGateway(transport, catalog())
        first = asyncio.create_task(
            gateway.complete(
                request(B, 2),
                agent_run_id="staff",
            )
        )
        try:
            await asyncio.wait_for(pending.wait(), 3)
            with pytest.raises(ModelGatewayError) as limited:
                await gateway.complete(request(), agent_run_id="new")
            assert limited.value.category == ErrorCategory.RATE_LIMITED
            result = await gateway.chat_structured(customer_query(), agent_run_id="customer")
            assert result.model == "deepseek-flash"
            with pytest.raises(ModelGatewayError) as business_limit:
                await gateway.chat_structured(customer_query(), agent_run_id="other-business")
            assert business_limit.value.category == ErrorCategory.RATE_LIMITED
        finally:
            release.set()
            await first
    assert sent == [B, "deepseek-flash"]


@pytest.mark.parametrize(
    "invalid",
    ["duplicate-key", "blank-name", "long-name", "too-many", "large-token-limit", "coerced-state"],
)
def test_catalog_rejects_invalid_deployments(invalid, monkeypatch, tmp_path):
    data = catalog().model_dump(mode="json")
    entry = data["models"][0]
    if invalid == "blank-name":
        entry["displayName"] = "   "
    elif invalid == "long-name":
        entry["displayName"] = "馃榾" * 41
    elif invalid == "too-many":
        data["models"] = [dict(entry, modelId=f"deepseek-example-{i}") for i in range(51)]
        data["defaultModel"] = "deepseek-example-0"
    elif invalid == "large-token-limit":
        entry["maxOutputTokens"] = 2**31
    elif invalid == "coerced-state":
        entry["supportsTools"] = "true"
    raw = json.dumps(data)
    if invalid == "duplicate-key":
        raw = raw.replace('"defaultModel":', '"defaultModel":"deepseek-other","defaultModel":')
    path = tmp_path / "catalog.json"
    path.write_text(raw)
    monkeypatch.setenv("P017_MODEL_CATALOG_PATH", str(path))
    with pytest.raises(ValueError):
        ModelCatalog.load()


@pytest.mark.asyncio
async def test_two_concurrent_models_and_legacy_default_are_isolated(caplog):
    caplog.set_level(logging.INFO, logger="model_gateway.observability")
    bodies = []
    arrived = asyncio.Event()

    async def provider(req):
        body = json.loads(req.content)
        bodies.append(body)
        if len(bodies) == 2:
            arrived.set()
        await asyncio.wait_for(arrived.wait(), 2)
        return httpx.Response(
            200,
            json={
                "model": body["model"],
                "choices": [{"message": {"content": "ok"}, "finish_reason": "stop"}],
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        client = ModelGatewayClient(transport, model="deepseek-flash", api_key="test-key")
        gateway = ModelGateway(client, catalog())
        results = await asyncio.gather(
            gateway.complete(request(), agent_run_id="first"),
            gateway.complete(request(B, 2), agent_run_id="second"),
        )
        business = await gateway.chat_structured(
            StructuredRequest(
                model=B,
                messages=[ModelMessage(role="user", content="business")],
                response_format=ResponseFormat(type="text"),
            ),
            agent_run_id="business",
        )
        assert business.model == "deepseek-flash"
    assert [x.model_id for x in results] == [A, B]
    assert {x["model"] for x in bodies} == {A, B, "deepseek-flash"}
    assert all("binding" not in x and "config_revision" not in x for x in bodies)
    assert {
        (r.agent_run_id, r.model, r.model_config_revision)
        for r in caplog.records
        if r.msg == "model_call_observation" and r.agent_run_id != "business"
    } == {("first", A, 1), ("second", B, 2)}


@pytest.mark.asyncio
@pytest.mark.parametrize("arguments,valid", [('{"pending":true}', True), ("bad", False)])
async def test_tool_arguments_are_decoded_and_validated(arguments, valid):
    def provider(req):
        body = json.loads(req.content)
        assert body["tools"][0]["function"]["name"] == "verify_candidate"
        assert body["tool_choice"] == "required"
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "finish_reason": "tool_calls",
                        "message": {
                            "content": None,
                            "tool_calls": [
                                {
                                    "id": "c1",
                                    "type": "function",
                                    "function": {
                                        "name": "verify_candidate",
                                        "arguments": arguments,
                                    },
                                }
                            ],
                        },
                    }
                ]
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(provider)) as transport:
        gw = ModelGateway(ModelGatewayClient(transport, api_key="test-key"), catalog())
        req = request(candidate=True)
        if valid:
            assert (await gw.complete(req, agent_run_id="a")).tool_calls[0].arguments == {
                "pending": True
            }
        else:
            with pytest.raises(ModelGatewayError):
                await gw.complete(req, agent_run_id="a")
