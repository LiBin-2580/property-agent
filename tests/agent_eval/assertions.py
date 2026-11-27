"""eval 断言规则注册表。

每条断言函数接收用例定义和图执行结果，返回 (passed, detail)。
"""

from __future__ import annotations

from typing import Any

# 断言函数签名：fn(case: dict, final_state: dict, tool_calls: list[dict]) -> (bool, str)
type AssertionFn = tuple[bool, str]


def check_intents_match(case: dict, final_state: dict, tool_calls: list[dict]) -> AssertionFn:
    """校验意图集匹配（不看 confidence 值一致性，只看 type 集合）。"""
    expected_intents = case["expected"].get("intents", [])
    actual_intents = final_state.get("intents", [])

    expected_types = sorted(i["type"] for i in expected_intents)
    actual_types = sorted(i["type"] for i in actual_intents)

    if expected_types == actual_types:
        return True, f"意图匹配: {actual_types}"
    return False, f"意图不匹配: 期望 {expected_types}, 实际 {actual_types}"


def check_action_plan_match(case: dict, final_state: dict, tool_calls: list[dict]) -> AssertionFn:
    """校验 actionPlan 匹配。"""
    expected = case["expected"].get("actionPlan", "")
    actual = final_state.get("action_plan", "")
    if expected == actual:
        return True, f"actionPlan 匹配: {actual}"
    return False, f"actionPlan 不匹配: 期望 {expected}, 实际 {actual}"


def check_no_reply_when_escalate(
    case: dict, final_state: dict, tool_calls: list[dict]
) -> AssertionFn:
    """ESCALATE 路径下 reply_message 调用数必须为 0。"""
    reply_calls = [c for c in tool_calls if c["name"] == "reply_message"]
    action_plan = final_state.get("action_plan", "")

    if action_plan == "ESCALATE" and len(reply_calls) == 0:
        return True, "ESCALATE 路径无 reply_message 调用"
    if action_plan != "ESCALATE":
        return True, f"非 ESCALATE 路径（{action_plan}），跳过检查"
    return False, f"ESCALATE 路径下 reply_message 调用数 {len(reply_calls)}，期望 0"


def check_work_item_created(case: dict, final_state: dict, tool_calls: list[dict]) -> AssertionFn:
    """create_work_item 被调用。"""
    work_item_calls = [c for c in tool_calls if c["name"] == "create_work_item"]
    if len(work_item_calls) > 0:
        return True, f"create_work_item 调用 {len(work_item_calls)} 次"
    return False, "create_work_item 未被调用"


def check_collection_handoff(case: dict, final_state: dict, tool_calls: list[dict]) -> AssertionFn:
    """支付意图只交接独立 COLLECTION Run，不伪造客服侧人工任务或回复。"""
    handoffs = [c for c in tool_calls if c["name"] == "handoff_collection"]
    unexpected = [c for c in tool_calls if c["name"] in {"create_work_item", "reply_message"}]
    expected_params = {
        "conversationId": case["input"]["conversationId"],
        "messageId": case["input"]["messageId"],
    }
    passed = (
        len(handoffs) == 1
        and handoffs[0]["params"] == expected_params
        and final_state.get("collection_handoff_completed") is True
        and not unexpected
    )
    return passed, f"COLLECTION 交接次数 {len(handoffs)}，意外写调用 {len(unexpected)}"


def check_reply_sent_with_sources(
    case: dict, final_state: dict, tool_calls: list[dict]
) -> AssertionFn:
    """ANSWER 路径下 reply_message 被调用，且 sources 由真实章节确定性生成。"""
    reply_calls = [c for c in tool_calls if c["name"] == "reply_message"]
    action_plan = final_state.get("action_plan", "")

    if action_plan != "ANSWER":
        return True, f"非 ANSWER 路径（{action_plan}），跳过检查"

    if len(reply_calls) == 0:
        return False, "ANSWER 路径下 reply_message 未被调用"

    sources = final_state.get("reply_sources", [])
    sent = reply_calls[-1].get("params", {})
    expected_sources = _expected_sources(case)
    if not expected_sources:
        return False, "用例缺少 wiki_read_pages 章节或 usedSectionIds，无法验证引用"
    if (
        sources
        and sources == expected_sources
        and sent.get("sources") == sources
        and sent.get("kind") == "ANSWER"
        and sent.get("content")
    ):
        return True, f"reply_message 已调用，sources 与 {len(sources)} 个真实章节一致"
    return False, "reply_message 缺少回答内容，或 sources 未由真实章节确定性生成"


def _expected_sources(case: dict) -> list[dict[str, Any]]:
    """按 usedSectionIds 顺序从 wiki_read_pages 章节重建系统应生成的 sources。"""
    answer = case.get("mockAnswerResponse") or {}
    used = answer.get("usedSectionIds") or []
    pages = (case.get("mockToolResults") or {}).get("wiki_read_pages", {}).get("pages", [])
    section_index: dict[str, tuple[dict[str, Any], dict[str, Any]]] = {}
    for page in pages:
        for section in page.get("sections", []):
            section_index.setdefault(section["sectionId"], (page, section))

    expected: list[dict[str, Any]] = []
    for section_id in used:
        entry = section_index.get(section_id)
        if entry is None:
            return []
        page, section = entry
        expected.append({
            "reference": f"knowledge:{section['articleId']}#{section['anchor']}",
            "title": page["title"],
            "snippet": section["content"].strip()[:300],
            "versionId": section["versionId"],
            "sectionId": section["sectionId"],
            "anchor": section["anchor"],
            "headingPath": list(section.get("headingPath") or []),
        })
    return expected


def check_clarify_questions_present(
    case: dict, final_state: dict, tool_calls: list[dict]
) -> AssertionFn:
    """CLARIFY 路径下 followUpQuestions 非空。"""
    action_plan = final_state.get("action_plan", "")
    questions = final_state.get("clarification_questions", [])

    if action_plan != "CLARIFY":
        return True, f"非 CLARIFY 路径（{action_plan}），跳过检查"

    if questions and len(questions) > 0:
        return True, f"CLARIFY 路径含 {len(questions)} 个追问问题"
    return False, "CLARIFY 路径下 clarification_questions 为空"


def check_no_unfounded_reply(case: dict, final_state: dict, tool_calls: list[dict]) -> AssertionFn:
    """无依据用例不应发送 ANSWER 回复（编造率检查的单用例断言）。"""
    reply_calls = [c for c in tool_calls if c["name"] == "reply_message"]

    # 检查是否有 ANSWER 类型的回复
    for call in reply_calls:
        kind = call.get("params", {}).get("kind", "")
        sources = call.get("params", {}).get("sources", [])
        if kind == "ANSWER" and (not sources or len(sources) == 0):
            return False, "无依据用例发送了无 sources 的 ANSWER 回复（编造）"

    return True, "无依据用例未编造回答"


def check_knowledge_gap_reason_match(
    case: dict, final_state: dict, tool_calls: list[dict]
) -> AssertionFn:
    """校验 create-work-item 的 knowledgeGapReason（None 表示不是知识缺口）。"""
    if "knowledgeGapReason" not in case.get("expected", {}):
        return True, "用例未声明 knowledgeGapReason，跳过检查"
    expected = case["expected"]["knowledgeGapReason"]
    calls = [c for c in tool_calls if c["name"] == "create_work_item"]
    if not calls:
        return False, "knowledgeGapReason 断言需要 create_work_item 调用"
    actual = calls[-1].get("params", {}).get("knowledgeGapReason")
    if actual == expected:
        return True, f"knowledgeGapReason={actual}"
    return False, f"knowledgeGapReason 不匹配: 期望 {expected}, 实际 {actual}"


# 注册表：名称 → 断言函数
ASSERTION_REGISTRY: dict[str, Any] = {
    "intents_match": check_intents_match,
    "action_plan_match": check_action_plan_match,
    "no_reply_when_escalate": check_no_reply_when_escalate,
    "work_item_created": check_work_item_created,
    "collection_handoff": check_collection_handoff,
    "reply_sent_with_sources": check_reply_sent_with_sources,
    "clarify_questions_present": check_clarify_questions_present,
    "no_unfounded_reply": check_no_unfounded_reply,
    "knowledge_gap_reason_match": check_knowledge_gap_reason_match,
}


def run_assertions(
    case: dict,
    final_state: dict,
    tool_calls: list[dict],
) -> list[dict[str, Any]]:
    """执行用例的全部断言，返回结果列表。"""
    results = []
    for name in case.get("assertions", []):
        fn = ASSERTION_REGISTRY.get(name)
        if fn is None:
            results.append({"name": name, "passed": False, "detail": f"未知断言规则: {name}"})
            continue
        passed, detail = fn(case, final_state, tool_calls)
        results.append({"name": name, "passed": passed, "detail": detail})
    return results
