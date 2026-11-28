"""Translate canonical messages once, before authorizing the final HTTP body."""

import json
from collections.abc import Callable
from functools import partial
from typing import Any, Literal, cast

from agents.staffassistant.queryloop.contracts import strict_load
from agents.staffassistant.queryloop.summary import SummaryGrant
from model_gateway.catalog import ModelCatalog
from model_gateway.client import ModelGatewayClient, ModelGatewayError, parse_structured_response
from model_gateway.contracts import (
    Completion,
    CompletionPrompt,
    CompletionRequest,
    CompletionUsage,
    Message,
    ToolCall,
)
from model_gateway.policy import CircuitBreaker, TokenBucket
from model_gateway.schemas import (
    ChatCompletionResponse,
    ErrorCategory,
    ModelMessage,
    StructuredRequest,
)
from model_gateway.staff_templates import ApprovedCompletion

_FINISH = Literal["stop", "length", "content_filter", "tool_calls", "error"]
_SUMMARY_RESERVED_TOKENS = 2
_SUMMARY_ATTEMPT_TIMEOUT_SECONDS = 4.0


def _encode(value: object) -> bytes:
    return json.dumps(
        value, ensure_ascii=False, separators=(",", ":"), sort_keys=True, allow_nan=False
    ).encode()


def _approved_message(wire: dict[str, Any]) -> Message:
    """Reverse the protocol mapping. Reuse the closed canonical schemas for extra-field checks."""
    message = dict(wire)
    if "tool_calls" in message:
        canonical = []
        for tool in message.pop("tool_calls"):
            if set(tool) != {"id", "type", "function"} or tool["type"] != "function":
                raise ValueError("unexpected tool envelope")
            function = tool["function"]
            if set(function) != {"name", "arguments"}:
                raise ValueError("unexpected function fields")
            args = json.loads(function["arguments"])
            if not isinstance(args, dict) or _encode(args).decode() != function["arguments"]:
                raise ValueError("noncanonical tool arguments")
            canonical.append(ToolCall(id=tool["id"], name=function["name"], arguments=args))
        if not canonical:
            raise ValueError("empty tool call list")
        message["tool_calls"] = tuple(canonical)
    return Message.model_validate(message, strict=True)


def verify_approved_wire(content: bytes, permission: ApprovedCompletion) -> None:
    """Verify the exact outgoing bytes against the domain grant, independently of the encoder."""
    expected = permission.request()
    try:
        wire = json.loads(content)
        fields = {"model", "messages", "temperature", "max_tokens", "thinking", "response_format"}
        if expected.tools:
            fields.add("tools")
        if expected.tool_choice is not None:
            fields.add("tool_choice")
        if set(wire) != fields or content != _encode(wire):
            raise ValueError("unexpected wire fields or representation")
        if (wire["thinking"] != {"type": "disabled"}
                or wire["response_format"] != {"type": expected.response_format}
                or wire["model"] != expected.binding.model_id
                or wire.get("tool_choice") != expected.tool_choice
                or _encode(wire["temperature"]) != _encode(expected.temperature)
                or _encode(wire["max_tokens"]) != _encode(expected.max_output_tokens)):
            raise ValueError("unexpected protocol controls")
        for message, declared in zip(wire["messages"], expected.messages, strict=True):
            keys = {"role", "content"}
            if declared.tool_calls:
                keys.add("tool_calls")
            if declared.tool_call_id is not None:
                keys.add("tool_call_id")
            actual = _approved_message(message).model_dump(mode="json")
            if set(message) != keys or _encode(actual) != _encode(declared.model_dump(mode="json")):
                raise ValueError("unapproved message")
        tools = []
        for tool in wire.get("tools", []):
            if set(tool) != {"type", "function"} or tool["type"] != "function":
                raise ValueError("unexpected tool envelope")
            tools.append(tool["function"])
        if _encode(tools) != _encode([t.model_dump(mode="json") for t in expected.tools]):
            raise ValueError("unapproved tool declaration")
    except (TypeError, KeyError, ValueError, RecursionError, AttributeError):
        raise ModelGatewayError(
            ErrorCategory.INVALID_REQUEST, "Outside approved semantic template"
        ) from None


def _message(message: Message | ModelMessage) -> dict[str, object]:
    data: dict[str, object] = {"role": message.role, "content": message.content}
    if isinstance(message, ModelMessage):
        return data
    if message.tool_call_id:
        data["tool_call_id"] = message.tool_call_id
    if message.tool_calls:
        data["tool_calls"] = [
            {
                "id": t.id,
                "type": "function",
                "function": {"name": t.name, "arguments": _encode(t.arguments).decode()},
            }
            for t in message.tool_calls
        ]
    return data


class OpenAICompatibleAdapter:
    def __init__(self, client: ModelGatewayClient, catalog: ModelCatalog) -> None:
        self._client = client
        self._policies = {
            entry.modelId: client.new_assistant_model_policy() for entry in catalog.models
        }
        self._summary_policy = client.new_assistant_model_policy()

    @staticmethod
    def _payload(req: CompletionPrompt, model_id: str) -> dict[str, object]:
        payload: dict[str, object] = {
            "model": model_id,
            "messages": [_message(msg) for msg in req.messages],
            "temperature": req.temperature,
            "max_tokens": req.max_output_tokens,
            "thinking": {"type": "disabled"},
            "response_format": {"type": req.response_format},
        }
        if req.tools:
            payload["tools"] = [
                {"type": "function", "function": t.model_dump(mode="json")} for t in req.tools
            ]
        if req.tool_choice is not None:
            payload["tool_choice"] = req.tool_choice
        return payload

    async def complete(
        self,
        req: CompletionRequest,
        *,
        agent_run_id: str,
        permission: ApprovedCompletion,
    ) -> Completion:
        model_id = req.binding.model_id
        policy = self._policies[model_id]
        auxiliary = False
        grant = permission.argument
        if permission.template == "QUERY_LOOP_SUMMARY" and type(grant) is SummaryGrant:
            foreground = self._policies.get(grant.foreground_model_id)
            if foreground is None or not foreground[1].closed or not policy[1].closed:
                raise ModelGatewayError(ErrorCategory.CIRCUIT_OPEN, "Foreground model unavailable")
            policy = self._summary_policy
            auxiliary = True
        return await self._send(
            req, lambda raw: _parse(raw, req),
            model_id=model_id,
            policy=policy,
            model_config_revision=req.binding.config_revision,
            agent_run_id=agent_run_id,
            authorize=partial(verify_approved_wire, permission=permission),
            auxiliary=auxiliary,
        )

    async def complete_structured(
        self, request: StructuredRequest, *, agent_run_id: str, max_retries: int | None,
        attempt_timeout: float | None = None,
    ) -> ChatCompletionResponse:
        """Preserve the deployed business binding, reply DTO and retry budget at the boundary."""
        if request.images:
            return await self._client.chat_structured(
                request, agent_run_id=agent_run_id, max_retries=max_retries,
                attempt_timeout=attempt_timeout,
            )
        prompt = CompletionPrompt(
            messages=tuple(request.messages),
            response_format=cast(Literal["json_object", "text"], request.response_format.type),
            temperature=request.temperature,
            max_output_tokens=request.max_tokens,
        )
        return await self._send(
            prompt, lambda raw: parse_structured_response(raw, request),
            model_id=self._client.deployed_model, model_config_revision=None,
            policy=self._client.business_policy, agent_run_id=agent_run_id,
            max_retries=max_retries, attempt_timeout=attempt_timeout,
            business_versions=(request.prompt_version, request.schema_version),
        )

    async def _send[T: (Completion, ChatCompletionResponse)](
        self, prompt: CompletionPrompt, decode: Callable[[object], T], *,
        model_id: str, model_config_revision: int | None, agent_run_id: str,
        policy: tuple[TokenBucket, CircuitBreaker],
        authorize: Callable[[bytes], None] | None = None,
        business_versions: tuple[str, str] | None = None, max_retries: int | None = 0,
        auxiliary: bool = False, attempt_timeout: float | None = None,
    ) -> T:
        payload = self._payload(prompt, model_id)
        if business_versions is not None:
            payload["prompt_version"], payload["schema_version"] = business_versions
        content = _encode(payload)
        if authorize is not None:
            authorize(content)
        return await self._client.send_prepared(
            content, decode, agent_run_id=agent_run_id, model_id=model_id,
            model_config_revision=model_config_revision, policy=policy,
            prompt_version=business_versions[0] if business_versions else "",
            schema_version=business_versions[1] if business_versions else "",
            max_retries=max_retries,
            reserved_capacity=_SUMMARY_RESERVED_TOKENS if auxiliary else 0,
            attempt_timeout=(
                _SUMMARY_ATTEMPT_TIMEOUT_SECONDS if auxiliary else attempt_timeout
            ),
        )


def _tool_calls(raw: Any, req: CompletionRequest) -> tuple[ToolCall, ...]:
    if not isinstance(raw, list):
        raise ValueError("invalid tool calls")
    calls: list[ToolCall] = []
    allowed = {tool.name for tool in req.tools}
    seen: set[str] = set()
    for item in raw:
        if not isinstance(item, dict) or item.get("type") != "function":
            raise ValueError("invalid tool call")
        function = item["function"]
        if not isinstance(function, dict) or not isinstance(function.get("arguments"), str):
            raise ValueError("invalid tool arguments")
        if len(function["arguments"]) > 12000:
            raise ValueError("oversized tool arguments")
        arguments = strict_load(function["arguments"])
        _encode(arguments)
        call = ToolCall(id=item["id"], name=function["name"], arguments=arguments)
        if call.id in seen or call.name not in allowed or req.tool_choice == "none":
            raise ValueError("unexpected tool call")
        seen.add(call.id)
        calls.append(call)
    return tuple(calls)


def _parse(raw: object, req: CompletionRequest) -> Completion:
    try:
        if not isinstance(raw, dict):
            raise ValueError
        choices = raw["choices"]
        if not isinstance(choices, list) or len(choices) != 1:
            raise ValueError
        choice = choices[0]
        message = choice["message"]
        if not isinstance(message, dict):
            raise ValueError
        calls = _tool_calls(message.get("tool_calls", []), req)
        text = message.get("content")
        reason = choice.get("finish_reason")
        if not isinstance(reason, str):
            raise ValueError
        if reason not in {"stop", "length", "content_filter", "tool_calls"}:
            reason = "error"
        if bool(calls) != (reason == "tool_calls") or (
            req.tool_choice == "required" and reason == "stop"
        ):
            raise ValueError
        if reason == "stop":
            if not isinstance(text, str):
                raise ValueError
            if req.response_format == "json_object" and not isinstance(json.loads(text), dict):
                raise ValueError
        usage = raw.get("usage")
        if usage is not None and not isinstance(usage, dict):
            raise ValueError
        usage = usage or {}
        return Completion(
            model_id=req.binding.model_id,
            text=text,
            tool_calls=calls,
            finish_reason=cast(_FINISH, reason),
            usage=CompletionUsage(
                prompt_tokens=usage.get("prompt_tokens"),
                completion_tokens=usage.get("completion_tokens"),
            ),
        )
    except (KeyError, IndexError, TypeError, ValueError, RecursionError):
        raise ModelGatewayError(
            ErrorCategory.INVALID_MODEL_OUTPUT, "Invalid model completion"
        ) from None
