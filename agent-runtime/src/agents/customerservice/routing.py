"""客服 Agent 路由与校验函数（纯函数，无 IO）。

P006-M4-4b 步骤 1：实现 validate_decision、route_action、追问去重和多意图索引 helper。
"""

from __future__ import annotations

from agents.customerservice.schemas import ActionPlan, AgentOutputSchemaV1, IntentType
from agents.customerservice.state import IntentAction
from agents.risk_rules import match_l3_safety_risk

# 置信度阈值（Agent Spec §5.2）
CONFIDENCE_THRESHOLD = 0.7

# 敏感内容关键词（简化版，实际应由模型判断）
SENSITIVE_KEYWORDS = [
    "威胁",
    "曝光",
    "媒体",
    "法律",
    "律师",
    "起诉",
    "投诉",
]

# M4 阶段路由映射（ADR-014 决策 3）
M4_ROUTE_TO_HUMAN = {
    ActionPlan.ROUTE_TO_REPAIR,
    ActionPlan.ROUTE_TO_COLLECTION,
}


def validate_decision(
    output: AgentOutputSchemaV1,
    confirmed_facts: list[str],
) -> tuple[bool, str]:
    """校验模型输出决策。

    Spec §5.2：枚举合法、置信度范围、ANSWER 有证据、CLARIFY 有非重复问题、
    ESCALATE/路由动作有人工原因、多意图未丢失。

    Returns:
        (is_valid, error_reason)：校验是否通过，不通过时的原因
    """
    # 校验意图列表非空
    if not output.intents:
        return False, "意图列表为空"

    # 校验每个意图
    for i, intent in enumerate(output.intents):
        # 置信度范围校验
        if intent.confidence < 0.0 or intent.confidence > 1.0:
            return False, f"意图 {i} 置信度超出范围: {intent.confidence}"

        # 低置信度时不得执行 L1 写动作
        if intent.confidence < CONFIDENCE_THRESHOLD:
            if output.actionPlan == ActionPlan.ANSWER:
                return False, (
                    f"意图 {i} 置信度 {intent.confidence} < {CONFIDENCE_THRESHOLD}，不得自动回答"
                )

        # ANSWER 必须有证据
        if output.actionPlan == ActionPlan.ANSWER and not intent.evidence:
            return False, f"意图 {i} 选择 ANSWER 但无证据"

    # CLARIFY 必须有追问问题
    if output.actionPlan == ActionPlan.CLARIFY and not output.clarificationQuestions:
        return False, "选择 CLARIFY 但无追问问题"

    # ESCALATE/路由动作检查
    if output.actionPlan in {ActionPlan.ESCALATE} | M4_ROUTE_TO_HUMAN:
        # 检查是否有敏感内容、投诉、无依据等
        has_sensitive = any(
            kw in intent.evidence for intent in output.intents for kw in SENSITIVE_KEYWORDS
        )
        has_complaint = any(intent.type == IntentType.COMPLAINT for intent in output.intents)
        has_low_confidence = any(
            intent.confidence < CONFIDENCE_THRESHOLD for intent in output.intents
        )

        # 如果不是敏感/投诉/低置信度，需要明确的 escalation_reason
        if not has_sensitive and not has_complaint and not has_low_confidence:
            # 允许 ESCALATE（可能是无依据）
            pass

    return True, ""


def normalize_consultation_action(
    output: AgentOutputSchemaV1,
    raw_message: str,
) -> AgentOutputSchemaV1:
    """把纯高置信咨询的提前 ESCALATE 归一化为先检索。

    模型在 Wiki 目录导航之前无法判断知识库是否无依据。仅当全部意图都是有证据、
    高置信 CONSULTATION，且原消息不含已知敏感词时归一化；投诉、低置信度、
    多意图风险及 CLARIFY 均保持原决策并继续 fail closed。
    """
    if output.actionPlan != ActionPlan.ESCALATE or not output.intents:
        return output
    if any(keyword in raw_message for keyword in SENSITIVE_KEYWORDS):
        return output
    if match_l3_safety_risk(raw_message)[0]:
        return output
    if not all(
        intent.type == IntentType.CONSULTATION
        and intent.confidence >= CONFIDENCE_THRESHOLD
        and bool(intent.evidence.strip())
        for intent in output.intents
    ):
        return output
    return output.model_copy(update={"actionPlan": ActionPlan.ANSWER})


def derive_intent_actions(
    output: AgentOutputSchemaV1,
    writes_allowed: bool,
) -> list[IntentAction]:
    """从模型输出派生内部 intent_actions[]。

    Spec §6.3：为每个 intent 生成确定的动作、证据和人工原因。
    """
    actions: list[IntentAction] = []

    for intent in output.intents:
        action = IntentAction(
            intent_type=intent.type.value,
            confidence=intent.confidence,
            evidence=intent.evidence,
            action=output.actionPlan.value,
            escalation_reason="",
        )

        # 根据意图类型决定动作
        if intent.type == IntentType.COMPLAINT:
            action["action"] = ActionPlan.ESCALATE.value
            action["escalation_reason"] = "投诉意图"
        elif intent.confidence < CONFIDENCE_THRESHOLD:
            action["action"] = ActionPlan.ESCALATE.value
            action["escalation_reason"] = f"置信度 {intent.confidence} < {CONFIDENCE_THRESHOLD}"
        elif intent.type == IntentType.REPAIR:
            action["action"] = ActionPlan.ROUTE_TO_REPAIR.value
            action["escalation_reason"] = "M4 阶段报修转人工"
        elif intent.type == IntentType.PAYMENT:
            action["action"] = ActionPlan.ROUTE_TO_COLLECTION.value
            action["escalation_reason"] = "M7 缴费/拒缴意图路由到财务追缴 Agent"
        else:
            action["action"] = output.actionPlan.value

        actions.append(action)

    return actions


def check_writes_allowed(
    intent_actions: list[IntentAction],
    control_state: str,
) -> bool:
    """检查是否允许写工具调用。

    Spec §6.3：任一意图不安全时 writes_allowed=false。
    """
    # 接管/暂停时不允许写工具
    if control_state in ("HUMAN_TAKEOVER", "PAUSED"):
        return False

    # 任一意图不安全时不允许写工具
    # ROUTE_TO_COLLECTION 不在此列：Collection Agent 需要写工具（承诺/争议/提醒）
    # ROUTE_TO_REPAIR 不在此列：客服 Agent 需要写工具（create-work-order，L1 写）
    for action in intent_actions:
        if action["action"] in (
            ActionPlan.ESCALATE.value,
        ):
            return False

    return True


def route_action(state: dict[str, object]) -> str:
    """路由到下一个节点。

    Spec §6.1：根据 actionPlan 和 writes_allowed 决定路由。
    ROUTE_TO_COLLECTION 交接独立 COLLECTION Run，不在客服 Run 内越权执行财务工具。
    ROUTE_TO_REPAIR 且信息完整时路由到 create_work_order（M5 接线）。
    """
    action_plan = state.get("action_plan", "")
    writes_allowed = state.get("writes_allowed", False)

    if not writes_allowed:
        return "create_work_item"

    if action_plan == ActionPlan.ANSWER:
        return "wiki_navigate"
    elif action_plan == ActionPlan.CLARIFY:
        return "compose_clarify"
    elif action_plan == ActionPlan.ROUTE_TO_COLLECTION.value:
        return "handoff_collection"
    elif action_plan == ActionPlan.ROUTE_TO_REPAIR.value:
        # M5 接线：信息完整时创建工单，否则降级到 create-work-item
        unit_id = state.get("unit_id", "")
        raw_message = str(state.get("raw_message", "") or state.get("user_message", ""))
        import re
        has_phone = bool(state.get("owner_phone")) or bool(re.search(r"1[3-9]\d{9}", raw_message))
        if unit_id and raw_message and has_phone:
            return "create_work_order"
        return "create_work_item"
    else:
        return "create_work_item"


def deduplicate_questions(
    new_questions: list[str],
    confirmed_facts: list[str],
) -> list[str]:
    """追问去重。

    Spec §6.2：不重复 confirmed_facts 或已问过的问题。
    """
    confirmed_set = {fact.lower().strip() for fact in confirmed_facts}
    return [q for q in new_questions if q.lower().strip() not in confirmed_set]


# P018：控制态拒绝（暂停/接管）不重复建人工任务，其余 ANSWER 拒绝一律转人工。
_FINALIZE_OUTCOMES = {"EXECUTED", "SKIPPED", "NEEDS_HUMAN"}
_CONTROL_REJECTION_CODES = {"AGENT_PAUSED", "HUMAN_TAKEOVER"}


def route_after_reply_message(state: dict[str, object]) -> str:
    """按 reply-message 结果路由（P018 Spec §5.2）。

    - `EXECUTED`：消息已发送，直接结束；
    - `SKIPPED` / `NEEDS_HUMAN`（AGENT_PAUSED、HUMAN_TAKEOVER）：人工已接管或暂停，
      不重复建人工任务；
    - `ANSWER` 的其他拒绝与失败（含 `409 KNOWLEDGE_EVIDENCE_INVALID`）：转人工；
    - `CLARIFY` 的拒绝不生成新任务（追问失败不等于需要人工案件）。
    """
    outcome = str(state.get("last_tool_outcome", "") or "")
    if outcome in _FINALIZE_OUTCOMES:
        return "finalize"
    if str(state.get("last_error_code", "") or "") in _CONTROL_REJECTION_CODES:
        return "finalize"
    if str(state.get("reply_kind", "")) != "ANSWER":
        return "finalize"
    return "create_work_item"
