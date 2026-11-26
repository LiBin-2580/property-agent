"""tool_client 包出口（审查修订第 4 条）。

只导出 ToolClient、白名单工具入口、ToolRegistry 和稳定错误类型；
导入包时不得创建 httpx.AsyncClient、Checkpoint 连接或读取密钥。
"""

from tool_client.errors import ToolClientError, ToolErrorCode
from tool_client.registry import ToolRegistry, ToolSpec
from tool_client.schemas import (
    AgentContextQueryRequest,
    AgentCreateWorkItemRequest,
    AgentReplyRequest,
    ToolOutcome,
    ToolResult,
    ToolRiskLevel,
    WikiIndexRequest,
    WikiReadPagesRequest,
)

__all__ = [
    "AgentContextQueryRequest",
    "AgentCreateWorkItemRequest",
    "AgentReplyRequest",
    "ToolClientError",
    "ToolErrorCode",
    "ToolOutcome",
    "ToolRegistry",
    "ToolResult",
    "ToolRiskLevel",
    "ToolSpec",
    "WikiIndexRequest",
    "WikiReadPagesRequest",
]
