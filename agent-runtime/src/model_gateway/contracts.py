"""Provider-neutral, per-call types used by the staff assistant."""

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, JsonValue, model_validator

from model_gateway.schemas import ModelMessage

ModelId = Annotated[str, Field(pattern=r"^deepseek-[a-z0-9][a-z0-9._-]{0,70}$", max_length=80)]
Revision = Annotated[int, Field(strict=True, ge=1, le=9007199254740991)]
ToolName = Annotated[str, Field(pattern=r"^[a-zA-Z0-9_-]{1,64}$")]
FinishReason = Literal["stop", "tool_calls", "length", "content_filter", "error"]


class _Contract(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True, allow_inf_nan=False)


class ModelBinding(_Contract):
    model_id: ModelId
    config_revision: Revision


class ToolCall(_Contract):
    id: str = Field(min_length=1, max_length=256)
    name: ToolName
    arguments: dict[str, JsonValue]


class Message(_Contract):
    role: Literal["system", "user", "assistant", "tool"]
    content: str | None = None
    tool_calls: tuple[ToolCall, ...] = ()
    tool_call_id: str | None = Field(default=None, min_length=1, max_length=256)

    @model_validator(mode="after")
    def valid_message(self) -> "Message":
        if self.tool_calls and self.role != "assistant":
            raise ValueError("only assistant messages can contain tool calls")
        if (self.role == "tool") != (self.tool_call_id is not None):
            raise ValueError("tool messages require a tool call ID")
        if self.content is None and not self.tool_calls:
            raise ValueError("missing message content")
        return self


class ToolSpec(_Contract):
    name: ToolName
    description: str
    parameters: dict[str, JsonValue]


class CompletionPrompt(_Contract):
    """Provider-independent generation inputs shared by all normal model calls."""

    messages: tuple[ModelMessage | Message, ...]
    tools: tuple[ToolSpec, ...] = ()
    tool_choice: Literal["auto", "required", "none"] | None = None
    response_format: Literal["text", "json_object"] = "text"
    temperature: float = Field(default=0.0, ge=0, le=2)
    max_output_tokens: int = Field(default=256, strict=True, ge=1)

    @model_validator(mode="after")
    def validate_tools(self) -> "CompletionPrompt":
        if self.tool_choice in {"auto", "required"} and not self.tools:
            raise ValueError("tool choice requires tools")
        if len({tool.name for tool in self.tools}) != len(self.tools):
            raise ValueError("tool names must be unique")
        return self


class CompletionRequest(CompletionPrompt):
    binding: ModelBinding
    messages: tuple[Message, ...] = Field(min_length=1)


class CompletionUsage(_Contract):
    prompt_tokens: int | None = Field(default=None, strict=True, ge=0)
    completion_tokens: int | None = Field(default=None, strict=True, ge=0)


class Completion(_Contract):
    model_id: ModelId
    text: str | None
    tool_calls: tuple[ToolCall, ...]
    finish_reason: FinishReason
    usage: CompletionUsage
