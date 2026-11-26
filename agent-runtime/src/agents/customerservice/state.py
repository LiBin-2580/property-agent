"""客服 Agent Subgraph 状态定义。

P006-M4-4b 步骤 1：定义 CustomerServiceState，与 Spec §5.3 对齐。
Checkpoint 字段白名单见 Spec §5.3。
"""

from __future__ import annotations

from typing import TypedDict


class IntentAction(TypedDict, total=False):
    """单个意图的派生动作（内部状态，不改变公开契约）。"""

    intent_type: str  # CONSULTATION | REPAIR | COMPLAINT | PAYMENT | OTHER
    confidence: float
    evidence: str
    action: str  # ANSWER | CLARIFY | ESCALATE | ROUTE_TO_REPAIR | ROUTE_TO_COLLECTION
    escalation_reason: str  # 不安全时的人工原因


class CustomerServiceState(TypedDict, total=False):
    """客服 Agent Subgraph 状态。

    Checkpoint 只保存白名单字段（Spec §5.3），完整 raw_message 不持久化。
    """

    # Run 关联
    state_version: int
    agent_run_id: str
    tenant_id: str
    community_id: str
    conversation_id: str
    message_id: str
    correlation_id: str
    payload_version: str

    # 原始输入（仅进程内，Checkpoint 不保存完整 raw_message）
    raw_message: str
    unit_id: str
    sender_type: str
    channel: str

    # 上下文引用（不存完整业务实体）
    context_status: str  # PENDING | SUCCESS | FAILED
    context_result_ref: str  # 上下文结果引用（不存完整实体）
    confirmed_facts: list[str]  # 已确认信息列表
    conversation_history: list[dict[str, str]]  # 本次 Run 使用的有界近期消息，不进 Runtime metadata

    # 决策
    intents: list[dict[str, object]]  # 模型识别的意图列表
    intent_actions: list[IntentAction]  # 派生的内部动作列表
    current_intent_index: int  # 当前处理的意图索引
    action_plan: str  # ANSWER | CLARIFY | ESCALATE | ROUTE_TO_REPAIR | ROUTE_TO_COLLECTION
    confidence: float
    evidence: str
    clarification_questions: list[str]
    escalation_reason: str

    # 工具摘要（不存完整响应）
    last_tool_name: str
    last_tool_outcome: str
    tool_result_ref: str  # 工具结果引用（不存完整响应）

    # 回复草稿（调用 reply-message 前暂存）
    reply_kind: str  # ANSWER | CLARIFY
    reply_content: str
    reply_sources: list[dict[str, object]]  # AgentReplySource 序列化（含 sectionId/versionId）
    follow_up_questions: list[str]

    # P018 受控两步式 LLM Wiki 导航
    # 只保存导航结论与缺口原因；章节正文与完整目录只在 wiki 节点内部流转，
    # 不进入 State/Checkpoint（coding-conventions §3.5.2）。
    wiki_match_status: str  # MATCHED | NO_MATCH
    wiki_candidate_page_ids: list[str]  # Step 1 选中的 0～3 页
    knowledge_gap_reason: str  # "" | NO_MATCH | INSUFFICIENT

    # 控制与恢复
    control_scope: str  # AGENT | OWNER | CONVERSATION | COLLECTION
    writes_allowed: bool  # 是否允许写工具调用
    current_subgraph: str  # 当前 Subgraph 名称
    current_node: str  # 当前节点名称
    waiting_for: str  # WAITING_APPROVAL | WAITING_HUMAN | None
    resume_approved_request_id: str  # 恢复时的审批请求 ID

    # 观测
    model_call_count: int
    total_input_tokens: int
    total_output_tokens: int
    prompt_version: str
    schema_version: str
    last_error_code: str
    collection_handoff_attempted: bool
    collection_handoff_completed: bool
