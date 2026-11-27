"""财务追缴 Agent Subgraph 状态定义（AGENT-003）。

与 Agent Spec 对齐：催缴上下文、模型决策、工具摘要。
"""

from __future__ import annotations

from typing import TypedDict


class CollectionState(TypedDict, total=False):
    """财务追缴 Agent Subgraph 状态。"""

    # Run 关联
    state_version: int
    agent_run_id: str
    tenant_id: str
    community_id: str
    conversation_id: str
    message_id: str
    raw_message: str
    correlation_id: str
    payload_version: str

    # 上下文
    context_status: str  # PENDING | SUCCESS | FAILED
    owner_account_id: str
    unit_id: str
    # [{billId, billNo, feeType, unpaidAmount, dueDate, status}]
    unpaid_bills: list[dict[str, object]]
    active_tasks: list[dict[str, object]]  # [{taskId, status, currentStage}]
    disputes: list[dict[str, object]]  # [{disputeId, status, unitId}]
    promises: list[dict[str, object]]  # [{promiseId, promisedDate, status}]

    # 模型决策
    # RECORD_PROMISE | PAUSE_DISPUTE | SUGGEST_RECOVERY
    # | REQUEST_LETTER | HUMAN_TASK
    decision_type: str
    confidence: float
    reasoning: str
    promised_date: str  # ISO date
    promised_amount: str  # decimal string
    dispute_reason: str
    recovery_suggestion: str

    # 确定性门禁
    gate_blocked: bool
    gate_reason: str

    # 工具摘要
    last_tool_name: str
    last_tool_outcome: str
    tool_result_ref: str

    # 控制与恢复
    current_node: str
    current_subgraph: str
    last_error_code: str

    # 观测
    model_call_count: int
    prompt_version: str
    schema_version: str

    # P018 Phase 3：COLLECTION Wiki 辅助上下文与软降级观测
    wiki_context_pages: list[dict[str, object]]
    wiki_outcome: str
    wiki_page_ids: list[str]
    wiki_latency_ms: int
