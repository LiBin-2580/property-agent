"""Model Gateway 内部稳定 DTO。

不向业务模块泄露供应商 SDK 类型（System Design §13.1）；M1 只支持非流式
Chat Completions，结构化输出与图片输入在 M4 扩展。
"""

from __future__ import annotations

from enum import StrEnum

from pydantic import BaseModel, Field

DEFAULT_MODEL = "deepseek-flash"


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


class StructuredRequest(BaseModel):
    """带结构化输出的模型请求（M4 JSON mode + Schema 校验）。"""

    model: str = DEFAULT_MODEL
    messages: list[ModelMessage]
    response_format: ResponseFormat = Field(default_factory=ResponseFormat)
    temperature: float = Field(default=0.0, ge=0.0, le=2.0)
    max_tokens: int = Field(default=1500, ge=1, le=16384)
    prompt_version: str = Field(default="v1", description="Prompt 模板版本")
    schema_version: str = Field(default="v1", description="输出 Schema 版本")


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
