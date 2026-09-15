"""Orchestrator 顶层图状态定义。

P006-M4-4b 步骤 3：定义 OrchestratorState，与 Spec §7 对齐。
"""

from __future__ import annotations

from typing import TypedDict


class OrchestratorState(TypedDict, total=False):
    """Orchestrator 顶层图状态。

    Spec §7.1：顶层图读取版本化 actionPlan 和 agentType，不依据隐藏变量。
    """

    # Run 关联
    agent_run_id: str
    tenant_id: str
    community_id: str
    conversation_id: str
    message_id: str
    correlation_id: str
    payload_version: str

    # 输入
    raw_message: str
    sender_type: str
    channel: str

    # 维修 Agent 输入（M5）
    work_order_id: str

    # 催缴 Agent 上下文（M7）
    owner_account_id: str
    unit_id: str

    # 路由
    agent_type: str  # CUSTOMER_SERVICE | WORK_ORDER | COLLECTION | ORCHESTRATOR
    action_plan: str  # ANSWER | CLARIFY | ESCALATE | ROUTE_TO_REPAIR | ROUTE_TO_COLLECTION
    target_agent_type: str  # ORCHESTRATOR 时的目标 Subgraph
    collection_handoff_attempted: bool
    collection_handoff_completed: bool

    # 状态
    current_subgraph: str
    current_node: str
    state_version: int

    # 错误
    last_error_code: str
    escalation_reason: str
