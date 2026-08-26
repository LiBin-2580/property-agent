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


def map_http_error(status_code: int, detail: str = "") -> ToolClientError:
    """将 HTTP 状态码映射为 ToolClientError。"""
    if status_code == 401:
        return ToolClientError(ToolErrorCode.UNAUTHENTICATED, "服务认证失败", status_code=401)
    if status_code == 403:
        return ToolClientError(ToolErrorCode.FORBIDDEN, "权限不足", status_code=403)
    if status_code == 404:
        return ToolClientError(ToolErrorCode.NOT_FOUND, "资源不存在", status_code=404)
    if status_code == 409:
        # 需要进一步解析 Problem Details 确定是 STATE_CONFLICT 还是 IDEMPOTENCY_CONFLICT
        if "IDEMPOTENCY" in detail.upper():
            return ToolClientError(
                ToolErrorCode.IDEMPOTENCY_CONFLICT, detail or "幂等冲突", status_code=409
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
