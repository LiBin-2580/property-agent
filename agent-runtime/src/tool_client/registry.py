"""tool_client 白名单注册表（Agent Spec §11）。

审查修订第 4 条：只注册白名单工具，拒绝未注册工具和人工专属动作。
P018：客服知识检索由 `knowledge-search` 升级为 `wiki-index` + `wiki-read-pages`。
"""

from __future__ import annotations

from dataclasses import dataclass

from tool_client.schemas import ToolRiskLevel


@dataclass(frozen=True)
class ToolSpec:
    """工具规格。"""

    name: str
    risk_level: ToolRiskLevel
    writable: bool
    requires_idempotency_key: bool
    endpoint: str


# M4 + M5 工具（Agent Spec §11）
_TOOLS: dict[str, ToolSpec] = {
    "query-context": ToolSpec(
        name="query-context",
        risk_level=ToolRiskLevel.L1_READ,
        writable=False,
        requires_idempotency_key=False,
        endpoint="/internal/agent-tools/query-context",
    ),
    "wiki-index": ToolSpec(
        name="wiki-index",
        risk_level=ToolRiskLevel.L1_READ,
        writable=False,
        requires_idempotency_key=False,
        endpoint="/internal/agent-tools/wiki-index",
    ),
    "wiki-read-pages": ToolSpec(
        name="wiki-read-pages",
        risk_level=ToolRiskLevel.L1_READ,
        writable=False,
        requires_idempotency_key=False,
        endpoint="/internal/agent-tools/wiki-read-pages",
    ),
    "reply-message": ToolSpec(
        name="reply-message",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/reply-message",
    ),
    "create-work-item": ToolSpec(
        name="create-work-item",
        risk_level=ToolRiskLevel.L3,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/create-work-item",
    ),
    "handoff-collection": ToolSpec(
        name="handoff-collection",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/handoff-collection",
    ),
    # M5 客服 Agent 工具（AGENT-001, Agent Spec §11）
    "create-work-order": ToolSpec(
        name="create-work-order",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/create-work-order",
    ),
    # M5 维修 Agent 工具（AGENT-002, Agent Spec §11）
    "query-work-order-context": ToolSpec(
        name="query-work-order-context",
        risk_level=ToolRiskLevel.L1_READ,
        writable=False,
        requires_idempotency_key=False,
        endpoint="/internal/agent-tools/query-work-order-context",
    ),
    "classify-work-order": ToolSpec(
        name="classify-work-order",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/classify-work-order",
    ),
    "auto-assign-work-order": ToolSpec(
        name="auto-assign-work-order",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/auto-assign-work-order",
    ),
    "request-approval": ToolSpec(
        name="request-approval",
        risk_level=ToolRiskLevel.L2,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/request-approval",
    ),
    # M7 财务追缴 Agent 工具（AGENT-003, Agent Spec §11）
    "record-payment-promise": ToolSpec(
        name="record-payment-promise",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/record-payment-promise",
    ),
    "pause-collection-dispute": ToolSpec(
        name="pause-collection-dispute",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/pause-collection-dispute",
    ),
    "suggest-collection-recovery": ToolSpec(
        name="suggest-collection-recovery",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/suggest-collection-recovery",
    ),
    "send-reminder": ToolSpec(
        name="send-reminder",
        risk_level=ToolRiskLevel.L1_WRITE,
        writable=True,
        requires_idempotency_key=True,
        endpoint="/internal/agent-tools/send-reminder",
    ),
}

# 人工专属动作（不进入 Agent 工具集合，Agent Spec §11 末尾）
_HUMAN_ONLY = {"register-payment", "generate-bills", "confirm-bills", "cancel-bill"}


class ToolRegistry:
    """工具白名单注册表。"""

    def is_registered(self, tool_name: str) -> bool:
        """工具是否已注册。"""
        return tool_name in _TOOLS

    def get(self, tool_name: str) -> ToolSpec | None:
        """获取工具规格，未注册返回 None。"""
        return _TOOLS.get(tool_name)

    def is_human_only(self, tool_name: str) -> bool:
        """是否为人工专属动作。"""
        return tool_name in _HUMAN_ONLY

    def list_tools(self) -> list[ToolSpec]:
        """列出所有已注册工具。"""
        return list(_TOOLS.values())

    def get_writable_tools(self) -> list[ToolSpec]:
        """列出所有写工具。"""
        return [t for t in _TOOLS.values() if t.writable]
