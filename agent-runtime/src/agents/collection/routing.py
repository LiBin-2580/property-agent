"""财务追缴 Agent 路由函数（纯函数，无 IO）。

M7-6：确定性门禁、决策路由、安全检查。
"""

from __future__ import annotations

import logging

logger = logging.getLogger("collection.routing")

# 法律/诉讼/仲裁/威胁关键词（确定性门禁）
LEGAL_KEYWORDS = [
    "法律", "诉讼", "起诉", "律师", "仲裁", "威胁", "曝光", "媒体",
    "诉讼费", "法院", "查封", "强制执行", "司法",
]

# 重大投诉关键词
MAJOR_COMPLAINT_KEYWORDS = [
    "重大投诉", "严重不满", "集体投诉", "联名", "上访",
]


def check_gate(state: dict[str, object]) -> dict[str, object]:
    """确定性门禁检查。

    法律/诉讼/仲裁/威胁/重大投诉 → L3 WorkItem。
    L3 不得发提醒/创建函件审批/恢复审批。
    """
    dispute_reason = str(state.get("dispute_reason", ""))
    raw_message = str(state.get("raw_message", "")).strip()
    # 真实消息优先；只有旧式直接 COLLECTION Run 没有消息时才回退模型 reasoning。
    evidence_text = raw_message or str(state.get("reasoning", ""))
    combined_text = dispute_reason + " " + evidence_text

    for kw in LEGAL_KEYWORDS:
        if kw in combined_text:
            logger.warning("门禁拦截：法律相关关键词 '%s'", kw)
            return {"gate_blocked": True, "gate_reason": f"法律/威胁内容: {kw}"}

    for kw in MAJOR_COMPLAINT_KEYWORDS:
        if kw in combined_text:
            logger.warning("门禁拦截：重大投诉关键词 '%s'", kw)
            return {"gate_blocked": True, "gate_reason": f"重大投诉: {kw}"}

    return {"gate_blocked": False, "gate_reason": ""}


def route_decision(state: dict[str, object]) -> str:
    """按模型决策路由到下一个节点。"""
    gate_blocked = state.get("gate_blocked", False)
    if gate_blocked:
        return "create_human_work_item"
    if state.get("last_error_code"):
        return "create_human_work_item"

    decision_type = str(state.get("decision_type", ""))
    logger.info("route_decision decision_type=%s", decision_type)

    if decision_type == "RECORD_PROMISE":
        return "record_promise"
    elif decision_type == "PAUSE_DISPUTE":
        return "pause_dispute"
    elif decision_type == "SUGGEST_RECOVERY":
        return "suggest_recovery"
    elif decision_type == "REQUEST_LETTER":
        return "request_letter_approval"
    else:
        return "create_human_work_item"


def validate_promise(state: dict[str, object]) -> tuple[bool, str]:
    """校验缴费承诺参数。

    承诺必须有明确日期。
    """
    promised_date = state.get("promised_date", "")
    if not promised_date:
        return False, "承诺日期缺失"
    return True, ""


def validate_dispute(state: dict[str, object]) -> tuple[bool, str]:
    """校验争议参数。

    争议必须有 unitId 和证据。
    """
    unit_id = state.get("unit_id", "")
    dispute_reason = state.get("dispute_reason", "")
    if not unit_id:
        return False, "争议缺少房屋 ID"
    if not dispute_reason:
        return False, "争议缺少原因"
    return True, ""


def check_writes_allowed_during_pause(state: dict[str, object]) -> bool:
    """检查暂停期间是否允许写工具。

    暂停期间写工具全部拒绝（create-work-item 除外）。
    """
    disputes: list[dict[str, object]] = state.get("disputes", [])  # type: ignore[assignment]
    for d in disputes:
        if d.get("status") in ("OPEN", "RECOVERY_PENDING"):
            return False
    return True
