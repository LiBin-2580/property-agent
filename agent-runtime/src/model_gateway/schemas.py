"""Model Gateway 内部稳定 DTO。

不向业务模块泄露供应商 SDK 类型（System Design §13.1）；M1 只支持非流式
Chat Completions，结构化输出与图片输入在 M4 扩展。
"""

from __future__ import annotations

from pydantic import BaseModel, Field

DEFAULT_MODEL = "mimo-v2.5"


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
