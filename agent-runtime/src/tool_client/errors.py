"""tool_client 稳定错误分类（审查修订第 3 条）。

将 Java Tool API 的 HTTP 状态和 Problem Details 映射为内部稳定错误类型；
不把原始异常交给模型猜测。
"""

from __future__ import annotations

from enum import StrEnum


class ToolErrorCode(StrEnum):
    """工具调用稳定错误码。"""

    SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE"
    UNAUTHENTICATED = "UNAUTHENTICATED"
    FORBIDDEN = "FORBIDDEN"
    STATE_CONFLICT = "STATE_CONFLICT"
    INVALID_INPUT = "INVALID_INPUT"
    IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT"
    NOT_FOUND = "NOT_FOUND"
    UNKNOWN = "UNKNOWN"
    # P018：Java reply-message 幂等前的 TOCTOU 证据门禁拒绝。
    KNOWLEDGE_EVIDENCE_INVALID = "KNOWLEDGE_EVIDENCE_INVALID"
    # 暂停/接管属于控制态拒绝，不重复建人工任务。
    AGENT_PAUSED = "AGENT_PAUSED"
    HUMAN_TAKEOVER = "HUMAN_TAKEOVER"


class ToolClientError(Exception):
    """工具调用失败的结构化错误。

    Attributes:
        code: 稳定错误码
        message: 脱敏错误描述
        status_code: 原始 HTTP 状态码（可空）
        retryable: 是否可重试
    """

    def __init__(
        self,
        code: ToolErrorCode,
        message: str,
        *,
        status_code: int | None = None,
        retryable: bool = False,
    ) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code
        self.retryable = retryable

    def to_dict(self) -> dict[str, str | bool | int | None]:
        """转为可序列化的字典（用于 ToolResult.error）。"""
        return {
            "code": self.code.value,
            "message": self.message,
            "statusCode": self.status_code,
            "retryable": self.retryable,
        }


def map_http_error(
    status_code: int, detail: str = "", code: str | None = None,
) -> ToolClientError:
    """将 HTTP 状态码映射为 ToolClientError。

    P018：409 需要区分幂等冲突、TOCTOU 证据拒绝与控制态拒绝（接管/暂停）；
    Java ProblemDetail 的稳定 `code` 优先，控制态沿用既有中文 detail 语义。
    """
    if status_code == 401:
        return ToolClientError(ToolErrorCode.UNAUTHENTICATED, "服务认证失败", status_code=401)
    if status_code == 403:
        return ToolClientError(ToolErrorCode.FORBIDDEN, "权限不足", status_code=403)
    if status_code == 404:
        return ToolClientError(ToolErrorCode.NOT_FOUND, "资源不存在", status_code=404)
    if status_code == 409:
        if code == ToolErrorCode.KNOWLEDGE_EVIDENCE_INVALID.value:
            return ToolClientError(
                ToolErrorCode.KNOWLEDGE_EVIDENCE_INVALID,
                detail or "知识引用在发送前已失效",
                status_code=409,
            )
        if code == ToolErrorCode.AGENT_PAUSED.value:
            return ToolClientError(
                ToolErrorCode.AGENT_PAUSED, detail or "Agent 已暂停", status_code=409,
            )
        if "IDEMPOTENCY" in (code or "").upper() or "IDEMPOTENCY" in detail.upper():
            return ToolClientError(
                ToolErrorCode.IDEMPOTENCY_CONFLICT, detail or "幂等冲突", status_code=409
            )
        # Java ControlGate 的控制态拒绝沿用 409 STATE_CONFLICT，仅 detail 区分；
        # 命中接管/暂停必须视为控制态而非普通冲突，避免重复建人工任务。
        if "接管" in detail:
            return ToolClientError(
                ToolErrorCode.HUMAN_TAKEOVER, detail or "对话已人工接管", status_code=409,
            )
        if "暂停" in detail:
            return ToolClientError(
                ToolErrorCode.AGENT_PAUSED, detail or "Agent 已暂停", status_code=409,
            )
        return ToolClientError(ToolErrorCode.STATE_CONFLICT, detail or "状态冲突", status_code=409)
    if status_code in {408, 504}:
        return ToolClientError(
            ToolErrorCode.SERVICE_UNAVAILABLE,
            detail or "请求超时",
            status_code=status_code,
            retryable=True,
        )
    if status_code >= 500:
        return ToolClientError(
            ToolErrorCode.SERVICE_UNAVAILABLE,
            detail or "服务不可用",
            status_code=status_code,
            retryable=True,
        )
    return ToolClientError(
        ToolErrorCode.UNKNOWN,
        detail or f"HTTP {status_code}",
        status_code=status_code,
    )
