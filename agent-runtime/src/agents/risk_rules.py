"""跨 Agent 复用的确定性安全风险规则。"""

from __future__ import annotations

# Active Agent Spec §7.4 / FR-WO-006 的 L3 高风险表达及常见同义词。
L3_SAFETY_KEYWORDS = (
    "火灾", "烟雾", "起火",
    "燃气泄漏", "煤气泄漏", "天然气泄漏",
    "触电", "裸露电线", "漏电",
    "电梯困人", "电梯故障",
    "水管爆裂", "严重积水", "水淹",
    "结构裂缝", "坍塌", "墙体开裂",
    "人身伤害", "受伤", "流血",
)


def match_l3_safety_risk(text: str) -> tuple[bool, str]:
    """返回是否命中 L3 安全风险及首个命中词。"""
    normalized = text.lower()
    for keyword in L3_SAFETY_KEYWORDS:
        if keyword.lower() in normalized:
            return True, keyword
    return False, ""
