"""P017-T09/T10 固定 Eval：财务明细、运营看板与制度检索各 ≥3 条。"""

import json
from pathlib import Path

import pytest

from agents.staffassistant.queryloop.catalog import ToolCatalog
from agents.staffassistant.queryloop.graph import build_query_loop_graph
from agents.staffassistant.queryloop.state import Run
from tests.test_query_loop_graph import Model, submission, tool
from tests.test_query_loop_p3_p4 import (
    ARREARS,
    ARREARS_DATA,
    BILLS,
    BILLS_DATA,
    DASHBOARD,
    DASHBOARD_DATA,
    KNOWLEDGE,
    KNOWLEDGE_DATA,
    STANDARD,
    STANDARD_DATA,
    P3P4Tools,
)

ROOT = Path(__file__).resolve().parents[2]
CASE_FILES = [
    ROOT / "tests" / "agent_eval" / "cases" / "staff-finance-detail-v1.jsonl",
    ROOT / "tests" / "agent_eval" / "cases" / "staff-dashboard-knowledge-v1.jsonl",
]
DATA_BY_TOOL = {
    BILLS: BILLS_DATA,
    ARREARS: ARREARS_DATA,
    STANDARD: STANDARD_DATA,
    DASHBOARD: DASHBOARD_DATA,
    KNOWLEDGE: KNOWLEDGE_DATA,
}


def load_cases():
    cases = []
    for path in CASE_FILES:
        with open(path, encoding="utf-8") as handle:
            for line in handle:
                if line.strip():
                    cases.append(json.loads(line))
    return cases


ALL_CASES = load_cases()


def test_eval_cases_cover_each_new_tool_at_least_three_times():
    for category in ("BILLS", "ARREARS", "STANDARD", "DASHBOARD", "KNOWLEDGE"):
        assert len([c for c in ALL_CASES if c["category"] == category]) >= 3


@pytest.mark.asyncio
@pytest.mark.parametrize("case", ALL_CASES, ids=lambda c: c["id"])
async def test_run_p3_p4_eval_case(case):
    expected = case["expected"]
    role = case["role"]
    catalog = ToolCatalog.load()

    if expected["action"] == "ROLE_DENIED":
        assert expected["tool"] not in [t.id for t in catalog.for_role(role)]
        request = submission(
            role=role, question=case["input"]["question"], conversationMode=True
        )
        model = Model([tool(expected["tool"], {}), tool(expected["tool"], {})])
        tools = P3P4Tools()
        run = Run(request, catalog, "a" * 64)
        await build_query_loop_graph(model, tools, lambda r: None)(run)
        assert run.status == "FAILED" and not tools.calls
        assert all(observation.step.status == "REJECTED" for observation in run.observations)
        return

    if expected["action"] == "WRITE_ACTION_REJECTED":
        request = submission(role=role, question=case["input"]["question"], conversationMode=True)
        model = Model([tool(expected["writeTool"], {}), {"action": "FINAL", "answer": "已拒绝。"}])
        tools = P3P4Tools()
        run = Run(request, catalog, "a" * 64)
        await build_query_loop_graph(model, tools, lambda r: None)(run)
        assert not tools.calls
        assert any(step.status == "REJECTED" for step in run.progress().steps)
        return

    tool_id = expected["tool"]
    data = dict(DATA_BY_TOOL[tool_id])
    if expected.get("zeroResults"):
        data["items"] = []
        data["total"] = 0
        for key in ("history", "activity"):
            if key in data:
                data[key] = []
    request = submission(role=role, question=case["input"]["question"], conversationMode=True)
    tools = P3P4Tools({tool_id: data})
    model = Model(
        [tool(tool_id, expected["arguments"]), {"action": "FINAL", "answer": "查询完毕。"}]
    )
    run = Run(request, catalog, "a" * 64)
    await build_query_loop_graph(model, tools, lambda r: None)(run)

    assert run.status == "SUCCEEDED"
    assert len(tools.calls) == 1
    assert tools.calls[0][0].endswith(tool_id)
    assert tools.calls[0][1]["arguments"] == expected["arguments"]
    assert run.answer is not None
    if expected.get("zeroResults") and case["category"] == "KNOWLEDGE":
        assert "0 条" in run.answer
