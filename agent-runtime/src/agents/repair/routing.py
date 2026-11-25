"""维修 Agent 路由函数（纯函数，无 IO）。

Agent Spec §7.5：派单决策路由与 L3 清单校验。
"""

from __future__ import annotations

import logging

from agents.repair.schemas import AssignmentDecision, RiskLevel
from agents.repair.state import RepairCandidate
from agents.risk_rules import L3_SAFETY_KEYWORDS, match_l3_safety_risk

logger = logging.getLogger("repair.routing")

# L3 高风险清单（Agent Spec §7.4）
L3_KEYWORDS = list(L3_SAFETY_KEYWORDS)


def validate_decision(
    category: str,
    risk_level: str,
    assignment_decision: str,
    l3_reason: str | None,
    recommended_repairer_id: str | None,
    confidence: float,
    valid_candidates: list[RepairCandidate],
    rejected_repairer_ids: list[str],
) -> tuple[bool, str]:
    """校验模型输出决策的合法性。

    返回 (is_valid, error_reason)。
    与 Java WorkOrderApplicationService 门禁规则完全一致。
    """
    # L3_RISK 必须填 l3Reason
    if risk_level == RiskLevel.L3_RISK and not l3_reason:
        return False, "L3_RISK 必须提供 l3Reason"

    # L3_RISK 必须 HUMAN_TASK
    if risk_level == RiskLevel.L3_RISK and assignment_decision != AssignmentDecision.HUMAN_TASK:
        return False, "L3_RISK 必须选择 HUMAN_TASK"

    # EMERGENCY 不得 AUTO_ASSIGN
    if risk_level == RiskLevel.EMERGENCY and assignment_decision == AssignmentDecision.AUTO_ASSIGN:
        return False, "EMERGENCY 不得自动派单"

    # AUTO_ASSIGN 时必须有推荐人员
    if assignment_decision == AssignmentDecision.AUTO_ASSIGN and not recommended_repairer_id:
        return False, "AUTO_ASSIGN 必须有推荐维修人员"

    # AUTO_ASSIGN 时推荐人员不能是已拒单人员
    if (assignment_decision == AssignmentDecision.AUTO_ASSIGN
            and recommended_repairer_id in rejected_repairer_ids):
        return False, "不得重复推荐已拒单人员"

    # An upgraded server supplies skill profiles; older server contexts still have id/name.
    if any("primarySkill" in candidate for candidate in valid_candidates):
        valid_candidates = [
            candidate for candidate in valid_candidates
            if candidate.get("primarySkill") == category
            or category in candidate.get("secondarySkills", [])
        ]
        if (assignment_decision == AssignmentDecision.AUTO_ASSIGN and len(valid_candidates) == 1
                and valid_candidates[0].get("primarySkill") != category):
            return False, "辅专长匹配须由经理确认"

    # AUTO_ASSIGN 时推荐人员必须在候选列表中
    if assignment_decision == AssignmentDecision.AUTO_ASSIGN:
        candidate_ids = {c.get("id") for c in valid_candidates}
        if recommended_repairer_id not in candidate_ids:
            return False, "推荐人员不在有效候选列表中"

    # AUTO_ASSIGN 时有效候选数必须恰好为 1
    if assignment_decision == AssignmentDecision.AUTO_ASSIGN and len(valid_candidates) != 1:
        return False, "AUTO_ASSIGN 要求有效候选恰好 1 人"

    # AUTO_ASSIGN 时置信度必须 >= 0.85
    if assignment_decision == AssignmentDecision.AUTO_ASSIGN and confidence < 0.85:
        return False, "置信度不足（需要 >= 0.85），不可自动派单"

    return True, ""


def check_l3_risk(description: str) -> tuple[bool, str]:
    """检查工单描述是否匹配 L3 高风险清单。

    返回 (is_l3, matched_keyword)。
    作为安全兜底，不依赖模型判断。
    """
    return match_l3_safety_risk(description)


def route_after_context(state: dict[str, object]) -> str:
    """只有可信上下文读取成功后才允许模型决策和后续业务写入。"""
    if state.get("context_status") != "SUCCESS" or state.get("last_error_code"):
        return "finalize"
    return "classify_and_recommend"


def route_assignment_decision(state: dict[str, object]) -> str:
    """条件边路由：根据 assignment_decision 选择下一个节点。"""
    decision = state.get("assignment_decision", "")
    error = state.get("last_error_code", "")

    if error:
        return "finalize"

    if decision == AssignmentDecision.AUTO_ASSIGN:
        return "auto_assign"
    elif decision == AssignmentDecision.REQUEST_APPROVAL:
        return "request_approval"
    elif decision == AssignmentDecision.HUMAN_TASK:
        return "create_human_task"
    else:
        return "finalize"
