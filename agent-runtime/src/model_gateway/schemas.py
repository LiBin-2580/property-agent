"""Model Gateway 内部稳定 DTO。

不向业务模块泄露供应商 SDK 类型（System Design §13.1）；M1 只支持非流式
Chat Completions，结构化输出与图片输入在 M4 扩展。
"""

from __future__ import annotations

import base64
from binascii import Error as Base64Error
from enum import StrEnum
from typing import Literal, Self

from pydantic import BaseModel, ConfigDict, Field, model_validator

DEFAULT_MODEL = "deepseek-flash"
MAX_INLINE_IMAGE_BYTES = 512 * 1024
MAX_INLINE_IMAGES = 2


# ==================== 请求/响应基础模型 ====================


class ModelMessage(BaseModel):
    """一次对话消息（OpenAI-compatible 子集）。"""

    role: str = Field(pattern="^(system|user|assistant|tool)$")
    content: str


class ChatCompletionRequest(BaseModel):
    """发给供应商的 Chat Completions 请求载荷。"""

    model: str = DEFAULT_MODEL
    messages: list[ModelMessage]
    temperature: float = Field(default=0.0, ge=0.0, le=2.0)
    max_tokens: int = Field(default=1024, ge=1, le=16384)


class UsageInfo(BaseModel):
    """Token 用量观测（Agent Spec §12.3 成本观测）。"""

    prompt_tokens: int = 0
    completion_tokens: int = 0


class ChatCompletionResponse(BaseModel):
    """供应商响应转内部稳定类型后的统一结果。"""

    id: str
    model: str
    content: str
    finish_reason: str | None = None
    usage: UsageInfo = Field(default_factory=UsageInfo)


# ==================== 结构化输出（M4 扩展） ====================


class ResponseFormat(BaseModel):
    """JSON mode 等价 response_format（OpenAI-compatible）。"""

    type: str = Field(default="json_object", pattern="^(json_object|text)$")


class InlineImage(BaseModel):
    """Bounded, already sanitized PNG or JPEG bytes for an outbound model request."""

    model_config = ConfigDict(extra="forbid", frozen=True, hide_input_in_errors=True)

    media_type: Literal["image/jpeg", "image/png"]
    base64_data: str = Field(
        min_length=4, max_length=4 * ((MAX_INLINE_IMAGE_BYTES + 2) // 3), repr=False
    )

    @model_validator(mode="after")
    def validate_image(self) -> Self:
        try:
            data = base64.b64decode(self.base64_data, validate=True)
        except (Base64Error, ValueError):
            raise ValueError("Invalid inline image encoding") from None
        if (
            len(data) > MAX_INLINE_IMAGE_BYTES
            or base64.b64encode(data).decode("ascii") != self.base64_data
        ):
            raise ValueError("Invalid inline image size or encoding")
        if self.media_type == "image/jpeg":
            matches = data.startswith(b"\xff\xd8\xff") and data.endswith(b"\xff\xd9")
        else:
            matches = data.startswith(b"\x89PNG\r\n\x1a\n") and data.endswith(
                b"\x00\x00\x00\x00IEND\xaeB\x60\x82"
            )
        if not matches:
            raise ValueError("Inline image signature does not match its media type")
        return self


class StructuredRequest(BaseModel):
    """带结构化输出的模型请求（M4 JSON mode + Schema 校验）。"""

    model_config = ConfigDict(hide_input_in_errors=True)

    model: str = DEFAULT_MODEL
    messages: list[ModelMessage]
    images: tuple[InlineImage, ...] = Field(
        default=(), max_length=MAX_INLINE_IMAGES, exclude=True, repr=False
    )
    response_format: ResponseFormat = Field(default_factory=ResponseFormat)
    temperature: float = Field(default=0.0, ge=0.0, le=2.0)
    max_tokens: int = Field(default=1500, ge=1, le=16384)
    prompt_version: str = Field(default="v1", description="Prompt 模板版本")
    schema_version: str = Field(default="v1", description="输出 Schema 版本")

    @model_validator(mode="after")
    def validate_image_message(self) -> Self:
        roles = [message.role for message in self.messages]
        if self.images and roles not in (["user"], ["system", "user"]):
            raise ValueError(
                "Inline images require one user message, optionally preceded by system"
            )
        return self


# ==================== 稳定错误分类 ====================


class ErrorCategory(StrEnum):
    """Model Gateway 稳定错误分类（不泄露供应商细节）。"""

    TIMEOUT = "TIMEOUT"
    RATE_LIMITED = "RATE_LIMITED"
    CIRCUIT_OPEN = "CIRCUIT_OPEN"
    QUOTA_EXCEEDED = "QUOTA_EXCEEDED"
    INVALID_MODEL_OUTPUT = "INVALID_MODEL_OUTPUT"
    PROVIDER_ERROR = "PROVIDER_ERROR"
    AUTHENTICATION = "AUTHENTICATION"
    MODEL_NOT_FOUND = "MODEL_NOT_FOUND"
    MODEL_DISABLED = "MODEL_DISABLED"
    INVALID_REQUEST = "INVALID_REQUEST"


class ModelGatewayErrorResponse(BaseModel):
    """Model Gateway 统一错误 DTO。"""

    category: ErrorCategory
    message: str
    retryable: bool = False
    agent_run_id: str | None = None


# ==================== Run 配额 ====================


class RunQuota(BaseModel):
    """单 Run 资源配额（Agent Spec §13）。"""

    input_token_limit: int = Field(default=8000, description="单 Run 输入 Token 上限")
    output_token_limit: int = Field(default=1500, description="单 Run 输出 Token 上限")
    model_call_limit: int = Field(default=3, description="单 Run 模型调用次数上限")
    timeout_seconds: int = Field(default=60, description="单 Run 总时限（不含 WAITING_APPROVAL）")


# ==================== 观测事件 ====================


class ModelCallObservation(BaseModel):
    """单次模型调用的脱敏观测事件（Agent Spec §5.5）。"""

    agent_run_id: str
    model: str
    model_config_revision: int | None = None
    prompt_version: str = ""
    schema_version: str = ""
    prompt_tokens: int | None = 0
    completion_tokens: int | None = 0
    latency_ms: int = 0
    finish_reason: str | None = None
    error_category: ErrorCategory | None = None
    attempt: int = 1
    started_monotonic: float | None = None
