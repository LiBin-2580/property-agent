"""维修 Agent Subgraph 状态定义（AGENT-002）。

与 Agent Spec §7 对齐：工单上下文、分类结果、派单决策、工具摘要。
"""

from __future__ import annotations

from typing import TypedDict


class RepairCandidate(TypedDict, total=False):
    id: str
    primarySkill: str
    secondarySkills: list[str]
    activeOrders: int


class RepairState(TypedDict, total=False):
    """维修 Agent Subgraph 状态。

    Checkpoint 只保存白名单字段，完整上下文不持久化。
    """

    # Run 关联
    state_version: int
    agent_run_id: str
    tenant_id: str
    community_id: str
    work_order_id: str
    correlation_id: str
    payload_version: str

    # 工单上下文（query-work-order-context 返回）
    context_status: str  # PENDING | SUCCESS | FAILED
    work_order_status: str  # 工单当前状态
    work_order_risk_level: str  # 工单当前风险等级（Agent 分类前可能为空）
    work_order_version: str  # 工单版本号（乐观锁）
    work_order_no: str  # 工单号
    work_order_description: str  # 工单描述（L3 安全网关键词匹配用）
    valid_candidates: list[RepairCandidate]
    rejected_repairer_ids: list[str]  # 历史拒单维修人员 ID

    # 模型决策输出
    category: str  # 分类类别
    risk_level: str  # NORMAL | EMERGENCY | L3_RISK
    l3_reason: str  # L3 高风险原因（L3_RISK 时必填）
    recommended_repairer_id: str  # 推荐维修人员 ID
    recommendation_reason: str  # 推荐理由
    assignment_decision: str  # AUTO_ASSIGN | REQUEST_APPROVAL | HUMAN_TASK
    confidence: float  # 置信度 0~1

    # 工具摘要
    last_tool_name: str
    last_tool_outcome: str
    tool_result_ref: str
    approval_request_id: str  # request-approval 返回的审批 ID
    work_item_id: str  # create-work-item 返回的工单 ID

    # 控制与恢复
    current_node: str
    current_subgraph: str
    last_error_code: str

    # 观测
    model_call_count: int
    prompt_version: str
    schema_version: str

    # P018 Phase 3：REPAIR Wiki 辅助上下文与软降级观测
    wiki_context_pages: list[dict[str, object]]
    wiki_outcome: str
    wiki_page_ids: list[str]
    wiki_latency_ms: int
